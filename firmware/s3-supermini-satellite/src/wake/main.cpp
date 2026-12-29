/**
 * JAVIT Satellite v0.3.0 (Wake Word + Push-to-Talk)
 * บอร์ด: ESP32-S3 Super Mini (ESP32-S3FH4R2: Flash 4MB + PSRAM 2MB)
 *
 * ใช้งานได้ทั้ง 2 แบบในเครื่องเดียว:
 *  1. เรียกคำปลุก ("Hi ESP" / "Jarvis" / "Alexa") -> มีเสียงติ๊ง -> พูดได้เลย -> หยุดพูด 1.4 วิ จะส่งให้ AI ตอบอัตโนมัติ
 *  2. กดปุ่มค้าง (Push-to-Talk) -> พูด -> ปล่อยปุ่ม -> AI ตอบ (กดขณะ AI พูดเพื่อขัดจังหวะได้ทันที)
 */
#include <Arduino.h>
#include <ESP_I2S.h>
#include <Preferences.h>
#include <WiFi.h>
#include <WiFiUdp.h>
#include <freertos/FreeRTOS.h>
#include <freertos/semphr.h>
#include <freertos/task.h>
#include <math.h>

#include "SatOled.h"
#include "SatWakeWord.h"
#include "SatWebUi.h"
#include "SatelliteProtocol.h"
#include "pins.h"

using namespace satproto;

// ---- ค่าคงที่ด้านเสียง & VAD ----
constexpr int      kMicShift         = 14;         // 32-bit -> 16-bit (ปรับได้ 12..16)
constexpr size_t   kSpkRingBytes     = 960000;     // 20 วินาที @ 24kHz 16-bit ใน PSRAM (กันประโยคยาวล้นบัฟเฟอร์)
constexpr size_t   kSpkPrebufBytes   = 9600;       // 200ms jitter buffer (กันเสียงกระตุก/ขาดคำ)
constexpr uint32_t kSpkTailMs        = 750;        // รอช่วงเว้นวรรคของ AI ได้นานขึ้นก่อนปิดแอมป์
constexpr uint32_t kHelloIntervalMs  = 2000;
constexpr uint32_t kPingIntervalMs   = 3000;
constexpr uint32_t kLinkTimeoutMs    = 25000;      // 25 วินาที (รองรับ Android/HyperOS Wi-Fi sleep ไม่หลุดง่าย)

// Auto-VAD หลังเรียกคำปลุก (จบประโยคอัตโนมัติเมื่อเงียบ)
constexpr uint32_t kWakeSilenceEndMs = 1400;       // เงียบหลังพูดครบ 1.4 วิ -> ส่งจบประโยค
constexpr uint32_t kWakeNoSpeechMs   = 5000;       // เรียกคำปลุกแล้วไม่พูดเลยเกิน 5 วิ -> ยกเลิก
constexpr uint32_t kWakeMaxTalkMs    = 15000;      // พูดต่อเนื่องสูงสุด 15 วิต่อรอบ
constexpr float    kVadMinRms        = 420.0f;     // เกณฑ์ขั้นต่ำของเสียงพูด (16-bit PCM)
constexpr float    kVadNoiseMult     = 2.6f;       // ต้องดังกว่าเสียงพื้นหลังกี่เท่า

enum class State : uint8_t {
    SetupAp,
    ConnectingWifi,
    SearchingMain,
    Idle,
    TalkingPtt,
    TalkingWake,
    Speaking,
};

struct SpkRing {
    uint8_t* buf = nullptr;
    size_t cap = 0, head = 0, tail = 0;
    volatile size_t count = 0;
    SemaphoreHandle_t mtx = nullptr;

    bool init(size_t capacity) {
        buf = (uint8_t*)ps_malloc(capacity);
        if (!buf && capacity > 480000) {
            capacity = 480000;
            buf = (uint8_t*)ps_malloc(capacity);
        }
        if (!buf) buf = (uint8_t*)malloc(capacity);
        if (!buf) return false;
        cap = capacity;
        mtx = xSemaphoreCreateMutex();
        return mtx != nullptr;
    }

    size_t write(const uint8_t* src, size_t len) {
        if (!buf || !mtx || !len) return 0;
        xSemaphoreTake(mtx, portMAX_DELAY);
        size_t freeSp = cap - count;
        if (len > freeSp) len = freeSp;
        size_t first = (cap - head < len) ? (cap - head) : len;
        memcpy(buf + head, src, first);
        if (len > first) memcpy(buf, src + first, len - first);
        head = (head + len) % cap;
        count += len;
        xSemaphoreGive(mtx);
        return len;
    }

    size_t read(uint8_t* dst, size_t len) {
        if (!buf || !mtx || !len) return 0;
        xSemaphoreTake(mtx, portMAX_DELAY);
        if (len > count) len = count;
        size_t first = (cap - tail < len) ? (cap - tail) : len;
        memcpy(dst, buf + tail, first);
        if (len > first) memcpy(dst + first, buf, len - first);
        tail = (tail + len) % cap;
        count -= len;
        xSemaphoreGive(mtx);
        return len;
    }

    void clear() {
        if (!mtx) return;
        xSemaphoreTake(mtx, portMAX_DELAY);
        head = 0;
        tail = 0;
        count = 0;
        xSemaphoreGive(mtx);
    }
};

struct Config {
    char ssid[64] = "";
    char pass[64] = "";
    char host[32] = "";
    char key[48]  = "";
    char wake[24] = "hiesp";  // hiesp | jarvis | alexa | off
    float wakeThresh = 0.55f;
    uint8_t volume = 80;
    bool oledFlip = true;      // หมุนจอ OLED 180° (ปรับสลับได้จากหน้าเว็บมือถือทันที)
    uint8_t oledBright = 80;   // ความสว่างจอ OLED ตอนกลางวัน (0..100%)
    uint8_t ledBright  = 80;   // ความสว่างไฟ LED ตอนกลางวัน (0..100%)
    bool nightAuto     = true; // โหมดกลางคืนอัตโนมัติ (หรี่แสงจอ+ไฟตอนนอน)
    uint8_t nightStart = 22;   // ชั่วโมงเริ่มโหมดกลางคืน (0..23)
    uint8_t nightEnd   = 6;    // ชั่วโมงจบโหมดกลางคืน (0..23)
    uint8_t nightBright = 10;  // ความสว่างจอ+ไฟตอนกลางคืนเวลาพักจอ (ค่าเริ่มต้น 10%)
    uint8_t followUpSec = 0;   // คุยต่อเนื่องหลัง AI ตอบจบ (0=ปิด, 4/6/8 วิ)
    bool meshRoam      = true; // สลับไป Mesh ตัวใกล้สุดอัตโนมัติเมื่อสัญญาณอ่อนกว่า -76 dBm
};

static Config cfg;
static Preferences prefs;
static I2SClass mic;
static I2SClass spk;
static WiFiUDP udp;
static SemaphoreHandle_t udpMtx = nullptr;
static SpkRing spkRing;
static SatWakeWord wakeWord;
static SatOled oled;
static WebServer webServer(80);
static DNSServer dnsServer;
static bool apMode = false;
static bool webStarted = false;
static bool mdnsStarted = false;
static bool ntpStarted = false;
static uint32_t wifiConnectStartMs = 0;
static bool everConnectedWifi = false;
static uint32_t rebootAtMs = 0;
static volatile float micAudioLevel = 0.0f;
static volatile float spkAudioLevel = 0.0f;

static volatile State curState = State::SetupAp;
static volatile bool mainLinked = false;
static IPAddress mainIp;
static IPAddress lastGoodMainIp(0, 0, 0, 0);
static volatile uint32_t lastMainRxMs = 0;
static uint32_t lastHelloMs = 0;
static uint32_t lastPingMs = 0;
static volatile uint32_t lastSpkRxMs = 0;
static uint32_t followUpTriggerAtMs = 0;
static bool isFollowUpTurn = false;
static uint32_t errorUntilMs = 0;
static volatile bool spkActive = false;
static volatile bool spkEndFlag = false;
static volatile bool micStreaming = false;
static volatile bool wakeModeActive = false;
static volatile bool chimeRequested = false;

