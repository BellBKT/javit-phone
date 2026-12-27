/**
 * JAVIT Satellite (Wi-Fi Mode) — บอร์ดลูกไมค์ + ลำโพงไร้สายสำหรับ ESP32-S3 Super Mini
 *
 * การทำงาน:
 *  - เชื่อม Wi-Fi เดียวกับบอร์ดหลัก (ตั้งค่าผ่าน Serial: set ssid / set pass หรือ set wifi <ssid> <pass>)
 *  - ค้นหาบอร์ดหลักอัตโนมัติผ่าน UDP broadcast (หรือกำหนด IP ด้วย set host <ip>)
 *  - กดปุ่มค้าง: ส่งเสียงไมค์ 16kHz PCM ไปบอร์ดหลัก (LED เขียว)
 *  - ปล่อยปุ่ม: บอร์ดหลักส่งเสียงให้ Gemini Live แล้วส่งเสียงตอบ 24kHz กลับมาเล่นที่ลำโพง (LED ม่วง)
 *  - กดปุ่มขณะ AI กำลังพูด: ขัดจังหวะ (barge-in) หยุดลำโพงแล้วเริ่มฟังทันที
 */
#include <Arduino.h>
#include <ESP_I2S.h>
#include <Preferences.h>
#include <WiFi.h>
#include <WiFiUdp.h>
#include <freertos/FreeRTOS.h>
#include <freertos/semphr.h>
#include <freertos/task.h>

#include "SatelliteProtocol.h"
#include "pins.h"

using namespace satproto;

// ---- ค่าคงที่ด้านเสียง ----
constexpr int      kMicShift        = 14;         // 32-bit -> 16-bit (ปรับได้ 12..16)
constexpr size_t   kSpkRingBytes    = 192000;     // ~4 วินาที @ 24kHz 16-bit ใน PSRAM
constexpr size_t   kSpkPrebufBytes  = 3840;       // 80ms jitter buffer ก่อนเริ่มเล่น
constexpr uint32_t kSpkTailMs       = 350;        // เงียบเกินนี้ให้ปิดแอมป์
constexpr uint32_t kHelloIntervalMs = 2000;
constexpr uint32_t kPingIntervalMs  = 3000;
constexpr uint32_t kLinkTimeoutMs   = 10000;

// ---- สถานะของบอร์ดลูก ----
enum class State : uint8_t {
    NoConfig,
    ConnectingWifi,
    SearchingMain,
    Idle,
    Talking,
    Speaking,
    ErrorFlash,
};

// ---- Ring Buffer สำหรับลำโพง (PSRAM) ----
struct SpkRing {
    uint8_t* buf = nullptr;
    size_t cap = 0, head = 0, tail = 0;
    volatile size_t count = 0;
    SemaphoreHandle_t mtx = nullptr;

    bool init(size_t capacity) {
        buf = (uint8_t*)ps_malloc(capacity);
        if (!buf) buf = (uint8_t*)malloc(capacity);
        if (!buf) return false;
        cap = capacity;
        mtx = xSemaphoreCreateMutex();
        return mtx != nullptr;
    }

