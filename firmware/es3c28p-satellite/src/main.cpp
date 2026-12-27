/**
 * BK ES3C28P 2.8" Classic Satellite Firmware v1.5.0 (NO SD CARD NEEDED!)
 * - Exact proven LGFX_ES3C28P display config (SPI2_HOST, 240x320 Portrait + 0/90/180/270 live rotation, 5kHz BL PWM ch 0)
 * - Classic Mode LineArt Robot Face (lineart.565, 65KB) embedded directly in internal Flash — ZERO SD card required!
 * - Animated blinking eyes, voice-reactive moving jaw, pulsing/spinning Arc Reactor (Portrait & Landscape layouts)
 * - Offline ESP-SR WakeNet9 ("Jarvis" / "Hi ESP" / "Alexa") + 2-tone wake chime
 * - Big on-screen Touch Talk Button + GPIO 21 external button + BOOT (GPIO 0) fallback
 * - Unified HTTP Remote Config API (/api/status, /api/save, /api/beep, /api/reboot, /ota) + Smooth 3-Task Audio
 */

constexpr const char* kFwVersion = "1.5.0";

#include <Arduino.h>
#define LGFX_USE_V1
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

#include "LineArtFx.h"
#include "SatWakeWord.h"
#include "SatelliteProtocol.h"
#include "lineart_data.h"

using namespace satproto;

// ---- Verified ES3C28P Pinout (from BellBKT/javit-robot-es3c28p pins_config.h & LGFX_ES3C28P.hpp) ----
constexpr int kPinI2cSda   = 16;
constexpr int kPinI2cScl   = 15;
constexpr int kPinI2sMclk  = 4;
constexpr int kPinI2sBclk  = 5;
constexpr int kPinI2sDin   = 6;   // ES8311 -> MCU (mic)
constexpr int kPinI2sWs    = 7;
constexpr int kPinI2sDout  = 8;   // MCU -> ES8311 (speaker)
constexpr int kPinPaEn     = 1;   // Active LOW!
constexpr int kPinBootBtn  = 0;
constexpr int kPinExtBtn   = 21;  // Free Expansion GPIO 21 (EXP_GPIO_4): wire button GPIO 21 <-> GND (Active LOW, internal pull-up)
constexpr int kPinTouchRst = 18;
constexpr int kPinLcdBl    = 45;

constexpr uint8_t kEs8311Addr  = 0x18;
constexpr uint8_t kFt6336Addr  = 0x38;

// ---- Exact LGFX_ES3C28P Display Driver (SPI2_HOST, 240x320 Portrait, invert=false) ----
class Es3c28pDisplay : public lgfx::LGFX_Device {
    lgfx::Panel_ILI9341 _panel;
    lgfx::Bus_SPI       _bus;
    lgfx::Light_PWM     _light;
public:
    Es3c28pDisplay() {
        {
            auto cfg = _bus.config();
            cfg.spi_host    = SPI2_HOST;
            cfg.spi_mode    = 0;
            cfg.freq_write  = 40000000;
            cfg.freq_read   = 16000000;
            cfg.spi_3wire   = false;
            cfg.use_lock    = true;
            cfg.dma_channel = SPI_DMA_CH_AUTO;
            cfg.pin_sclk    = 12;
            cfg.pin_mosi    = 11;
            cfg.pin_miso    = 13;
            cfg.pin_dc      = 46;
            _bus.config(cfg);
            _panel.setBus(&_bus);
        }
        {
            auto cfg = _panel.config();
            cfg.pin_cs           = 10;
            cfg.pin_rst          = -1;
            cfg.pin_busy         = -1;
            cfg.panel_width      = 240;
            cfg.panel_height     = 320;
            cfg.offset_x         = 0;
            cfg.offset_y         = 0;
            cfg.offset_rotation  = 0;
            cfg.dummy_read_pixel = 8;
            cfg.dummy_read_bits  = 1;
            cfg.readable         = true;
            cfg.invert           = true;   // IPS panel on this ES3C28P needs invert=true for true black background!
            cfg.rgb_order        = false;
            cfg.dlen_16bit       = false;
            cfg.bus_shared       = false;
            _panel.config(cfg);
        }
        {
            auto cfg = _light.config();
            cfg.pin_bl      = kPinLcdBl;
            cfg.invert      = false;
            cfg.freq        = 5000;
            cfg.pwm_channel = 0;
            _light.config(cfg);
            _panel.setLight(&_light);
        }
        setPanel(&_panel);
    }
};

static Es3c28pDisplay lcd;
static LGFX_Sprite canvas(&lcd);
static Preferences prefs;
static WebServer web(80);
static WiFiUDP udp;
static SatWakeWord wakeWord;
static SemaphoreHandle_t i2cMtx = nullptr;
static SemaphoreHandle_t udpMtx = nullptr;

// ---- Config & Runtime State ----
struct SatConfig {
    char boardName[24] = "ES3C28P";
    char ssid[64]      = "";
    char pass[64]      = "";
    char host[32]      = "";
    char key[48]       = "";
    char wake[24]      = "jarvis"; // jarvis | hiesp | alexa | off
    float wakeThresh   = 0.55f;
    uint8_t volume     = 85;
    uint8_t micGain    = 5;
    uint8_t rotation   = 0;        // 0=0°, 1=90°, 2=180°, 3=270°
    uint8_t brightness = 92;       // 10..100%
    bool invert        = true;     // IPS panel true black
};
static SatConfig cfg;

enum class SatState : uint8_t { SetupAp, ConnectingWifi, SearchingBk, Idle, Talking, Speaking };
static volatile SatState state = SatState::SetupAp;
static volatile bool     micStreaming = false;
static volatile bool     chimeRequested = false;
static volatile bool     paActive = false;
static volatile bool     spkEndHint = false;
static volatile bool     otaInProgress = false;
static volatile bool     displayReconfigPending = false;
static volatile uint32_t rebootAtMs = 0;
static volatile uint32_t lastSpkRxMs = 0;
static volatile uint32_t lastMainSeenMs = 0;
static volatile float    micLevel = 0.0f;
static volatile float    speechLevel = 0.0f;
static IPAddress         mainIp(0, 0, 0, 0);
static uint16_t          txSeq = 1;
static uint32_t          talkStartMs = 0;
static uint32_t          lastVoiceMs = 0;
static bool              heardVoice = false;