// สถานะ VAD สำหรับโหมดคำปลุก
static volatile uint32_t wakeStartMs = 0;
static volatile uint32_t wakeLastVoiceMs = 0;
static volatile bool wakeHeardSpeech = false;
static float noiseFloorRms = 180.0f;

static uint16_t txSeq = 0;
static uint32_t statMicTx = 0;
static uint32_t statSpkRx = 0;

static bool isNightNow() {
    if (!cfg.nightAuto) return false;
    struct tm ti{};
    if (!getLocalTime(&ti, 0) || ti.tm_year < 124) return false;
    const int h = ti.tm_hour;
    if (cfg.nightStart > cfg.nightEnd) return (h >= cfg.nightStart || h < cfg.nightEnd);
    if (cfg.nightStart < cfg.nightEnd) return (h >= cfg.nightStart && h < cfg.nightEnd);
    return false;
}

static uint8_t effectiveOledBrightness() {
    if (isNightNow()) {
        if (curState == State::Idle) return cfg.nightBright;
        // ตอนกลางคืนเวลาเรียกคุย: สว่างขึ้นนิดเดียวพอเห็นหน้าตา แล้วหรี่กลับทันทีเมื่อจบ
        uint8_t active = cfg.oledBright < 35 ? cfg.oledBright : 35;
        return active > cfg.nightBright ? active : cfg.nightBright;
    }
    return cfg.oledBright;
}

static uint8_t effectiveLedBrightness() {
    if (isNightNow()) {
        if (curState == State::Idle) return cfg.nightBright;
        uint8_t active = cfg.ledBright < 30 ? cfg.ledBright : 30;
        return active > cfg.nightBright ? active : cfg.nightBright;
    }
    return cfg.ledBright;
}

static uint8_t scaleLedChan(uint8_t v, uint8_t pct) {
    if (v == 0 || pct == 0) return 0;
    uint32_t s = ((uint32_t)v * pct + 50) / 100;
    if (s == 0 && pct >= 5) s = 1;
    return s > 255 ? 255 : (uint8_t)s;
}

static void setLed(uint8_t r, uint8_t g, uint8_t b) {
    const uint8_t pct = effectiveLedBrightness();
    rgbLedWrite(PIN_LED, scaleLedChan(r, pct), scaleLedChan(g, pct), scaleLedChan(b, pct));
}

static void updateLed() {
    static uint32_t lastBlink = 0;
    static bool blinkOn = false;
    uint32_t now = millis();

    if (errorUntilMs && (int32_t)(now - errorUntilMs) < 0) {
        setLed(60, 0, 0);
        return;
    }
    errorUntilMs = 0;

    switch (curState) {
        case State::SetupAp:
            if (now - lastBlink > 350) { lastBlink = now; blinkOn = !blinkOn; }
            setLed(0, blinkOn ? 35 : 0, blinkOn ? 45 : 8);  // ฟ้า-เขียวกระพริบ = โหมดตั้งค่า Wi-Fi
            break;
        case State::ConnectingWifi:
        case State::SearchingMain:
            if (now - lastBlink > 300) { lastBlink = now; blinkOn = !blinkOn; }
            setLed(blinkOn ? 45 : 0, blinkOn ? 18 : 0, 0);
            break;
        case State::Idle:
            setLed(0, 0, 18);
            break;
        case State::TalkingPtt:
        case State::TalkingWake:
            setLed(0, 48, 0);
            break;
        case State::Speaking:
            setLed(35, 0, 45);
            break;
    }
}

static void loadConfig() {
    prefs.begin("javitsat", true);
    prefs.getString("ssid", cfg.ssid, sizeof(cfg.ssid));
    prefs.getString("pass", cfg.pass, sizeof(cfg.pass));
    prefs.getString("host", cfg.host, sizeof(cfg.host));
    prefs.getString("key",  cfg.key,  sizeof(cfg.key));
    prefs.getString("wake", cfg.wake, sizeof(cfg.wake));
    if (!cfg.wake[0]) strcpy(cfg.wake, "hiesp");
    cfg.wakeThresh = prefs.getFloat("wthr", 0.55f);
    cfg.volume = prefs.getUChar("vol", 80);
    cfg.oledFlip = prefs.getBool("oflip", true);
    cfg.oledBright = prefs.getUChar("obrt", 80);
    cfg.ledBright = prefs.getUChar("lbrt", 80);
    cfg.nightAuto = prefs.getBool("nauto", true);
    cfg.nightStart = prefs.getUChar("nstart", 22);
    cfg.nightEnd = prefs.getUChar("nend", 6);
    cfg.nightBright = prefs.getUChar("nbrt", 10);
    cfg.followUpSec = prefs.getUChar("fup", 0);
    cfg.meshRoam = prefs.getBool("mroam", true);
    if (cfg.followUpSec > 12) cfg.followUpSec = 12;
    if (cfg.oledBright > 100) cfg.oledBright = 100;
    if (cfg.ledBright > 100) cfg.ledBright = 100;
    if (cfg.nightBright > 100) cfg.nightBright = 100;
    if (cfg.nightStart > 23) cfg.nightStart = 22;
    if (cfg.nightEnd > 23) cfg.nightEnd = 6;
    prefs.end();
}

static void saveConfig() {
    prefs.begin("javitsat", false);
    prefs.putString("ssid", cfg.ssid);
    prefs.putString("pass", cfg.pass);
    prefs.putString("host", cfg.host);
    prefs.putString("key",  cfg.key);
    prefs.putString("wake", cfg.wake);
    prefs.putFloat("wthr", cfg.wakeThresh);
    prefs.putUChar("vol", cfg.volume);
    prefs.putBool("oflip", cfg.oledFlip);
    prefs.putUChar("obrt", cfg.oledBright);
    prefs.putUChar("lbrt", cfg.ledBright);
    prefs.putBool("nauto", cfg.nightAuto);
    prefs.putUChar("nstart", cfg.nightStart);
    prefs.putUChar("nend", cfg.nightEnd);
    prefs.putUChar("nbrt", cfg.nightBright);
    prefs.putUChar("fup", cfg.followUpSec);
    prefs.putBool("mroam", cfg.meshRoam);
    prefs.end();
}

static bool sendUdp(const IPAddress& dst, MsgType type, const void* payload, uint16_t len) {
    if (!udpMtx || WiFi.status() != WL_CONNECTED) return false;
    static uint8_t pkt[kMaxPacket];
    xSemaphoreTake(udpMtx, portMAX_DELAY);
    const size_t total = buildPacket(pkt, type, txSeq++, payload, len, cfg.key);
    const bool ok = udp.beginPacket(dst, kMainPort) && udp.write(pkt, total) == total && udp.endPacket();
    xSemaphoreGive(udpMtx);
    return ok;
}

static void sendCtrl(CtrlCode code) {
    if (!mainLinked) return;
    uint8_t c = (uint8_t)code;
    sendUdp(mainIp, MSG_CTRL, &c, 1);
    delay(2);
    sendUdp(mainIp, MSG_CTRL, &c, 1);
}

static void playToneInternal(uint16_t freqHz, uint16_t durMs) {
    static int16_t buf[kSpkFrameSamples];
    const size_t totalSamples = (size_t)kSpkRate * durMs / 1000;
    size_t sent = 0;
    const float amp = 4500.0f * (cfg.volume / 100.0f);
    while (sent < totalSamples) {
        const size_t n = (totalSamples - sent < kSpkFrameSamples) ? (totalSamples - sent) : kSpkFrameSamples;
        for (size_t i = 0; i < n; i++) {
            buf[i] = (int16_t)(amp * sinf(2.0f * PI * freqHz * (sent + i) / kSpkRate));
        }
        spk.write((uint8_t*)buf, n * sizeof(int16_t));
        sent += n;
    }
}