    size_t write(const uint8_t* src, size_t len) {
        if (!buf || !len) return 0;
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
        if (!buf || !len) return 0;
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

// ---- การตั้งค่า (เก็บใน NVS) ----
struct Config {
    char ssid[64] = "";
    char pass[64] = "";
    char host[32] = "";   // เว้นว่าง = ค้นหาบอร์ดหลักอัตโนมัติ
    char key[48]  = "";   // รหัสลับร่วมกับบอร์ดหลัก (เว้นว่างได้)
    uint8_t volume = 80;  // 0..100
};

static Config cfg;
static Preferences prefs;
static I2SClass mic;
static I2SClass spk;
static WiFiUDP udp;
static SemaphoreHandle_t udpMtx = nullptr;
static SpkRing spkRing;

static volatile State curState = State::NoConfig;
static volatile bool mainLinked = false;
static IPAddress mainIp;
static uint32_t lastMainRxMs = 0;
static uint32_t lastHelloMs = 0;
static uint32_t lastPingMs = 0;
static uint32_t lastSpkRxMs = 0;
static uint32_t errorUntilMs = 0;
static volatile bool spkActive = false;
static volatile bool spkEndFlag = false;
static volatile bool micStreaming = false;
static uint16_t txSeq = 0;

static uint32_t statMicTx = 0;
static uint32_t statSpkRx = 0;

// ---- LED helper ----
static void setLed(uint8_t r, uint8_t g, uint8_t b) {
    rgbLedWrite(PIN_LED, r, g, b);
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
        case State::NoConfig:
            if (now - lastBlink > 800) { lastBlink = now; blinkOn = !blinkOn; }
            setLed(blinkOn ? 40 : 0, 0, 0);
            break;
        case State::ConnectingWifi:
        case State::SearchingMain:
            if (now - lastBlink > 300) { lastBlink = now; blinkOn = !blinkOn; }
            setLed(blinkOn ? 45 : 0, blinkOn ? 18 : 0, 0);
            break;
        case State::Idle:
            setLed(0, 0, 18);
            break;
        case State::Talking:
            setLed(0, 45, 0);
            break;
        case State::Speaking:
            setLed(35, 0, 45);
            break;
        case State::ErrorFlash:
            setLed(60, 0, 0);
            break;
    }
}

// ---- NVS ----
static void loadConfig() {
    prefs.begin("javitsat", true);
    prefs.getString("ssid", cfg.ssid, sizeof(cfg.ssid));
    prefs.getString("pass", cfg.pass, sizeof(cfg.pass));
    prefs.getString("host", cfg.host, sizeof(cfg.host));
    prefs.getString("key",  cfg.key,  sizeof(cfg.key));
    cfg.volume = prefs.getUChar("vol", 80);
    prefs.end();
}

static void saveConfig() {
    prefs.begin("javitsat", false);
    prefs.putString("ssid", cfg.ssid);
    prefs.putString("pass", cfg.pass);
    prefs.putString("host", cfg.host);
    prefs.putString("key",  cfg.key);
    prefs.putUChar("vol", cfg.volume);
    prefs.end();
}

// ---- ส่งแพ็กเก็ต UDP (thread-safe) ----
static bool sendUdp(const IPAddress& dst, MsgType type, const void* payload, uint16_t len) {
    if (WiFi.status() != WL_CONNECTED) return false;
    uint8_t pkt[kMaxPacket];
    xSemaphoreTake(udpMtx, portMAX_DELAY);
    const size_t total = buildPacket(pkt, type, txSeq++, payload, len, cfg.key);
    const bool ok = udp.beginPacket(dst, kMainPort) && udp.write(pkt, total) == total && udp.endPacket();
    xSemaphoreGive(udpMtx);
    return ok;
}

static void sendCtrl(CtrlCode code) {
    if (!mainLinked) return;
    uint8_t c = (uint8_t)code;
    // ส่งซ้ำ 2 ครั้งกันแพ็กเก็ต CTRL หล่นบน Wi-Fi
    sendUdp(mainIp, MSG_CTRL, &c, 1);
    delay(2);
    sendUdp(mainIp, MSG_CTRL, &c, 1);
}

// ---- เสียงบี๊ปสั้น ๆ ตอนเปิดเครื่อง ----
static void playBeep(uint16_t freqHz, uint16_t durMs) {
    digitalWrite(PIN_SPK_SD, HIGH);
    delay(5);
    int16_t buf[kSpkFrameSamples];
    const size_t totalSamples = (size_t)kSpkRate * durMs / 1000;
    size_t sent = 0;
    const float amp = 5000.0f * (cfg.volume / 100.0f);
    while (sent < totalSamples) {
        const size_t n = (totalSamples - sent < kSpkFrameSamples) ? (totalSamples - sent) : kSpkFrameSamples;
        for (size_t i = 0; i < n; i++) {
            buf[i] = (int16_t)(amp * sinf(2.0f * PI * freqHz * (sent + i) / kSpkRate));
        }
        spk.write((uint8_t*)buf, n * sizeof(int16_t));
        sent += n;
    }
    memset(buf, 0, sizeof(buf));
    for (int i = 0; i < 6; i++) spk.write((uint8_t*)buf, sizeof(buf));
    digitalWrite(PIN_SPK_SD, LOW);
}

// ---- Task ลำโพง (Core 0): เล่นเสียง 24kHz จาก spkRing ----
static void spkTask(void*) {
    int16_t buf[kSpkFrameSamples];
    int16_t zeros[kSpkFrameSamples];
    memset(zeros, 0, sizeof(zeros));
    bool ampOn = false;

    while (true) {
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
            // ขัดจังหวะ (barge-in): ปิดลำโพงทันที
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
            if (gain < 0.99f) {
                for (size_t i = 0; i < samples; i++) {
                    buf[i] = (int16_t)(buf[i] * gain);
                }
            }
            spk.write((uint8_t*)buf, samples * sizeof(int16_t));
        } else {
            const bool timedOut = (int32_t)(millis() - lastSpkRxMs) > (int32_t)kSpkTailMs;
            if (spkEndFlag || timedOut) {
                for (int i = 0; i < 6; i++) spk.write((uint8_t*)zeros, sizeof(zeros));
                digitalWrite(PIN_SPK_SD, LOW);
                ampOn = false;
                spkActive = false;
                spkEndFlag = false;
            } else {
                // แพ็กเก็ตมาช้าเล็กน้อย เติมความเงียบ 10ms รอ
                spk.write((uint8_t*)zeros, sizeof(zeros) / 2);
            }
        }
    }
}

