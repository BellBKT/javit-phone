#include "SatOled.h"

#include <Wire.h>
#include <math.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

namespace {

// ฟอนต์ ASCII 5x7 (0x20..0x5F) แบบกะทัดรัด (320 bytes)
static const uint8_t kFont5x7[][5] PROGMEM = {
    {0x00,0x00,0x00,0x00,0x00}, // ' '
    {0x00,0x00,0x5F,0x00,0x00}, // '!'
    {0x00,0x07,0x00,0x07,0x00}, // '"'
    {0x14,0x7F,0x14,0x7F,0x14}, // '#'
    {0x24,0x2A,0x7F,0x2A,0x12}, // '$'
    {0x23,0x13,0x08,0x64,0x62}, // '%'
    {0x36,0x49,0x55,0x22,0x50}, // '&'
    {0x00,0x05,0x03,0x00,0x00}, // '''
    {0x00,0x1C,0x22,0x41,0x00}, // '('
    {0x00,0x41,0x22,0x1C,0x00}, // ')'
    {0x14,0x08,0x3E,0x08,0x14}, // '*'
    {0x08,0x08,0x3E,0x08,0x08}, // '+'
    {0x00,0x50,0x30,0x00,0x00}, // ','
    {0x08,0x08,0x08,0x08,0x08}, // '-'
    {0x00,0x60,0x60,0x00,0x00}, // '.'
    {0x20,0x10,0x08,0x04,0x02}, // '/'
    {0x3E,0x51,0x49,0x45,0x3E}, // '0'
    {0x00,0x42,0x7F,0x40,0x00}, // '1'
    {0x42,0x61,0x51,0x49,0x46}, // '2'
    {0x21,0x41,0x45,0x4B,0x31}, // '3'
    {0x18,0x14,0x12,0x7F,0x10}, // '4'
    {0x27,0x45,0x45,0x45,0x39}, // '5'
    {0x3C,0x4A,0x49,0x49,0x30}, // '6'
    {0x01,0x71,0x09,0x05,0x03}, // '7'
    {0x36,0x49,0x49,0x49,0x36}, // '8'
    {0x06,0x49,0x49,0x29,0x1E}, // '9'
    {0x00,0x36,0x36,0x00,0x00}, // ':'
    {0x00,0x56,0x36,0x00,0x00}, // ';'
    {0x08,0x14,0x22,0x41,0x00}, // '<'
    {0x14,0x14,0x14,0x14,0x14}, // '='
    {0x00,0x41,0x22,0x14,0x08}, // '>'
    {0x02,0x01,0x51,0x09,0x06}, // '?'
    {0x32,0x49,0x79,0x41,0x3E}, // '@'
    {0x7E,0x11,0x11,0x11,0x7E}, // 'A'
    {0x7F,0x49,0x49,0x49,0x36}, // 'B'
    {0x3E,0x41,0x41,0x41,0x22}, // 'C'
    {0x7F,0x41,0x41,0x22,0x1C}, // 'D'
    {0x7F,0x49,0x49,0x49,0x41}, // 'E'
    {0x7F,0x09,0x09,0x09,0x01}, // 'F'
    {0x3E,0x41,0x49,0x49,0x7A}, // 'G'
    {0x7F,0x08,0x08,0x08,0x7F}, // 'H'
    {0x00,0x41,0x7F,0x41,0x00}, // 'I'
    {0x20,0x40,0x41,0x3F,0x01}, // 'J'
    {0x7F,0x08,0x14,0x22,0x41}, // 'K'
    {0x7F,0x40,0x40,0x40,0x40}, // 'L'
    {0x7F,0x02,0x0C,0x02,0x7F}, // 'M'
    {0x7F,0x04,0x08,0x10,0x7F}, // 'N'
    {0x3E,0x41,0x41,0x41,0x3E}, // 'O'
    {0x7F,0x09,0x09,0x09,0x06}, // 'P'
    {0x3E,0x41,0x51,0x21,0x5E}, // 'Q'
    {0x7F,0x09,0x19,0x29,0x46}, // 'R'
    {0x46,0x49,0x49,0x49,0x31}, // 'S'
    {0x01,0x01,0x7F,0x01,0x01}, // 'T'
    {0x3F,0x40,0x40,0x40,0x3F}, // 'U'
    {0x1F,0x20,0x40,0x20,0x1F}, // 'V'
    {0x3F,0x40,0x38,0x40,0x3F}, // 'W'
    {0x63,0x14,0x08,0x14,0x63}, // 'X'
    {0x07,0x08,0x70,0x08,0x07}, // 'Y'
    {0x61,0x51,0x49,0x45,0x43}, // 'Z'
    {0x00,0x7F,0x41,0x41,0x00}, // '['
    {0x02,0x04,0x08,0x10,0x20}, // '\'
    {0x00,0x41,0x41,0x7F,0x00}, // ']'
    {0x04,0x02,0x01,0x02,0x04}, // '^'
    {0x40,0x40,0x40,0x40,0x40}, // '_'
};

// บิตมาสก์ 7-Segment สำหรับนาฬิกาตัวใหญ่ (a=0,b=1,c=2,d=3,e=4,f=5,g=6)
static const uint8_t kSegMask[10] = {
    0x3F, // 0: a b c d e f
    0x06, // 1: b c
    0x5B, // 2: a b d e g
    0x4F, // 3: a b c d g
    0x66, // 4: b c f g
    0x6D, // 5: a c d f g
    0x7D, // 6: a c d e f g
    0x07, // 7: a b c
    0x7F, // 8: a b c d e f g
    0x6F, // 9: a b c d f g
};

static const char* kWeekdays[7] = {"SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"};

bool probeAddr(uint8_t addr) {
    Wire.beginTransmission(addr);
    return Wire.endTransmission() == 0;
}

}  // namespace