static void playWakeChime() {
    digitalWrite(PIN_SPK_SD, HIGH);
    delay(4);
    playToneInternal(880, 45);
    playToneInternal(1320, 65);
    static int16_t zeros[kSpkFrameSamples];
    memset(zeros, 0, sizeof(zeros));
    for (int i = 0; i < 4; i++) spk.write((uint8_t*)zeros, sizeof(zeros));
    digitalWrite(PIN_SPK_SD, LOW);
}

// ---- Task ลำโพง (Core 0) ----
static void spkTask(void*) {
    static int16_t buf[kSpkFrameSamples];
    static int16_t zeros[kSpkFrameSamples];
    memset(zeros, 0, sizeof(zeros));
    bool ampOn = false;

    while (true) {
        if (chimeRequested) {
            chimeRequested = false;
            if (ampOn) {
                spkRing.clear();
                digitalWrite(PIN_SPK_SD, LOW);
                ampOn = false;
                spkActive = false;
            }
            playWakeChime();
            continue;
        }

        if (!ampOn) {
            const bool ready = (spkRing.count >= kSpkPrebufBytes) || (spkEndFlag && spkRing.count > 0);
            if (ready && !micStreaming) {
                digitalWrite(PIN_SPK_SD, HIGH);
                delay(4);
                ampOn = true;
                spkActive = true;
            } else {
                vTaskDelay(pdMS_TO_TICKS(5));
                continue;
            }
        }

        if (micStreaming) {
            spkRing.clear();
            spk.write((uint8_t*)zeros, sizeof(zeros));
            digitalWrite(PIN_SPK_SD, LOW);
            ampOn = false;
            spkActive = false;
            spkEndFlag = false;
            continue;
        }

        const size_t gotBytes = spkRing.read((uint8_t*)buf, sizeof(buf));
        if (gotBytes > 0) {
            const size_t samples = gotBytes / sizeof(int16_t);
            const float gain = cfg.volume / 100.0f;
            double sumSq = 0.0;
            for (size_t i = 0; i < samples; i++) {
                if (gain < 0.99f) buf[i] = (int16_t)(buf[i] * gain);
                sumSq += (double)buf[i] * (double)buf[i];
            }
            const float spkRms = sqrtf((float)(sumSq / (double)samples));
            float lvl = spkRms / 6000.0f;
            if (lvl > 1.0f) lvl = 1.0f;
            spkAudioLevel = spkAudioLevel * 0.4f + lvl * 0.6f;
            spk.write((uint8_t*)buf, samples * sizeof(int16_t));
        } else {
            spkAudioLevel *= 0.5f;
            const bool timedOut = (int32_t)(millis() - lastSpkRxMs) > (int32_t)kSpkTailMs;
            if (spkEndFlag || timedOut) {
                for (int i = 0; i < 6; i++) spk.write((uint8_t*)zeros, sizeof(zeros));
                digitalWrite(PIN_SPK_SD, LOW);
                ampOn = false;
                spkActive = false;
                spkEndFlag = false;
            } else {
                // เติมความเงียบสั้น ๆ 5ms (120 ตัวอย่าง) เพื่อคืนเสียงทันทีเมื่อแพ็กเก็ตถัดไปมาถึง
                spk.write((uint8_t*)zeros, 120 * sizeof(int16_t));
            }
        }
    }
}

// ---- Task ไมค์ (Core 1): ป้อน WakeNet ตอน Idle + ส่ง UDP ตอนกำลังพูด ----
static void micTask(void*) {
    static int32_t raw[kMicFrameSamples];
    static int16_t pcm[kMicFrameSamples];
    float dc = 0.0f;
    bool wasListeningWake = false;

    while (true) {
        const size_t got = mic.readBytes((char*)raw, sizeof(raw)) / sizeof(int32_t);
        if (got == 0) {
            vTaskDelay(pdMS_TO_TICKS(5));
            continue;
        }

        double sumSq = 0.0;
        for (size_t i = 0; i < got; i++) {
            float s = (float)(raw[i] >> kMicShift);
            dc += 0.001f * (s - dc);
            int32_t v = (int32_t)(s - dc);
            if (v > 32767) v = 32767;
            else if (v < -32768) v = -32768;
            pcm[i] = (int16_t)v;
            sumSq += (double)v * (double)v;
        }
        const float rms = sqrtf((float)(sumSq / (double)got));

        const bool wakeEnabled = strcasecmp(cfg.wake, "off") != 0 && wakeWord.ready();
        const bool canListenWake = wakeEnabled && !apMode && mainLinked && !micStreaming && !spkActive && !chimeRequested;

        if (canListenWake) {
            if (!wasListeningWake) {
                wakeWord.reset();
                wasListeningWake = true;
            }
            // ปรับ noise floor ช้า ๆ ตอนเงียบ
            if (rms < noiseFloorRms * 1.8f) {
                noiseFloorRms = noiseFloorRms * 0.98f + rms * 0.02f;
                if (noiseFloorRms < 80.0f) noiseFloorRms = 80.0f;
            }
            wakeWord.feed(pcm, got);
            continue;
        }
        wasListeningWake = false;

        if (micStreaming && mainLinked) {
            float mLvl = (rms - noiseFloorRms) / 3500.0f;
            if (mLvl < 0.0f) mLvl = 0.0f;
            if (mLvl > 1.0f) mLvl = 1.0f;
            micAudioLevel = micAudioLevel * 0.35f + mLvl * 0.65f;
            // ถ้าอยู่ในโหมดคำปลุก ให้ตรวจ VAD เพื่อรู้ว่าผู้ใช้หยุดพูดแล้วหรือยัง
            if (wakeModeActive) {
                uint32_t now = millis();
                // ข้าม 180ms แรกเพื่อไม่ให้นับเสียงติ๊งเข้า VAD
                if (now - wakeStartMs > 180) {
                    const float thresh = (noiseFloorRms * kVadNoiseMult > kVadMinRms)
                                             ? (noiseFloorRms * kVadNoiseMult)
                                             : kVadMinRms;
                    if (rms >= thresh) {
                        wakeHeardSpeech = true;
                        wakeLastVoiceMs = now;
                    }
                }
            }
            if (sendUdp(mainIp, MSG_MIC, pcm, (uint16_t)(got * sizeof(int16_t)))) {
                statMicTx++;
            }
        }
    }
}

static bool readButton() {
    static bool state = false;
    static uint32_t changedAt = 0;
    const bool raw = (digitalRead(PIN_BUTTON) == LOW);
    if (raw != state && millis() - changedAt > 30) {
        state = raw;
        changedAt = millis();
    }
    return state;
}