// ---- Task ไมค์ (Core 1): อ่าน I2S0 16kHz ส่ง UDP เมื่อกดปุ่ม ----
static void micTask(void*) {
    int32_t raw[kMicFrameSamples];
    int16_t pcm[kMicFrameSamples];
    float dc = 0.0f;

    while (true) {
        const size_t got = mic.readBytes((char*)raw, sizeof(raw)) / sizeof(int32_t);
        if (got == 0) {
            vTaskDelay(pdMS_TO_TICKS(5));
            continue;
        }
        if (!micStreaming || !mainLinked) {
            // อัปเดต DC offset ไว้เรื่อย ๆ จะได้ไม่มีเสียงป๊อปตอนกดปุ่ม
            for (size_t i = 0; i < got; i += 8) {
                float s = (float)(raw[i] >> kMicShift);
                dc += 0.005f * (s - dc);
            }
            continue;
        }
        for (size_t i = 0; i < got; i++) {
            float s = (float)(raw[i] >> kMicShift);
            dc += 0.001f * (s - dc);
            int32_t v = (int32_t)(s - dc);
            if (v > 32767) v = 32767;
            else if (v < -32768) v = -32768;
            pcm[i] = (int16_t)v;
        }
        if (sendUdp(mainIp, MSG_MIC, pcm, (uint16_t)(got * sizeof(int16_t)))) {
            statMicTx++;
        }
    }
}

// ---- อ่านปุ่มแบบ debounce ----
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

// ---- รับแพ็กเก็ต UDP จากบอร์ดหลัก ----
static void pollUdp() {
    uint8_t rxBuf[kMaxPacket];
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
                    mainLinked = true;
                    Serial.printf("[SAT] เชื่อมต่อบอร์ดหลักแล้ว: %s\n", mainIp.toString().c_str());
                }
                break;
            case MSG_PONG:
                mainLinked = true;
                mainIp = remoteIp;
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

// ---- คำสั่ง Serial Console ----
static void printStatus() {
    Serial.println("--- JAVIT Satellite Status ---");
    Serial.printf("Wi-Fi SSID : %s (%s)\n", cfg.ssid[0] ? cfg.ssid : "(ยังไม่ตั้ง)",
                  WiFi.status() == WL_CONNECTED ? WiFi.localIP().toString().c_str() : "ไม่ได้เชื่อมต่อ");
    Serial.printf("Host config: %s\n", cfg.host[0] ? cfg.host : "(ค้นหาอัตโนมัติ)");
    Serial.printf("Main board : %s\n", mainLinked ? mainIp.toString().c_str() : "ยังไม่พบ");
    Serial.printf("Shared key : %s\n", cfg.key[0] ? "(ตั้งแล้ว)" : "(ไม่ได้ตั้ง)");
    Serial.printf("Volume     : %u%%\n", cfg.volume);
    Serial.printf("Packets    : MIC tx=%lu, SPK rx=%lu\n", (unsigned long)statMicTx, (unsigned long)statSpkRx);
    Serial.println("คำสั่ง: set wifi <ssid> <pass> | set ssid <ssid> | set pass <pass> | set host <ip|auto> | set key <secret|clear> | set vol <0-100> | status | reboot");
}