void SatOled::cmd(uint8_t c) {
    Wire.beginTransmission(_addr);
    Wire.write(0x00);
    Wire.write(c);
    Wire.endTransmission();
}

bool SatOled::begin(int pinSda, int pinScl, bool flip180, uint8_t brightnessPct) {
    Wire.begin(pinSda, pinScl);
    Wire.setClock(400000);

    if (probeAddr(0x3C)) {
        _addr = 0x3C;
    } else if (probeAddr(0x3D)) {
        _addr = 0x3D;
    } else {
        _ready = false;
        return false;
    }

    // ลำดับ Initialize มาตรฐาน SSD1306 128x64
    static const uint8_t kInitSeq[] = {
        0xAE,       // Display OFF
        0xD5, 0x80, // Display clock divide
        0xA8, 0x3F, // Multiplex 64
        0xD3, 0x00, // Display offset 0
        0x40,       // Start line 0
        0x8D, 0x14, // Charge pump ON
        0x20, 0x00, // Horizontal addressing mode
        0xA1,       // Segment remap (will be updated by setFlip)
        0xC8,       // COM scan dec (will be updated by setFlip)
        0xDA, 0x12, // COM pins
        0x81, 0xCF, // Contrast
        0xD9, 0xF1, // Pre-charge
        0xDB, 0x40, // VCOMH deselect
        0xA4,       // Resume RAM display
        0xA6,       // Normal display (not inverted)
        0x2E,       // Deactivate scroll
        0xAF        // Display ON
    };
    for (uint8_t c : kInitSeq) cmd(c);

    _ready = true;
    _panelOn = true;
    _appliedBrightness = 255;
    setFlip(flip180);
    setBrightness(brightnessPct);
    clear();
    drawTextCentered(18, "JAVIT SAT", 2);
    drawTextCentered(42, "v0.5.2 OLED READY", 1);
    flush();
    return true;
}

void SatOled::setBrightness(uint8_t percent) {
    if (percent > 100) percent = 100;
    _brightness = percent;
    if (!_ready || percent == _appliedBrightness) return;
    _appliedBrightness = percent;

    if (percent == 0) {
        if (_panelOn) {
            cmd(0xAE);  // ปิดจอสนิทเมื่อตั้ง 0%
            _panelOn = false;
        }
        return;
    }
    if (!_panelOn) {
        cmd(0xAF);
        _panelOn = true;
    }

    // โหมดหรี่แสงพิเศษสำหรับกลางคืน (1..15%): ลดทั้ง Pre-charge + VCOMH + Contrast ให้แสงนุ่มตาจริง ๆ
    if (percent <= 15) {
        const uint8_t c = (uint8_t)(1 + (percent * 14) / 15);  // 1..15
        cmd(0xD9); cmd(0x11);  // Pre-charge ต่ำสุด
        cmd(0xDB); cmd(0x00);  // VCOMH ต่ำสุด
        cmd(0x81); cmd(c);
    } else {
        const uint8_t c = (uint8_t)(20 + ((uint32_t)(percent - 15) * 235) / 85);  // 20..255
        cmd(0xD9); cmd(0xF1);
        cmd(0xDB); cmd(0x40);
        cmd(0x81); cmd(c);
    }
}