// Blink state for Classic LineArt face
static uint32_t nextBlinkMs = 2500;
static uint32_t blinkStartMs = 0;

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

// ---- ES8311 I2C Helpers ----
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
    icfg.sample_rate = kSpkRate;
    icfg.bits_per_sample = I2S_BITS_PER_SAMPLE_16BIT;
    icfg.channel_format = I2S_CHANNEL_FMT_RIGHT_LEFT;
    icfg.communication_format = I2S_COMM_FORMAT_STAND_I2S;
    icfg.intr_alloc_flags = ESP_INTR_FLAG_LEVEL1;
    icfg.dma_buf_count = 8;
    icfg.dma_buf_len = 240;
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
    digitalWrite(kPinPaEn, on ? LOW : HIGH); // Active LOW on ES3C28P FM8002E!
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

// ---- UDP Helpers (thread-safe across micTask & loop) ----
static void sendUdp(IPAddress ip, MsgType type, const void* payload, uint16_t len) {
    uint8_t pkt[kMaxPacket];
    size_t n = buildPacket(pkt, type, txSeq++, payload, len, cfg.key);
    xSemaphoreTake(udpMtx, portMAX_DELAY);
    udp.beginPacket(ip, kMainPort);
    udp.write(pkt, n);
    udp.endPacket();
    xSemaphoreGive(udpMtx);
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

static void playWakeChime(int16_t* stereoOut) {
    setPaEnabled(true);
    const float freqs[2] = { 880.0f, 1320.0f };
    for (int tone = 0; tone < 2; tone++) {
        const int samples = 1440;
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

static void udpRxTask(void*) {
    uint8_t buf[kMaxPacket];
    while (true) {
        int n = 0;
        IPAddress remote;
        xSemaphoreTake(udpMtx, portMAX_DELAY);
        int pktSize = udp.parsePacket();
        if (pktSize > 0) {
            n = udp.read(buf, sizeof(buf));
            remote = udp.remoteIP();
        }
        xSemaphoreGive(udpMtx);

        if (pktSize <= 0) {
            vTaskDelay(pdMS_TO_TICKS(2));
            continue;
        }
        uint32_t now = millis();
        Header h;
        const uint8_t* payload = nullptr;
        if (n > 0 && parsePacket(buf, (size_t)n, h, payload, cfg.key)) {
            lastMainSeenMs = now;
            if (h.type == MSG_HELLO_ACK) {
                mainIp = remote;
                if (state == SatState::SearchingBk) state = SatState::Idle;
            } else if (h.type == MSG_SPK && !micStreaming) {
                mainIp = remote;
                state = SatState::Speaking;
                lastSpkRxMs = now;
                spkEndHint = false;
                spkRing.write(payload, h.len);
            } else if (h.type == MSG_CTRL && h.len >= 1) {
                uint8_t code = payload[0];
                if (code == CTRL_SPEAK_START) {
                    micStreaming = false;
                    spkEndHint = false;
                    state = SatState::Speaking;
                    lastSpkRxMs = now;
                } else if (code == CTRL_SPEAK_END) {
                    spkEndHint = true;
                    if (spkRing.count == 0 && !paActive) state = SatState::Idle;
                } else if (code == CTRL_ERROR) {
                    micStreaming = false;
                    state = SatState::Idle;
                }
            }
        }
    }
}

// ---- Dedicated Speaker Task (Core 0, Priority 6): ZERO blocking from i2s_read or LCD SPI! ----
constexpr size_t kSpkPrebufBytes = 9600; // 200 ms jitter prebuffer @ 24kHz 16-bit mono

static void spkTask(void*) {
    int16_t* monoSpk   = (int16_t*)malloc(kSpkFrameSamples * sizeof(int16_t));
    int16_t* stereoOut = (int16_t*)heap_caps_malloc(kSpkFrameSamples * 2 * sizeof(int16_t), MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
    bool playing = false;

    while (true) {
        if (otaInProgress) {
            if (paActive) { setPaEnabled(false); paActive = false; }
            vTaskDelay(pdMS_TO_TICKS(50));
            continue;
        }
        if (chimeRequested) {
            chimeRequested = false;
            paActive = true;
            playWakeChime(stereoOut);
            playing = false;
        }

        // Wait for 200ms jitter buffer before starting playback (prevents choppy stutter over Wi-Fi!)
        if (!playing) {
            size_t avail = spkRing.count;
            if (avail >= kSpkPrebufBytes || (avail >= 960 && (spkEndHint || millis() - lastSpkRxMs > 250))) {
                playing = true;
                if (!paActive) { setPaEnabled(true); paActive = true; }
            } else {
                speechLevel *= 0.80f;
                if (paActive && millis() - lastSpkRxMs > 900) {
                    setPaEnabled(false);
                    paActive = false;
                    if (state == SatState::Speaking) state = SatState::Idle;
                }
                vTaskDelay(pdMS_TO_TICKS(8));
                continue;
            }
        }

        size_t got = spkRing.read((uint8_t*)monoSpk, kSpkFrameSamples * sizeof(int16_t));
        if (got >= 4) {
            size_t samples = got / 2;
            uint64_t acc = 0;
            for (size_t i = 0; i < samples; i++) {
                int16_t s = monoSpk[i];
                stereoOut[i * 2]     = s;
                stereoOut[i * 2 + 1] = s;
                acc += (uint64_t)((int32_t)s * s);
            }
            speechLevel = fminf(1.0f, sqrtf((float)acc / (float)samples) / 9000.0f);
            size_t written = 0;
            i2s_write(I2S_NUM_0, stereoOut, samples * 4, &written, pdMS_TO_TICKS(60));
            lastSpkRxMs = millis();
        } else {
            // Buffer drained: wait briefly for next Wi-Fi packet before exiting playback state
            playing = false;
            spkEndHint = false;
            vTaskDelay(pdMS_TO_TICKS(6));
        }
    }
}

// ---- Dedicated Mic & WakeNet9 Task (Core 1, Priority 5): never blocks spkTask! ----
static void micTask(void*) {
    int16_t* stereoIn = (int16_t*)heap_caps_malloc(480 * 2 * sizeof(int16_t), MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
    int16_t* mono16   = (int16_t*)malloc(kMicFrameSamples * sizeof(int16_t));
    int micSlot = 0;

    while (true) {
        if (otaInProgress) {
            vTaskDelay(pdMS_TO_TICKS(50));
            continue;
        }
        size_t bytesRead = 0;
        if (i2s_read(I2S_NUM_0, stereoIn, 480 * 4, &bytesRead, pdMS_TO_TICKS(40)) == ESP_OK && bytesRead >= 480 * 4) {
            if (paActive && !micStreaming) {
                micLevel *= 0.85f;
                continue;
            }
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
                micLevel = fminf(1.0f, rms / 6000.0f);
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
                micLevel *= 0.85f;
                if (state == SatState::Idle && !paActive && strcasecmp(cfg.wake, "off") != 0 && wakeWord.ready()) {
                    wakeWord.feed(mono16, kMicFrameSamples);
                }
            }
        }
    }
}

// ---- Web Setup, Unified Remote Config API & Crash-Safe Wi-Fi OTA ----
static void saveConfig() {
    prefs.begin("bksat", false);
    prefs.putString("name", cfg.boardName);
    prefs.putString("ssid", cfg.ssid);
    prefs.putString("pass", cfg.pass);
    prefs.putString("host", cfg.host);
    prefs.putString("key",  cfg.key);
    prefs.putString("wake", cfg.wake);
    prefs.putFloat("wthr",  cfg.wakeThresh);
    prefs.putUChar("vol",   cfg.volume);
    prefs.putUChar("mic",   cfg.micGain);
    prefs.putUChar("rot",   cfg.rotation);
    prefs.putUChar("brt",   cfg.brightness);
    prefs.putBool("inv",    cfg.invert);
    prefs.end();
}

static void loadConfig() {
    prefs.begin("bksat", true);
    strlcpy(cfg.boardName, prefs.getString("name", "ES3C28P").c_str(), sizeof(cfg.boardName));
    if (cfg.boardName[0] == '\0') strlcpy(cfg.boardName, "ES3C28P", sizeof(cfg.boardName));
    strlcpy(cfg.ssid, prefs.getString("ssid", "").c_str(), sizeof(cfg.ssid));
    strlcpy(cfg.pass, prefs.getString("pass", "").c_str(), sizeof(cfg.pass));
    strlcpy(cfg.host, prefs.getString("host", "").c_str(), sizeof(cfg.host));
    strlcpy(cfg.key,  prefs.getString("key", "").c_str(),  sizeof(cfg.key));
    strlcpy(cfg.wake, prefs.getString("wake", "jarvis").c_str(), sizeof(cfg.wake));
    cfg.wakeThresh = prefs.getFloat("wthr", 0.55f);
    cfg.volume     = prefs.getUChar("vol", 85);
    cfg.micGain    = prefs.getUChar("mic", 5);
    cfg.rotation   = prefs.getUChar("rot", 0) & 3;
    cfg.brightness = constrain((int)prefs.getUChar("brt", 92), 10, 100);
    cfg.invert     = prefs.getBool("inv", true);
    prefs.end();
}

static void applyDisplayConfig() {
    lcd.setRotation(cfg.rotation & 3);
    lcd.invertDisplay(cfg.invert);
    uint8_t pwm = (uint8_t)constrain((int)cfg.brightness * 255 / 100, 18, 255);
    lcd.setBrightness(pwm);
    int w = lcd.width();
    int h = lcd.height();
    if (canvas.width() != w || canvas.height() != h) {
        canvas.deleteSprite();
        canvas.setColorDepth(16);
        canvas.setPsram(true);
        canvas.createSprite(w, h);
    }
    lcd.fillScreen(0x0000);
    Serial.printf("[LCD] Applied rot=%u (%dx%d) brt=%u%% inv=%d\n", cfg.rotation, w, h, cfg.brightness, cfg.invert);
}

static String jsonEscape(const String& s) {
    String o;
    o.reserve(s.length() + 8);
    for (size_t i = 0; i < s.length(); i++) {
        char c = s[i];
        if (c == '"' || c == '\\') { o += '\\'; o += c; }
        else if (c >= 0x20) o += c;
    }
    return o;
}

static String buildStatusJson() {
    const bool wUp = (WiFi.status() == WL_CONNECTED);
    const bool linked = (mainIp != IPAddress(0, 0, 0, 0) && (millis() - lastMainSeenMs <= 25000));
    const char* wakeLabel = (strcasecmp(cfg.wake, "off") == 0)
        ? "ปิดคำปลุก"
        : (wakeWord.ready() ? SatWakeWord::modelToLabel(wakeWord.model()) : cfg.wake);
    String j = "{";
    j += "\"board\":\"ES3C28P\",";
    j += "\"fw\":\"" + String(kFwVersion) + "\",";
    j += "\"name\":\"" + jsonEscape(cfg.boardName) + "\",";
    j += "\"ota\":true,";
    j += "\"ap\":" + String(state == SatState::SetupAp ? "true" : "false") + ",";
    j += "\"wifi\":" + String(wUp ? "true" : "false") + ",";
    j += "\"ssid\":\"" + jsonEscape(cfg.ssid) + "\",";
    j += "\"ip\":\"" + (wUp ? WiFi.localIP().toString() : WiFi.softAPIP().toString()) + "\",";
    j += "\"rssi\":" + String(wUp ? WiFi.RSSI() : 0) + ",";
    j += "\"main\":" + String(linked ? "true" : "false") + ",";
    j += "\"main_ip\":\"" + (linked ? mainIp.toString() : String("")) + "\",";
    j += "\"wake\":\"" + jsonEscape(cfg.wake) + "\",";
    j += "\"wake_label\":\"" + jsonEscape(wakeLabel) + "\",";
    j += "\"wthr\":" + String(cfg.wakeThresh, 2) + ",";
    j += "\"vol\":" + String(cfg.volume) + ",";
    j += "\"mic\":" + String(cfg.micGain) + ",";
    j += "\"rot\":" + String(cfg.rotation) + ",";
    j += "\"brt\":" + String(cfg.brightness) + ",";
    j += "\"inv\":" + String(cfg.invert ? "1" : "0") + ",";
    j += "\"host\":\"" + jsonEscape(cfg.host) + "\",";
    j += "\"key\":\"" + jsonEscape(cfg.key) + "\"";
    j += "}";
    return j;
}

static void handleApiSave(bool returnJson) {
    bool wifiChanged = false;
    bool dispChanged = false;
    if (web.hasArg("name")) {
        String n = web.arg("name"); n.trim();
        if (n.length() > 0) strlcpy(cfg.boardName, n.c_str(), sizeof(cfg.boardName));
    }
    if (web.hasArg("ssid")) {
        String s = web.arg("ssid"); s.trim();
        if (s.length() > 0 && strcmp(cfg.ssid, s.c_str()) != 0) {
            strlcpy(cfg.ssid, s.c_str(), sizeof(cfg.ssid));
            wifiChanged = true;
        }
    }
    if (web.hasArg("pass")) {
        String p = web.arg("pass");
        if (p.length() > 0 && strcmp(cfg.pass, p.c_str()) != 0) {
            strlcpy(cfg.pass, p.c_str(), sizeof(cfg.pass));
            wifiChanged = true;
        }
    }
    if (web.hasArg("host")) {
        String h = web.arg("host"); h.trim();
        strlcpy(cfg.host, h.c_str(), sizeof(cfg.host));
        if (cfg.host[0] != '\0') mainIp.fromString(cfg.host);
    }
    if (web.hasArg("key")) {
        String k = web.arg("key"); k.trim();
        strlcpy(cfg.key, k.c_str(), sizeof(cfg.key));
    }
    if (web.hasArg("wake")) {
        String w = web.arg("wake"); w.trim(); w.toLowerCase();
        if (w == "jarvis" || w == "hiesp" || w == "alexa" || w == "off") {
            strlcpy(cfg.wake, w.c_str(), sizeof(cfg.wake));
            if (w != "off") {
                if (!wakeWord.ready()) wakeWord.begin(cfg.wake, cfg.wakeThresh);
                else wakeWord.select(cfg.wake);
            }
        }
    }
    if (web.hasArg("wthr")) {
        cfg.wakeThresh = constrain(web.arg("wthr").toFloat(), 0.45f, 0.85f);
        if (wakeWord.ready()) wakeWord.setThreshold(cfg.wakeThresh);
    }
    if (web.hasArg("vol")) {
        cfg.volume = (uint8_t)constrain(web.arg("vol").toInt(), 0, 100);
        esSetVolume(cfg.volume);
    }
    if (web.hasArg("mic")) {
        cfg.micGain = (uint8_t)constrain(web.arg("mic").toInt(), 0, 7);
        esSetMicGain(cfg.micGain);
    }
    if (web.hasArg("rot")) {
        uint8_t r = (uint8_t)(web.arg("rot").toInt() & 3);
        if (r != cfg.rotation) { cfg.rotation = r; dispChanged = true; }
    }
    if (web.hasArg("brt")) {
        uint8_t b = (uint8_t)constrain(web.arg("brt").toInt(), 10, 100);
        if (b != cfg.brightness) { cfg.brightness = b; dispChanged = true; }
    }
    if (web.hasArg("inv")) {
        String iv = web.arg("inv");
        bool inv = (iv == "1" || iv == "true" || iv == "on");
        if (inv != cfg.invert) { cfg.invert = inv; dispChanged = true; }
    }
    saveConfig();
    if (dispChanged) displayReconfigPending = true;

    const bool needReboot = wifiChanged || (!returnJson && state == SatState::SetupAp);
    if (returnJson) {
        String resp = String("{\"ok\":true,\"reboot\":") + (needReboot ? "true" : "false") +
            ",\"msg\":\"" + (needReboot ? "บันทึกแล้ว กำลังรีสตาร์ตเพื่อต่อ Wi-Fi..." : "บันทึกและใช้งานทันทีแล้ว!") + "\"}";
        web.send(200, "application/json; charset=utf-8", resp);
    } else {
        web.send(200, "text/plain; charset=utf-8", needReboot ? "Saved! Rebooting..." : "Saved and applied!");
    }
    if (needReboot) rebootAtMs = millis() + 600;
}

static void setupWebServer() {
    auto sendStatus = []() {
        web.sendHeader("Access-Control-Allow-Origin", "*");
        web.send(200, "application/json; charset=utf-8", buildStatusJson());
    };
    web.on("/api/status", HTTP_GET, sendStatus);
    web.on("/api/config", HTTP_GET, sendStatus);

    web.on("/api/save", HTTP_POST, []() {
        web.sendHeader("Access-Control-Allow-Origin", "*");
        handleApiSave(true);
    });
    web.on("/api/config", HTTP_POST, []() {
        web.sendHeader("Access-Control-Allow-Origin", "*");
        handleApiSave(true);
    });
    web.on("/api/beep", HTTP_POST, []() {
        web.sendHeader("Access-Control-Allow-Origin", "*");
        chimeRequested = true;
        web.send(200, "application/json", "{\"ok\":true}");
    });
    web.on("/api/reboot", HTTP_POST, []() {
        web.sendHeader("Access-Control-Allow-Origin", "*");
        web.send(200, "application/json", "{\"ok\":true}");
        rebootAtMs = millis() + 400;
    });

    auto scanHandler = []() {
        int n = WiFi.scanNetworks(false, false);
        struct Net { String ssid; int rssi; bool sec; };
        Net nets[24];
        int cnt = 0;
        for (int i = 0; i < n; i++) {
            String s = WiFi.SSID(i);
            if (s.length() == 0) continue;
            int r = WiFi.RSSI(i);
            bool sec = (WiFi.encryptionType(i) != WIFI_AUTH_OPEN);
            int dup = -1;
            for (int j = 0; j < cnt; j++) if (nets[j].ssid == s) { dup = j; break; }
            if (dup >= 0) {
                if (r > nets[dup].rssi) nets[dup].rssi = r;
            } else if (cnt < 24) {
                nets[cnt++] = { s, r, sec };
            }
        }
        WiFi.scanDelete();
        for (int i = 0; i < cnt; i++) {
            for (int j = i + 1; j < cnt; j++) {
                if (nets[j].rssi > nets[i].rssi) { Net tmp = nets[i]; nets[i] = nets[j]; nets[j] = tmp; }
            }
        }
        String json = "[";
        for (int i = 0; i < cnt; i++) {
            if (i > 0) json += ",";
            json += "{\"ssid\":\"" + jsonEscape(nets[i].ssid) + "\",\"rssi\":" + String(nets[i].rssi) + ",\"sec\":" + (nets[i].sec ? "true" : "false") + "}";
        }
        json += "]";
        web.send(200, "application/json", json);
    };
    web.on("/scan", HTTP_GET, scanHandler);
    web.on("/api/scan", HTTP_GET, scanHandler);

    web.on("/", HTTP_GET, []() {
        auto opt = [](const char* val, const char* lbl) -> String {
            bool sel = (strcasecmp(cfg.wake, val) == 0);
            return String("<option value='") + val + "'" + (sel ? " selected" : "") + ">" + lbl + "</option>";
        };
        auto rotOpt = [](int v, const char* lbl) -> String {
            return String("<option value='") + String(v) + "'" + (cfg.rotation == v ? " selected" : "") + ">" + lbl + "</option>";
        };
        String html = "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
            "<title>BK ES3C28P Classic Satellite v" + String(kFwVersion) + "</title>"
            "<style>body{background:#040d1d;color:#e2f4ff;font-family:sans-serif;padding:18px;max-width:460px;margin:auto}"
            "input,select,button{width:100%;padding:10px;margin:6px 0;border-radius:8px;border:1px solid #0ea5e9;background:#091d38;color:#fff;box-sizing:border-box}"
            "button{background:#0284c7;font-weight:bold;cursor:pointer}.btn2{background:#0f2942;border:1px solid #38bdf8}"
            ".card{border:1px solid #164e63;padding:14px;border-radius:12px;margin:12px 0}"
            ".net{display:flex;justify-content:space-between;align-items:center;padding:9px 11px;margin:5px 0;border-radius:8px;background:#0a223e;border:1px solid #1e4d78;cursor:pointer}"
            ".net:active{background:#0284c7}.rssi{font-size:12px;color:#38bdf8}</style></head><body>"
            "<h2>🤖 BK ES3C28P Classic Satellite v" + String(kFwVersion) + "</h2>"
            "<div class='card'><div style='display:flex;justify-content:space-between;align-items:center;margin-bottom:6px'>"
            "<b>เลือก Wi-Fi ใกล้เคียง (2.4GHz)</b>"
            "<button type='button' class='btn2' style='width:auto;padding:6px 12px;margin:0' onclick='scanWifi()'>🔍 สแกนใหม่</button></div>"
            "<div id='wlist' style='font-size:13px;color:#94a3b8'>กำลังสแกนหา Wi-Fi...</div></div>"
            "<div class='card'><form method='POST' action='/save'>"
            "<label>ชื่อบอร์ด</label><input name='name' value='" + String(cfg.boardName) + "'>"
            "<label>Wi-Fi SSID</label><input id='ssid' name='ssid' value='" + String(cfg.ssid) + "'>"
            "<label>Wi-Fi Password</label><input id='pass' name='pass' type='password' value='" + String(cfg.pass) + "'>"
            "<label style='font-size:12px;display:flex;align-items:center;gap:6px'><input type='checkbox' style='width:auto' onclick=\"document.getElementById('pass').type=this.checked?'text':'password'\"> แสดงรหัสผ่าน</label>"
            "<label>BK Phone IP (เว้นว่าง=ค้นหาอัตโนมัติ)</label><input name='host' value='" + String(cfg.host) + "'>"
            "<label>HMAC Key (เว้นว่างได้)</label><input name='key' value='" + String(cfg.key) + "'>"
            "<label>คำปลุกออฟไลน์ (ESP-SR WakeNet9)</label><select name='wake'>" +
            opt("jarvis", "Jarvis (จาวิส)") + opt("hiesp", "Hi ESP (ไฮ อีเอสพี)") +
            opt("alexa", "Alexa (อเล็กซ่า)") + opt("off", "ปิดคำปลุก (ใช้ปุ่มกดจอ/GPIO21)") + "</select>"
            "<label>ความไวคำปลุก (0.45 ไวสุด - 0.85 ยากสุด)</label><input name='wthr' type='number' step='0.05' min='0.45' max='0.85' value='" + String(cfg.wakeThresh, 2) + "'>"
            "<label>หมุนหน้าจอ</label><select name='rot'>" +
            rotOpt(0, "0° แนวตั้งปกติ") + rotOpt(1, "90° แนวนอนซ้าย") + rotOpt(2, "180° แนวตั้งกลับหัว") + rotOpt(3, "270° แนวนอนขวา") + "</select>"
            "<label>ความสว่างหน้าจอ (10-100%)</label><input name='brt' type='number' min='10' max='100' value='" + String(cfg.brightness) + "'>"
            "<label>Volume (0-100)</label><input name='vol' type='number' min='0' max='100' value='" + String(cfg.volume) + "'>"
            "<label>Mic Gain (0-7)</label><input name='mic' type='number' min='0' max='7' value='" + String(cfg.micGain) + "'>"
            "<button type='submit'>บันทึกการตั้งค่า</button></form></div>"
            "<div class='card'><h3>Wi-Fi OTA Firmware Update</h3>"
            "<form method='POST' action='/ota' enctype='multipart/form-data'>"
            "<input type='file' name='firmware' accept='.bin'><button type='submit'>อัปเดตเฟิร์มแวร์ (.bin)</button></form></div>"
            "<script>async function scanWifi(){const el=document.getElementById('wlist');el.innerHTML='กำลังสแกน Wi-Fi...';"
            "try{const r=await fetch('/scan');const arr=await r.json();if(!arr.length){el.innerHTML='ไม่พบ Wi-Fi 2.4GHz กดสแกนใหม่';return;}"
            "el.innerHTML='';arr.forEach(w=>{const d=document.createElement('div');d.className='net';"
            "d.innerHTML='<span>'+(w.sec?'🔒 ':'🔓 ')+w.ssid.replace(/</g,'&lt;')+'</span><span class=\"rssi\">'+w.rssi+' dBm</span>';"
            "d.onclick=()=>{document.getElementById('ssid').value=w.ssid;document.getElementById('pass').focus();};el.appendChild(d);});"
            "}catch(e){el.innerHTML='สแกนไม่สำเร็จ ลองกดสแกนใหม่';}} scanWifi();</script>"
            "</body></html>";
        web.send(200, "text/html", html);
    });

    web.on("/save", HTTP_POST, []() { handleApiSave(false); });

    auto otaDone = []() {
        web.sendHeader("Access-Control-Allow-Origin", "*");
        bool ok = !Update.hasError();
        if (ok) {
            web.send(200, "text/plain", "OTA OK! Rebooting...");
            rebootAtMs = millis() + 600;
        } else {
            otaInProgress = false;
            web.send(500, "text/plain", String("OTA FAILED: ") + Update.errorString());
        }
    };
    auto otaUpload = []() {
        HTTPUpload& up = web.upload();
        if (up.status == UPLOAD_FILE_START) {
            otaInProgress = true;
            micStreaming = false;
            spkRing.clear();
            setPaEnabled(false);
            Serial.printf("[OTA] Start: %s\n", up.filename.c_str());
            lcd.fillScreen(0x0000);
            lcd.setTextColor(0x00E5FF);
            lcd.setTextDatum(MC_DATUM);
            lcd.setTextSize(2);
            lcd.drawString("OTA UPDATING...", lcd.width() / 2, lcd.height() / 2 - 12);
            lcd.setTextSize(1);
            lcd.setTextColor(0xE2F4FF);
            lcd.drawString("Do not unplug power", lcd.width() / 2, lcd.height() / 2 + 16);
            Update.begin(UPDATE_SIZE_UNKNOWN);
        } else if (up.status == UPLOAD_FILE_WRITE) {
            if (!Update.hasError()) Update.write(up.buf, up.currentSize);
        } else if (up.status == UPLOAD_FILE_END) {
            if (Update.end(true)) {
                Serial.printf("[OTA] Done: %u bytes\n", (unsigned)up.totalSize);
            } else {
                Serial.printf("[OTA] Error: %s\n", Update.errorString());
                otaInProgress = false;
            }
        } else if (up.status == UPLOAD_FILE_ABORTED) {
            Update.abort();
            otaInProgress = false;
            Serial.println("[OTA] Aborted");
        }
    };
    web.on("/ota", HTTP_POST, otaDone, otaUpload);
    web.on("/update", HTTP_POST, otaDone, otaUpload);
    web.begin();
}

// ---- Adaptive Portrait (240x320) & Landscape (320x240) Classic Mode Renderer ----
static void drawClassicHud() {
    if (otaInProgress) return;
    static uint32_t lastDrawMs = 0;
    uint32_t now = millis();
    uint32_t minGap = (state == SatState::Speaking) ? 90 : 55;
    if (now - lastDrawMs < minGap) return;
    lastDrawMs = now;

    const int W = canvas.width();
    const int H = canvas.height();
    const bool landscape = (W > H);
    const float t = now / 1000.0f;
    canvas.fillScreen(0x0000);

    // 1. Compute Classic LineArt animation params (blinking eyes, moving jaw, pulsing/spinning reactor)
    lineart::Params p;
    switch (state) {
        case SatState::Talking:
            p.eyeGain = 430 + (int)(fminf(1.0f, micLevel * 2.5f) * 70.0f);
            p.reactGain = 200 + (int)(80.0f * sinf(t * 5.0f));
            break;
        case SatState::ConnectingWifi:
        case SatState::SearchingBk:
            p.eyeGain = 190 + (int)(90.0f * sinf(t * 7.0f));
            p.reactGain = 320;
            p.spin = true;
            p.spinPhase = t * 4.0f;
            break;
        case SatState::Speaking: {
            float lv = fminf(1.0f, speechLevel * 2.2f);
            p.eyeGain = 330;
            p.jaw = (int)(lv * 3.4f);
            p.reactGain = 120 + (int)(300.0f * lv);
            break;
        }
        case SatState::SetupAp:
            p.eyeGain = 180 + (int)(60.0f * sinf(t * 3.0f));
            p.reactGain = 100;
            p.spin = true;
            p.spinPhase = t * 2.0f;
            break;
        default: // Idle breathing
            p.eyeGain = 256 + (int)(35.0f * sinf(t * 2.1f));
            p.reactGain = 90 + (int)(90.0f * sinf(t * 1.96f));
            break;
    }

    // Periodic natural eye blink every 2.5–6s
    if (!blinkStartMs && (int32_t)(now - nextBlinkMs) >= 0) blinkStartMs = now ? now : 1;
    if (blinkStartMs) {
        uint32_t k = now - blinkStartMs;
        if (k >= 180) {
            blinkStartMs = 0;
            nextBlinkMs = now + 2500 + (esp_random() % 3500);
        } else {
            float ph = (float)k / 180.0f;
            p.blink = (int)(100.0f * (ph < 0.5f ? ph * 2.0f : (1.0f - ph) * 2.0f));
        }
    }

    // Status accent & labels
    uint32_t accent = 0x00E5FF;
    const char* badge = "READY";
    switch (state) {
        case SatState::SetupAp:        accent = 0xF59E0B; badge = "SETUP AP"; break;
        case SatState::ConnectingWifi: accent = 0x38BDF8; badge = "WI-FI..."; break;
        case SatState::SearchingBk:    accent = 0x00E5FF; badge = "FIND BK"; break;
        case SatState::Idle:           accent = 0x10B981; badge = "ONLINE"; break;
        case SatState::Talking:        accent = 0x00E5FF; badge = "LISTENING"; break;
        case SatState::Speaking:       accent = 0xA855F7; badge = "SPEAKING"; break;
    }
    uint32_t btnFill = 0x062038;
    uint32_t btnBorder = accent;
    const char* btnLabel = "TAP / BOOT TO TALK";
    if (state == SatState::SetupAp) {
        btnFill = 0x2A1B04; btnLabel = "CONNECT SETUP";
    } else if (state == SatState::Talking) {
        btnFill = 0x064E3B; btnBorder = 0x10B981; btnLabel = "LISTENING";
    } else if (state == SatState::Speaking) {
        btnFill = 0x3B0764; btnBorder = 0xC084FC; btnLabel = "SPEAKING";
    } else if (state == SatState::Idle) {
        btnFill = 0x082F49; btnBorder = 0x00E5FF; btnLabel = "[ TALK ]";
    }

    char line1[48], line2[48];
    if (state == SatState::SetupAp) {
        snprintf(line1, sizeof(line1), "BK-ES3C28P-Setup");
        snprintf(line2, sizeof(line2), "http://192.168.4.1");
    } else if (state == SatState::SearchingBk || state == SatState::ConnectingWifi) {
        snprintf(line1, sizeof(line1), "%s", WiFi.localIP().toString().c_str());
        snprintf(line2, sizeof(line2), "Find BK :47810");
    } else {
        if (wakeWord.ready() && strcasecmp(cfg.wake, "off") != 0) {
            snprintf(line1, sizeof(line1), "WAKE: %s", SatWakeWord::modelToLabel(wakeWord.model()));
        } else {
            snprintf(line1, sizeof(line1), "BK LINKED");
        }
        snprintf(line2, sizeof(line2), "%s  %ddBm", WiFi.localIP().toString().c_str(), WiFi.RSSI());
    }

    // Top Header
    char hdr[40];
    snprintf(hdr, sizeof(hdr), "%s v%s", cfg.boardName, kFwVersion);
    canvas.setTextSize(1);
    canvas.setTextDatum(TL_DATUM);
    canvas.setTextColor(0x00E5FF);
    canvas.drawString(hdr, 8, 7);
    canvas.setTextDatum(TR_DATUM);
    canvas.setTextColor(accent);
    canvas.drawString(badge, W - 8, 7);
    canvas.drawFastHLine(8, 22, W - 16, 0x0B2B4B);

    uint16_t* fb = (uint16_t*)canvas.getBuffer();
    if (!landscape) {
        // ---- PORTRAIT 240x320 ----
        if (fb && W >= lineart::kW && H >= 32 + lineart::kH) {
            int ox = (W - lineart::kW) / 2;
            lineart::compose(kLineArt565, fb + 32 * W + ox, W, p);
        }
        canvas.setTextDatum(TC_DATUM);
        canvas.setTextColor(0xE2F4FF);
        canvas.drawString(line1, W / 2, 212);
        canvas.setTextColor(0x64748B);
        canvas.drawString(line2, W / 2, 228);

        canvas.fillRoundRect(16, 252, W - 32, 56, 14, btnFill);
        canvas.drawRoundRect(16, 252, W - 32, 56, 14, btnBorder);
        canvas.drawRoundRect(17, 253, W - 34, 54, 13, btnBorder);
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(0xFFFFFF);
        canvas.drawString(btnLabel, W / 2, 274);
        canvas.setTextColor(0x94A3B8);
        canvas.drawString("GPIO21 / Touch / BOOT", W / 2, 293);
    } else {
        // ---- LANDSCAPE 320x240 ----
        if (fb && W >= lineart::kW + 4 && H >= 36 + lineart::kH) {
            lineart::compose(kLineArt565, fb + 36 * W + 4, W, p);
        }
        const int rx = 204;
        const int rw = W - rx - 8;
        const int rcx = rx + rw / 2;
        canvas.setTextDatum(TC_DATUM);
        canvas.setTextColor(0xE2F4FF);
        canvas.drawString(line1, rcx, 40);
        canvas.setTextColor(0x64748B);
        canvas.drawString(WiFi.localIP().toString().c_str(), rcx, 58);
        char rssiBuf[24];
        snprintf(rssiBuf, sizeof(rssiBuf), "WiFi %ddBm | %u%%", WiFi.RSSI(), cfg.volume);
        canvas.drawString(rssiBuf, rcx, 74);

        canvas.fillRoundRect(rx, 102, rw, 118, 14, btnFill);
        canvas.drawRoundRect(rx, 102, rw, 118, 14, btnBorder);
        canvas.drawRoundRect(rx + 1, 103, rw - 2, 116, 13, btnBorder);
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(0xFFFFFF);
        canvas.drawString(btnLabel, rcx, 152);
        canvas.setTextColor(0x94A3B8);
        canvas.drawString("Touch / GP21", rcx, 174);
    }

    canvas.pushSprite(0, 0);
}

void setup() {
    Serial.begin(115200);
    delay(200);
    Serial.printf("\n[BK-ES3C28P] Booting Classic Satellite v%s (No SD Card)...\n", kFwVersion);

    pinMode(kPinPaEn, OUTPUT);
    setPaEnabled(false);
    pinMode(kPinBootBtn, INPUT_PULLUP);
    pinMode(kPinExtBtn, INPUT_PULLUP);
    pinMode(kPinTouchRst, OUTPUT);
    digitalWrite(kPinTouchRst, LOW); delay(10); digitalWrite(kPinTouchRst, HIGH); delay(50);

    i2cMtx = xSemaphoreCreateMutex();
    udpMtx = xSemaphoreCreateMutex();
    Wire.begin(kPinI2cSda, kPinI2cScl, 400000);

    loadConfig();
    lcd.init();
    applyDisplayConfig();
    Serial.println("[LCD] ILI9341 SPI2 initialized!");

    spkRing.init(720000); // 15 seconds @ 24kHz PCM16 in PSRAM!
    bool i2sOk = initI2s();
    bool esOk  = initEs8311();
    Serial.printf("[Audio] I2S=%d ES8311=%d vol=%d gain=%d\n", i2sOk, esOk, cfg.volume, cfg.micGain);

    if (strcasecmp(cfg.wake, "off") != 0) {
        wakeWord.begin(cfg.wake, cfg.wakeThresh);
    }

    if (cfg.ssid[0] == '\0') {
        state = SatState::SetupAp;
        WiFi.mode(WIFI_AP_STA); // AP+STA lets /scan list nearby 2.4GHz Wi-Fi without dropping Setup AP!
        WiFi.setSleep(false);
        WiFi.softAP("BK-ES3C28P-Setup");
        Serial.println("[WiFi] Setup AP started: BK-ES3C28P-Setup (192.168.4.1)");
    } else {
        state = SatState::ConnectingWifi;
        WiFi.mode(WIFI_STA);
        WiFi.setSleep(false);   // CRITICAL: disable Wi-Fi modem sleep so 24kHz UDP audio never stutters!
        WiFi.begin(cfg.ssid, cfg.pass);
        Serial.printf("[WiFi] Connecting to %s...\n", cfg.ssid);
    }

    setupWebServer();
    udp.begin(kSatPort);
    xTaskCreatePinnedToCore(udpRxTask, "udprx", 4096, nullptr, 7, nullptr, 0);
    xTaskCreatePinnedToCore(spkTask,   "spk",   6144, nullptr, 6, nullptr, 0);
    xTaskCreatePinnedToCore(micTask,   "mic",   6144, nullptr, 5, nullptr, 1);
    drawClassicHud();
}

void loop() {
    web.handleClient();
    uint32_t now = millis();
    if (rebootAtMs != 0 && (int32_t)(now - rebootAtMs) >= 0) {
        ESP.restart();
    }
    if (displayReconfigPending) {
        displayReconfigPending = false;
        applyDisplayConfig();
    }
    if (otaInProgress) {
        delay(5);
        return;
    }

    if (state == SatState::ConnectingWifi) {
        if (WiFi.status() == WL_CONNECTED) {
            state = SatState::SearchingBk;
            if (cfg.host[0] != '\0') mainIp.fromString(cfg.host);
            Serial.printf("[WiFi] Connected! IP=%s\n", WiFi.localIP().toString().c_str());
        } else if (now > 18000) {
            state = SatState::SetupAp;
            WiFi.mode(WIFI_AP_STA);
            WiFi.softAP("BK-ES3C28P-Setup");
        }
    }

    static uint32_t lastHelloMs = 0, lastPingMs = 0;
    if (WiFi.status() == WL_CONNECTED) {
        if (mainIp == IPAddress(0, 0, 0, 0) || now - lastMainSeenMs > 25000) {
            if (now - lastHelloMs > 2000) {
                lastHelloMs = now;
                IPAddress target = (cfg.host[0] != '\0' && mainIp != IPAddress(0,0,0,0)) ? mainIp : IPAddress(255, 255, 255, 255);
                char tag[40];
                snprintf(tag, sizeof(tag), "%s|v%s", cfg.boardName, kFwVersion);
                sendUdp(target, MSG_HELLO, tag, strlen(tag));
                if (state != SatState::Talking && state != SatState::Speaking) state = SatState::SearchingBk;
            }
        } else if (now - lastPingMs > 4000) {
            lastPingMs = now;
            sendUdp(mainIp, MSG_PING, nullptr, 0);
        }
    }

    // UDP RX now runs continuously on Core 0 (udpRxTask, priority 7) so LCD SPI never drops audio packets!

    // Offline WakeNet9 trigger ("Jarvis" / "Hi ESP" / "Alexa")
    if (wakeWord.takeDetection() && state == SatState::Idle && mainIp != IPAddress(0, 0, 0, 0)) {
        Serial.println("[Wake] Triggered!");
        startTalking(true);
    }

    // External Physical Push-Button on free GPIO 21 (GPIO 21 <-> GND, Active LOW):
    // - Short press (<450ms): toggle Talk (Auto-VAD) or interrupt AI speaking
    // - Hold (>450ms): Push-to-Talk (speaks while held, releases to send immediately!)
    static uint32_t lastTapMs = 0;
    static bool prevExtBtn = false;
    static uint32_t extDownMs = 0;
    static bool extStartedTalk = false;
    bool extBtn = (digitalRead(kPinExtBtn) == LOW);
    if (extBtn && !prevExtBtn && (now - lastTapMs > 250)) {
        extDownMs = now;
        lastTapMs = now;
        if (mainIp != IPAddress(0, 0, 0, 0)) {
            if (micStreaming) {
                stopTalking();
                extStartedTalk = false;
            } else if (state == SatState::Speaking) {
                spkRing.clear();
                sendCtrl(CTRL_INTERRUPT);
                state = SatState::Idle;
                extStartedTalk = false;
            } else {
                startTalking(true);
                extStartedTalk = true;
            }
        }
    } else if (!extBtn && prevExtBtn) {
        // Released after holding > 450ms -> Push-to-Talk release finishes turn immediately!
        if (extStartedTalk && micStreaming && (now - extDownMs > 450)) {
            stopTalking();
        }
        extStartedTalk = false;
    }
    prevExtBtn = extBtn;

    // Physical BOOT Button (short press = Talk/Stop, 5s hold = Reset Wi-Fi) + 2.8" Touch Tap
    static bool prevTouch = false, prevBtn = false;
    static uint32_t btnDownMs = 0;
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
        else if (state == SatState::Speaking) {
            spkRing.clear();
            sendCtrl(CTRL_INTERRUPT);
            state = SatState::Idle;
        } else {
            startTalking(true);
        }
    }
    prevBtn = btn;
    prevTouch = touch;

    drawClassicHud();
    delay(8);
}