static void handleSerialLine(String line) {
    line.trim();
    if (!line.length()) return;

    if (line == "status" || line == "help") {
        printStatus();
        return;
    }
    if (line == "reboot") {
        Serial.println("กำลังรีบูต...");
        delay(200);
        ESP.restart();
    }
    if (line.startsWith("set wifi ")) {
        String rest = line.substring(9);
        rest.trim();
        int sp = rest.indexOf(' ');
        if (sp < 0) {
            Serial.println("รูปแบบ: set wifi <ssid> <pass> (ถ้าชื่อ Wi-Fi มีเว้นวรรค ให้ใช้ set ssid และ set pass แยกกัน)");
            return;
        }
        String ssid = rest.substring(0, sp);
        String pass = rest.substring(sp + 1);
        pass.trim();
        strncpy(cfg.ssid, ssid.c_str(), sizeof(cfg.ssid) - 1);
        cfg.ssid[sizeof(cfg.ssid) - 1] = '\0';
        strncpy(cfg.pass, pass.c_str(), sizeof(cfg.pass) - 1);
        cfg.pass[sizeof(cfg.pass) - 1] = '\0';
        saveConfig();
        Serial.printf("บันทึก Wi-Fi: %s แล้ว กำลังเชื่อมต่อ...\n", cfg.ssid);
        mainLinked = false;
        WiFi.disconnect(true);
        WiFi.begin(cfg.ssid, cfg.pass);
        return;
    }
    if (line.startsWith("set ssid ")) {
        String ssid = line.substring(9);
        ssid.trim();
        strncpy(cfg.ssid, ssid.c_str(), sizeof(cfg.ssid) - 1);
        cfg.ssid[sizeof(cfg.ssid) - 1] = '\0';
        saveConfig();
        Serial.printf("บันทึก SSID: %s (อย่าลืม set pass แล้ว reboot หรือพิมพ์ set pass)\n", cfg.ssid);
        return;
    }
    if (line.startsWith("set pass ")) {
        String pass = line.substring(9);
        pass.trim();
        strncpy(cfg.pass, pass.c_str(), sizeof(cfg.pass) - 1);
        cfg.pass[sizeof(cfg.pass) - 1] = '\0';
        saveConfig();
        Serial.println("บันทึกรหัส Wi-Fi แล้ว กำลังเชื่อมต่อ...");
        if (cfg.ssid[0]) {
            mainLinked = false;
            WiFi.disconnect(true);
            WiFi.begin(cfg.ssid, cfg.pass);
        }
        return;
    }
    if (line.startsWith("set host ")) {
        String h = line.substring(9);
        h.trim();
        if (h == "auto" || h == "clear") cfg.host[0] = '\0';
        else {
            strncpy(cfg.host, h.c_str(), sizeof(cfg.host) - 1);
            cfg.host[sizeof(cfg.host) - 1] = '\0';
        }
        saveConfig();
        mainLinked = false;
        Serial.printf("บันทึก Host: %s\n", cfg.host[0] ? cfg.host : "(ค้นหาอัตโนมัติ)");
        return;
    }
    if (line.startsWith("set key ")) {
        String k = line.substring(8);
        k.trim();
        if (k == "clear" || k == "none") cfg.key[0] = '\0';
        else {
            strncpy(cfg.key, k.c_str(), sizeof(cfg.key) - 1);
            cfg.key[sizeof(cfg.key) - 1] = '\0';
        }
        saveConfig();
        mainLinked = false;
        Serial.printf("บันทึก Key: %s\n", cfg.key[0] ? "(ตั้งแล้ว)" : "(ล้างแล้ว)");
        return;
    }
    if (line.startsWith("set vol ")) {
        int v = line.substring(8).toInt();
        if (v < 0) v = 0;
        if (v > 100) v = 100;
        cfg.volume = (uint8_t)v;
        saveConfig();
        Serial.printf("ระดับเสียง: %u%%\n", cfg.volume);
        return;
    }
    Serial.println("ไม่รู้จักคำสั่ง พิมพ์ help เพื่อดูรายการคำสั่ง");
}

static void pollSerial() {
    static String line;
    while (Serial.available()) {
        char c = (char)Serial.read();
        if (c == '\r') continue;
        if (c == '\n') {
            handleSerialLine(line);
            line = "";
        } else if (line.length() < 160) {
            line += c;
        }
    }
}