static void pollUdp() {
    if (!udpMtx) return;
    static uint8_t rxBuf[kMaxPacket];
    while (true) {
        int pktLen = 0;
        IPAddress remoteIp;
        xSemaphoreTake(udpMtx, portMAX_DELAY);
        pktLen = udp.parsePacket();
        if (pktLen > 0) {
            remoteIp = udp.remoteIP();
            if (pktLen <= (int)sizeof(rxBuf)) {
                pktLen = udp.read(rxBuf, pktLen);
            } else {
                udp.clear();
                pktLen = 0;
            }
        }
        xSemaphoreGive(udpMtx);
        if (pktLen <= 0) break;

        Header h;
        const uint8_t* payload = nullptr;
        if (!parsePacket(rxBuf, (size_t)pktLen, h, payload, cfg.key)) continue;

        lastMainRxMs = millis();

        switch ((MsgType)h.type) {
            case MSG_HELLO_ACK:
                if (!mainLinked || mainIp != remoteIp) {
                    mainIp = remoteIp;
                    lastGoodMainIp = remoteIp;
                    mainLinked = true;
                    Serial.printf("[SAT] เชื่อมต่อบอร์ดหลักแล้ว: %s\n", mainIp.toString().c_str());
                }
                break;
            case MSG_PONG:
                mainLinked = true;
                mainIp = remoteIp;
                lastGoodMainIp = remoteIp;
                break;
            case MSG_SPK:
                if (mainLinked && remoteIp == mainIp && !micStreaming && h.len > 0) {
                    spkEndFlag = false;
                    lastSpkRxMs = millis();
                    spkRing.write(payload, h.len);
                    statSpkRx++;
                }
                break;
            case MSG_CTRL:
                if (mainLinked && remoteIp == mainIp && h.len >= 1) {
                    const CtrlCode c = (CtrlCode)payload[0];
                    if (c == CTRL_SPEAK_START) {
                        spkEndFlag = false;
                        lastSpkRxMs = millis();
                    } else if (c == CTRL_SPEAK_END) {
                        spkEndFlag = true;
                    } else if (c == CTRL_ERROR) {
                        Serial.println("[SAT] บอร์ดหลักไม่พร้อม (ตรวจสอบ Wi-Fi/Gemini บนบอร์ดหลัก)");
                        errorUntilMs = millis() + 1500;
                    }
                }
                break;
            default:
                break;
        }
    }
}

static void udpRxTask(void*) {
    while (true) {
        if (!apMode && WiFi.status() == WL_CONNECTED) {
            pollUdp();
        }
        vTaskDelay(pdMS_TO_TICKS(2));  // ดึงแพ็กเก็ต UDP ต่อเนื่องทุก 2ms ไม่ถูกบล็อกโดยจอ OLED หรือ Web UI
    }
}

static void updateOledDisplay() {
    if (!oled.ready()) return;
    oled.setBrightness(effectiveOledBrightness());
    const uint32_t now = millis();
    const bool wifiUp = (WiFi.status() == WL_CONNECTED);

    if (errorUntilMs && (int32_t)(now - errorUntilMs) < 0) {
        oled.render(OledMode::Error, 0.0f, wifiUp, mainLinked);
        return;
    }

    switch (curState) {
        case State::SetupAp:
            oled.render(OledMode::SetupAp, 0.0f, false, false);
            break;
        case State::ConnectingWifi:
            oled.render(OledMode::ConnectingWifi, 0.0f, false, false, cfg.ssid);
            break;
        case State::SearchingMain: {
            String ipStr = WiFi.localIP().toString();
            oled.render(OledMode::SearchingMain, 0.0f, wifiUp, false, ipStr.c_str());
            break;
        }
        case State::TalkingPtt:
        case State::TalkingWake:
            oled.render(OledMode::Listening, micAudioLevel, wifiUp, mainLinked);
            break;
        case State::Speaking:
            oled.render(OledMode::Speaking, spkAudioLevel, wifiUp, mainLinked);
            break;
        case State::Idle:
        default:
            oled.render(OledMode::IdleClock, 0.0f, wifiUp, mainLinked);
            break;
    }
}

static void printStatus() {
    Serial.println("--- JAVIT Satellite v0.5.5 (Follow-up + Mesh Auto-Roam + Jarvis Calibrated) ---");
    Serial.printf("Wi-Fi SSID : %s (%s)\n", cfg.ssid[0] ? cfg.ssid : "(ยังไม่ตั้ง)",
                  WiFi.status() == WL_CONNECTED ? WiFi.localIP().toString().c_str() : "ไม่ได้เชื่อมต่อ");
    Serial.printf("Host config: %s\n", cfg.host[0] ? cfg.host : "(ค้นหาอัตโนมัติ)");
    Serial.printf("Main board : %s\n", mainLinked ? mainIp.toString().c_str() : "ยังไม่พบ");
    Serial.printf("Wake word  : %s (รุ่น: %s, threshold=%.2f, ตรวจพบ=%lu ครั้ง)\n",
                  strcasecmp(cfg.wake, "off") == 0 ? "ปิดอยู่" : SatWakeWord::modelToLabel(wakeWord.model()),
                  wakeWord.ready() ? wakeWord.model() : "ไม่พร้อม",
                  cfg.wakeThresh, (unsigned long)wakeWord.detections());
    Serial.printf("Shared key : %s | Volume: %u%% | Noise floor: %.0f\n",
                  cfg.key[0] ? "(ตั้งแล้ว)" : "(ไม่ได้ตั้ง)", cfg.volume, noiseFloorRms);
    Serial.printf("Packets    : MIC tx=%lu, SPK rx=%lu\n", (unsigned long)statMicTx, (unsigned long)statSpkRx);
    if (oled.ready()) Serial.printf("OLED 0.96\" : เชื่อมต่อแล้ว (I2C 0x%02X, หมุน=%s, แสงจอ=%u%%, แสงไฟ=%u%%, กลางคืน=%s %02u:00-%02u:00=%u%%)\n",
                                    oled.address(), cfg.oledFlip ? "180°" : "0°",
                                    cfg.oledBright, cfg.ledBright,
                                    cfg.nightAuto ? "เปิด" : "ปิด", cfg.nightStart, cfg.nightEnd, cfg.nightBright);
    else Serial.printf("OLED 0.96\" : ไม่พบจอ (แสงไฟ=%u%%, กลางคืน=%s %02u:00-%02u:00=%u%%; ต่อจอได้ที่ SDA=GP%d, SCL=GP%d)\n",
                       cfg.ledBright, cfg.nightAuto ? "เปิด" : "ปิด", cfg.nightStart, cfg.nightEnd, cfg.nightBright, PIN_OLED_SDA, PIN_OLED_SCL);
    Serial.println("คำสั่ง: set wifi <ssid> <pass> | set host <ip|auto> | set wake <hiesp|jarvis|alexa|off> | set wakethresh <0.20-0.90>");
    Serial.println("        set vol <0-100> | set oledflip <0|1> | set oledbright <0-100> | set ledbright <0-100> | set night <on|off> [start] [end] [pct] | status | reboot");
}