void SatOled::setFlip(bool flip180) {
    _flipped = flip180;
    if (!_ready) return;
    // 0° = 0xA1 + 0xC8 | 180° = 0xA0 + 0xC0
    cmd(flip180 ? 0xA0 : 0xA1);
    cmd(flip180 ? 0xC0 : 0xC8);
    _lastDrawMs = 0;  // บังคับวาดใหม่ทันที
    flush();
}

void SatOled::clear() {
    memset(_fb, 0, sizeof(_fb));
}

void SatOled::setPixel(int x, int y, bool on) {
    if (x < 0 || x >= 128 || y < 0 || y >= 64) return;
    const int idx = x + (y >> 3) * 128;
    const uint8_t mask = (uint8_t)(1u << (y & 7));
    if (on) _fb[idx] |= mask;
    else _fb[idx] &= (uint8_t)~mask;
}

void SatOled::drawHLine(int x, int y, int w, bool on) {
    for (int i = 0; i < w; ++i) setPixel(x + i, y, on);
}

void SatOled::drawVLine(int x, int y, int h, bool on) {
    for (int i = 0; i < h; ++i) setPixel(x, y + i, on);
}

void SatOled::fillRect(int x, int y, int w, int h, bool on) {
    for (int dy = 0; dy < h; ++dy) {
        for (int dx = 0; dx < w; ++dx) setPixel(x + dx, y + dy, on);
    }
}

void SatOled::fillRoundRect(int x, int y, int w, int h, int r, bool on) {
    if (w <= 0 || h <= 0) return;
    if (r > w / 2) r = w / 2;
    if (r > h / 2) r = h / 2;
    for (int dy = 0; dy < h; ++dy) {
        int inset = 0;
        if (dy < r) {
            int d = r - dy;
            inset = r - (int)sqrtf((float)(r * r - d * d));
        } else if (dy >= h - r) {
            int d = dy - (h - r - 1);
            inset = r - (int)sqrtf((float)(r * r - d * d));
        }
        drawHLine(x + inset, y + dy, w - inset * 2, on);
    }
}

void SatOled::drawChar5x7(int x, int y, char c, uint8_t scale) {
    if (c >= 'a' && c <= 'z') c = (char)(c - 'a' + 'A');
    if (c < 0x20 || c > 0x5F) c = ' ';
    const uint8_t* col = kFont5x7[c - 0x20];
    for (int cx = 0; cx < 5; ++cx) {
        const uint8_t bits = pgm_read_byte(&col[cx]);
        for (int cy = 0; cy < 7; ++cy) {
            if (bits & (1u << cy)) {
                fillRect(x + cx * scale, y + cy * scale, scale, scale, true);
            }
        }
    }
}

void SatOled::drawText5x7(int x, int y, const char* text, uint8_t scale) {
    if (!text) return;
    int cx = x;
    while (*text) {
        drawChar5x7(cx, y, *text++, scale);
        cx += 6 * scale;
    }
}

void SatOled::drawTextCentered(int y, const char* text, uint8_t scale) {
    if (!text) return;
    const int len = (int)strlen(text);
    const int totalW = len * 6 * scale - scale;
    const int x = (128 - totalW) / 2;
    drawText5x7(x < 0 ? 0 : x, y, text, scale);
}

// วาดตัวเลข 7-Segment ขนาดใหญ่ 22x36 พิกเซล (คมชัดเต็มตาสำหรับนาฬิกา)
void SatOled::drawBigDigit(int x, int y, int digit) {
    if (digit < 0 || digit > 9) return;
    const uint8_t m = kSegMask[digit];
    const int t = 4;    // ความหนาเส้น
    const int w = 22;   // กว้าง
    const int h = 36;   // สูง
    const int mid = h / 2 - t / 2;

    if (m & 0x01) fillRoundRect(x + 2, y, w - 4, t, 1, true);                      // a (บน)
    if (m & 0x02) fillRoundRect(x + w - t, y + 2, t, h / 2 - 3, 1, true);          // b (ขวาบน)
    if (m & 0x04) fillRoundRect(x + w - t, y + h / 2 + 1, t, h / 2 - 3, 1, true);  // c (ขวาล่าง)
    if (m & 0x08) fillRoundRect(x + 2, y + h - t, w - 4, t, 1, true);              // d (ล่าง)
    if (m & 0x10) fillRoundRect(x, y + h / 2 + 1, t, h / 2 - 3, 1, true);          // e (ซ้ายล่าง)
    if (m & 0x20) fillRoundRect(x, y + 2, t, h / 2 - 3, 1, true);                  // f (ซ้ายบน)
    if (m & 0x40) fillRoundRect(x + 2, y + mid, w - 4, t, 1, true);                // g (กลาง)
}