void setup() {
    Serial.begin(115200);
    delay(1200);
    pinMode(PIN_BUTTON, INPUT_PULLUP);
    pinMode(PIN_SPK_SD, OUTPUT);
    digitalWrite(PIN_SPK_SD, LOW);
    setLed(40, 15, 0);

    Serial.println("\n=== JAVIT Satellite (Wi-Fi Mode) ===");
    Serial.printf("PSRAM: %u bytes\n", (unsigned)ESP.getPsramSize());

    loadConfig();
    udpMtx = xSemaphoreCreateMutex();

    if (!spkRing.init(kSpkRingBytes)) {
        Serial.println("ERROR: จองหน่วยความจำ SpkRing ไม่ได้");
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

    playBeep(1000, 150);

    WiFi.mode(WIFI_STA);
    WiFi.setSleep(false);  // ลด latency ของ UDP เสียง
    if (cfg.ssid[0]) {
        Serial.printf("[WiFi] กำลังเชื่อมต่อ %s...\n", cfg.ssid);
        WiFi.begin(cfg.ssid, cfg.pass);
        curState = State::ConnectingWifi;
    } else {
        Serial.println("[WiFi] ยังไม่ได้ตั้งค่า Wi-Fi พิมพ์: set wifi <ssid> <pass>");
        curState = State::NoConfig;
    }
    udp.begin(kSatPort);

    xTaskCreatePinnedToCore(spkTask, "sat_spk", 4096, nullptr, 5, nullptr, 0);
    xTaskCreatePinnedToCore(micTask, "sat_mic", 4096, nullptr, 4, nullptr, 1);

    printStatus();
}

void loop() {
    pollSerial();

    uint32_t now = millis();
    static bool wasWifiUp = false;
    const bool wifiUp = (WiFi.status() == WL_CONNECTED);

    if (wifiUp && !wasWifiUp) {
        Serial.printf("[WiFi] เชื่อมต่อแล้ว IP: %s (กำลังหาบอร์ดหลัก...)\n", WiFi.localIP().toString().c_str());
        lastHelloMs = 0;
    } else if (!wifiUp && wasWifiUp) {
        Serial.println("[WiFi] หลุดการเชื่อมต่อ");
        mainLinked = false;
        micStreaming = false;
    }
    wasWifiUp = wifiUp;

    if (!cfg.ssid[0]) {
        curState = State::NoConfig;
        updateLed();
        delay(20);
        return;
    }

    if (!wifiUp) {
        curState = State::ConnectingWifi;
        updateLed();
        delay(20);
        return;
    }

    pollUdp();
    now = millis();

    // ตรวจ timeout การเชื่อมต่อบอร์ดหลัก
    if (mainLinked && (int32_t)(now - lastMainRxMs) > (int32_t)kLinkTimeoutMs) {
        Serial.println("[SAT] ขาดการติดต่อจากบอร์ดหลัก กำลังค้นหาใหม่...");
        mainLinked = false;
        micStreaming = false;
    }

    // ค้นหาบอร์ดหลัก หรือส่ง PING รักษาการเชื่อมต่อ
    if (!mainLinked) {
        if (now - lastHelloMs >= kHelloIntervalMs) {
            lastHelloMs = now;
            IPAddress target(255, 255, 255, 255);
            if (cfg.host[0]) target.fromString(cfg.host);
            const char* name = "javit-sat-s3";
            sendUdp(target, MSG_HELLO, name, (uint16_t)strlen(name));
        }
        curState = State::SearchingMain;
        updateLed();
        delay(10);
        return;
    }

    if (!micStreaming && !spkActive && (now - lastPingMs >= kPingIntervalMs)) {
        lastPingMs = now;
        sendUdp(mainIp, MSG_PING, nullptr, 0);
    }

    // จัดการปุ่มกดพูด (Push-to-Talk + Barge-in)
    static bool prevBtn = false;
    const bool btn = readButton();
    if (btn && !prevBtn) {
        if (spkActive || spkRing.count > 0) {
            Serial.println("[SAT] กดขัดจังหวะ (barge-in) เริ่มฟัง");
            micStreaming = true;
            spkRing.clear();
            sendCtrl(CTRL_INTERRUPT);
        } else {
            Serial.println("[SAT] เริ่มพูด...");
            micStreaming = true;
            sendCtrl(CTRL_START);
        }
    } else if (!btn && prevBtn) {
        if (micStreaming) {
            Serial.println("[SAT] จบการพูด รอ AI ตอบ...");
            micStreaming = false;
            sendCtrl(CTRL_STOP);
        }
    }
    prevBtn = btn;

    if (micStreaming) {
        curState = State::Talking;
    } else if (spkActive) {
        curState = State::Speaking;
    } else {
        curState = State::Idle;
    }

    updateLed();
    delay(5);
}