static void handleSerialLine(String line) {
    line.trim();
    if (!line.length()) return;

    if (line == "status" || line == "help") { printStatus(); return; }
    if (line == "reboot") { Serial.println("กำลังรีบูต..."); delay(200); ESP.restart(); }

    if (line.startsWith("set wifi ")) {
        String rest = line.substring(9); rest.trim();
        int sp = rest.indexOf(' ');
        if (sp < 0) { Serial.println("รูปแบบ: set wifi <ssid> <pass>"); return; }
        strncpy(cfg.ssid, rest.substring(0, sp).c_str(), sizeof(cfg.ssid) - 1);
        cfg.ssid[sizeof(cfg.ssid) - 1] = '\0';
        String pass = rest.substring(sp + 1); pass.trim();
        strncpy(cfg.pass, pass.c_str(), sizeof(cfg.pass) - 1);
        cfg.pass[sizeof(cfg.pass) - 1] = '\0';
        saveConfig();
        Serial.printf("บันทึก Wi-Fi: %s กำลังเชื่อมต่อ...\n", cfg.ssid);
        mainLinked = false;
        WiFi.disconnect(true);
        WiFi.begin(cfg.ssid, cfg.pass);
        return;
    }
    if (line.startsWith("set ssid ")) {
        String s = line.substring(9); s.trim();
        strncpy(cfg.ssid, s.c_str(), sizeof(cfg.ssid) - 1);
        cfg.ssid[sizeof(cfg.ssid) - 1] = '\0';
        saveConfig();
        Serial.printf("บันทึก SSID: %s\n", cfg.ssid);
        return;
    }
    if (line.startsWith("set pass ")) {
        String p = line.substring(9); p.trim();
        strncpy(cfg.pass, p.c_str(), sizeof(cfg.pass) - 1);
        cfg.pass[sizeof(cfg.pass) - 1] = '\0';
        saveConfig();
        Serial.println("บันทึกรหัส Wi-Fi แล้ว กำลังเชื่อมต่อ...");
        if (cfg.ssid[0]) { mainLinked = false; WiFi.disconnect(true); WiFi.begin(cfg.ssid, cfg.pass); }
        return;
    }
    if (line.startsWith("set host ")) {
        String h = line.substring(9); h.trim();
        if (h == "auto" || h == "clear") cfg.host[0] = '\0';
        else { strncpy(cfg.host, h.c_str(), sizeof(cfg.host) - 1); cfg.host[sizeof(cfg.host) - 1] = '\0'; }
        saveConfig();
        mainLinked = false;
        Serial.printf("บันทึก Host: %s\n", cfg.host[0] ? cfg.host : "(ค้นหาอัตโนมัติ)");
        return;
    }
    if (line.startsWith("set wake ")) {
        String w = line.substring(9); w.trim(); w.toLowerCase();
        if (w == "off" || w == "hiesp" || w == "jarvis" || w == "alexa") {
            strncpy(cfg.wake, w.c_str(), sizeof(cfg.wake) - 1);
            cfg.wake[sizeof(cfg.wake) - 1] = '\0';
            saveConfig();
            if (w != "off" && wakeWord.ready()) wakeWord.select(w.c_str());
            Serial.printf("ตั้งค่าคำปลุก: %s\n", cfg.wake);
        } else {
            Serial.println("เลือกได้เฉพาะ: hiesp | jarvis | alexa | off");
        }
        return;
    }
    if (line.startsWith("set wakethresh ")) {
        float t = line.substring(15).toFloat();
        if (t < 0.20f || t > 0.90f) { Serial.println("ใส่ค่าระหว่าง 0.20 ถึง 0.90 (ค่ายิ่งต่ำยิ่งตื่นง่าย)"); return; }
        cfg.wakeThresh = t;
        saveConfig();
        wakeWord.setThreshold(t);
        Serial.printf("ตั้งค่าความไวคำปลุก: %.2f\n", cfg.wakeThresh);
        return;
    }
    if (line.startsWith("set key ")) {
        String k = line.substring(8); k.trim();
        if (k == "clear" || k == "none") cfg.key[0] = '\0';
        else { strncpy(cfg.key, k.c_str(), sizeof(cfg.key) - 1); cfg.key[sizeof(cfg.key) - 1] = '\0'; }
        saveConfig();
        mainLinked = false;
        Serial.printf("บันทึก Key: %s\n", cfg.key[0] ? "(ตั้งแล้ว)" : "(ล้างแล้ว)");
        return;
    }
    if (line.startsWith("set vol ")) {
        int v = line.substring(8).toInt();
        if (v < 0) v = 0; if (v > 100) v = 100;
        cfg.volume = (uint8_t)v;
        saveConfig();
        Serial.printf("ระดับเสียง: %u%%\n", cfg.volume);
        return;
    }
    if (line.startsWith("set oledflip ")) {
        String f = line.substring(13); f.trim(); f.toLowerCase();
        cfg.oledFlip = (f == "1" || f == "on" || f == "true" || f == "180");
        saveConfig();
        oled.setFlip(cfg.oledFlip);
        Serial.printf("ทิศทางจอ OLED: %s\n", cfg.oledFlip ? "หมุน 180°" : "ปกติ 0°");
        return;
    }
    if (line.startsWith("set oledbright ")) {
        int v = line.substring(15).toInt();
        if (v < 0) v = 0; if (v > 100) v = 100;
        cfg.oledBright = (uint8_t)v;
        saveConfig();
        oled.setBrightness(effectiveOledBrightness());
        Serial.printf("ความสว่างจอ OLED กลางวัน: %u%%\n", cfg.oledBright);
        return;
    }
    if (line.startsWith("set ledbright ")) {
        int v = line.substring(14).toInt();
        if (v < 0) v = 0; if (v > 100) v = 100;
        cfg.ledBright = (uint8_t)v;
        saveConfig();
        updateLed();
        Serial.printf("ความสว่างไฟ LED กลางวัน: %u%%\n", cfg.ledBright);
        return;
    }
    if (line.startsWith("set night ")) {
        String rest = line.substring(10); rest.trim(); rest.toLowerCase();
        if (rest.startsWith("off") || rest.startsWith("0")) {
            cfg.nightAuto = false;
        } else {
            cfg.nightAuto = true;
            int ns = cfg.nightStart, ne = cfg.nightEnd, nb = cfg.nightBright;
            if (sscanf(rest.c_str(), "%*s %d %d %d", &ns, &ne, &nb) >= 1) {
                if (ns >= 0 && ns <= 23) cfg.nightStart = (uint8_t)ns;
                if (ne >= 0 && ne <= 23) cfg.nightEnd = (uint8_t)ne;
                if (nb >= 0 && nb <= 100) cfg.nightBright = (uint8_t)nb;
            }
        }
        saveConfig();
        oled.setBrightness(effectiveOledBrightness());
        updateLed();
        Serial.printf("โหมดกลางคืน: %s (%02u:00-%02u:00 ความสว่าง %u%%)\n",
                      cfg.nightAuto ? "เปิด" : "ปิด", cfg.nightStart, cfg.nightEnd, cfg.nightBright);
        return;
    }
    Serial.println("ไม่รู้จักคำสั่ง พิมพ์ help เพื่อดูรายการคำสั่ง");
}

static void pollSerial() {
    static String line;
    while (Serial.available()) {
        char c = (char)Serial.read();
        if (c == '\r') continue;
        if (c == '\n') { handleSerialLine(line); line = ""; }
        else if (line.length() < 160) line += c;
    }
}

// ---- Web UI & Wi-Fi Captive Portal ----
static String jsonEsc(const char* s) {
    String out;
    if (!s) return out;
    for (; *s; s++) {
        if (*s == '"' || *s == '\\') out += '\\';
        else if (*s == '\n') { out += "\\n"; continue; }
        else if (*s == '\r') continue;
        out += *s;
    }
    return out;
}

static void startSetupAp() {
    if (apMode) return;
    apMode = true;
    mainLinked = false;
    micStreaming = false;
    wakeModeActive = false;
    if (WiFi.getMode() != WIFI_OFF) {
        WiFi.disconnect(false);
    }
    WiFi.mode(WIFI_AP_STA);
    delay(50);
    WiFi.softAP("JAVIT-Satellite-Setup");
    delay(100);
    dnsServer.start(53, "*", WiFi.softAPIP());
    curState = State::SetupAp;
    chimeRequested = true;
    Serial.printf("[Web] เปิดโหมดตั้งค่า Wi-Fi: เชื่อมต่อชื่อ \"JAVIT-Satellite-Setup\" แล้วเปิด http://%s\n",
                  WiFi.softAPIP().toString().c_str());
}