void SatOled::drawStatusIcons(bool wifiUp, bool mainLinked) {
    // ไอคอน Wi-Fi ซ้ายบน
    if (wifiUp) {
        fillRect(2, 6, 2, 2, true);
        fillRect(5, 4, 2, 4, true);
        fillRect(8, 2, 2, 6, true);
    } else {
        drawText5x7(2, 1, "NO WIFI", 1);
    }
    // ไอคอนสถานะเชื่อมบอร์ดหลัก ขวาบน
    drawText5x7(86, 1, mainLinked ? "LINKED" : "SEARCH", 1);
}

void SatOled::drawFace(bool speaking, float level, uint32_t now) {
    if (level < 0.0f) level = 0.0f;
    if (level > 1.0f) level = 1.0f;

    // กระพริบตาทุก ๆ 3.4 วินาที (หลับตา 130 ms)
    const uint32_t phase = now % 3400;
    const bool blink = (phase > 3270);

    // ลูกตาขยับเบา ๆ ซ้าย-ขวา
    const int lookX = (int)(sinf((float)now * 0.0022f) * 4.0f);
    const int eyeW = 24;
    const int eyeH = blink ? 3 : (speaking ? 16 : 20);
    const int eyeY = blink ? 20 : (speaking ? 12 : 10);
    const int leftX = 24 + lookX;
    const int rightX = 80 + lookX;

    fillRoundRect(leftX, eyeY, eyeW, eyeH, blink ? 1 : 6, true);
    fillRoundRect(rightX, eyeY, eyeW, eyeH, blink ? 1 : 6, true);

    if (!blink && speaking) {
        // ตายิ้มโค้งด้านล่างเวลา AI กำลังพูดตอบ
        fillRoundRect(leftX + 3, eyeY + 10, eyeW - 6, 8, 4, false);
        fillRoundRect(rightX + 3, eyeY + 10, eyeW - 6, 8, 4, false);
    } else if (!blink) {
        // รูม่านตาเล็ก ๆ ตอนกำลังตั้งใจฟัง
        fillRect(leftX + 10, eyeY + 8, 4, 4, false);
        fillRect(rightX + 10, eyeY + 8, 4, 4, false);
    }

    // ปากขยับตามระดับเสียงจริง (ไมค์ตอนฟัง / ลำโพงตอนพูดตอบ)
    const int mouthMaxH = speaking ? 16 : 12;
    int mouthH = 3 + (int)(level * (float)mouthMaxH);
    if (speaking && mouthH < 5) {
        // ขยับปากเบา ๆ เป็นจังหวะระหว่างพูดแม้ช่วงเงียบสั้น ๆ
        mouthH = 4 + (int)(fabsf(sinf((float)now * 0.018f)) * 4.0f);
    }
    const int mouthW = speaking ? (26 + (int)(level * 18.0f)) : (20 + (int)(level * 14.0f));
    const int mouthX = (128 - mouthW) / 2;
    const int mouthY = 46 - mouthH / 2;
    fillRoundRect(mouthX, mouthY, mouthW, mouthH, 3, true);
    if (mouthH >= 8) {
        // ช่องปากด้านในให้ดูมีมิติ
        fillRoundRect(mouthX + 3, mouthY + 3, mouthW - 6, mouthH - 6, 2, false);
    }

    // ข้อความเล็ก ๆ บอกโหมดมุมล่าง
    drawText5x7(2, 56, speaking ? "AI" : "MIC", 1);
    // แถบระดับเสียงเล็ก ๆ มุมขวาล่าง
    const int barW = (int)(level * 28.0f);
    if (barW > 0) fillRect(126 - barW, 58, barW, 4, true);
}

