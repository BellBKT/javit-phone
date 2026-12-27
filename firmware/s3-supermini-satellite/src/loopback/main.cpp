/**
 * ทดสอบฮาร์ดแวร์บอร์ดลูก JAVIT
 *  - กดปุ่มค้าง = อัดเสียง (สูงสุด 5 วินาที, LED เขียว) และพิมพ์ระดับเสียงออก Serial
 *  - ปล่อยปุ่ม  = เล่นเสียงที่อัดกลับออกลำโพง (LED ม่วง)
 * ใช้อัดก่อนแล้วค่อยเล่น (ไม่เล่นสด) เพื่อไม่ให้ลำโพงกับไมค์หอน
 */
#include <Arduino.h>
#include <ESP_I2S.h>
#include "pins.h"

constexpr uint32_t kRate = 16000;          // Gemini Live ใช้ 16kHz ขาเข้า
constexpr uint32_t kMaxSec = 5;
constexpr size_t kMaxSamples = kRate * kMaxSec;
constexpr size_t kChunk = 320;             // 20ms
constexpr int kMicShift = 14;              // 32-bit -> 16-bit พร้อมขยาย 4 เท่า (ปรับได้ 12..16)
constexpr float kVolume = 0.8f;

I2SClass mic;
I2SClass spk;
int16_t* rec = nullptr;
size_t recLen = 0;

static void led(uint8_t r, uint8_t g, uint8_t b) { rgbLedWrite(PIN_LED, r, g, b); }

static bool buttonDown() {
    static bool state = false;
    static uint32_t changedAt = 0;
    const bool raw = digitalRead(PIN_BUTTON) == LOW;
    if (raw != state && millis() - changedAt > 30) {   // debounce 30ms
        state = raw;
        changedAt = millis();
    }
    return state;
}

static void record() {
    led(0, 40, 0);
    recLen = 0;
    int32_t raw[kChunk];
    float dc = 0;                              // ตัดค่า DC ของไมค์
    uint32_t lastPrint = 0;
    int32_t peak = 0;

    while (buttonDown() && recLen < kMaxSamples) {
        const size_t got = mic.readBytes((char*)raw, sizeof(raw)) / sizeof(int32_t);
        for (size_t i = 0; i < got && recLen < kMaxSamples; i++) {
            float s = (float)(raw[i] >> kMicShift);
            dc += 0.001f * (s - dc);
            int32_t v = (int32_t)(s - dc);
            v = constrain(v, -32768, 32767);
            rec[recLen++] = (int16_t)v;
            const int32_t a = v < 0 ? -v : v;
            if (a > peak) peak = a;
        }
        if (millis() - lastPrint > 100) {
            const int bars = (int)map(peak, 0, 32767, 0, 50);
            Serial.printf("MIC %6ld |%.*s\n", (long)peak, bars, "##################################################");
            peak = 0;
            lastPrint = millis();
        }
    }
    Serial.printf("อัดได้ %.2f วินาที\n", recLen / (float)kRate);
    if (recLen >= kMaxSamples) {
        while (buttonDown()) delay(10);        // ครบ 5 วิแล้ว รอปล่อยปุ่ม
    }
}

static void play() {
    if (recLen == 0) return;
    led(30, 0, 40);
    digitalWrite(PIN_SPK_SD, HIGH);
    delay(5);
    int16_t buf[kChunk];
    for (size_t pos = 0; pos < recLen; pos += kChunk) {
        const size_t n = (recLen - pos < kChunk) ? recLen - pos : kChunk;
        for (size_t i = 0; i < n; i++) buf[i] = (int16_t)(rec[pos + i] * kVolume);
        spk.write((uint8_t*)buf, n * sizeof(int16_t));
    }
    memset(buf, 0, sizeof(buf));               // ดันความเงียบตามให้ DMA เล่นจนหมด
    for (int i = 0; i < 8; i++) spk.write((uint8_t*)buf, sizeof(buf));
    digitalWrite(PIN_SPK_SD, LOW);
    Serial.println("เล่นจบ");
}

void setup() {
    Serial.begin(115200);
    delay(1500);
    pinMode(PIN_BUTTON, INPUT_PULLUP);
    pinMode(PIN_SPK_SD, OUTPUT);
    digitalWrite(PIN_SPK_SD, LOW);
    led(40, 15, 0);

    Serial.printf("\nJAVIT Satellite - loopback test\nPSRAM: %u bytes\n", (unsigned)ESP.getPsramSize());
    rec = (int16_t*)ps_malloc(kMaxSamples * sizeof(int16_t));
    if (!rec) {
        Serial.println("ERROR: ไม่มี PSRAM");
        led(60, 0, 0);
        while (true) delay(1000);
    }

    mic.setPins(PIN_MIC_SCK, PIN_MIC_WS, -1, PIN_MIC_SD);
    if (!mic.begin(I2S_MODE_STD, kRate, I2S_DATA_BIT_WIDTH_32BIT, I2S_SLOT_MODE_MONO, I2S_STD_SLOT_LEFT)) {
        Serial.println("ERROR: เริ่ม I2S ไมค์ไม่ได้");
        led(60, 0, 0);
        while (true) delay(1000);
    }
    spk.setPins(PIN_SPK_BCLK, PIN_SPK_LRC, PIN_SPK_DIN);
    if (!spk.begin(I2S_MODE_STD, kRate, I2S_DATA_BIT_WIDTH_16BIT, I2S_SLOT_MODE_MONO)) {
        Serial.println("ERROR: เริ่ม I2S ลำโพงไม่ได้");
        led(60, 0, 0);
        while (true) delay(1000);
    }

    // เสียงบี๊ปสั้น ๆ ยืนยันว่าลำโพงทำงาน
    digitalWrite(PIN_SPK_SD, HIGH);
    int16_t beep[kChunk];
    for (int c = 0; c < 10; c++) {             // 200ms ที่ 1kHz
        for (size_t i = 0; i < kChunk; i++) {
            beep[i] = (int16_t)(6000 * sinf(2 * PI * 1000 * (c * kChunk + i) / kRate));
        }
        spk.write((uint8_t*)beep, sizeof(beep));
    }
    memset(beep, 0, sizeof(beep));
    for (int i = 0; i < 8; i++) spk.write((uint8_t*)beep, sizeof(beep));
    digitalWrite(PIN_SPK_SD, LOW);

    Serial.println("พร้อม: กดปุ่มค้างเพื่ออัด ปล่อยเพื่อฟัง");
    led(0, 0, 20);
}

void loop() {
    if (buttonDown()) {
        record();
        play();
        led(0, 0, 20);
    }
    delay(5);
}
