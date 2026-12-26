# 🤖 BK v1.4.0 — Phone Main AI Companion + ES3C28P Satellite Firmware

อัปเดตใหญ่ครบชุดทั้ง **แอป Android (`BK.apk`)** และ **เฟิร์มแวร์แปลงบอร์ดเดิม ES3C28P 2.8" เป็น Satellite (`BK-ES3C28P-Satellite-factory.bin`)**

![BK System Architecture](https://raw.githubusercontent.com/BellBKT/javit-phone/phone-main/s31-arch/docs/images/bk_system_architecture.jpg)

---

## 📦 ไฟล์ใน Release นี้
| ไฟล์ | สำหรับ | วิธีใช้งาน |
|---|---|---|
| **`BK.apk`** | มือถือ Android 8.0+ (แนะนำ Xiaomi 11T Pro) | กดติดตั้งบนมือถือ (อัปเดตทับ v1.3.x ได้ทันทีโดยไม่ต้องถอน!) |
| **`BK-ES3C28P-Satellite-factory.bin`** | บอร์ดเดิม **ES3C28P 2.8"** (แฟลชครั้งแรกผ่าน USB) | แฟลชที่ Offset `0x0` ผ่านเมนูในแอป BK (USB-OTG) หรือ `esptool` |
| **`BK-ES3C28P-Satellite-app.bin`** | บอร์ด **ES3C28P 2.8"** ที่เป็น Satellite แล้ว | อัปเดตไร้สายผ่าน **Wi-Fi OTA** (`http://<board-ip>/ota`) |
| **`SHA256SUMS.txt`** | ตรวจสอบความถูกต้องของไฟล์ | ตรวจค่า SHA-256 |

---

## ✨ มีอะไรใหม่ใน v1.4.0
1. **แก้หุ่น 3D กระตุกตอนยืนฟัง (Anti-Twitch Smooth Motion)**
   - เพิ่มระบบ Hold 1.8 วินาที + Cross-Fade นุ่มนวล 0.45 วินาที + ลดความเร็วท่า `LISTENING` เหลือ `0.72x` ให้หุ่นยืนฟังอย่างเป็นธรรมชาติ ไม่ชักกระตุกตามเสียงรบกวน
   - รองรับหุ่น Mixamo แอนิเมชันเต็มตัว 7 ท่า พร้อม Auto-Fit พอดีหน้าจอทุกตัว
2. **Pro IR Blaster Studio (ยี่ห้อทั่วไป / โนเนม / สร้างรีโมตเอง)**
   - สร้างรีโมตเองได้ไม่จำกัด พร้อมตั้งชื่อปุ่มเอง รองรับ `NEC 32-bit Hex`, `NEC Addr:Cmd`, `Pronto Hex`, `Raw µs`, `Samsung32`, `Sony12`
   - **ตัวช่วยสแกนหารหัสยี่ห้อทั่วไป (Auto-Scan Finder):** ไล่ยิงหารหัสพัดลม/ทีวี/ไฟเส้น LED/กล่อง PSI/แอร์ พอติดกดบันทึกปุ่มแล้ว **สั่งงานด้วยเสียง AI** ได้ทันที
3. **เมนูย่อยใหม่: แฟลชเฟิร์มแวร์ ESP32 จากในแอปมือถือ (USB-OTG & Wi-Fi OTA)**
   - แฟลชบอร์ด **ES3C28P 2.8"** และ **ESP32-S3 Super Mini** ผ่านสาย USB-C OTG ได้โดยไม่ต้องใช้คอมพิวเตอร์ (รองรับ ESP32-S3 Native USB-CDC, CH340, CP210x, FTDI)
   - รวมคลังเฟิร์มแวร์ 4 รุ่นพร้อมดาวน์โหลด+แฟลชใน 1 แตะ + เลือกไฟล์ `.bin` เอง + ส่งอัปเดตผ่าน Wi-Fi OTA
4. **เฟิร์มแวร์ใหม่ `BK-ES3C28P-Satellite` (แปลงบอร์ดหลักเดิม 2.8" เป็นบอร์ดรองพร้อมคำปลุก!)**
   - รองรับ **คำปลุกออฟไลน์ ESP-SR WakeNet9 (`Jarvis` / `Hi ESP` / `Alexa`)** + เสียงติ๊งแจ้งเตือน + เลือกคำปลุก/ความไวได้จากหน้าเว็บ
   - จอ 2.8" แสดงวงแหวนสถานะ Iron Man HUD + แตะหน้าจอหรือกดปุ่ม `BOOT` เพื่อพูดคุย/ขัดจังหวะ + เสียง ES8311 Full-Duplex 24kHz + Auto-VAD + ตั้งค่า Wi-Fi ผ่าน `BK-ES3C28P-Setup` (`http://192.168.4.1`) + ค้นหามือถือ BK อัตโนมัติผ่าน UDP `:47810`
5. **แยกหน้าตั้งค่าเป็น 11 เมนูย่อย** ใช้งานสะดวก ไม่ต้องเลื่อนยาว + กุญแจ Sign ถาวรอัปเดตทับได้ตลอดไป

---

## 🔌 ภาพผังการต่อสายและการแฟลช

![ESP32 Satellite Wiring & ES3C28P Flash Guide](https://raw.githubusercontent.com/BellBKT/javit-phone/phone-main/s31-arch/docs/images/esp32_satellite_wiring.jpg)

- **ESP32-S3 Super Mini:** INMP441 (`SCK=4, WS=5, SD=6, L/R=GND, VDD=3.3V`) · MAX98357A (`BCLK=7, LRC=8, DIN=9, VIN=5V`) · OLED SSD1306 (`SDA=1, SCL=2`) · PTT (`GPIO10 ↔ GND`)
- **ES3C28P 2.8":** มีไมค์ ลำโพง จอ และทัชในตัว แฟลชเสร็จต่อ Wi-Fi `BK-ES3C28P-Setup` → เปิด `http://192.168.4.1` ใส่ Wi-Fi บ้านแล้วใช้งานได้ทันที

---

## 🙏 เครดิต (Credits)
ขอขอบคุณ **[PersonalAIBot-ESP32](https://github.com/skyliner2008/PersonalAIBot-ESP32)** (`skyliner2008`), **[javit-robot-es3c28p](https://github.com/BellBKT/javit-robot-es3c28p)** (`BellBKT`), **Google Gemini Live API**, **Google Filament**, **Mixamo**, **LovyanGFX**, **pioarduino**, **Espressif**, **Tuya IoT** และ **Open-Meteo** — อ่านรายละเอียดเต็มที่ [CREDITS.md](https://github.com/BellBKT/javit-phone/blob/phone-main/s31-arch/CREDITS.md)
