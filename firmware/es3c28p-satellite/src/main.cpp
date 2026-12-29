/**
 * BK ES3C28P 2.8" Classic Satellite Firmware v1.6.0 (NO SD CARD NEEDED!)
 * - Clean TALK button (no bottom clutter), 0/90/180/270° live rotation
 * - Idle Screensaver HUD: Giant 7-segment Clock + Date + Live Open-Meteo Weather with Vector Icons
 * - Auto Night Dimming with configurable schedule (nauto / nstart / nend / nbrt) via NTP (UTC+7)
 * - Classic Mode LineArt Robot Face (embedded lineart.565, 65KB) + ESP-SR WakeNet9 ("Jarvis"/"Hi ESP"/"Alexa")
 * - Unified HTTP Remote Config API (/api/status, /api/save, /api/beep, /api/reboot, /ota) + Smooth 3-Task Audio
 */

constexpr const char* kFwVersion = "2.3.1";

#include <Arduino.h>
#define LGFX_USE_V1
#include <HTTPClient.h>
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
#include <time.h>

#include "LineArtFx.h"
#include "SatWakeWord.h"
#include "SatelliteProtocol.h"
#include "ThaiFont20.h"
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
constexpr int kPinTouchInt = 17;  // FT6336G Interrupt (Active LOW, internal pull-up)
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
static lgfx::VLWfont thaiFont;
static lgfx::PointerWrapper thaiFontData;
static bool thaiFontOk = false;
static Preferences prefs;
static WebServer web(80);
static WiFiUDP udp;
static SatWakeWord wakeWord;
static SemaphoreHandle_t i2cMtx = nullptr;
static SemaphoreHandle_t udpMtx = nullptr;

// ---- Config & Runtime State ----
struct SatConfig {
    char boardName[24]  = "ES3C28P";
    char ssid[64]       = "";
    char pass[64]       = "";
    char host[32]       = "";
    char key[48]        = "";
    char wake[24]       = "jarvis"; // jarvis | hiesp | alexa | off
    float wakeThresh    = 0.55f;
    uint8_t volume      = 85;
    uint8_t micGain     = 5;
    uint8_t rotation    = 0;        // 0=0°, 1=90°, 2=180°, 3=270°
    uint8_t brightness  = 92;       // 10..100% (daytime)
    bool invert         = true;     // IPS panel true black
    uint16_t idleSec    = 30;       // Screensaver delay in seconds (0 = always robot)
    bool nightAuto      = true;     // Auto night dimming enabled
    uint8_t nightStart  = 22;       // Night start hour (0..23)
    uint8_t nightEnd    = 6;        // Night end hour (0..23)
    uint8_t nightBright = 15;       // Night brightness (5..100%)
    char city[32]       = "Sichon";
    float lat           = 8.983f;   // Sichon, Nakhon Si Thammarat default
    float lon           = 99.888f;
    uint8_t followUpSec = 0;        // Follow-up listening window after AI reply (0=off, 4/6/8 sec)
    bool meshRoam       = true;     // Auto-roam to stronger Mesh AP when idle & RSSI < -76 dBm
    uint8_t screenMode  = 0;        // Idle screensaver: 0=Clock & Weather (default), 1=Candlestick Chart, 2=Auto Rotate
    bool tuyaTouch      = true;     // Show Tuya Smart Home touch switches tab
};
static SatConfig cfg;

struct MarketItem {
    char sym[18]     = "";
    char sub[22]     = "";
    char price[22]   = "";
    char hiStr[14]   = "";
    char midStr[14]  = "";
    char loStr[14]   = "";
    char prevStr[14] = "";
    char t0[12]      = "";
    char t1[10]      = "";
    float chg        = 0.0f;
    int8_t prevY     = -1;
    uint8_t ohlc[18][4] = {{0}};
    uint8_t candleCount = 0;
    uint8_t pts[24]  = {0};
    uint8_t ptCount  = 0;
};
static MarketItem marketItems[6];
static volatile int marketCount = 0;
static volatile int marketIdx   = 0;
static volatile bool marketRefreshNow = false;

struct TuyaTile {
    char id[36]   = "";
    uint8_t ch    = 1;
    char name[26] = "";
    bool on       = false;
};
static TuyaTile tuyaTiles[6];
static volatile int tuyaCount = 0;
static volatile bool tuyaRefreshNow = false;
static volatile int pendingTuyaToggle = -1;

// Active 2.8" touchscreen page: 0=AI/Clock, 1=Gold & Stock Charts, 2=Tuya Switches, 3=Main Icon Menu
static volatile uint8_t uiPage = 0;
static volatile bool forceClockScreen = false;
static volatile uint32_t followUpTriggerAtMs = 0;
static volatile bool isFollowUpTurn = false;

struct WeatherData {
    bool valid = false;
    float tempC = 0.0f;
    int humidity = 0;
    int wmoCode = 0;
    uint32_t updatedMs = 0;
};
static WeatherData wx;
static SemaphoreHandle_t wxMtx = nullptr;

enum class SatState : uint8_t { SetupAp, ConnectingWifi, SearchingBk, Idle, Talking, Speaking };
static volatile SatState state = SatState::SetupAp;
static volatile bool     micStreaming = false;
static volatile bool     chimeRequested = false;
static volatile bool     paActive = false;
static volatile bool     spkEndHint = false;
static volatile bool     otaInProgress = false;
static volatile bool     displayReconfigPending = false;
static volatile bool     weatherRefreshNow = false;
static volatile bool     ntpStarted = false;
static volatile bool     webStarted = false;
static volatile bool     forceHudRedraw = false;
static volatile bool     touchPresent = false;
static volatile uint32_t rebootAtMs = 0;
static volatile uint32_t lastActivityMs = 0;
static uint8_t           appliedPwm = 255;
static volatile uint32_t lastSpkRxMs = 0;
static volatile uint32_t lastMainSeenMs = 0;
static volatile float    micLevel = 0.0f;
static volatile float    speechLevel = 0.0f;
static IPAddress         mainIp(0, 0, 0, 0);
static IPAddress         lastGoodMainIp(0, 0, 0, 0);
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

// ---- Capacitive Touch (FT6336G 0x38 + Hardware INT GPIO 17) ----
static bool initTouchFt6336() {
    pinMode(kPinTouchRst, OUTPUT);
    digitalWrite(kPinTouchRst, LOW);
    delay(15);
    digitalWrite(kPinTouchRst, HIGH);
    delay(300); // FT6336G datasheet requires ~300ms boot time after reset!
    pinMode(kPinTouchInt, INPUT_PULLUP);
    xSemaphoreTake(i2cMtx, portMAX_DELAY);
    Wire.beginTransmission(kFt6336Addr);
    bool ok = (Wire.endTransmission() == 0);
    xSemaphoreGive(i2cMtx);
    touchPresent = ok;
    Serial.printf("[Touch] FT6336G %s (addr=0x%02X INT=GP%d RST=GP%d)\n",
                  ok ? "FOUND" : "NOT FOUND", kFt6336Addr, kPinTouchInt, kPinTouchRst);
    return ok;
}

static bool readTouchPoint(int& tx, int& ty) {
    if (!touchPresent) return false;
    uint8_t d[5] = {0};
    xSemaphoreTake(i2cMtx, portMAX_DELAY);
    Wire.beginTransmission(kFt6336Addr);
    Wire.write(0x02);
    if (Wire.endTransmission(false) != 0) {
        xSemaphoreGive(i2cMtx);
        return false;
    }
    int got = Wire.requestFrom((int)kFt6336Addr, 5);
    for (int i = 0; i < got && i < 5; i++) d[i] = (uint8_t)Wire.read();
    xSemaphoreGive(i2cMtx);
    if (got < 5) return false;
    uint8_t pts = d[0] & 0x0F;
    if (pts < 1 || pts > 2) return false;
    int rx = ((d[1] & 0x0F) << 8) | d[2];
    int ry = ((d[3] & 0x0F) << 8) | d[4];
    rx = constrain(rx, 0, 239);
    ry = constrain(ry, 0, 319);
    // Hardware-verified on ES3C28P: FT6336G panel is mounted rotated 180° relative to ILI9341!
    const uint8_t r = (cfg.rotation ^ 2) & 3;
    switch (r) {
        case 0:  tx = rx;       ty = ry;       break; // LCD rot=2 (Portrait 180°)
        case 1:  tx = ry;       ty = 239 - rx; break; // LCD rot=3 (Landscape 270°)
        case 2:  tx = 239 - rx; ty = 319 - ry; break; // LCD rot=0 (Portrait 0°)
        default: tx = 319 - ry; ty = rx;       break; // LCD rot=1 (Landscape 90°)
    }
    return true;
}