static void setupWebServer() {
    if (webStarted) return;
    webStarted = true;

    webServer.on("/", HTTP_GET, []() {
        webServer.send_P(200, "text/html; charset=utf-8", kWebUiHtml);
    });

    webServer.on("/api/status", HTTP_GET, []() {
        const bool wUp = (WiFi.status() == WL_CONNECTED);
        const char* wakeLabel = (strcasecmp(cfg.wake, "off") == 0)
                                    ? "ปิดอยู่"
                                    : (wakeWord.ready() ? SatWakeWord::modelToLabel(wakeWord.model()) : "ไม่พร้อม");
        String j = "{";
        j += "\"ap\":" + String(apMode ? "true" : "false") + ",";
        j += "\"wifi\":" + String(wUp ? "true" : "false") + ",";
        j += "\"ssid\":\"" + jsonEsc(cfg.ssid) + "\",";
        j += "\"ip\":\"" + (wUp ? WiFi.localIP().toString() : WiFi.softAPIP().toString()) + "\",";
        j += "\"rssi\":" + String(wUp ? WiFi.RSSI() : 0) + ",";
        j += "\"bssid\":\"" + (wUp ? WiFi.BSSIDstr() : String("")) + "\",";
        j += "\"main\":" + String(mainLinked ? "true" : "false") + ",";
        j += "\"main_ip\":\"" + (mainLinked ? mainIp.toString() : String("")) + "\",";
        j += "\"wake\":\"" + jsonEsc(cfg.wake) + "\",";
        j += "\"wake_label\":\"" + jsonEsc(wakeLabel) + "\",";
        j += "\"wthr\":" + String(cfg.wakeThresh, 2) + ",";
        j += "\"vol\":" + String(cfg.volume) + ",";
        j += "\"host\":\"" + jsonEsc(cfg.host) + "\",";
        j += "\"key\":\"" + jsonEsc(cfg.key) + "\",";
        j += "\"detections\":" + String((unsigned long)wakeWord.detections()) + ",";
        j += "\"mic_tx\":" + String((unsigned long)statMicTx) + ",";
        j += "\"spk_rx\":" + String((unsigned long)statSpkRx) + ",";
        j += "\"oled\":" + String(oled.ready() ? "true" : "false") + ",";
        j += "\"oflip\":" + String(cfg.oledFlip ? "1" : "0") + ",";
        j += "\"obrt\":" + String(cfg.oledBright) + ",";
        j += "\"lbrt\":" + String(cfg.ledBright) + ",";
        j += "\"nauto\":" + String(cfg.nightAuto ? "1" : "0") + ",";
        j += "\"nstart\":" + String(cfg.nightStart) + ",";
        j += "\"nend\":" + String(cfg.nightEnd) + ",";
        j += "\"nbrt\":" + String(cfg.nightBright) + ",";
        j += "\"fup\":" + String(cfg.followUpSec) + ",";
        j += "\"mroam\":" + String(cfg.meshRoam ? 1 : 0) + ",";
        j += "\"is_night\":" + String(isNightNow() ? "true" : "false");
        j += "}";
        webServer.send(200, "application/json; charset=utf-8", j);
    });

    webServer.on("/api/scan", HTTP_GET, []() {
        int n = WiFi.scanNetworks(false, false);
        String j = "[";
        int added = 0;
        for (int i = 0; i < n && added < 20; i++) {
            String s = WiFi.SSID(i);
            if (!s.length()) continue;
            if (added > 0) j += ",";
            j += "{\"ssid\":\"" + jsonEsc(s.c_str()) + "\",\"rssi\":" + String(WiFi.RSSI(i)) + "}";
            added++;
        }
        j += "]";
        WiFi.scanDelete();
        webServer.send(200, "application/json; charset=utf-8", j);
    });

    webServer.on("/api/save", HTTP_POST, []() {
        bool wifiChanged = false;
        bool wakeModelChanged = false;
        if (webServer.hasArg("ssid")) {
            String s = webServer.arg("ssid"); s.trim();
            if (s.length() && strcmp(cfg.ssid, s.c_str()) != 0) {
                strncpy(cfg.ssid, s.c_str(), sizeof(cfg.ssid) - 1);
                cfg.ssid[sizeof(cfg.ssid) - 1] = '\0';
                wifiChanged = true;
            }
        }
        if (webServer.hasArg("pass")) {
            String p = webServer.arg("pass");
            if (p.length() > 0 && strcmp(cfg.pass, p.c_str()) != 0) {
                strncpy(cfg.pass, p.c_str(), sizeof(cfg.pass) - 1);
                cfg.pass[sizeof(cfg.pass) - 1] = '\0';
                wifiChanged = true;
            }
        }
        if (webServer.hasArg("wake")) {
            String w = webServer.arg("wake"); w.trim(); w.toLowerCase();
            if (w == "off" || w == "hiesp" || w == "jarvis" || w == "alexa") {
                if (strcasecmp(cfg.wake, w.c_str()) != 0) {
                    strncpy(cfg.wake, w.c_str(), sizeof(cfg.wake) - 1);
                    cfg.wake[sizeof(cfg.wake) - 1] = '\0';
                    wakeModelChanged = true;
                }
            }
        }
        if (webServer.hasArg("wthr")) {
            float t = webServer.arg("wthr").toFloat();
            if (t >= 0.20f && t <= 0.90f) {
                cfg.wakeThresh = t;
                wakeWord.setThreshold(t);
            }
        }
        if (webServer.hasArg("vol")) {
            int v = webServer.arg("vol").toInt();
            if (v < 0) v = 0; if (v > 100) v = 100;
            cfg.volume = (uint8_t)v;
        }
        if (webServer.hasArg("oflip")) {
            cfg.oledFlip = (webServer.arg("oflip").toInt() != 0);
            oled.setFlip(cfg.oledFlip);
        }
        if (webServer.hasArg("obrt")) {
            int v = webServer.arg("obrt").toInt();
            if (v < 0) v = 0; if (v > 100) v = 100;
            cfg.oledBright = (uint8_t)v;
        }
        if (webServer.hasArg("lbrt")) {
            int v = webServer.arg("lbrt").toInt();
            if (v < 0) v = 0; if (v > 100) v = 100;
            cfg.ledBright = (uint8_t)v;
        }
        if (webServer.hasArg("nauto")) {
            cfg.nightAuto = (webServer.arg("nauto").toInt() != 0);
        }
        if (webServer.hasArg("nstart")) {
            int v = webServer.arg("nstart").toInt();
            if (v >= 0 && v <= 23) cfg.nightStart = (uint8_t)v;
        }
        if (webServer.hasArg("nend")) {
            int v = webServer.arg("nend").toInt();
            if (v >= 0 && v <= 23) cfg.nightEnd = (uint8_t)v;
        }
        if (webServer.hasArg("nbrt")) {
            int v = webServer.arg("nbrt").toInt();
            if (v < 0) v = 0; if (v > 100) v = 100;
            cfg.nightBright = (uint8_t)v;
        }
        if (webServer.hasArg("fup")) {
            int v = webServer.arg("fup").toInt();
            if (v < 0) v = 0; if (v > 12) v = 12;
            cfg.followUpSec = (uint8_t)v;
        }
        if (webServer.hasArg("mroam")) {
            String mr = webServer.arg("mroam");
            cfg.meshRoam = (mr == "1" || mr == "true" || mr == "on");
        }
        oled.setBrightness(effectiveOledBrightness());
        updateLed();
        if (webServer.hasArg("host")) {
            String h = webServer.arg("host"); h.trim();
            if (strcmp(cfg.host, h.c_str()) != 0) {
                strncpy(cfg.host, h.c_str(), sizeof(cfg.host) - 1);
                cfg.host[sizeof(cfg.host) - 1] = '\0';
                mainLinked = false;
            }
        }
        if (webServer.hasArg("key")) {
            String k = webServer.arg("key"); k.trim();
            if (strcmp(cfg.key, k.c_str()) != 0) {
                strncpy(cfg.key, k.c_str(), sizeof(cfg.key) - 1);
                cfg.key[sizeof(cfg.key) - 1] = '\0';
                mainLinked = false;
            }
        }
        saveConfig();
        const bool needReboot = wakeModelChanged || ((wifiChanged || apMode) && cfg.ssid[0] != '\0');
        String resp = needReboot
            ? "{\"ok\":true,\"reboot\":true,\"msg\":\"บันทึกแล้ว กำลังรีบูตเพื่อนำค่าใหม่ไปใช้...\"}"
            : "{\"ok\":true,\"reboot\":false,\"msg\":\"บันทึกและใช้งานทันทีแล้ว!\"}";
        webServer.send(200, "application/json; charset=utf-8", resp);
        if (needReboot) rebootAtMs = millis() + 600;
    });

    webServer.on("/api/beep", HTTP_POST, []() {
        chimeRequested = true;
        webServer.send(200, "application/json", "{\"ok\":true}");
    });

    webServer.on("/api/reboot", HTTP_POST, []() {
        webServer.send(200, "application/json", "{\"ok\":true}");
        rebootAtMs = millis() + 400;
    });

    // Captive portal redirect (Android / iOS / Windows)
    webServer.onNotFound([]() {
        if (apMode) {
            webServer.sendHeader("Location", String("http://") + WiFi.softAPIP().toString() + "/", true);
            webServer.send(302, "text/plain", "");
        } else {
            webServer.send(404, "text/plain", "Not found");
        }
    });

    webServer.begin();
}

