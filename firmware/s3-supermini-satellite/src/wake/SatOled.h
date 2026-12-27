/**
 * @file SatOled.h
 * @brief ไดรเวอร์จอ OLED SSD1306 0.96" (128x64 I2C) น้ำหนักเบา (ไม่พึ่งไลบรารีภายนอก)
 *        - ตอนรับคำสั่ง/พูดตอบ: หน้าหุ่นยนต์ (ตากระพริบ/ขยับ + ปากขยับตามระดับเสียงจริง)
 *        - ตอนว่าง (Idle): นาฬิกาตัวใหญ่ (HH:MM) + วันที่ตัวเล็กด้านล่าง + สถานะ Wi-Fi/บอร์ดหลัก
 *        - ตรวจจับจออัตโนมัติ (0x3C / 0x3D) ถ้าไม่ได้ต่อจอจะข้ามให้เองโดยไม่ค้าง
 */
#pragma once

#include <Arduino.h>
#include <stdint.h>

enum class OledMode : uint8_t {
    Boot = 0,
    SetupAp,
    ConnectingWifi,
    SearchingMain,
    IdleClock,
    Listening,
    Speaking,
    Error,
};

class SatOled {
public:
    bool begin(int pinSda, int pinScl, bool flip180 = true, uint8_t brightnessPct = 80);
    void setFlip(bool flip180);
    void setBrightness(uint8_t percent);  // 0 = ปิดจอ, 1..100 = หรี่แสงถึงสว่างสุด
    bool isFlipped() const { return _flipped; }
    uint8_t brightness() const { return _brightness; }
    bool ready() const { return _ready; }
    uint8_t address() const { return _addr; }

    void render(OledMode mode,
                float audioLevel,
                bool wifiUp,
                bool mainLinked,
                const char* subText = nullptr);

private:
    void cmd(uint8_t c);
    void flush();
    void clear();
    void setPixel(int x, int y, bool on = true);
    void fillRect(int x, int y, int w, int h, bool on = true);
    void fillRoundRect(int x, int y, int w, int h, int r, bool on = true);
    void drawHLine(int x, int y, int w, bool on = true);
    void drawVLine(int x, int y, int h, bool on = true);
    void drawChar5x7(int x, int y, char c, uint8_t scale = 1);
    void drawText5x7(int x, int y, const char* text, uint8_t scale = 1);
    void drawTextCentered(int y, const char* text, uint8_t scale = 1);
    void drawBigDigit(int x, int y, int digit);
    void drawFace(bool speaking, float level, uint32_t now);
    void drawClock(bool wifiUp, bool mainLinked, uint32_t now);
    void drawStatusIcons(bool wifiUp, bool mainLinked);

    bool _ready = false;
    bool _flipped = true;
    uint8_t _brightness = 80;
    uint8_t _appliedBrightness = 255;
    bool _panelOn = true;
    uint8_t _addr = 0x3C;
    uint32_t _lastDrawMs = 0;
    uint8_t _fb[128 * 8] = {0};  // 1024 bytes
};