static bool isScreenTouched() {
    int x = 0, y = 0;
    return readTouchPoint(x, y);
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

static void startTalking(bool playChime = false, bool followUp = false) {
    if (mainIp == IPAddress(0, 0, 0, 0)) return;
    followUpTriggerAtMs = 0;
    isFollowUpTurn = followUp;
    forceClockScreen = false;
    uiPage = 0; // Return to Robot Face HUD when talking
    lastActivityMs = millis();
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
    lastActivityMs = millis();
    micStreaming = false;
    isFollowUpTurn = false;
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
            if (h.type == MSG_HELLO_ACK || h.type == MSG_PONG) {
                mainIp = remote;
                lastGoodMainIp = remote;
                if (state == SatState::SearchingBk) state = SatState::Idle;
            } else if (h.type == MSG_SPK && !micStreaming) {
                mainIp = remote;
                lastGoodMainIp = remote;
                state = SatState::Speaking;
                lastSpkRxMs = now;
                lastActivityMs = now;
                spkEndHint = false;
                spkRing.write(payload, h.len);
            } else if (h.type == MSG_CTRL && h.len >= 1) {
                uint8_t code = payload[0];
                if (code == CTRL_SPEAK_START) {
                    micStreaming = false;
                    spkEndHint = false;
                    state = SatState::Speaking;
                    lastSpkRxMs = now;
                    lastActivityMs = now;
                } else if (code == CTRL_SPEAK_END) {
                    spkEndHint = true;
                    lastActivityMs = now;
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
            if (avail >= kSpkPrebufBytes || (avail >= 960 && (spkEndHint || (int32_t)(millis() - lastSpkRxMs) > 250))) {
                playing = true;
                if (!paActive) { setPaEnabled(true); paActive = true; }
            } else {
                speechLevel *= 0.80f;
                if (paActive && (int32_t)(millis() - lastSpkRxMs) > 900) {
                    setPaEnabled(false);
                    paActive = false;
                    if (state == SatState::Speaking) {
                        state = SatState::Idle;
                        if (cfg.followUpSec > 0 && mainIp != IPAddress(0, 0, 0, 0)) {
                            followUpTriggerAtMs = millis() + 380;
                        }
                    }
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
                const uint32_t noSpeechLimit = isFollowUpTurn
                    ? (uint32_t)constrain((int)cfg.followUpSec, 3, 12) * 1000UL
                    : 5500UL;
                if ((heardVoice && now - lastVoiceMs > 1500) ||
                    (!heardVoice && now - talkStartMs > noSpeechLimit) ||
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

// ---- Time (NTP UTC+7), Night Schedule & Live Weather Background Task ----
static bool getLocalClock(struct tm& ti) {
    time_t now = time(nullptr);
    if (now < 1700000000L) return false;
    localtime_r(&now, &ti);
    return true;
}

static bool isNightNow() {
    if (!cfg.nightAuto) return false;
    struct tm ti;
    if (!getLocalClock(ti)) return false;
    int h = ti.tm_hour;
    int s = cfg.nightStart;
    int e = cfg.nightEnd;
    if (s == e) return false;
    return (s < e) ? (h >= s && h < e) : (h >= s || h < e);
}

static bool isScreensaverActive() {
    if (cfg.idleSec == 0) return false;
    if (state != SatState::Idle && state != SatState::SearchingBk) return false;
    if (micStreaming || paActive) return false;
    return (int32_t)(millis() - lastActivityMs) >= (int32_t)((uint32_t)cfg.idleSec * 1000UL);
}

static uint8_t computeEffectiveBrightnessPct() {
    if (!isNightNow()) return cfg.brightness;
    if (isScreensaverActive()) return cfg.nightBright;
    // Active conversation at night: gentle readable boost without glare
    uint8_t activeMin = min<uint8_t>(cfg.brightness, 45);
    return max<uint8_t>(cfg.nightBright, activeMin);
}

static void updateDynamicBrightness(bool force = false) {
    static uint32_t lastChkMs = 0;
    uint32_t now = millis();
    if (!force && now - lastChkMs < 1000) return;
    lastChkMs = now;
    uint8_t pct = computeEffectiveBrightnessPct();
    uint8_t pwm = (uint8_t)constrain((int)pct * 255 / 100, 10, 255);
    if (force || pwm != appliedPwm) {
        appliedPwm = pwm;
        lcd.setBrightness(pwm);
    }
}

static float extractJsonFloat(const String& body, const char* key, float fallback) {
    int p = body.indexOf(key);
    if (p < 0) return fallback;
    p += strlen(key);
    while (p < (int)body.length() && (body[p] == ' ' || body[p] == ':')) p++;
    return body.substring(p, min<int>(p + 12, body.length())).toFloat();
}

static int extractJsonInt(const String& body, const char* key, int fallback) {
    int p = body.indexOf(key);
    if (p < 0) return fallback;
    p += strlen(key);
    while (p < (int)body.length() && (body[p] == ' ' || body[p] == ':')) p++;
    return body.substring(p, min<int>(p + 10, body.length())).toInt();
}

static String extractJsonStr(const String& body, const char* key) {
    int p = body.indexOf(key);
    if (p < 0) return "";
    p += strlen(key);
    while (p < (int)body.length() && (body[p] == ' ' || body[p] == ':')) p++;
    if (p >= (int)body.length() || body[p] != '"') return "";
    p++;
    String out;
    while (p < (int)body.length() && body[p] != '"') {
        if (body[p] == '\\' && p + 1 < (int)body.length()) {
            p++;
        }
        out += body[p++];
    }
    return out;
}

static void fetchLanMarket(const IPAddress& hub) {
    char url[96];
    snprintf(url, sizeof(url), "http://%s:8080/api/market", hub.toString().c_str());
    HTTPClient http;
    http.setConnectTimeout(2500);
    http.setTimeout(3500);
    if (!http.begin(url)) return;
    if (http.GET() == 200) {
        String body = http.getString();
        int itemsPos = body.indexOf("\"items\":[");
        if (itemsPos >= 0) {
            int pos = itemsPos + 9;
            int cnt = 0;
            MarketItem tmp[6];
            while (cnt < 6) {
                int ob = body.indexOf('{', pos);
                if (ob < 0) break;
                int cb = body.indexOf('}', ob);
                if (cb < 0) break;
                String obj = body.substring(ob, cb + 1);
                pos = cb + 1;
                String sym = extractJsonStr(obj, "\"sym\"");
                if (sym.length() == 0) continue;
                strlcpy(tmp[cnt].sym, sym.c_str(), sizeof(tmp[cnt].sym));
                strlcpy(tmp[cnt].sub, extractJsonStr(obj, "\"sub\"").c_str(), sizeof(tmp[cnt].sub));
                strlcpy(tmp[cnt].price, extractJsonStr(obj, "\"price\"").c_str(), sizeof(tmp[cnt].price));
                strlcpy(tmp[cnt].hiStr, extractJsonStr(obj, "\"hi_s\"").c_str(), sizeof(tmp[cnt].hiStr));
                strlcpy(tmp[cnt].midStr, extractJsonStr(obj, "\"mid_s\"").c_str(), sizeof(tmp[cnt].midStr));
                strlcpy(tmp[cnt].loStr, extractJsonStr(obj, "\"lo_s\"").c_str(), sizeof(tmp[cnt].loStr));
                strlcpy(tmp[cnt].prevStr, extractJsonStr(obj, "\"prev_s\"").c_str(), sizeof(tmp[cnt].prevStr));
                strlcpy(tmp[cnt].t0, extractJsonStr(obj, "\"t0\"").c_str(), sizeof(tmp[cnt].t0));
                strlcpy(tmp[cnt].t1, extractJsonStr(obj, "\"t1\"").c_str(), sizeof(tmp[cnt].t1));
                tmp[cnt].chg = extractJsonFloat(obj, "\"chg\":", 0.0f);
                tmp[cnt].prevY = (int8_t)constrain(extractJsonInt(obj, "\"prev_y\":", -1), -1, 100);
                tmp[cnt].candleCount = 0;
                int oStart = obj.indexOf("\"ohlc\":[");
                if (oStart >= 0) {
                    int a = oStart + 8;
                    int endLimit = obj.indexOf("]]", a);
                    if (endLimit > a) {
                        while (a <= endLimit && tmp[cnt].candleCount < 18) {
                            int lb = obj.indexOf('[', a);
                            if (lb < 0 || lb > endLimit) break;
                            int rb = obj.indexOf(']', lb);
                            if (rb < 0 || rb > endLimit + 1) break;
                            int cur = lb + 1;
                            uint8_t vals[4] = {50, 50, 50, 50};
                            int vi = 0;
                            while (cur < rb && vi < 4) {
                                while (cur < rb && (obj[cur] == ',' || obj[cur] == ' ')) cur++;
                                if (cur >= rb) break;
                                vals[vi++] = (uint8_t)constrain(obj.substring(cur, min(rb, cur + 4)).toInt(), 0, 100);
                                while (cur < rb && obj[cur] != ',') cur++;
                            }
                            if (vi == 4) {
                                int ci = tmp[cnt].candleCount++;
                                for (int k = 0; k < 4; k++) tmp[cnt].ohlc[ci][k] = vals[k];
                            }
                            a = rb + 1;
                        }
                    }
                }
                tmp[cnt].ptCount = 0;
                int pStart = obj.indexOf("\"pts\":[");
                if (pStart >= 0) {
                    int a = pStart + 7;
                    int e = obj.indexOf(']', a);
                    if (e > a) {
                        while (a < e && tmp[cnt].ptCount < 24) {
                            while (a < e && (obj[a] == ',' || obj[a] == ' ')) a++;
                            if (a >= e) break;
                            int v = obj.substring(a, min(e, a + 4)).toInt();
                            tmp[cnt].pts[tmp[cnt].ptCount++] = (uint8_t)constrain(v, 0, 100);
                            while (a < e && obj[a] != ',') a++;
                        }
                    }
                }
                cnt++;
            }
            if (cnt > 0) {
                xSemaphoreTake(wxMtx, portMAX_DELAY);
                for (int i = 0; i < cnt; i++) marketItems[i] = tmp[i];
                marketCount = cnt;
                if (marketIdx >= cnt) marketIdx = 0;
                xSemaphoreGive(wxMtx);
                forceHudRedraw = true;
            }
        }
    }
    http.end();
}

static void fetchLanTuya(const IPAddress& hub) {
    char url[96];
    snprintf(url, sizeof(url), "http://%s:8080/api/tuya/list", hub.toString().c_str());
    HTTPClient http;
    http.setConnectTimeout(2500);
    http.setTimeout(3500);
    if (!http.begin(url)) return;
    if (http.GET() == 200) {
        String body = http.getString();
        int tilesPos = body.indexOf("\"tiles\":[");
        if (tilesPos >= 0) {
            int pos = tilesPos + 9;
            int cnt = 0;
            TuyaTile tmp[6];
            while (cnt < 6) {
                int ob = body.indexOf('{', pos);
                if (ob < 0) break;
                int cb = body.indexOf('}', ob);
                if (cb < 0) break;
                String obj = body.substring(ob, cb + 1);
                pos = cb + 1;
                String id = extractJsonStr(obj, "\"id\"");
                if (id.length() == 0) continue;
                strlcpy(tmp[cnt].id, id.c_str(), sizeof(tmp[cnt].id));
                tmp[cnt].ch = (uint8_t)constrain(extractJsonInt(obj, "\"ch\":", 1), 1, 8);
                String nm = extractJsonStr(obj, "\"name\"");
                String nmLow = nm; nmLow.toLowerCase();
                if (nmLow.indexOf("gateway") >= 0 || nmLow.indexOf("zigbee") >= 0 || nmLow.indexOf("hub") >= 0) continue;
                strlcpy(tmp[cnt].name, nm.length() ? nm.c_str() : "Switch", sizeof(tmp[cnt].name));
                tmp[cnt].on = (obj.indexOf("\"on\":true") >= 0);
                cnt++;
            }
            xSemaphoreTake(wxMtx, portMAX_DELAY);
            for (int i = 0; i < cnt; i++) tuyaTiles[i] = tmp[i];
            tuyaCount = cnt;
            xSemaphoreGive(wxMtx);
            forceHudRedraw = true;
        }
    }
    http.end();
}

static void weatherTask(void*) {
    uint32_t lastFetchMs = 0;
    uint32_t lastMarketMs = 0;
    uint32_t lastTuyaMs = 0;
    while (true) {
        vTaskDelay(pdMS_TO_TICKS(400));
        if (otaInProgress || WiFi.status() != WL_CONNECTED) continue;
        if (micStreaming || paActive || state == SatState::Talking || state == SatState::Speaking) continue;
        uint32_t now = millis();
        IPAddress hub = (mainIp != IPAddress(0, 0, 0, 0)) ? mainIp : lastGoodMainIp;

        // 1. Immediate Tuya touch toggle request from 2.8" screen
        int tog = pendingTuyaToggle;
        if (tog >= 0 && hub != IPAddress(0, 0, 0, 0)) {
            pendingTuyaToggle = -1;
            char idCopy[36] = "";
            uint8_t chCopy = 1;
            xSemaphoreTake(wxMtx, portMAX_DELAY);
            if (tog < tuyaCount) {
                strlcpy(idCopy, tuyaTiles[tog].id, sizeof(idCopy));
                chCopy = tuyaTiles[tog].ch;
            }
            xSemaphoreGive(wxMtx);
            if (idCopy[0]) {
                char url[140];
                snprintf(url, sizeof(url), "http://%s:8080/api/tuya/toggle?id=%s&ch=%u",
                         hub.toString().c_str(), idCopy, (unsigned)chCopy);
                HTTPClient http;
                http.setConnectTimeout(2500);
                http.setTimeout(4500);
                if (http.begin(url)) {
                    http.POST("");
                    http.end();
                }
                fetchLanTuya(hub);
                lastTuyaMs = millis();
            }
        }

        // 2. Live Gold + Stock sparkline sync from BK Phone (:8080/api/market) every 60s
        if (hub != IPAddress(0, 0, 0, 0) && (marketRefreshNow || lastMarketMs == 0 || (now - lastMarketMs >= 60000UL))) {
            marketRefreshNow = false;
            lastMarketMs = now;
            fetchLanMarket(hub);
        }

        // 3. Tuya switch list sync from BK Phone (:8080/api/tuya/list) every 90s (or when entering TUYA tab)
        if (cfg.tuyaTouch && hub != IPAddress(0, 0, 0, 0) && (tuyaRefreshNow || lastTuyaMs == 0 || (now - lastTuyaMs >= 90000UL))) {
            tuyaRefreshNow = false;
            lastTuyaMs = now;
            fetchLanTuya(hub);
        }

        // 4. Open-Meteo Weather every 15 min
        bool due = weatherRefreshNow || !wx.valid || (now - lastFetchMs >= 900000UL);
        if (!due) continue;
        weatherRefreshNow = false;
        lastFetchMs = now;

        char url[192];
        snprintf(url, sizeof(url),
                 "http://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f&current=temperature_2m,relative_humidity_2m,weather_code&timezone=Asia%%2FBangkok",
                 cfg.lat, cfg.lon);
        HTTPClient http;
        http.setConnectTimeout(4000);
        http.setTimeout(5000);
        if (http.begin(url)) {
            int code = http.GET();
            if (code == 200) {
                String body = http.getString();
                int curPos = body.indexOf("\"current\":");
                if (curPos >= 0) {
                    String sub = body.substring(curPos);
                    float temp = extractJsonFloat(sub, "\"temperature_2m\":", NAN);
                    int rh     = extractJsonInt(sub, "\"relative_humidity_2m\":", 0);
                    int wmo    = extractJsonInt(sub, "\"weather_code\":", 0);
                    if (!isnan(temp)) {
                        xSemaphoreTake(wxMtx, portMAX_DELAY);
                        wx.valid = true;
                        wx.tempC = temp;
                        wx.humidity = rh;
                        wx.wmoCode = wmo;
                        wx.updatedMs = millis();
                        xSemaphoreGive(wxMtx);
                        Serial.printf("[WX] %s: %.1fC RH=%d%% WMO=%d\n", cfg.city, temp, rh, wmo);
                    }
                }
            }
            http.end();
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
    prefs.putUShort("idle", cfg.idleSec);
    prefs.putBool("nauto",  cfg.nightAuto);
    prefs.putUChar("nstart", cfg.nightStart);
    prefs.putUChar("nend",   cfg.nightEnd);
    prefs.putUChar("nbrt",   cfg.nightBright);
    prefs.putString("city",  cfg.city);
    prefs.putFloat("lat",    cfg.lat);
    prefs.putFloat("lon",    cfg.lon);
    prefs.putUChar("fup",    cfg.followUpSec);
    prefs.putBool("mroam",   cfg.meshRoam);
    prefs.putUChar("smode",  cfg.screenMode);
    prefs.putBool("tuya",    cfg.tuyaTouch);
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
    cfg.wakeThresh  = prefs.getFloat("wthr", 0.55f);
    cfg.volume      = prefs.getUChar("vol", 85);
    cfg.micGain     = prefs.getUChar("mic", 5);
    cfg.rotation    = prefs.getUChar("rot", 0) & 3;
    cfg.brightness  = constrain((int)prefs.getUChar("brt", 92), 10, 100);
    cfg.invert      = prefs.getBool("inv", true);
    cfg.idleSec     = prefs.getUShort("idle", 30);
    cfg.nightAuto   = prefs.getBool("nauto", true);
    cfg.nightStart  = constrain((int)prefs.getUChar("nstart", 22), 0, 23);
    cfg.nightEnd    = constrain((int)prefs.getUChar("nend", 6), 0, 23);
    cfg.nightBright = constrain((int)prefs.getUChar("nbrt", 15), 5, 100);
    strlcpy(cfg.city, prefs.getString("city", "Sichon").c_str(), sizeof(cfg.city));
    if (cfg.city[0] == '\0') strlcpy(cfg.city, "Sichon", sizeof(cfg.city));
    cfg.lat         = prefs.getFloat("lat", 8.983f);
    cfg.lon         = prefs.getFloat("lon", 99.888f);
    cfg.followUpSec = constrain((int)prefs.getUChar("fup", 0), 0, 12);
    cfg.meshRoam    = prefs.getBool("mroam", true);
    cfg.screenMode  = constrain((int)prefs.getUChar("smode", 0), 0, 2);
    cfg.tuyaTouch   = prefs.getBool("tuya", true);
    prefs.end();
}

static void applyDisplayConfig() {
    lcd.setRotation(cfg.rotation & 3);
    lcd.invertDisplay(cfg.invert);
    updateDynamicBrightness(true);
    int w = lcd.width();
    int h = lcd.height();
    if (canvas.width() != w || canvas.height() != h) {
        canvas.deleteSprite();
        canvas.setColorDepth(16);
        canvas.setPsram(true);
        canvas.createSprite(w, h);
    }
    lcd.fillScreen(0x0000);
    Serial.printf("[LCD] Applied rot=%u (%dx%d) brt=%u%% inv=%d idle=%us night=%d(%02u-%02u@%u%%)\n",
                  cfg.rotation, w, h, cfg.brightness, cfg.invert, cfg.idleSec,
                  cfg.nightAuto, cfg.nightStart, cfg.nightEnd, cfg.nightBright);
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
    j += "\"touch\":" + String(touchPresent ? "true" : "false") + ",";
    j += "\"ap\":" + String(state == SatState::SetupAp ? "true" : "false") + ",";
    j += "\"wifi\":" + String(wUp ? "true" : "false") + ",";
    j += "\"ssid\":\"" + jsonEscape(cfg.ssid) + "\",";
    j += "\"ip\":\"" + (wUp ? WiFi.localIP().toString() : WiFi.softAPIP().toString()) + "\",";
    j += "\"rssi\":" + String(wUp ? WiFi.RSSI() : 0) + ",";
    j += "\"bssid\":\"" + (wUp ? WiFi.BSSIDstr() : String("")) + "\",";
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
    j += "\"idle\":" + String(cfg.idleSec) + ",";
    j += "\"nauto\":" + String(cfg.nightAuto ? "1" : "0") + ",";
    j += "\"nstart\":" + String(cfg.nightStart) + ",";
    j += "\"nend\":" + String(cfg.nightEnd) + ",";
    j += "\"nbrt\":" + String(cfg.nightBright) + ",";
    j += "\"is_night\":" + String(isNightNow() ? "true" : "false") + ",";
    j += "\"city\":\"" + jsonEscape(cfg.city) + "\",";
    j += "\"fup\":" + String(cfg.followUpSec) + ",";
    j += "\"mroam\":" + String(cfg.meshRoam ? 1 : 0) + ",";
    j += "\"smode\":" + String(cfg.screenMode) + ",";
    j += "\"tuya\":" + String(cfg.tuyaTouch ? 1 : 0) + ",";
    j += "\"host\":\"" + jsonEscape(cfg.host) + "\",";
    j += "\"key\":\"" + jsonEscape(cfg.key) + "\"";
    j += "}";
    return j;
}

static void handleApiSave(bool returnJson) {
    bool wifiChanged = false;
    bool wakeModelChanged = false;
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
            if (strcasecmp(cfg.wake, w.c_str()) != 0) {
                strlcpy(cfg.wake, w.c_str(), sizeof(cfg.wake));
                // Clean reboot to swap ESP-SR WakeNet9 model safely without AFE lock contention or heap fragmentation!
                wakeModelChanged = true;
            }
        }
    }
    if (web.hasArg("wthr")) {
        cfg.wakeThresh = constrain(web.arg("wthr").toFloat(), 0.20f, 0.90f);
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
    if (web.hasArg("idle")) {
        int sec = constrain(web.arg("idle").toInt(), 0, 600);
        cfg.idleSec = (uint16_t)sec;
    }
    if (web.hasArg("nauto")) {
        String na = web.arg("nauto");
        cfg.nightAuto = (na == "1" || na == "true" || na == "on");
        dispChanged = true;
    }
    if (web.hasArg("nstart")) {
        cfg.nightStart = (uint8_t)constrain(web.arg("nstart").toInt(), 0, 23);
        dispChanged = true;
    }
    if (web.hasArg("nend")) {
        cfg.nightEnd = (uint8_t)constrain(web.arg("nend").toInt(), 0, 23);
        dispChanged = true;
    }
    if (web.hasArg("nbrt")) {
        cfg.nightBright = (uint8_t)constrain(web.arg("nbrt").toInt(), 5, 100);
        dispChanged = true;
    }
    if (web.hasArg("city")) {
        String c = web.arg("city"); c.trim();
        if (c.length() > 0) strlcpy(cfg.city, c.c_str(), sizeof(cfg.city));
    }
    if (web.hasArg("lat") && web.hasArg("lon")) {
        float la = web.arg("lat").toFloat();
        float lo = web.arg("lon").toFloat();
        if (fabsf(la) > 0.01f && fabsf(lo) > 0.01f) {
            cfg.lat = la;
            cfg.lon = lo;
            weatherRefreshNow = true;
        }
    }
    if (web.hasArg("fup")) {
        cfg.followUpSec = (uint8_t)constrain(web.arg("fup").toInt(), 0, 12);
    }
    if (web.hasArg("mroam")) {
        String mr = web.arg("mroam");
        cfg.meshRoam = (mr == "1" || mr == "true" || mr == "on");
    }
    if (web.hasArg("smode")) {
        cfg.screenMode = (uint8_t)constrain(web.arg("smode").toInt(), 0, 2);
        forceHudRedraw = true;
    }
    if (web.hasArg("tuya")) {
        String ty = web.arg("tuya");
        cfg.tuyaTouch = (ty == "1" || ty == "true" || ty == "on");
        if (!cfg.tuyaTouch && uiPage == 2) uiPage = 0;
        forceHudRedraw = true;
    }

    // ALWAYS persist to NVS BEFORE responding or scheduling display/reboot!
    saveConfig();
    lastActivityMs = millis();
    if (dispChanged) displayReconfigPending = true;

    const bool needReboot = wifiChanged || wakeModelChanged || (!returnJson && state == SatState::SetupAp);
    web.sendHeader("Connection", "close");
    if (returnJson) {
        const char* msg = wifiChanged ? "บันทึก Wi-Fi แล้ว กำลังรีสตาร์ต..."
                        : wakeModelChanged ? "บันทึกคำปลุกใหม่แล้ว กำลังรีสตาร์ตบอร์ด 2 วินาที..."
                        : "บันทึกและใช้งานทันทีแล้ว!";
        String resp = String("{\"ok\":true,\"reboot\":") + (needReboot ? "true" : "false") +
            ",\"msg\":\"" + msg + "\"}";
        web.send(200, "application/json; charset=utf-8", resp);
    } else {
        web.send(200, "text/plain; charset=utf-8", needReboot ? "Saved! Rebooting..." : "Saved and applied!");
    }
    if (needReboot) rebootAtMs = millis() + 500;
}

static void setupWebServer() {
    auto sendStatus = []() {
        web.sendHeader("Access-Control-Allow-Origin", "*");
        web.sendHeader("Connection", "close");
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
        web.sendHeader("Connection", "close");
        chimeRequested = true;
        web.send(200, "application/json", "{\"ok\":true}");
    });
    web.on("/api/reboot", HTTP_POST, []() {
        web.sendHeader("Access-Control-Allow-Origin", "*");
        web.sendHeader("Connection", "close");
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
            "<label>ความไวคำปลุก (0.20 ไวสุด - 0.90 ยากสุด)</label><input name='wthr' type='number' step='0.05' min='0.20' max='0.90' value='" + String(cfg.wakeThresh, 2) + "'>"
            "<label>หมุนหน้าจอ</label><select name='rot'>" +
            rotOpt(0, "0° แนวตั้งปกติ") + rotOpt(1, "90° แนวนอนซ้าย") + rotOpt(2, "180° แนวตั้งกลับหัว") + rotOpt(3, "270° แนวนอนขวา") + "</select>"
            "<label>ความสว่างหน้าจอ (10-100%)</label><input name='brt' type='number' min='10' max='100' value='" + String(cfg.brightness) + "'>"
            "<label>พักจอเป็นนาฬิกา+อากาศ (วินาที, 0=ปิด)</label><input name='idle' type='number' min='0' max='600' value='" + String(cfg.idleSec) + "'>"
            "<label>หรี่แสงกลางคืนอัตโนมัติ (1=เปิด, 0=ปิด)</label><input name='nauto' type='number' min='0' max='1' value='" + String(cfg.nightAuto ? 1 : 0) + "'>"
            "<label>เริ่มกลางคืน (0-23 น.) / สิ้นสุด (0-23 น.) / แสงกลางคืน (%)</label>"
            "<div style='display:flex;gap:6px'><input name='nstart' type='number' min='0' max='23' value='" + String(cfg.nightStart) + "'>"
            "<input name='nend' type='number' min='0' max='23' value='" + String(cfg.nightEnd) + "'>"
            "<input name='nbrt' type='number' min='5' max='100' value='" + String(cfg.nightBright) + "'></div>"
            "<label>ชื่อเมืองสภาพอากาศ</label><input name='city' value='" + String(cfg.city) + "'>"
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
        web.sendHeader("Connection", "close");
        web.send(200, "text/html", html);
    });

    web.on("/save", HTTP_POST, []() { handleApiSave(false); });

    auto otaDone = []() {
        web.sendHeader("Access-Control-Allow-Origin", "*");
        web.sendHeader("Connection", "close");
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
    web.onNotFound([]() {
        web.sendHeader("Connection", "close");
        web.send(404, "text/plain", "Not found");
    });
    web.begin();
    webStarted = true;
    Serial.println("[HTTP] WebServer started on port 80");
}

// ---- Dedicated HTTP Server Task (Core 0, Priority 3): NEVER starved by WakeNet9 or LCD SPI! ----
static void webTask(void*) {
    while (true) {
        if (webStarted) {
            web.handleClient();
        }
        vTaskDelay(pdMS_TO_TICKS(5));
    }
}

// ---- Sleek Iron Man HUD Screensaver: Giant Clock + Date + Live Weather Vector Icons ----
static const char* wmoToLabel(int code) {
    if (code == 0) return "Clear Sky";
    if (code <= 2) return "Partly Cloudy";
    if (code == 3) return "Overcast";
    if (code == 45 || code == 48) return "Foggy";
    if (code >= 51 && code <= 57) return "Drizzle";
    if (code >= 61 && code <= 67) return "Rain";
    if (code >= 80 && code <= 82) return "Showers";
    if (code >= 95) return "Thunderstorm";
    return "Cloudy";
}

static void drawWeatherVectorIcon(int cx, int cy, int wmo, bool night) {
    if (wmo == 0) {
        if (night) {
            // Crescent moon + twinkling stars
            canvas.fillCircle(cx, cy, 15, 0xFDE047);
            canvas.fillCircle(cx + 6, cy - 4, 13, 0x051326);
            canvas.fillCircle(cx - 14, cy - 12, 2, 0x93C5FD);
            canvas.fillCircle(cx + 15, cy - 10, 1, 0xE2F4FF);
            canvas.fillCircle(cx + 12, cy + 12, 2, 0x38BDF8);
        } else {
            // Golden Sun + 8 rays
            canvas.fillCircle(cx, cy, 11, 0xFBBF24);
            canvas.fillCircle(cx, cy, 7, 0xFEF08A);
            for (int i = 0; i < 8; i++) {
                float a = i * (float)M_PI / 4.0f;
                int x1 = cx + (int)(cosf(a) * 14.0f);
                int y1 = cy + (int)(sinf(a) * 14.0f);
                int x2 = cx + (int)(cosf(a) * 19.0f);
                int y2 = cy + (int)(sinf(a) * 19.0f);
                canvas.drawLine(x1, y1, x2, y2, 0xF59E0B);
            }
        }
        return;
    }
    if (wmo <= 2) {
        // Sun/Moon peeking behind cloud
        if (night) {
            canvas.fillCircle(cx - 8, cy - 8, 9, 0xFDE047);
            canvas.fillCircle(cx - 4, cy - 10, 8, 0x051326);
        } else {
            canvas.fillCircle(cx - 9, cy - 8, 9, 0xFBBF24);
        }
        canvas.fillCircle(cx - 4, cy + 4, 10, 0xCBD5E1);
        canvas.fillCircle(cx + 8, cy + 2, 11, 0xE2F4FF);
        canvas.fillRoundRect(cx - 14, cy + 4, 32, 11, 5, 0xE2F4FF);
        return;
    }
    // Cloud base (Overcast / Rain / Storm)
    uint32_t cloudCol = (wmo >= 95) ? 0x94A3B8 : 0xCBD5E1;
    canvas.fillCircle(cx - 9, cy - 1, 10, cloudCol);
    canvas.fillCircle(cx + 3, cy - 5, 12, 0xE2F4FF);
    canvas.fillCircle(cx + 12, cy, 9, cloudCol);
    canvas.fillRoundRect(cx - 17, cy, 36, 10, 5, 0xE2F4FF);

    if (wmo >= 95) {
        // Lightning bolt
        canvas.fillTriangle(cx + 1, cy + 9, cx - 6, cy + 19, cx + 1, cy + 19, 0xFACC15);
        canvas.fillTriangle(cx - 1, cy + 17, cx + 6, cy + 17, cx - 3, cy + 27, 0xFACC15);
    } else if (wmo >= 51) {
        // Diagonal cyan rain drops
        for (int dx = -10; dx <= 10; dx += 10) {
            canvas.drawLine(cx + dx, cy + 13, cx + dx - 3, cy + 21, 0x38BDF8);
            canvas.drawLine(cx + dx + 1, cy + 13, cx + dx - 2, cy + 21, 0x00E5FF);
        }
    }
}

static void drawBottomNavTabs(int W, int H, uint8_t activeTab);

static void drawClockWeatherHud(int W, int H, bool landscape) {
    const bool night = isNightNow();
    const uint32_t primary = night ? 0x38BDF8 : 0x00E5FF;
    const uint32_t cardBg  = 0x051326;
    const uint32_t cardBdr = night ? 0x1E3A5F : 0x0EA5E9;

    // Subtle Stark HUD corner reticles
    const int cl = 14;
    canvas.drawFastHLine(4, 4, cl, cardBdr); canvas.drawFastVLine(4, 4, cl, cardBdr);
    canvas.drawFastHLine(W - 4 - cl, 4, cl, cardBdr); canvas.drawFastVLine(W - 5, 4, cl, cardBdr);
    canvas.drawFastHLine(4, H - 5, cl, cardBdr); canvas.drawFastVLine(4, H - 4 - cl, cl, cardBdr);
    canvas.drawFastHLine(W - 4 - cl, H - 5, cl, cardBdr); canvas.drawFastVLine(W - 5, H - 4 - cl, cl, cardBdr);

    // Top subtle status bar
    canvas.setFont(&fonts::Font0);
    canvas.setTextSize(1);
    canvas.setTextDatum(TL_DATUM);
    canvas.setTextColor(primary);
    canvas.drawString(cfg.boardName, 12, 10);
    canvas.setTextDatum(TR_DATUM);
    if (night) {
        canvas.setTextColor(0xF59E0B);
        canvas.drawString("NIGHT DIM", W - 12, 10);
    } else {
        char sig[20];
        snprintf(sig, sizeof(sig), "ONLINE %ddBm", WiFi.RSSI());
        canvas.setTextColor(0x10B981);
        canvas.drawString(sig, W - 12, 10);
    }

    // Read local NTP clock
    struct tm ti;
    bool hasTime = getLocalClock(ti);
    char hmStr[8] = "--:--";
    char secStr[6] = "";
    char dateStr[32] = "SYNCING TIME...";
    if (hasTime) {
        bool blinkColon = ((millis() / 1000) % 2) == 0;
        snprintf(hmStr, sizeof(hmStr), "%02d%c%02d", ti.tm_hour, blinkColon ? ':' : ' ', ti.tm_min);
        snprintf(secStr, sizeof(secStr), ":%02d", ti.tm_sec);
        static const char* kDays[7] = { "SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT" };
        static const char* kMons[12] = { "JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC" };
        snprintf(dateStr, sizeof(dateStr), "%s  %02d %s %04d",
                 kDays[ti.tm_wday % 7], ti.tm_mday, kMons[ti.tm_mon % 12], ti.tm_year + 1900);
    }

    // Snapshot weather thread-safely
    WeatherData w;
    xSemaphoreTake(wxMtx, portMAX_DELAY);
    w = wx;
    xSemaphoreGive(wxMtx);

    if (!landscape) {
        // ---- PORTRAIT 240x320 SLEEK DESK CLOCK + WEATHER (zero overlap with 40px bottom dock!) ----
        canvas.setFont(&fonts::Font7);
        canvas.setTextSize(1);
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(night ? 0xBAE6FD : 0xFFFFFF);
        canvas.drawString(hmStr, W / 2 - 10, 62);

        canvas.setFont(&fonts::Font2);
        canvas.setTextDatum(BL_DATUM);
        canvas.setTextColor(primary);
        canvas.drawString(secStr, W - 36, 86);

        // Glowing divider + Date pill
        canvas.drawFastHLine(24, 100, W - 48, cardBdr);
        canvas.setFont(&fonts::Font2);
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(0x93C5FD);
        canvas.drawString(dateStr, W / 2, 118);

        // Hero Weather Glass Card (y=136..246, cleanly above 40px dock at y=280!)
        canvas.fillRoundRect(14, 136, W - 28, 110, 14, cardBg);
        canvas.drawRoundRect(14, 136, W - 28, 110, 14, cardBdr);
        if (w.valid) {
            drawWeatherVectorIcon(54, 190, w.wmoCode, night);
            char tempBuf[16];
            snprintf(tempBuf, sizeof(tempBuf), "%.1f", w.tempC);
            canvas.setFont(&fonts::Font4);
            canvas.setTextDatum(TL_DATUM);
            canvas.setTextColor(0xFFFFFF);
            canvas.drawString(tempBuf, 98, 152);
            int tw = canvas.textWidth(tempBuf);
            canvas.drawCircle(98 + tw + 6, 156, 3, primary);
            canvas.setFont(&fonts::Font2);
            canvas.setTextColor(primary);
            canvas.drawString("C", 98 + tw + 12, 154);

            canvas.setFont(&fonts::Font2);
            canvas.setTextColor(0xE2F4FF);
            canvas.drawString(wmoToLabel(w.wmoCode), 98, 188);

            char subBuf[40];
            snprintf(subBuf, sizeof(subBuf), "%s  |  RH %d%%", cfg.city, w.humidity);
            canvas.setFont(&fonts::Font0);
            canvas.setTextColor(0x94A3B8);
            canvas.drawString(subBuf, 98, 218);
        } else {
            canvas.setFont(&fonts::Font2);
            canvas.setTextDatum(MC_DATUM);
            canvas.setTextColor(0x64748B);
            canvas.drawString("Loading weather...", W / 2, 190);
        }

        // Subtle wake footer safely above dock (y=264)
        canvas.setFont(&fonts::Font0);
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(0x64748B);
        char foot[40];
        if (wakeWord.ready() && strcasecmp(cfg.wake, "off") != 0) {
            snprintf(foot, sizeof(foot), "Say \"%s\" or Tap Below", SatWakeWord::modelToLabel(wakeWord.model()));
        } else {
            snprintf(foot, sizeof(foot), "Tap Below for Robot / Menu");
        }
        canvas.drawString(foot, W / 2, 263);
    } else {
        // ---- LANDSCAPE 320x240 SLEEK DESK CLOCK + WEATHER (cleanly above 40px dock!) ----
        canvas.setFont(&fonts::Font7);
        canvas.setTextSize(1);
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(night ? 0xBAE6FD : 0xFFFFFF);
        canvas.drawString(hmStr, W / 2 - 14, 52);

        canvas.setFont(&fonts::Font2);
        canvas.setTextDatum(BL_DATUM);
        canvas.setTextColor(primary);
        canvas.drawString(secStr, W / 2 + 78, 76);

        canvas.setFont(&fonts::Font2);
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(0x93C5FD);
        canvas.drawString(dateStr, W / 2, 94);

        // Wide Weather Card (y=110..190)
        canvas.fillRoundRect(16, 110, W - 32, 80, 12, cardBg);
        canvas.drawRoundRect(16, 110, W - 32, 80, 12, cardBdr);
        if (w.valid) {
            drawWeatherVectorIcon(56, 150, w.wmoCode, night);
            char tempBuf[16];
            snprintf(tempBuf, sizeof(tempBuf), "%.1f", w.tempC);
            canvas.setFont(&fonts::Font4);
            canvas.setTextDatum(TL_DATUM);
            canvas.setTextColor(0xFFFFFF);
            canvas.drawString(tempBuf, 98, 124);
            int tw = canvas.textWidth(tempBuf);
            canvas.drawCircle(98 + tw + 6, 128, 3, primary);
            canvas.setFont(&fonts::Font2);
            canvas.setTextColor(primary);
            canvas.drawString("C", 98 + tw + 12, 126);

            canvas.setFont(&fonts::Font2);
            canvas.setTextColor(0xE2F4FF);
            canvas.drawString(wmoToLabel(w.wmoCode), 98, 158);

            canvas.setFont(&fonts::Font0);
            canvas.setTextDatum(TR_DATUM);
            canvas.setTextColor(0x94A3B8);
            canvas.drawString(cfg.city, W - 28, 132);
            char rhBuf[16];
            snprintf(rhBuf, sizeof(rhBuf), "RH %d%%", w.humidity);
            canvas.drawString(rhBuf, W - 28, 152);
        } else {
            canvas.setFont(&fonts::Font2);
            canvas.setTextDatum(MC_DATUM);
            canvas.setTextColor(0x64748B);
            canvas.drawString("Loading weather...", W / 2, 150);
        }
    }

    if (state == SatState::Idle || state == SatState::SearchingBk) {
        drawBottomNavTabs(W, H, 255);
    }
    canvas.setFont(&fonts::Font0);
    canvas.setTextSize(1);
    canvas.pushSprite(0, 0);
}

static void setThaiOrFallbackFont() {
    if (thaiFontOk) {
        canvas.setFont(&thaiFont);
        canvas.setTextSize(1);
    } else {
        canvas.setFont(&fonts::Font2);
        canvas.setTextSize(1);
    }
}

static void drawBottomNavTabs(int W, int H, uint8_t activeTab) {
    const int barH = 40;
    const int y0 = H - barH;
    const int tabCount = cfg.tuyaTouch ? 3 : 2;
    const int tw = W / tabCount;
    canvas.fillRect(0, y0, W, barH, 0x0821);
    canvas.drawFastHLine(0, y0, W, 0x1A6B);
    // 1-tap instant Robot Face | Main 2x2 Menu (Candlestick Chart, Clock, Lights, Robot) | Tuya House Lights
    const char* labelsTh[3] = { "หน้าหุ่น", "เมนู", "ไฟบ้าน" };
    const char* labelsEn[3] = { "ROBOT", "MENU", "LIGHTS" };
    setThaiOrFallbackFont();
    canvas.setTextDatum(MC_DATUM);
    for (int i = 0; i < tabCount; i++) {
        int x0 = i * tw;
        bool sel = (activeTab == (uint8_t)i);
        uint16_t accent = (i == 0) ? 0x07FF : (i == 1 ? 0xFD20 : 0x07E8);
        if (sel) {
            canvas.fillRoundRect(x0 + 4, y0 + 4, tw - 8, barH - 8, 8, 0x1169);
            canvas.drawRoundRect(x0 + 4, y0 + 4, tw - 8, barH - 8, 8, accent);
            canvas.setTextColor(accent);
        } else {
            canvas.fillRoundRect(x0 + 4, y0 + 4, tw - 8, barH - 8, 8, 0x0842);
            canvas.setTextColor(0xAD55);
        }
        canvas.drawString(thaiFontOk ? labelsTh[i] : labelsEn[i], x0 + tw / 2, y0 + barH / 2 + 1);
    }
    canvas.setFont(&fonts::Font0);
}

static void drawMenuHud(int W, int H, bool landscape) {
    const int barH = 40;
    const int availH = H - barH;
    canvas.fillScreen(0x0000);

    // Header
    canvas.fillRect(0, 0, W, 32, 0x0842);
    canvas.drawFastHLine(0, 32, W, 0x1A6B);
    setThaiOrFallbackFont();
    canvas.setTextDatum(MC_DATUM);
    canvas.setTextColor(0x07FF);
    canvas.drawString(thaiFontOk ? "เมนูหลัก BK" : "MAIN MENU", W / 2, 16);

    const int pad = 10;
    const int topY = 38;
    const int cellW = (W - pad * 3) / 2;
    const int cellH = (availH - topY - pad * 3) / 2;

    const char* titlesTh[4] = { "หน้าหุ่น AI", "กราฟทอง/หุ้น", "คุมไฟบ้าน", "นาฬิกา" };
    const char* titlesEn[4] = { "ROBOT AI", "CHARTS", "LIGHTS", "CLOCK" };
    const uint16_t accents[4] = { 0x07FF, 0xFD20, 0x07E8, 0x5DDF };
    const uint16_t bgs[4]     = { 0x08A4, 0x18A0, 0x0242, 0x08A5 };

    for (int i = 0; i < 4; i++) {
        int r = i / 2;
        int c = i % 2;
        int x = pad + c * (cellW + pad);
        int y = topY + pad + r * (cellH + pad);
        int cx = x + cellW / 2;
        int cy = y + cellH / 2 - 12;

        canvas.fillRoundRect(x, y, cellW, cellH, 12, bgs[i]);
        canvas.drawRoundRect(x, y, cellW, cellH, 12, accents[i]);
        canvas.drawRoundRect(x + 1, y + 1, cellW - 2, cellH - 2, 11, accents[i]);

        // Crisp Vector Icons for each menu card
        if (i == 0) { // AI Robot icon
            canvas.drawRoundRect(cx - 15, cy - 13, 30, 24, 6, accents[i]);
            canvas.fillCircle(cx - 6, cy - 3, 3, accents[i]);
            canvas.fillCircle(cx + 6, cy - 3, 3, accents[i]);
            canvas.drawFastHLine(cx - 6, cy + 5, 12, accents[i]);
        } else if (i == 1) { // Real Candlestick icon
            canvas.drawFastVLine(cx - 11, cy - 6, 18, 0xF8A8);
            canvas.fillRect(cx - 14, cy - 2, 7, 10, 0xF8A8);
            canvas.drawFastVLine(cx, cy - 10, 20, 0x07E8);
            canvas.fillRect(cx - 3, cy - 6, 7, 11, 0x07E8);
            canvas.drawFastVLine(cx + 11, cy - 14, 18, 0x07E8);
            canvas.fillRect(cx + 8, cy - 10, 7, 10, 0x07E8);
        } else if (i == 2) { // Lightbulb icon
            canvas.drawCircle(cx, cy - 3, 12, accents[i]);
            canvas.fillRect(cx - 5, cy + 9, 10, 6, accents[i]);
            canvas.drawFastHLine(cx - 4, cy + 17, 8, accents[i]);
        } else { // Clock icon
            canvas.drawCircle(cx, cy, 15, accents[i]);
            canvas.drawLine(cx, cy, cx, cy - 9, accents[i]);
            canvas.drawLine(cx, cy, cx + 8, cy + 3, accents[i]);
            canvas.fillCircle(cx, cy, 2, 0xFFFF);
        }

        setThaiOrFallbackFont();
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(0xFFFF);
        canvas.drawString(thaiFontOk ? titlesTh[i] : titlesEn[i], cx, y + cellH - 18);
    }

    drawBottomNavTabs(W, H, 1);
    canvas.setFont(&fonts::Font0);
    canvas.pushSprite(0, 0);
}

static void drawMarketHud(int W, int H, bool landscape, bool showTabs) {
    const int barH = showTabs ? 40 : 0;
    const int availH = H - barH;
    canvas.fillScreen(0x0000);

    MarketItem itemsCopy[6];
    int cnt = 0;
    int idx = 0;
    xSemaphoreTake(wxMtx, portMAX_DELAY);
    cnt = marketCount;
    idx = (cnt > 0) ? (marketIdx % cnt) : 0;
    for (int i = 0; i < cnt; i++) itemsCopy[i] = marketItems[i];
    xSemaphoreGive(wxMtx);

    if (cnt <= 0) {
        setThaiOrFallbackFont();
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(0xFD20);
        canvas.drawString(thaiFontOk ? "ทองคำ & ตลาดหุ้น" : "GOLD & STOCKS", W / 2, availH / 2 - 14);
        canvas.setFont(&fonts::Font0);
        canvas.setTextSize(1);
        canvas.setTextColor(0x94B2);
        canvas.drawString("Syncing from BK Phone :8080...", W / 2, availH / 2 + 16);
        if (showTabs) drawBottomNavTabs(W, H, 1);
        canvas.pushSprite(0, 0);
        return;
    }

    const MarketItem& cur = itemsCopy[idx];
    const bool up = (cur.chg >= 0.0f);
    const uint16_t lineCol = up ? 0x07E8 : 0xF8A8;
    const bool isGold = (strstr(cur.sym, "GOLD") != nullptr);
    const uint16_t hdrCol = isGold ? 0xFD20 : 0x07FF;

    // Header Row 1: Asset Name + % Change
    if (isGold && thaiFontOk) {
        setThaiOrFallbackFont();
        canvas.setTextDatum(TL_DATUM);
        canvas.setTextColor(hdrCol);
        canvas.drawString("ทองคำ 96.5%", 8, 2);
    } else {
        canvas.setFont(&fonts::Font0);
        canvas.setTextDatum(TL_DATUM);
        canvas.setTextSize(2);
        canvas.setTextColor(hdrCol);
        canvas.drawString(cur.sym, 8, 6);
    }

    char chgBuf[18];
    snprintf(chgBuf, sizeof(chgBuf), "%+.2f%%", cur.chg);
    canvas.setFont(&fonts::Font0);
    canvas.setTextDatum(TR_DATUM);
    canvas.setTextSize(2);
    canvas.setTextColor(lineCol);
    canvas.drawString(chgBuf, W - 8, 6);

    // Header Row 2: Live Price + Sub Info
    canvas.setTextDatum(TL_DATUM);
    canvas.setTextSize(2);
    canvas.setTextColor(0xFFFF);
    canvas.drawString(cur.price, 8, 29);

    canvas.setTextDatum(TR_DATUM);
    canvas.setTextSize(1);
    canvas.setTextColor(0x94B2);
    canvas.drawString(cur.sub, W - 8, 35);

    // Real Financial Candlestick Chart Box + Right Y-Axis Price Scale!
    const int axisW = 50;
    const int gx = 6;
    const int gy = 52;
    const int gw = W - gx - axisW - 6;
    const int gh = availH - gy - 34;
    canvas.fillRoundRect(gx, gy, gw, gh, 6, 0x040A);
    canvas.drawRoundRect(gx, gy, gw, gh, 6, 0x1A6B);

    const int padX = 5;
    const int padY = 8;
    const int plotW = gw - padX * 2;
    const int plotH = gh - padY * 2;

    // Dotted horizontal reference grid (High / Mid / Low)
    for (int g = 0; g <= 2; g++) {
        int yy = gy + padY + (plotH * g) / 2;
        for (int xx = gx + 4; xx < gx + gw - 4; xx += 6) {
            canvas.drawPixel(xx, yy, 0x2146);
        }
    }

    // Dashed Amber Previous-Close Reference Baseline (so user immediately sees above/below yesterday's close!)
    if (cur.prevY >= 0 && cur.prevY <= 100) {
        int py = gy + padY + plotH - (plotH * (int)cur.prevY) / 100;
        for (int xx = gx + 3; xx < gx + gw - 3; xx += 8) {
            canvas.drawFastHLine(xx, py, 4, 0xFD20);
        }
        // Small amber tick pointing into Y-axis
        canvas.fillTriangle(gx + gw + 1, py, gx + gw + 5, py - 3, gx + gw + 5, py + 3, 0xFD20);
    }

    // Render Real Green/Red OHLC Candlesticks (with upper/lower shadow wicks + solid body!)
    if (cur.candleCount >= 2) {
        const int n = cur.candleCount;
        const int slotW = max(4, plotW / n);
        const int bodyW = constrain(slotW - 3, 3, 9);
        for (int i = 0; i < n; i++) {
            int o = cur.ohlc[i][0];
            int h = cur.ohlc[i][1];
            int l = cur.ohlc[i][2];
            int c = cur.ohlc[i][3];
            bool bull = (c >= o);
            uint16_t col = bull ? 0x07E8 : 0xF8A8;

            int cx = gx + padX + (plotW * i) / n + slotW / 2;
            int yH = gy + padY + plotH - (plotH * h) / 100;
            int yL = gy + padY + plotH - (plotH * l) / 100;
            int yO = gy + padY + plotH - (plotH * o) / 100;
            int yC = gy + padY + plotH - (plotH * c) / 100;

            // High-Low shadow wick
            canvas.drawFastVLine(cx, yH, max(1, yL - yH + 1), col);
            // Open-Close body
            int top = min(yO, yC);
            int bh  = max(2, abs(yC - yO));
            canvas.fillRect(cx - bodyW / 2, top, bodyW, bh, col);
        }
    } else if (cur.ptCount >= 2) {
        // Fallback line chart if phone server hasn't been upgraded yet
        int prevX = 0, prevY = 0;
        for (int i = 0; i < cur.ptCount; i++) {
            int px = gx + padX + (plotW * i) / (cur.ptCount - 1);
            int py = gy + padY + plotH - (plotH * (int)cur.pts[i]) / 100;
            if (i > 0) {
                canvas.drawLine(prevX, prevY, px, py, lineCol);
                canvas.drawLine(prevX, prevY + 1, px, py + 1, lineCol);
            }
            prevX = px;
            prevY = py;
        }
        canvas.fillCircle(prevX, prevY, 3, 0xFFFF);
    }

    // Right Y-Axis Real Price Scale (High / Mid / Low)
    canvas.setFont(&fonts::Font0);
    canvas.setTextSize(1);
    canvas.setTextDatum(MR_DATUM);
    if (cur.hiStr[0]) {
        canvas.setTextColor(0x07E8);
        canvas.drawString(cur.hiStr, W - 4, gy + padY);
    }
    if (cur.midStr[0]) {
        canvas.setTextColor(0xAD55);
        canvas.drawString(cur.midStr, W - 4, gy + padY + plotH / 2);
    }
    if (cur.loStr[0]) {
        canvas.setTextColor(0xF8A8);
        canvas.drawString(cur.loStr, W - 4, gy + padY + plotH);
    }

    // Bottom X-Axis Time Range (Start Date · 5D 1H · Now)
    const int axY = gy + gh + 5;
    canvas.setTextDatum(TL_DATUM);
    canvas.setTextColor(0x94B2);
    canvas.drawString(cur.t0[0] ? cur.t0 : "5D", gx + 2, axY);
    canvas.setTextDatum(TC_DATUM);
    canvas.setTextColor(0x64748B);
    canvas.drawString("5D 1H", gx + gw / 2, axY);
    canvas.setTextDatum(TR_DATUM);
    canvas.setTextColor(0x07FF);
    canvas.drawString(cur.t1[0] ? cur.t1 : "Now", gx + gw - 2, axY);

    // Bottom Comparison Strip: Prev Close + Tap Next Counter
    const int stY = axY + 13;
    canvas.setTextDatum(TL_DATUM);
    if (cur.prevStr[0]) {
        char pBuf[28];
        snprintf(pBuf, sizeof(pBuf), "Prev:%s", cur.prevStr);
        canvas.setTextColor(0xFD20);
        canvas.drawString(pBuf, gx + 2, stY);
    } else if (cnt > 1) {
        const MarketItem& nxt = itemsCopy[(idx + 1) % cnt];
        char nxtBuf[28];
        snprintf(nxtBuf, sizeof(nxtBuf), "Next:%s", nxt.sym);
        canvas.setTextColor(0x94B2);
        canvas.drawString(nxtBuf, gx + 2, stY);
    }
    char cntBuf[24];
    snprintf(cntBuf, sizeof(cntBuf), "Tap next (%d/%d)", idx + 1, cnt);
    canvas.setTextDatum(TR_DATUM);
    canvas.setTextColor(0x94B2);
    canvas.drawString(cntBuf, W - 6, stY);

    if (showTabs) drawBottomNavTabs(W, H, 1);
    canvas.pushSprite(0, 0);
}

static void drawTuyaHud(int W, int H, bool landscape) {
    const int barH = 40;
    const int availH = H - barH;
    canvas.fillScreen(0x0000);

    TuyaTile tilesCopy[6];
    int cnt = 0;
    xSemaphoreTake(wxMtx, portMAX_DELAY);
    cnt = tuyaCount;
    for (int i = 0; i < cnt; i++) tilesCopy[i] = tuyaTiles[i];
    xSemaphoreGive(wxMtx);

    // Header
    canvas.fillRect(0, 0, W, 34, 0x0842);
    canvas.drawFastHLine(0, 34, W, 0x1A6B);
    setThaiOrFallbackFont();
    canvas.setTextDatum(MC_DATUM);
    canvas.setTextColor(0x07E8);
    canvas.drawString(thaiFontOk ? "ควบคุมไฟบ้าน Tuya" : "TUYA SWITCHES", W / 2, 17);

    if (cnt <= 0) {
        setThaiOrFallbackFont();
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(0x94B2);
        canvas.drawString(thaiFontOk ? "กำลังซิงก์สวิตช์ไฟ..." : "Syncing Tuya...", W / 2, availH / 2);
        drawBottomNavTabs(W, H, 2);
        canvas.pushSprite(0, 0);
        return;
    }

    // Clean full-width spacious toggle rows (super easy to read & tap in Thai!)
    const int maxRows = min(cnt, landscape ? 3 : 4);
    const int topY = 42;
    const int pad = 8;
    const int rowH = min(56, (availH - topY - pad * (maxRows + 1)) / max(1, maxRows));

    for (int i = 0; i < maxRows; i++) {
        int x = pad;
        int y = topY + pad + i * (rowH + pad);
        int rw = W - pad * 2;
        bool on = tilesCopy[i].on;
        uint16_t bg = on ? 0x0326 : 0x0842;
        uint16_t bd = on ? 0x07E8 : 0x2968;
        canvas.fillRoundRect(x, y, rw, rowH, 10, bg);
        canvas.drawRoundRect(x, y, rw, rowH, 10, bd);

        // Status indicator dot
        canvas.fillCircle(x + 18, y + rowH / 2, 6, on ? 0x07E8 : 0x4A69);

        // Crisp Thai switch name
        setThaiOrFallbackFont();
        canvas.setTextDatum(ML_DATUM);
        canvas.setTextColor(0xFFFF);
        canvas.drawString(tilesCopy[i].name, x + 32, y + rowH / 2);

        // ON / OFF pill on right
        const int pillW = 54;
        const int pillH = rowH - 14;
        const int px = x + rw - pillW - 8;
        const int py = y + 7;
        canvas.fillRoundRect(px, py, pillW, pillH, 8, on ? 0x07E8 : 0x18E4);
        setThaiOrFallbackFont();
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(on ? 0x0000 : 0xAD55);
        canvas.drawString(thaiFontOk ? (on ? "เปิด" : "ปิด") : (on ? "ON" : "OFF"), px + pillW / 2, py + pillH / 2);
    }

    drawBottomNavTabs(W, H, 2);
    canvas.setFont(&fonts::Font0);
    canvas.pushSprite(0, 0);
}

// ---- Adaptive Portrait (240x320) & Landscape (320x240) Classic Mode Renderer ----
static void drawClassicHud() {
    if (otaInProgress) return;
    static uint32_t lastDrawMs = 0;
    uint32_t now = millis();
    const bool screensaver = forceClockScreen || isScreensaverActive();
    uint32_t minGap = (screensaver || uiPage != 0) ? 350 : ((state == SatState::Speaking) ? 90 : 55);
    if (!forceHudRedraw && now - lastDrawMs < minGap) return;
    forceHudRedraw = false;
    lastDrawMs = now;

    const int W = canvas.width();
    const int H = canvas.height();
    const bool landscape = (W > H);
    canvas.fillScreen(0x0000);

    // Dedicated Menu & Interactive Tabs when not actively talking/speaking
    const bool navReady = (state == SatState::Idle || state == SatState::SearchingBk);
    if (navReady && uiPage == 3) {
        drawMenuHud(W, H, landscape);
        return;
    }
    if (navReady && uiPage == 1) {
        drawMarketHud(W, H, landscape, true);
        return;
    }
    if (navReady && uiPage == 2 && cfg.tuyaTouch) {
        drawTuyaHud(W, H, landscape);
        return;
    }

    if (screensaver) {
        bool showChart = !forceClockScreen &&
            ((cfg.screenMode == 1) || (cfg.screenMode == 2 && ((now / 15000UL) & 1) == 1 && marketCount > 0));
        if (showChart) {
            drawMarketHud(W, H, landscape, true);
        } else {
            drawClockWeatherHud(W, H, landscape);
        }
        return;
    }

    const float t = now / 1000.0f;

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

    // Status accent & clean TALK button labels (no bottom sub-text!)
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
    const char* btnLabel = "TALK";
    if (state == SatState::SetupAp) {
        btnFill = 0x2A1B04; btnLabel = "SETUP";
    } else if (state == SatState::Talking) {
        btnFill = 0x064E3B; btnBorder = 0x10B981; btnLabel = "LISTENING";
    } else if (state == SatState::Speaking) {
        btnFill = 0x3B0764; btnBorder = 0xC084FC; btnLabel = "SPEAKING";
    } else if (state == SatState::Idle) {
        btnFill = 0x082F49; btnBorder = 0x00E5FF; btnLabel = "TALK";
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
    canvas.setFont(&fonts::Font0);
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
        // ---- PORTRAIT 240x320 (cleanly above 40px bottom dock!) ----
        if (fb && W >= lineart::kW && H >= 24 + lineart::kH) {
            int ox = (W - lineart::kW) / 2;
            lineart::compose(kLineArt565, fb + 24 * W + ox, W, p);
        }
        canvas.setTextDatum(TC_DATUM);
        canvas.setTextColor(0xE2F4FF);
        canvas.drawString(line1, W / 2, 195);
        canvas.setTextColor(0x64748B);
        canvas.drawString(line2, W / 2, 208);

        // Clean TALK button safely above bottom dock (y=224..270, dock starts at y=280!)
        canvas.fillRoundRect(20, 224, W - 40, 46, 14, btnFill);
        canvas.drawRoundRect(20, 224, W - 40, 46, 14, btnBorder);
        canvas.drawRoundRect(21, 225, W - 42, 44, 13, btnBorder);
        canvas.setFont(&fonts::Font4);
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(0xFFFFFF);
        canvas.drawString(btnLabel, W / 2, 248);
    } else {
        // ---- LANDSCAPE 320x240 (cleanly above 40px bottom dock!) ----
        if (fb && W >= lineart::kW + 4 && H >= 26 + lineart::kH) {
            lineart::compose(kLineArt565, fb + 26 * W + 4, W, p);
        }
        const int rx = 204;
        const int rw = W - rx - 8;
        const int rcx = rx + rw / 2;
        canvas.setTextDatum(TC_DATUM);
        canvas.setTextColor(0xE2F4FF);
        canvas.drawString(line1, rcx, 32);
        canvas.setTextColor(0x64748B);
        canvas.drawString(WiFi.localIP().toString().c_str(), rcx, 48);
        char rssiBuf[24];
        snprintf(rssiBuf, sizeof(rssiBuf), "WiFi %ddBm | %u%%", WiFi.RSSI(), cfg.volume);
        canvas.drawString(rssiBuf, rcx, 62);

        // Clean TALK button safely above bottom dock (y=86..188, dock starts at y=200!)
        canvas.fillRoundRect(rx, 86, rw, 102, 14, btnFill);
        canvas.drawRoundRect(rx, 86, rw, 102, 14, btnBorder);
        canvas.drawRoundRect(rx + 1, 87, rw - 2, 100, 13, btnBorder);
        canvas.setFont(&fonts::Font2);
        canvas.setTextDatum(MC_DATUM);
        canvas.setTextColor(0xFFFFFF);
        canvas.drawString(btnLabel, rcx, 137);
    }

    if (state == SatState::Idle || state == SatState::SearchingBk) {
        drawBottomNavTabs(W, H, 0);
    }
    canvas.setFont(&fonts::Font0);
    canvas.setTextSize(1);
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

    i2cMtx = xSemaphoreCreateMutex();
    udpMtx = xSemaphoreCreateMutex();
    wxMtx  = xSemaphoreCreateMutex();
    Wire.begin(kPinI2cSda, kPinI2cScl, 400000);
    initTouchFt6336();

    loadConfig();
    lastActivityMs = millis();
    lcd.init();
    thaiFontData.set(ThaiFont20, ThaiFont20_size);
    thaiFontOk = thaiFont.loadFont(&thaiFontData);
    applyDisplayConfig();
    Serial.printf("[LCD] ILI9341 SPI2 initialized! ThaiFont=%d\n", thaiFontOk ? 1 : 0);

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
        setupWebServer();
    } else {
        state = SatState::ConnectingWifi;
        WiFi.persistent(false);
        WiFi.mode(WIFI_STA);
        WiFi.setSleep(false);   // CRITICAL: disable Wi-Fi modem sleep so 24kHz UDP audio never stutters!
        WiFi.setAutoReconnect(true);
        WiFi.setScanMethod(WIFI_ALL_CHANNEL_SCAN);      // Scan ALL channels across every Mesh node!
        WiFi.setSortMethod(WIFI_CONNECT_AP_BY_SIGNAL);  // Prefer strongest RSSI (closest Mesh AP)!
        int n = WiFi.scanNetworks(false, false, false, 250);
        int bestIdx = -1;
        int bestRssi = -999;
        for (int i = 0; i < n; i++) {
            if (WiFi.SSID(i) == cfg.ssid && WiFi.RSSI(i) > bestRssi) {
                bestRssi = WiFi.RSSI(i);
                bestIdx = i;
            }
        }
        if (bestIdx >= 0) {
            uint8_t bssid[6];
            memcpy(bssid, WiFi.BSSID(bestIdx), 6);
            int32_t ch = WiFi.channel(bestIdx);
            Serial.printf("[WiFi] Mesh strongest AP: %s ch=%d rssi=%d BSSID=%s\n",
                          cfg.ssid, (int)ch, bestRssi, WiFi.BSSIDstr(bestIdx).c_str());
            WiFi.scanDelete();
            WiFi.begin(cfg.ssid, cfg.pass, ch, bssid, true);
        } else {
            WiFi.scanDelete();
            WiFi.begin(cfg.ssid, cfg.pass);
            Serial.printf("[WiFi] Connecting to %s...\n", cfg.ssid);
        }
    }

    udp.begin(kSatPort);
    xTaskCreatePinnedToCore(udpRxTask,   "udprx", 4096, nullptr, 7, nullptr, 0);
    xTaskCreatePinnedToCore(spkTask,     "spk",   6144, nullptr, 6, nullptr, 0);
    xTaskCreatePinnedToCore(webTask,     "http",  8192, nullptr, 3, nullptr, 0);
    xTaskCreatePinnedToCore(micTask,     "mic",   6144, nullptr, 5, nullptr, 1);
    xTaskCreatePinnedToCore(weatherTask, "wx",    6144, nullptr, 1, nullptr, 1);
    drawClassicHud();
}

void loop() {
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

    static bool everWifiConnected = false;
    static bool wasWifiConnected = false;
    static uint32_t lastWifiRetryMs = 0;
    const bool wifiNow = (WiFi.status() == WL_CONNECTED);

    if (wifiNow && !wasWifiConnected) {
        everWifiConnected = true;
        xSemaphoreTake(udpMtx, portMAX_DELAY);
        udp.stop();
        udp.begin(kSatPort);
        xSemaphoreGive(udpMtx);
        if (state == SatState::ConnectingWifi) state = SatState::SearchingBk;
        lastActivityMs = now;
        if (cfg.host[0] != '\0') {
            mainIp.fromString(cfg.host);
            lastGoodMainIp = mainIp;
        }
        if (!webStarted) setupWebServer();
        if (!ntpStarted) {
            ntpStarted = true;
            configTime(7 * 3600, 0, "pool.ntp.org", "time.google.com", "time.nist.gov");
        }
        weatherRefreshNow = true;
        Serial.printf("[WiFi] Connected! IP=%s\n", WiFi.localIP().toString().c_str());
    } else if (!wifiNow && wasWifiConnected) {
        Serial.println("[WiFi] Disconnected — auto-reconnecting...");
        mainIp = IPAddress(0, 0, 0, 0);
        micStreaming = false;
        if (state != SatState::SetupAp) state = SatState::ConnectingWifi;
        lastWifiRetryMs = now;
    } else if (!wifiNow && state != SatState::SetupAp) {
        if (!everWifiConnected && now > 18000) {
            state = SatState::SetupAp;
            WiFi.mode(WIFI_AP_STA);
            WiFi.softAP("BK-ES3C28P-Setup");
            if (!webStarted) setupWebServer();
        } else if (everWifiConnected && (int32_t)(now - lastWifiRetryMs) > 8000) {
            lastWifiRetryMs = now;
            Serial.println("[WiFi] Retry reconnect...");
            WiFi.reconnect();
        }
    }
    wasWifiConnected = wifiNow;

    static uint32_t lastHelloMs = 0, lastPingMs = 0;
    if (wifiNow) {
        now = millis();
        const bool linkTimedOut = (mainIp == IPAddress(0, 0, 0, 0)) || ((int32_t)(now - lastMainSeenMs) > 25000);
        if (linkTimedOut) {
            if ((int32_t)(now - lastHelloMs) > 2000) {
                lastHelloMs = now;
                char tag[40];
                snprintf(tag, sizeof(tag), "%s|v%s", cfg.boardName, kFwVersion);
                // ส่งทั้ง Unicast (ทะลุ Android Doze/HyperOS) และ Broadcast (เผื่อ IP มือถือเปลี่ยน)
                IPAddress unicastIp(0, 0, 0, 0);
                if (cfg.host[0] != '\0') unicastIp.fromString(cfg.host);
                else if (lastGoodMainIp != IPAddress(0, 0, 0, 0)) unicastIp = lastGoodMainIp;
                if (unicastIp != IPAddress(0, 0, 0, 0)) {
                    sendUdp(unicastIp, MSG_HELLO, tag, strlen(tag));
                    delay(12);
                }
                sendUdp(IPAddress(255, 255, 255, 255), MSG_HELLO, tag, strlen(tag));
                if (state != SatState::Talking && state != SatState::Speaking) state = SatState::SearchingBk;
            }
        } else if ((int32_t)(now - lastPingMs) > 4000) {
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
        lastActivityMs = now;
        updateDynamicBrightness(true);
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

    // Follow-up Conversation Mode: auto-listen after AI finishes speaking!
    if (followUpTriggerAtMs != 0 && (int32_t)(now - followUpTriggerAtMs) >= 0) {
        followUpTriggerAtMs = 0;
        if (state == SatState::Idle && !micStreaming && !paActive && mainIp != IPAddress(0, 0, 0, 0) && cfg.followUpSec > 0) {
            Serial.printf("[SAT] Follow-up listening (%us)...\n", (unsigned)cfg.followUpSec);
            startTalking(false, true);
        }
    }

    // Mesh Auto-Roam: while Idle, if RSSI stays weak (< -76 dBm) for 2 minutes, scan & switch to closer Mesh AP!
    static uint32_t weakRssiSinceMs = 0;
    static uint32_t lastRoamCheckMs = 0;
    if (cfg.meshRoam && wifiNow && state == SatState::Idle && !micStreaming && !paActive) {
        int curRssi = WiFi.RSSI();
        if (curRssi < -76 && curRssi > -120) {
            if (weakRssiSinceMs == 0) weakRssiSinceMs = now;
            if ((int32_t)(now - weakRssiSinceMs) > 120000 && (int32_t)(now - lastRoamCheckMs) > 120000) {
                lastRoamCheckMs = now;
                weakRssiSinceMs = 0;
                int n = WiFi.scanNetworks(false, false, false, 200);
                int bestIdx = -1, bestRssi = curRssi;
                for (int i = 0; i < n; i++) {
                    if (WiFi.SSID(i) == cfg.ssid && WiFi.RSSI(i) > bestRssi) {
                        bestRssi = WiFi.RSSI(i);
                        bestIdx = i;
                    }
                }
                if (bestIdx >= 0 && bestRssi >= curRssi + 12) {
                    uint8_t bssid[6];
                    memcpy(bssid, WiFi.BSSID(bestIdx), 6);
                    int32_t ch = WiFi.channel(bestIdx);
                    Serial.printf("[WiFi] Mesh Auto-Roam: %d -> %d dBm (%s)\n",
                                  curRssi, bestRssi, WiFi.BSSIDstr(bestIdx).c_str());
                    WiFi.scanDelete();
                    WiFi.disconnect(false);
                    WiFi.begin(cfg.ssid, cfg.pass, ch, bssid, true);
                } else {
                    WiFi.scanDelete();
                }
            }
        } else {
            weakRssiSinceMs = 0;
        }
    } else {
        weakRssiSinceMs = 0;
    }

    // Physical BOOT Button (short press = Talk/Stop, 5s hold = Reset Wi-Fi) + 2.8" Interactive Touch
    static bool prevTouch = false, prevBtn = false;
    static uint32_t btnDownMs = 0;
    bool btn = (digitalRead(kPinBootBtn) == LOW);
    int tx = 0, ty = 0;
    bool touch = readTouchPoint(tx, ty);

    if (btn && !prevBtn) btnDownMs = now;
    if (btn && now - btnDownMs > 5000) {
        cfg.ssid[0] = '\0';
        saveConfig();
        ESP.restart();
    }

    const bool touchEdge = (touch && !prevTouch) && (now - lastTapMs > 300);
    const bool bootEdge  = (!btn && prevBtn && now - btnDownMs < 2000) && (now - lastTapMs > 400);

    if (touchEdge) {
        lastTapMs = now;
        lastActivityMs = now;
        forceHudRedraw = true;
        updateDynamicBrightness(true);
        const int W = canvas.width();
        const int H = canvas.height();
        const int tabCount = cfg.tuyaTouch ? 3 : 2;
        Serial.printf("[Touch] screen(%d,%d) page=%u rot=%u\n", tx, ty, (unsigned)uiPage, (unsigned)cfg.rotation);

        const bool navReady = (state == SatState::Idle || state == SatState::SearchingBk);
        if (navReady && ty >= H - 46) {
            // Big Bottom Dock: หน้าหุ่น (tab 0 -> Robot Face) | เมนู (tab 1 -> 2x2 Menu) | ไฟบ้าน (tab 2 -> Tuya)
            forceClockScreen = false;
            int tabIdx = constrain((tx * tabCount) / max(1, W), 0, tabCount - 1);
            if (tabIdx == 0) {
                uiPage = 0; // Instant 1-tap to Robot Face!
            } else if (tabIdx == 1) {
                uiPage = (uiPage == 3) ? 0 : 3; // Toggle 2x2 Big Icon Menu!
            } else {
                uiPage = 2;
                tuyaRefreshNow = true;
            }
        } else if (navReady && uiPage == 3) {
            // 2x2 Big Icon Menu hit test!
            const int topY = 38;
            if (ty >= topY && ty < H - 40) {
                int col = (tx < W / 2) ? 0 : 1;
                int row = (ty < topY + (H - 40 - topY) / 2) ? 0 : 1;
                int card = row * 2 + col;
                if (card == 0) {        // Robot Face AI
                    forceClockScreen = false;
                    uiPage = 0;
                } else if (card == 1) { // Real Candlestick Gold & Stock Charts
                    forceClockScreen = false;
                    uiPage = 1;
                    marketRefreshNow = true;
                } else if (card == 2) { // Tuya Smart Home
                    forceClockScreen = false;
                    uiPage = 2;
                    tuyaRefreshNow = true;
                } else {                // Clock + Weather
                    uiPage = 0;
                    forceClockScreen = true;
                }
            }
        } else if (navReady && uiPage == 1) {
            // Tap chart body -> cycle to next Gold/Stock/Crypto candlestick chart!
            if (marketCount > 0) marketIdx = (marketIdx + 1) % marketCount;
            marketRefreshNow = true;
        } else if (navReady && uiPage == 2 && cfg.tuyaTouch) {
            // Tap full-width Thai Tuya switch row -> toggle house light!
            const bool landscape = (W > H);
            const int maxRows = min((int)tuyaCount, landscape ? 3 : 4);
            if (maxRows > 0 && ty >= 42 && ty < H - 40) {
                const int availH = H - 40;
                const int pad = 8;
                const int rowH = min(56, (availH - 42 - pad * (maxRows + 1)) / max(1, maxRows));
                int idx = (ty - (42 + pad)) / max(1, rowH + pad);
                if (idx >= 0 && idx < maxRows) {
                    xSemaphoreTake(wxMtx, portMAX_DELAY);
                    tuyaTiles[idx].on = !tuyaTiles[idx].on; // instant green/off feedback
                    xSemaphoreGive(wxMtx);
                    pendingTuyaToggle = idx;
                }
            } else {
                tuyaRefreshNow = true;
            }
        } else if (forceClockScreen || isScreensaverActive()) {
            // First tap on clock body -> wake cleanly to AI Robot face!
            forceClockScreen = false;
            uiPage = 0;
            Serial.println("[Touch] Woke from Clock Screensaver");
        } else if (mainIp != IPAddress(0, 0, 0, 0)) {
            if (micStreaming) stopTalking();
            else if (state == SatState::Speaking) {
                spkRing.clear();
                sendCtrl(CTRL_INTERRUPT);
                state = SatState::Idle;
            } else {
                startTalking(true);
            }
        }
    } else if (bootEdge) {
        lastTapMs = now;
        lastActivityMs = now;
        forceHudRedraw = true;
        updateDynamicBrightness(true);
        if (mainIp != IPAddress(0, 0, 0, 0)) {
            if (micStreaming) stopTalking();
            else if (state == SatState::Speaking) {
                spkRing.clear();
                sendCtrl(CTRL_INTERRUPT);
                state = SatState::Idle;
            } else {
                startTalking(true);
            }
        }
    }
    prevBtn = btn;
    prevTouch = touch;

    updateDynamicBrightness();
    drawClassicHud();
    delay(8);
}