void setup() {
    Serial.begin(115200);
    delay(1200);
    pinMode(PIN_BUTTON, INPUT_PULLUP);
    pinMode(PIN_SPK_SD, OUTPUT);
    digitalWrite(PIN_SPK_SD, LOW);
    setLed(40, 15, 0);

    Serial.println("\n=== JAVIT Satellite v0.5.5 (Follow-up + Mesh Auto-Roam + Jarvis Calibrated) ===");
    Serial.printf("PSRAM: %u bytes, Free Internal: %u bytes\n",
                  (unsigned)ESP.getPsramSize(), (unsigned)heap_caps_get_free_size(MALLOC_CAP_INTERNAL));

    loadConfig();
    if (oled.begin(PIN_OLED_SDA, PIN_OLED_SCL, cfg.oledFlip, cfg.oledBright)) {
        Serial.printf("[OLED] พบจอ SSD1306 0.96\" ที่ 0x%02X (SDA=GP%d, SCL=GP%d, หมุน=%s, แสง=%u%%)\n",
                      oled.address(), PIN_OLED_SDA, PIN_OLED_SCL, cfg.oledFlip ? "180°" : "0°", cfg.oledBright);
    } else {
        Serial.printf("[OLED] ไม่พบจอ SSD1306 (ทำงานต่อแบบไม่มีจอปกติ; ขา SDA=GP%d, SCL=GP%d)\n",
                      PIN_OLED_SDA, PIN_OLED_SCL);
    }

    udpMtx = xSemaphoreCreateMutex();

    if (!spkRing.init(kSpkRingBytes)) {
        Serial.println("ERROR: จอง SpkRing ไม่ได้");
        setLed(60, 0, 0);
        while (true) delay(1000);
    }

    mic.setPins(PIN_MIC_SCK, PIN_MIC_WS, -1, PIN_MIC_SD);
    if (!mic.begin(I2S_MODE_STD, kMicRate, I2S_DATA_BIT_WIDTH_32BIT, I2S_SLOT_MODE_MONO, I2S_STD_SLOT_LEFT)) {
        Serial.println("ERROR: เริ่ม I2S ไมค์ไม่ได้");
        setLed(60, 0, 0);
        while (true) delay(1000);
    }

    spk.setPins(PIN_SPK_BCLK, PIN_SPK_LRC, PIN_SPK_DIN);
    if (!spk.begin(I2S_MODE_STD, kSpkRate, I2S_DATA_BIT_WIDTH_16BIT, I2S_SLOT_MODE_MONO)) {
        Serial.println("ERROR: เริ่ม I2S ลำโพงไม่ได้");
        setLed(60, 0, 0);
        while (true) delay(1000);
    }

    // เริ่ม ESP-SR WakeNet ก่อนเริ่ม Wi-Fi เพื่อกัน internal RAM แตกกระจาย
    const char* initModel = (strcasecmp(cfg.wake, "off") == 0) ? "hiesp" : cfg.wake;
    wakeWord.begin(initModel, cfg.wakeThresh);

    playWakeChime();

    // ต้องเริ่ม Wi-Fi (init LwIP netif) ก่อนเรียก webServer.begin() และ udp.begin()
    // ไม่อย่างนั้น Arduino-ESP32 3.3.x จะ assert failed: xQueueSemaphoreTake
    const bool forceSetup = (digitalRead(PIN_BUTTON) == LOW);
    if (cfg.ssid[0] && !forceSetup) {
        WiFi.persistent(false);
        WiFi.mode(WIFI_STA);
        WiFi.setSleep(false);
        WiFi.setAutoReconnect(true);
        WiFi.setScanMethod(WIFI_ALL_CHANNEL_SCAN);      // สแกนทุกช่องเพื่อหาตัว Mesh ที่ใกล้สุด
        WiFi.setSortMethod(WIFI_CONNECT_AP_BY_SIGNAL);  // บังคับเกาะตัวที่สัญญาณแรงสุด
        delay(50);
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
            Serial.printf("[WiFi] เลือก Mesh ตัวสัญญาณแรงสุด: %s ch=%d rssi=%d BSSID=%s\n",
                          cfg.ssid, (int)ch, bestRssi, WiFi.BSSIDstr(bestIdx).c_str());
            WiFi.scanDelete();
            WiFi.begin(cfg.ssid, cfg.pass, ch, bssid, true);
        } else {
            WiFi.scanDelete();
            Serial.printf("[WiFi] กำลังเชื่อมต่อ %s...\n", cfg.ssid);
            WiFi.begin(cfg.ssid, cfg.pass);
        }
        wifiConnectStartMs = millis();
        curState = State::ConnectingWifi;
    } else {
        if (forceSetup) Serial.println("[Web] กดปุ่มค้างตอนเปิดเครื่อง -> เข้าโหมดตั้งค่า (AP)");
        startSetupAp();
    }
    setupWebServer();
    udp.begin(kSatPort);

    xTaskCreatePinnedToCore(udpRxTask, "sat_udp", 6144, nullptr, 6, nullptr, 0);
    xTaskCreatePinnedToCore(spkTask, "sat_spk", 6144, nullptr, 5, nullptr, 0);
    xTaskCreatePinnedToCore(micTask, "sat_mic", 6144, nullptr, 4, nullptr, 1);

    printStatus();
}