void SatOled::drawClock(bool wifiUp, bool mainLinked, uint32_t now) {
    drawStatusIcons(wifiUp, mainLinked);

    struct tm ti{};
    if (getLocalTime(&ti, 0) && ti.tm_year >= 124) {
        // นาฬิกาตัวใหญ่ HH:MM (แถวกลาง y=13..49)
        const int h = ti.tm_hour;
        const int m = ti.tm_min;
        drawBigDigit(6, 13, h / 10);
        drawBigDigit(32, 13, h % 10);

        // จุดทวิภาค ":" กระพริบทุก 0.5 วินาที
        if ((now / 500) % 2 == 0) {
            fillRect(62, 22, 4, 4, true);
            fillRect(62, 36, 4, 4, true);
        }

        drawBigDigit(74, 13, m / 10);
        drawBigDigit(100, 13, m % 10);

        // วันที่ตัวเล็กด้านล่าง (เช่น WED 23/12/2026)
        char dateStr[24];
        const char* wd = (ti.tm_wday >= 0 && ti.tm_wday < 7) ? kWeekdays[ti.tm_wday] : "---";
        snprintf(dateStr, sizeof(dateStr), "%s %02d/%02d/%04d",
                 wd, ti.tm_mday, ti.tm_mon + 1, ti.tm_year + 1900);
        drawTextCentered(55, dateStr, 1);
    } else {
        // ระหว่างรอซิงก์เวลา NTP แสดงหน้าตาหลับ/รอพร้อมข้อความ
        drawFace(false, 0.0f, now);
        drawTextCentered(55, "SYNCING TIME...", 1);
    }
}

void SatOled::flush() {
    if (!_panelOn) return;
    cmd(0x21); cmd(0); cmd(127); // Column 0..127
    cmd(0x22); cmd(0); cmd(7);   // Page 0..7
    // ส่งทีละ 64 ไบต์ (เร็วขึ้น 4 เท่า ลดเวลาบล็อก I2C เหลือ ~6 ms)
    for (size_t i = 0; i < sizeof(_fb); i += 64) {
        Wire.beginTransmission(_addr);
        Wire.write(0x40);
        Wire.write(_fb + i, 64);
        Wire.endTransmission();
    }
}

void SatOled::render(OledMode mode,
                     float audioLevel,
                     bool wifiUp,
                     bool mainLinked,
                     const char* subText) {
    if (!_ready) return;
    const uint32_t now = millis();
    // 18 FPS ตอนหน้าขยับ (Listening/Speaking), 4 FPS ตอนโชว์นาฬิกา/สถานะ
    const uint32_t interval = (mode == OledMode::Listening || mode == OledMode::Speaking) ? 55 : 250;
    if ((int32_t)(now - _lastDrawMs) < (int32_t)interval) return;
    _lastDrawMs = now;

    clear();
    switch (mode) {
        case OledMode::IdleClock:
            drawClock(wifiUp, mainLinked, now);
            break;
        case OledMode::Listening:
            drawFace(false, audioLevel, now);
            break;
        case OledMode::Speaking:
            drawFace(true, audioLevel, now);
            break;
        case OledMode::SetupAp:
            drawTextCentered(4, "WIFI SETUP MODE", 1);
            drawHLine(4, 15, 120, true);
            drawTextCentered(22, "JAVIT-SATELLITE", 1);
            drawTextCentered(34, "-SETUP", 1);
            drawTextCentered(50, "192.168.4.1", 1);
            break;
        case OledMode::ConnectingWifi:
            drawTextCentered(14, "CONNECTING WIFI", 1);
            if (subText && subText[0]) drawTextCentered(30, subText, 1);
            drawTextCentered(48, ((now / 400) % 2 == 0) ? ". . ." : " . . ", 1);
            break;
        case OledMode::SearchingMain:
            drawStatusIcons(wifiUp, false);
            drawTextCentered(22, "SEARCHING MAIN", 1);
            if (subText && subText[0]) drawTextCentered(38, subText, 1);
            drawTextCentered(52, ((now / 400) % 2 == 0) ? "< < <" : "> > >", 1);
            break;
        case OledMode::Error:
            drawTextCentered(16, "MAIN NOT READY", 1);
            drawTextCentered(36, "CHECK MAIN BOARD", 1);
            break;
        case OledMode::Boot:
        default:
            drawTextCentered(18, "JAVIT SAT", 2);
            drawTextCentered(44, "STARTING...", 1);
            break;
    }
    flush();
}
