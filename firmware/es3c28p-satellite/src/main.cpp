/**
 * BK ES3C28P 2.8" Satellite Firmware v1.4.1 (ESP-SR WakeNet9 + Touch + ES8311 Full-Duplex)
 * Converts the original ES3C28P (ESP32-S3-N16R8 + ILI9341 2.8" + FT6336G + ES8311 + FM8002E)
 * into a hands-free wireless voice satellite for BK Phone Main (UDP :47810 / :47811).
 *
 * Features:
 * - Offline ESP-SR WakeNet9 Wake Word ("Jarvis" / "Hi ESP" / "Alexa") + pleasant 2-tone wake chime
 * - Tap 2.8" touchscreen or press BOOT (GPIO 0) to talk/interrupt anytime (Auto-VAD 1.5s silence stop)
 * - Proven ES8311 audio init (including T208 anti-mute) + FM8002E PA (GPIO 1 Active LOW)
 * - Web Portal (`BK-ES3C28P-Setup` @ 192.168.4.1) for Wi-Fi, Wake Word, Threshold, Volume, Mic Gain & Wi-Fi OTA
 */

#include <Arduino.h>
#include <LovyanGFX.hpp>
#include <Preferences.h>
#include <Update.h>
#include <WebServer.h>
#include <WiFi.h>
#include <WiFiUdp.h>
#include <Wire.h>
#include <driver/i2s.h>
#include <esp_heap_caps.h>
#include <math.h>

#include "SatWakeWord.h"
#include "SatelliteProtocol.h"

using namespace satproto;

// ---- Verified ES3C28P Pinout ----
constexpr int kPinI2cSda   = 16;
constexpr int kPinI2cScl   = 15;
constexpr int kPinI2sMclk  = 4;
constexpr int kPinI2sBclk  = 5;
constexpr int kPinI2sDin   = 6;   // ES8311 -> MCU (mic)
constexpr int kPinI2sWs    = 7;
constexpr int kPinI2sDout  = 8;   // MCU -> ES8311 (speaker)
constexpr int kPinPaEn     = 1;   // Active LOW!
constexpr int kPinBootBtn  = 0;
constexpr int kPinTouchRst = 18;
constexpr int kPinLcdBl    = 45;

constexpr uint8_t kEs8311Addr  = 0x18;
constexpr uint8_t kFt6336Addr  = 0x38;

// ---- LovyanGFX Display Driver for ES3C28P ILI9341 ----
class Es3c28pDisplay : public lgfx::LGFX_Device {
    lgfx::Panel_ILI9341 _panel;
    lgfx::Bus_SPI       _bus;
    lgfx::Light_PWM     _light;
public:
    Es3c28pDisplay() {
        auto cfg = _bus.config();
        cfg.spi_host   = SPI3_HOST;
        cfg.spi_mode   = 0;
        cfg.freq_write = 40000000;
        cfg.freq_read  = 16000000;
        cfg.pin_sclk   = 12;
        cfg.pin_mosi   = 11;
        cfg.pin_miso   = 13;
        cfg.pin_dc     = 46;
        _bus.config(cfg);
        _panel.setBus(&_bus);

        auto pcfg = _panel.config();
        pcfg.pin_cs        = 10;
        pcfg.pin_rst       = -1;
        pcfg.pin_busy      = -1;
        pcfg.panel_width   = 240;
        pcfg.panel_height  = 320;
        pcfg.invert        = true;
        pcfg.rgb_order     = false; // BGR
        _panel.config(pcfg);

        auto lcfg = _light.config();
        lcfg.pin_bl      = kPinLcdBl;
        lcfg.invert      = false;
        lcfg.freq        = 44100;
        lcfg.pwm_channel = 7;
        _light.config(lcfg);
        _panel.setLight(&_light);
        setPanel(&_panel);
    }
};

static Es3c28pDisplay lcd;
static Preferences prefs;
static WebServer web(80);
static WiFiUDP udp;
static SatWakeWord wakeWord;
static SemaphoreHandle_t i2cMtx = nullptr;

// ---- Config & Runtime State ----
struct SatConfig {
    char ssid[64]    = "";
    char pass[64]    = "";
    char host[32]    = "";
    char key[48]     = "";
    char wake[24]    = "jarvis"; // jarvis | hiesp | alexa | off
    float wakeThresh = 0.55f;
    uint8_t volume   = 85;
    uint8_t micGain  = 5;        // 0..7
};
static SatConfig cfg;