void loop() {
    pollSerial();
    uint32_t now = millis();

    if (rebootAtMs && (int32_t)(now - rebootAtMs) >= 0) {
        ESP.restart();
    }

    if (apMode) dnsServer.processNextRequest();
    webServer.handleClient();

    // กดปุ่มค้าง 5 วินาที (เมื่อไม่ได้พูดอยู่กับบอร์ดหลัก) -> เข้าโหมดตั้งค่า Wi-Fi (AP)
    static uint32_t btnHoldStart = 0;
    const bool btnRawNow = readButton();
    if (!apMode && btnRawNow && (!mainLinked || !micStreaming)) {
        if (!btnHoldStart) btnHoldStart = now;
        if (now - btnHoldStart >= 5000) {
            btnHoldStart = 0;
            startSetupAp();
        }
    } else if (!btnRawNow) {
        btnHoldStart = 0;
    }

    if (apMode) {
        curState = State::SetupAp;
        updateLed();
        updateOledDisplay();
        delay(5);
        return;
    }

    static bool wasWifiUp = false;
    static uint32_t lastWifiRetryMs = 0;
    const bool wifiUp = (WiFi.status() == WL_CONNECTED);

    if (wifiUp && !wasWifiUp) {
        everConnectedWifi = true;
        xSemaphoreTake(udpMtx, portMAX_DELAY);
        udp.stop();
        udp.begin(kSatPort);
        xSemaphoreGive(udpMtx);
        Serial.printf("[WiFi] เชื่อมต่อแล้ว IP: %s (เข้าหน้าเว็บตั้งค่าได้ที่ http://javit-sat.local หรือ http://%s)\n",
                      WiFi.localIP().toString().c_str(), WiFi.localIP().toString().c_str());
        if (!mdnsStarted && MDNS.begin("javit-sat")) {
            mdnsStarted = true;
            MDNS.addService("http", "tcp", 80);
        }
        if (!ntpStarted) {
            ntpStarted = true;
            configTime(7 * 3600, 0, "pool.ntp.org", "time.google.com", "time.nist.gov");
        }
        lastHelloMs = 0;
    } else if (!wifiUp && wasWifiUp) {
        Serial.println("[WiFi] หลุดการเชื่อมต่อ — กำลังเชื่อมต่อใหม่อัตโนมัติ...");
        mainLinked = false;
        micStreaming = false;
        wakeModeActive = false;
        lastWifiRetryMs = now;
    }
    wasWifiUp = wifiUp;

    // ถ้าเปิดเครื่องมาแล้วต่อ Wi-Fi เดิมไม่ได้เกิน 25 วินาที -> เปิด AP ให้ตั้งค่า Wi-Fi ใหม่ได้ทันที
    if (!wifiUp) {
        if (!everConnectedWifi && wifiConnectStartMs && (now - wifiConnectStartMs) > 25000) {
            Serial.println("[WiFi] เชื่อมต่อไม่สำเร็จใน 25 วิ -> เปิดโหมดตั้งค่า (AP)");
            startSetupAp();
            return;
        }
        if (everConnectedWifi && (int32_t)(now - lastWifiRetryMs) > 8000) {
            lastWifiRetryMs = now;
            Serial.println("[WiFi] ลองเชื่อม Wi-Fi ใหม่...");
            WiFi.reconnect();
        }
        curState = State::ConnectingWifi;
        updateLed();
        updateOledDisplay();
        delay(10);
        return;
    }

    // แพ็กเก็ต UDP ถูกรับต่อเนื่องใน udpRxTask บน Core 0 แล้ว (ไม่ถูกบล็อกโดยจอ OLED / Web UI)
    now = millis();

    if (mainLinked && (int32_t)(now - lastMainRxMs) > (int32_t)kLinkTimeoutMs) {
        Serial.println("[SAT] ขาดการติดต่อจากบอร์ดหลัก กำลังค้นหาใหม่...");
        mainLinked = false;
        micStreaming = false;
        wakeModeActive = false;
    }

    if (!mainLinked) {
        if ((int32_t)(now - lastHelloMs) >= (int32_t)kHelloIntervalMs) {
            lastHelloMs = now;
            const char* name = "javit-sat-s3|v0.5.5";
            // ส่งทั้ง Unicast ไป IP ล่าสุด (ทะลุ Android Doze/HyperOS) และ Broadcast เผื่อ IP เปลี่ยน
            IPAddress unicastIp(0, 0, 0, 0);
            if (cfg.host[0]) unicastIp.fromString(cfg.host);
            else if (lastGoodMainIp != IPAddress(0, 0, 0, 0)) unicastIp = lastGoodMainIp;
            if (unicastIp != IPAddress(0, 0, 0, 0)) {
                sendUdp(unicastIp, MSG_HELLO, name, (uint16_t)strlen(name));
                delay(12);
            }
            sendUdp(IPAddress(255, 255, 255, 255), MSG_HELLO, name, (uint16_t)strlen(name));
        }
        curState = State::SearchingMain;
        updateLed();
        updateOledDisplay();
        delay(10);
        return;
    }

    if (!micStreaming && (int32_t)(now - lastPingMs) >= (int32_t)kPingIntervalMs) {
        lastPingMs = now;
        sendUdp(mainIp, MSG_PING, nullptr, 0);
    }

    // 0) ตรวจจบการตอบของ AI -> เปิดโหมดคุยต่อเนื่อง (Follow-up) อัตโนมัติถ้าเปิดใช้งาน
    static bool prevSpkActive = false;
    if (prevSpkActive && !spkActive && cfg.followUpSec > 0 && !micStreaming && mainLinked) {
        followUpTriggerAtMs = now + 380;
    }
    prevSpkActive = spkActive;
    if (followUpTriggerAtMs != 0 && (int32_t)(now - followUpTriggerAtMs) >= 0) {
        followUpTriggerAtMs = 0;
        if (!micStreaming && !spkActive && mainLinked && cfg.followUpSec > 0) {
            Serial.printf("[SAT] คุยต่อเนื่อง (%us)...\n", (unsigned)cfg.followUpSec);
            wakeStartMs = now;
            wakeLastVoiceMs = now;
            wakeHeardSpeech = false;
            wakeModeActive = true;
            isFollowUpTurn = true;
            micStreaming = true;
            sendCtrl(CTRL_START);
        }
    }

    // Mesh Auto-Roam ตอนพักจอ (Idle) เมื่อสัญญาณอ่อนกว่า -76 dBm ต่อเนื่อง 2 นาที
    static uint32_t weakRssiSinceMs = 0;
    static uint32_t lastRoamCheckMs = 0;
    if (cfg.meshRoam && wifiUp && !micStreaming && !spkActive) {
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

    // 1) ตรวจการเรียกคำปลุก (Wake Word)
    if (wakeWord.takeDetection()) {
        if (!micStreaming && !spkActive) {
            Serial.printf("[Wake] ได้ยินคำปลุก \"%s\" -> เริ่มฟังคำสั่ง...\n",
                          SatWakeWord::modelToLabel(wakeWord.model()));
            followUpTriggerAtMs = 0;
            isFollowUpTurn = false;
            chimeRequested = true;
            wakeStartMs = now;
            wakeLastVoiceMs = now;
            wakeHeardSpeech = false;
            wakeModeActive = true;
            micStreaming = true;
            sendCtrl(CTRL_START);
        }
    }

    // 2) ตรวจจบประโยคอัตโนมัติในโหมดคำปลุก (Auto-VAD)
    if (wakeModeActive && micStreaming) {
        const uint32_t noSpeechLimit = isFollowUpTurn
            ? (uint32_t)constrain((int)cfg.followUpSec, 3, 12) * 1000UL
            : kWakeNoSpeechMs;
        const bool silenceDone = wakeHeardSpeech && ((int32_t)(now - wakeLastVoiceMs) >= (int32_t)kWakeSilenceEndMs);
        const bool noSpeech    = !wakeHeardSpeech && ((int32_t)(now - wakeStartMs) >= (int32_t)noSpeechLimit);
        const bool tooLong     = ((int32_t)(now - wakeStartMs) >= (int32_t)kWakeMaxTalkMs);

        if (silenceDone || noSpeech || tooLong) {
            Serial.printf("[Wake] จบการฟัง (%s)\n",
                          silenceDone ? "เงียบหลังพูด" : (noSpeech ? "ไม่มีเสียงพูด" : "ครบ 15 วิ"));
            wakeModeActive = false;
            isFollowUpTurn = false;
            micStreaming = false;
            sendCtrl(CTRL_STOP);
        }
    }

    // 3) ตรวจปุ่มกดพูด (Push-to-Talk + Barge-in ใช้ร่วมกับคำปลุกได้ตลอดเวลา)
    static bool prevBtn = false;
    const bool btn = readButton();
    if (btn && !prevBtn) {
        wakeModeActive = false;
        if (spkActive || spkRing.count > 0) {
            Serial.println("[SAT] กดขัดจังหวะ (barge-in) เริ่มฟัง");
            micStreaming = true;
            spkRing.clear();
            sendCtrl(CTRL_INTERRUPT);
        } else {
            Serial.println("[SAT] กดปุ่มเริ่มพูด...");
            micStreaming = true;
            sendCtrl(CTRL_START);
        }
    } else if (!btn && prevBtn) {
        if (micStreaming && !wakeModeActive) {
            Serial.println("[SAT] ปล่อยปุ่ม รอ AI ตอบ...");
            micStreaming = false;
            sendCtrl(CTRL_STOP);
        }
    }
    prevBtn = btn;

    if (micStreaming) {
        curState = wakeModeActive ? State::TalkingWake : State::TalkingPtt;
    } else if (spkActive) {
        curState = State::Speaking;
    } else {
        curState = State::Idle;
    }

    updateLed();
    updateOledDisplay();
    delay(5);
}