enum class SatState : uint8_t { SetupAp, ConnectingWifi, SearchingBk, Idle, Talking, Speaking };
static volatile SatState state = SatState::SetupAp;
static volatile bool     micStreaming = false;
static volatile bool     chimeRequested = false;
static volatile uint32_t lastSpkRxMs = 0;
static volatile uint32_t lastMainSeenMs = 0;
static volatile float    liveLevel = 0.0f;
static IPAddress         mainIp(0, 0, 0, 0);
static uint16_t          txSeq = 1;
static uint32_t          talkStartMs = 0;
static uint32_t          lastVoiceMs = 0;
static bool              heardVoice = false;

// ---- PSRAM Speaker Ring Buffer (480 KB = 10s @ 24kHz PCM16) ----
struct RingBuf {
    uint8_t* data = nullptr;
    size_t cap = 0, head = 0, tail = 0;
    volatile size_t count = 0;
    SemaphoreHandle_t mtx = nullptr;

    void init(size_t bytes) {
        data = (uint8_t*)heap_caps_malloc(bytes, MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
        if (!data) data = (uint8_t*)malloc(bytes);
        cap = data ? bytes : 0;
        mtx = xSemaphoreCreateMutex();
    }
    size_t write(const uint8_t* src, size_t n) {
        if (!data || !mtx || !n) return 0;
        xSemaphoreTake(mtx, portMAX_DELAY);
        size_t freeSp = cap - count;
        if (n > freeSp) n = freeSp;
        size_t first = min(cap - head, n);
        memcpy(data + head, src, first);
        if (n > first) memcpy(data, src + first, n - first);
        head = (head + n) % cap;
        count += n;
        xSemaphoreGive(mtx);
        return n;
    }
    size_t read(uint8_t* dst, size_t n) {
        if (!data || !mtx || !n) return 0;
        xSemaphoreTake(mtx, portMAX_DELAY);
        if (n > count) n = count;
        size_t first = min(cap - tail, n);
        memcpy(dst, data + tail, first);
        if (n > first) memcpy(dst + first, data, n - first);
        tail = (tail + n) % cap;
        count -= n;
        xSemaphoreGive(mtx);
        return n;
    }
    void clear() {
        if (!mtx) return;
        xSemaphoreTake(mtx, portMAX_DELAY);
        head = tail = count = 0;
        xSemaphoreGive(mtx);
    }
};
static RingBuf spkRing;

// ---- ES8311 I2C Helpers (exact proven sequence from ES8311.cpp including T208 anti-mute) ----
static bool esWrite(uint8_t reg, uint8_t val) {
    xSemaphoreTake(i2cMtx, portMAX_DELAY);
    Wire.beginTransmission(kEs8311Addr);
    Wire.write(reg);
    Wire.write(val);
    bool ok = (Wire.endTransmission() == 0);
    xSemaphoreGive(i2cMtx);
    return ok;
}

static uint8_t esRead(uint8_t reg) {
    xSemaphoreTake(i2cMtx, portMAX_DELAY);
    Wire.beginTransmission(kEs8311Addr);
    Wire.write(reg);
    Wire.endTransmission(false);
    Wire.requestFrom((int)kEs8311Addr, 1);
    uint8_t v = Wire.available() ? Wire.read() : 0;
    xSemaphoreGive(i2cMtx);
    return v;
}

static void esSetVolume(uint8_t vol) {
    if (vol > 100) vol = 100;
    uint8_t r = (vol == 0) ? 0 : (uint8_t)((vol * 256) / 100 - 1);
    esWrite(0x32, r);
}

static void esSetMicGain(uint8_t step) {
    if (step > 7) step = 7;
    esWrite(0x16, step);
}

static bool initEs8311() {
    bool ok = true;
    ok &= esWrite(0x00, 0x1F);
    delay(20);
    ok &= esWrite(0x00, 0x00);
    ok &= esWrite(0x00, 0x80);
    ok &= esWrite(0x01, 0x3F);
    ok &= esWrite(0x02, (esRead(0x02) & 0x07));
    ok &= esWrite(0x03, 0x10);
    ok &= esWrite(0x04, 0x10);
    ok &= esWrite(0x05, 0x00);
    ok &= esWrite(0x06, (esRead(0x06) & 0xC0) | 0x03);
    ok &= esWrite(0x07, (esRead(0x07) & 0xC0));
    ok &= esWrite(0x08, 0xFF);
    ok &= esWrite(0x00, esRead(0x00) & 0xBF);
    ok &= esWrite(0x09, 0x0C);
    ok &= esWrite(0x0A, 0x0C);
    ok &= esWrite(0x0D, 0x01);
    ok &= esWrite(0x0E, 0x02);
    ok &= esWrite(0x12, 0x00);
    ok &= esWrite(0x13, 0x10);
    ok &= esWrite(0x1C, 0x6A);
    ok &= esWrite(0x37, 0x08);
    // T208 anti-mute registers
    ok &= esWrite(0x0B, 0x00);
    ok &= esWrite(0x0C, 0x00);
    ok &= esWrite(0x10, 0x1F);
    ok &= esWrite(0x11, 0x7F);
    ok &= esWrite(0x31, 0x00);
    ok &= esWrite(0x17, 0xC8);
    ok &= esWrite(0x14, 0x1A);
    esSetMicGain(cfg.micGain);
    esSetVolume(cfg.volume);
    return ok;
}

static bool initI2s() {
    i2s_config_t icfg = {};
    icfg.mode = (i2s_mode_t)(I2S_MODE_MASTER | I2S_MODE_TX | I2S_MODE_RX);
    icfg.sample_rate = kSpkRate; // 24000 Hz
    icfg.bits_per_sample = I2S_BITS_PER_SAMPLE_16BIT;
    icfg.channel_format = I2S_CHANNEL_FMT_RIGHT_LEFT;
    icfg.communication_format = I2S_COMM_FORMAT_STAND_I2S;
    icfg.intr_alloc_flags = ESP_INTR_FLAG_LEVEL1;
    icfg.dma_buf_count = 8;
    icfg.dma_buf_len = 240; // 10 ms @ 24kHz
    icfg.use_apll = false;
    icfg.tx_desc_auto_clear = true;
    icfg.fixed_mclk = kSpkRate * 256;
    if (i2s_driver_install(I2S_NUM_0, &icfg, 0, nullptr) != ESP_OK) return false;

    i2s_pin_config_t pcfg = {};
    pcfg.mck_io_num   = kPinI2sMclk;
    pcfg.bck_io_num   = kPinI2sBclk;
    pcfg.ws_io_num    = kPinI2sWs;
    pcfg.data_out_num = kPinI2sDout;
    pcfg.data_in_num  = kPinI2sDin;
    return i2s_set_pin(I2S_NUM_0, &pcfg) == ESP_OK;
}

static void setPaEnabled(bool on) {
    // Active LOW on ES3C28P FM8002E!
    digitalWrite(kPinPaEn, on ? LOW : HIGH);
}

// ---- Capacitive Touch (FT6336G 0x38) ----
static bool isScreenTouched() {
    xSemaphoreTake(i2cMtx, portMAX_DELAY);
    Wire.beginTransmission(kFt6336Addr);
    Wire.write(0x02);
    if (Wire.endTransmission(false) != 0) {
        xSemaphoreGive(i2cMtx);
        return false;
    }
    Wire.requestFrom((int)kFt6336Addr, 1);
    uint8_t pts = Wire.available() ? (Wire.read() & 0x0F) : 0;
    xSemaphoreGive(i2cMtx);
    return pts > 0;
}

// ---- UDP Helpers ----
static void sendUdp(IPAddress ip, MsgType type, const void* payload, uint16_t len) {
    uint8_t pkt[kMaxPacket];
    size_t n = buildPacket(pkt, type, txSeq++, payload, len, cfg.key);
    udp.beginPacket(ip, kMainPort);
    udp.write(pkt, n);
    udp.endPacket();
}

static void sendCtrl(CtrlCode code) {
    if (mainIp == IPAddress(0, 0, 0, 0)) return;
    uint8_t c = (uint8_t)code;
    sendUdp(mainIp, MSG_CTRL, &c, 1);
}

static void startTalking(bool playChime = false) {
    if (mainIp == IPAddress(0, 0, 0, 0)) return;
    if (state == SatState::Speaking) {
        spkRing.clear();
        sendCtrl(CTRL_INTERRUPT);
    }
    spkRing.clear();
    if (playChime) chimeRequested = true;
    micStreaming = true;
    state = SatState::Talking;
    talkStartMs = millis();
    lastVoiceMs = talkStartMs;
    heardVoice = false;
    wakeWord.reset();
    sendCtrl(CTRL_START);
}

static void stopTalking() {
    if (!micStreaming) return;
    micStreaming = false;
    state = SatState::Idle;
    wakeWord.reset();
    sendCtrl(CTRL_STOP);
}

// ---- Pleasant 2-Tone Wake Chime (880Hz -> 1320Hz, 120ms @ 24kHz Stereo) ----
static void playWakeChime(int16_t* stereoOut) {
    setPaEnabled(true);
    const float freqs[2] = { 880.0f, 1320.0f };
    for (int tone = 0; tone < 2; tone++) {
        const int samples = 1440; // 60 ms @ 24kHz
        for (int off = 0; off < samples; off += 480) {
            int n = min(480, samples - off);
            for (int i = 0; i < n; i++) {
                float t = (float)(off + i) / (float)kSpkRate;
                float env = 1.0f - ((float)(off + i) / (float)samples) * 0.65f;
                int16_t s = (int16_t)(sinf(2.0f * (float)M_PI * freqs[tone] * t) * 7000.0f * env);
                stereoOut[i * 2] = s;
                stereoOut[i * 2 + 1] = s;
            }
            size_t written = 0;
            i2s_write(I2S_NUM_0, stereoOut, n * 4, &written, pdMS_TO_TICKS(40));
        }
    }
    lastSpkRxMs = millis();
}

// ---- Audio Task (Core 1): Full-duplex Mic TX (24k->16k) + WakeNet9 Feed + Speaker RX (24k) ----
static void audioTask(void*) {
    int16_t* stereoIn  = (int16_t*)heap_caps_malloc(480 * 2 * sizeof(int16_t), MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
    int16_t* mono16    = (int16_t*)malloc(kMicFrameSamples * sizeof(int16_t));
    int16_t* monoSpk   = (int16_t*)malloc(kSpkFrameSamples * sizeof(int16_t));
    int16_t* stereoOut = (int16_t*)heap_caps_malloc(kSpkFrameSamples * 2 * sizeof(int16_t), MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
    int micSlot = 0;
    bool paOn = false;

    while (true) {
        // 0. Play wake confirmation chime when triggered by WakeNet9
        if (chimeRequested) {
            chimeRequested = false;
            paOn = true;
            playWakeChime(stereoOut);
        }

        // 1. Speaker playback (24kHz mono -> stereo)
        size_t got = spkRing.read((uint8_t*)monoSpk, kSpkFrameSamples * sizeof(int16_t));
        if (got >= 4) {
            if (!paOn) { setPaEnabled(true); paOn = true; }
            size_t samples = got / 2;
            uint64_t acc = 0;
            for (size_t i = 0; i < samples; i++) {
                int16_t s = monoSpk[i];
                stereoOut[i * 2]     = s;
                stereoOut[i * 2 + 1] = s;
                acc += (uint64_t)((int32_t)s * s);
            }
            liveLevel = fminf(1.0f, sqrtf((float)acc / (float)samples) / 9000.0f);
            size_t written = 0;
            i2s_write(I2S_NUM_0, stereoOut, samples * 4, &written, pdMS_TO_TICKS(30));
            lastSpkRxMs = millis();
        } else {
            if (paOn && millis() - lastSpkRxMs > 1200) {
                setPaEnabled(false);
                paOn = false;
                if (state == SatState::Speaking) state = SatState::Idle;
            }
        }

        // 2. Mic capture (24kHz stereo -> 16kHz mono 320 samples)
        size_t bytesRead = 0;
        if (i2s_read(I2S_NUM_0, stereoIn, 480 * 4, &bytesRead, pdMS_TO_TICKS(25)) == ESP_OK && bytesRead >= 480 * 4) {
            uint64_t lAcc = 0, rAcc = 0;
            for (int i = 0; i < 480; i += 4) {
                lAcc += abs(stereoIn[i * 2]);
                rAcc += abs(stereoIn[i * 2 + 1]);
            }
            if (rAcc > lAcc * 2) micSlot = 1;
            else if (lAcc > rAcc * 2) micSlot = 0;

            uint64_t rmsAcc = 0;
            for (int i = 0; i < (int)kMicFrameSamples; i++) {
                float srcIdx = i * 1.5f;
                int idx0 = (int)srcIdx;
                int idx1 = min(idx0 + 1, 479);
                float frac = srcIdx - idx0;
                int32_t s0 = stereoIn[idx0 * 2 + micSlot];
                int32_t s1 = stereoIn[idx1 * 2 + micSlot];
                int16_t v = (int16_t)(s0 + (s1 - s0) * frac);
                mono16[i] = v;
                rmsAcc += (uint64_t)((int32_t)v * v);
            }
            float rms = sqrtf((float)rmsAcc / (float)kMicFrameSamples);

            if (micStreaming && mainIp != IPAddress(0, 0, 0, 0)) {
                liveLevel = fminf(1.0f, rms / 6000.0f);
                sendUdp(mainIp, MSG_MIC, mono16, kMicFrameSamples * sizeof(int16_t));

                uint32_t now = millis();
                if (rms > 380.0f) {
                    heardVoice = true;
                    lastVoiceMs = now;
                }
                if ((heardVoice && now - lastVoiceMs > 1500) ||
                    (!heardVoice && now - talkStartMs > 5500) ||
                    (now - talkStartMs > 15000)) {
                    stopTalking();
                }
            } else {
                // Feed offline WakeNet9 when idle & connected to BK Phone (and speaker is quiet)
                if (state == SatState::Idle && !paOn && strcasecmp(cfg.wake, "off") != 0 && wakeWord.ready()) {
                    wakeWord.feed(mono16, kMicFrameSamples);
                }
                if (!paOn) liveLevel *= 0.85f;
            }
        }
    }
}

// ---- Web Setup & Wi-Fi OTA Server ----
static void saveConfig() {
    prefs.begin("bksat", false);
    prefs.putString("ssid", cfg.ssid);
    prefs.putString("pass", cfg.pass);
    prefs.putString("host", cfg.host);
    prefs.putString("key",  cfg.key);
    prefs.putString("wake", cfg.wake);
    prefs.putFloat("wthr",  cfg.wakeThresh);
    prefs.putUChar("vol",   cfg.volume);
    prefs.putUChar("mic",   cfg.micGain);
    prefs.end();
}

static void loadConfig() {
    prefs.begin("bksat", true);
    strlcpy(cfg.ssid, prefs.getString("ssid", "").c_str(), sizeof(cfg.ssid));
    strlcpy(cfg.pass, prefs.getString("pass", "").c_str(), sizeof(cfg.pass));
    strlcpy(cfg.host, prefs.getString("host", "").c_str(), sizeof(cfg.host));
    strlcpy(cfg.key,  prefs.getString("key", "").c_str(),  sizeof(cfg.key));
    strlcpy(cfg.wake, prefs.getString("wake", "jarvis").c_str(), sizeof(cfg.wake));
    cfg.wakeThresh = prefs.getFloat("wthr", 0.55f);
    cfg.volume     = prefs.getUChar("vol", 85);
    cfg.micGain    = prefs.getUChar("mic", 5);
    prefs.end();
}

static void setupWebServer() {
    web.on("/", HTTP_GET, []() {
        auto opt = [](const char* val, const char* lbl) -> String {
            bool sel = (strcasecmp(cfg.wake, val) == 0);
            return String("<option value='") + val + "'" + (sel ? " selected" : "") + ">" + lbl + "</option>";
        };
        String html = "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
            "<title>BK ES3C28P Satellite</title>"
            "<style>body{background:#040d1d;color:#e2f4ff;font-family:sans-serif;padding:18px;max-width:460px;margin:auto}"
            "input,select,button{width:100%;padding:10px;margin:6px 0;border-radius:8px;border:1px solid #0ea5e9;background:#091d38;color:#fff;box-sizing:border-box}"
            "button{background:#0284c7;font-weight:bold;cursor:pointer}.card{border:1px solid #164e63;padding:14px;border-radius:12px;margin:12px 0}</style></head><body>"
            "<h2>🤖 BK ES3C28P Satellite v1.4.1 (WakeNet9)</h2>"
            "<div class='card'><form method='POST' action='/save'>"
            "<label>Wi-Fi SSID</label><input name='ssid' value='" + String(cfg.ssid) + "'>"
            "<label>Wi-Fi Password</label><input name='pass' type='password' value='" + String(cfg.pass) + "'>"
            "<label>BK Phone IP (เว้นว่าง=ค้นหาอัตโนมัติ)</label><input name='host' value='" + String(cfg.host) + "'>"
            "<label>HMAC Key (เว้นว่างได้)</label><input name='key' value='" + String(cfg.key) + "'>"
            "<label>คำปลุกออฟไลน์ (ESP-SR WakeNet9)</label><select name='wake'>" +
            opt("jarvis", "Jarvis (จาวิส)") + opt("hiesp", "Hi ESP (ไฮ อีเอสพี)") +
            opt("alexa", "Alexa (อเล็กซ่า)") + opt("off", "ปิดคำปลุก (ใช้ทัชจอ/ปุ่ม BOOT)") + "</select>"
            "<label>ความไวคำปลุก (0.45 ไวสุด - 0.85 ยากสุด)</label><input name='wthr' type='number' step='0.05' min='0.45' max='0.85' value='" + String(cfg.wakeThresh, 2) + "'>"
            "<label>Volume (0-100)</label><input name='vol' type='number' min='0' max='100' value='" + String(cfg.volume) + "'>"
            "<label>Mic Gain (0-7)</label><input name='mic' type='number' min='0' max='7' value='" + String(cfg.micGain) + "'>"
            "<button type='submit'>บันทึกและรีสตาร์ต</button></form></div>"
            "<div class='card'><h3>Wi-Fi OTA Firmware Update</h3>"
            "<form method='POST' action='/ota' enctype='multipart/form-data'>"
            "<input type='file' name='firmware' accept='.bin'><button type='submit'>อัปเดตเฟิร์มแวร์ (.bin)</button></form></div>"
            "</body></html>";
        web.send(200, "text/html", html);
    });

    web.on("/save", HTTP_POST, []() {
        if (web.hasArg("ssid")) strlcpy(cfg.ssid, web.arg("ssid").c_str(), sizeof(cfg.ssid));
        if (web.hasArg("pass")) strlcpy(cfg.pass, web.arg("pass").c_str(), sizeof(cfg.pass));
        if (web.hasArg("host")) strlcpy(cfg.host, web.arg("host").c_str(), sizeof(cfg.host));
        if (web.hasArg("key"))  strlcpy(cfg.key,  web.arg("key").c_str(),  sizeof(cfg.key));
        if (web.hasArg("wake")) strlcpy(cfg.wake, web.arg("wake").c_str(), sizeof(cfg.wake));
        if (web.hasArg("wthr")) cfg.wakeThresh = constrain(web.arg("wthr").toFloat(), 0.45f, 0.85f);
        if (web.hasArg("vol"))  cfg.volume     = (uint8_t)constrain(web.arg("vol").toInt(), 0, 100);
        if (web.hasArg("mic"))  cfg.micGain    = (uint8_t)constrain(web.arg("mic").toInt(), 0, 7);
        saveConfig();
        esSetVolume(cfg.volume);
        esSetMicGain(cfg.micGain);
        if (strcasecmp(cfg.wake, "off") != 0 && wakeWord.ready()) {
            wakeWord.select(cfg.wake);
            wakeWord.setThreshold(cfg.wakeThresh);
        }
        web.send(200, "text/plain", "Saved! Rebooting...");
        delay(600);
        ESP.restart();
    });

    auto otaDone = []() {
        bool ok = !Update.hasError();
        web.send(ok ? 200 : 500, "text/plain", ok ? "OTA OK! Rebooting..." : "OTA FAILED");
        if (ok) { delay(600); ESP.restart(); }
    };
    auto otaUpload = []() {
        HTTPUpload& up = web.upload();
        if (up.status == UPLOAD_FILE_START) {
            setPaEnabled(false);
            Update.begin(UPDATE_SIZE_UNKNOWN);
        } else if (up.status == UPLOAD_FILE_WRITE) {
            Update.write(up.buf, up.currentSize);
        } else if (up.status == UPLOAD_FILE_END) {
            Update.end(true);
        }
    };
    web.on("/ota", HTTP_POST, otaDone, otaUpload);
    web.on("/update", HTTP_POST, otaDone, otaUpload);
    web.begin();
}

// ---- Iron Man 2.8" HUD Renderer ----
static void drawHud(bool forceClear = false) {
    static SatState lastSt = (SatState)255;
    static uint32_t lastDrawMs = 0;
    uint32_t now = millis();
    if (!forceClear && state == lastSt && now - lastDrawMs < 110) return;
    bool stateChanged = (state != lastSt) || forceClear;
    lastSt = state;
    lastDrawMs = now;

    uint32_t accent = 0x00E5FF;
    const char* title = "BK SATELLITE";
    char subBuf[64];
    const char* sub = "TAP SCREEN TO TALK";
    switch (state) {
        case SatState::SetupAp:        accent = 0xF59E0B; title = "SETUP WI-FI AP"; sub = "BK-ES3C28P-Setup (192.168.4.1)"; break;
        case SatState::ConnectingWifi: accent = 0x38BDF8; title = "CONNECTING WI-FI"; sub = cfg.ssid; break;
        case SatState::SearchingBk:    accent = 0x00E5FF; title = "SEARCHING BK PHONE"; sub = "UDP :47810 AUTO-DISCOVERY"; break;
        case SatState::Idle:
            accent = 0x10B981;
            title = "BK ONLINE READY";
            if (wakeWord.ready() && strcasecmp(cfg.wake, "off") != 0) {
                snprintf(subBuf, sizeof(subBuf), "SAY \"%s\" OR TAP SCREEN", SatWakeWord::modelToLabel(wakeWord.model()));
                sub = subBuf;
            } else {
                sub = "TAP SCREEN OR BOOT TO TALK";
            }
            break;
        case SatState::Talking:        accent = 0x00E5FF; title = "LISTENING..."; sub = "SPEAK NOW (AUTO-STOP)"; break;
        case SatState::Speaking:       accent = 0xA855F7; title = "BK SPEAKING"; sub = "TAP TO INTERRUPT"; break;
    }

    if (stateChanged) {
        lcd.fillScreen(0x040D1D);
        lcd.drawRect(4, 4, 312, 232, 0x0E3A5D);
        lcd.setTextColor(accent, 0x040D1D);
        lcd.setTextDatum(TC_DATUM);
        lcd.setTextSize(2);
        lcd.drawString(title, 160, 14);
        lcd.setTextColor(0x94A3B8, 0x040D1D);
        lcd.setTextSize(1);
        lcd.drawString(sub, 160, 212);
    }

    int cx = 160, cy = 118;
    int rPulse = 46 + (int)(liveLevel * 22.0f) + (int)(sinf(now * 0.004f) * 3.0f);
    lcd.fillCircle(cx, cy, 72, 0x040D1D);
    lcd.drawCircle(cx, cy, 64, 0x0B2B4B);
    lcd.drawCircle(cx, cy, rPulse, accent);
    lcd.drawCircle(cx, cy, rPulse - 4, accent);
    lcd.fillCircle(cx, cy, 18 + (int)(liveLevel * 10.0f), accent);

    lcd.setTextDatum(BC_DATUM);
    lcd.setTextColor(0x64748B, 0x040D1D);
    lcd.setTextSize(1);
    char info[64];
    if (state == SatState::SetupAp) {
        snprintf(info, sizeof(info), "AP: 192.168.4.1  |  ES3C28P v1.4.1");
    } else {
        snprintf(info, sizeof(info), "IP: %s | BK: %s | %ddBm",
                 WiFi.localIP().toString().c_str(),
                 mainIp == IPAddress(0,0,0,0) ? "SEARCH" : mainIp.toString().c_str(),
                 WiFi.RSSI());
    }
    lcd.drawString(info, 160, 200);
}

void setup() {
    Serial.begin(115200);
    pinMode(kPinPaEn, OUTPUT);
    setPaEnabled(false);
    pinMode(kPinBootBtn, INPUT_PULLUP);
    pinMode(kPinTouchRst, OUTPUT);
    digitalWrite(kPinTouchRst, LOW); delay(10); digitalWrite(kPinTouchRst, HIGH); delay(50);

    i2cMtx = xSemaphoreCreateMutex();
    Wire.begin(kPinI2cSda, kPinI2cScl, 400000);

    lcd.init();
    lcd.setRotation(1);
    lcd.setBrightness(220);

    loadConfig();
    spkRing.init(480000);
    initI2s();
    initEs8311();

    // Start ESP-SR WakeNet9 ("Jarvis" / "Hi ESP" / "Alexa") from partition 'model'
    if (strcasecmp(cfg.wake, "off") != 0) {
        wakeWord.begin(cfg.wake, cfg.wakeThresh);
    }

    if (cfg.ssid[0] == '\0') {
        state = SatState::SetupAp;
        WiFi.mode(WIFI_AP);
        WiFi.softAP("BK-ES3C28P-Setup");
    } else {
        state = SatState::ConnectingWifi;
        WiFi.mode(WIFI_STA);
        WiFi.begin(cfg.ssid, cfg.pass);
    }

    setupWebServer();
    udp.begin(kSatPort);
    xTaskCreatePinnedToCore(audioTask, "audio", 8192, nullptr, 5, nullptr, 1);
    drawHud(true);
}

void loop() {
    web.handleClient();
    uint32_t now = millis();

    if (state == SatState::ConnectingWifi) {
        if (WiFi.status() == WL_CONNECTED) {
            state = SatState::SearchingBk;
            if (cfg.host[0] != '\0') mainIp.fromString(cfg.host);
        } else if (now > 18000) {
            state = SatState::SetupAp;
            WiFi.mode(WIFI_AP);
            WiFi.softAP("BK-ES3C28P-Setup");
        }
    }

    static uint32_t lastHelloMs = 0, lastPingMs = 0;
    if (WiFi.status() == WL_CONNECTED) {
        if (mainIp == IPAddress(0, 0, 0, 0) || now - lastMainSeenMs > 25000) {
            if (now - lastHelloMs > 2000) {
                lastHelloMs = now;
                IPAddress target = (cfg.host[0] != '\0' && mainIp != IPAddress(0,0,0,0)) ? mainIp : IPAddress(255, 255, 255, 255);
                const char* tag = "ES3C28P";
                sendUdp(target, MSG_HELLO, tag, strlen(tag));
                if (state != SatState::Talking && state != SatState::Speaking) state = SatState::SearchingBk;
            }
        } else if (now - lastPingMs > 4000) {
            lastPingMs = now;
            sendUdp(mainIp, MSG_PING, nullptr, 0);
        }
    }

    int pktSize = udp.parsePacket();
    while (pktSize > 0) {
        uint8_t buf[kMaxPacket];
        int n = udp.read(buf, sizeof(buf));
        Header h;
        const uint8_t* payload = nullptr;
        if (n > 0 && parsePacket(buf, (size_t)n, h, payload, cfg.key)) {
            lastMainSeenMs = now;
            if (h.type == MSG_HELLO_ACK) {
                mainIp = udp.remoteIP();
                if (state == SatState::SearchingBk) state = SatState::Idle;
            } else if (h.type == MSG_SPK && !micStreaming) {
                mainIp = udp.remoteIP();
                state = SatState::Speaking;
                lastSpkRxMs = now;
                spkRing.write(payload, h.len);
            } else if (h.type == MSG_CTRL && h.len >= 1) {
                uint8_t code = payload[0];
                if (code == CTRL_SPEAK_START) {
                    micStreaming = false;
                    state = SatState::Speaking;
                    lastSpkRxMs = now;
                } else if (code == CTRL_SPEAK_END) {
                    if (spkRing.count == 0) state = SatState::Idle;
                } else if (code == CTRL_ERROR) {
                    micStreaming = false;
                    state = SatState::Idle;
                }
            }
        }
        pktSize = udp.parsePacket();
    }

    // Offline WakeNet9 trigger ("Jarvis" / "Hi ESP" / "Alexa")
    if (wakeWord.takeDetection() && state == SatState::Idle && mainIp != IPAddress(0, 0, 0, 0)) {
        startTalking(true);
    }

    // BOOT Button (short press = Talk/Stop, 5s hold = Reset Wi-Fi) + 2.8" Touch Tap
    static bool prevTouch = false, prevBtn = false;
    static uint32_t btnDownMs = 0, lastTapMs = 0;
    bool btn = (digitalRead(kPinBootBtn) == LOW);
    bool touch = isScreenTouched();

    if (btn && !prevBtn) btnDownMs = now;
    if (btn && now - btnDownMs > 5000) {
        cfg.ssid[0] = '\0';
        saveConfig();
        ESP.restart();
    }
    bool triggered = ((!btn && prevBtn && now - btnDownMs < 2000) || (touch && !prevTouch)) && (now - lastTapMs > 450);
    if (triggered && mainIp != IPAddress(0, 0, 0, 0)) {
        lastTapMs = now;
        if (micStreaming) stopTalking();
        else startTalking(false);
    }
    prevBtn = btn;
    prevTouch = touch;

    drawHud(false);
    delay(8);
}
