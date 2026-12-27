# 🤖 BK Phone Main — AI Robot Companion (Android + ESP32-S3 Satellites)

ระบบผู้ช่วยหุ่นยนต์ AI สไตล์ **Iron Man J.A.R.V.I.S. HUD** ที่ย้ายสมองหลักทั้งหมดมารันบนสมาร์ตโฟน Android 100% (ออกแบบและทดสอบจริงบน **Xiaomi 11T Pro** Wi-Fi-only แนวตั้ง) พร้อมเชื่อมต่อกับ **บอร์ดรอง ESP32-S3 หลายตัวแบบไร้สาย** และควบคุมบ้านอัจฉริยะครบวงจร

![BK System Architecture](docs/images/bk_system_architecture.jpg)

---

## ✨ ฟีเจอร์หลัก (v1.4.0)

1. **สมองเสียงสด Gemini 4 Live (24kHz Real-Time Voice & Vision)**
   - ลำดับโมเดลอัตโนมัติ: `gemini-4-live` → `gemini-3.8-live` → `gemini-3.1-flash-live-preview`
   - เลือกเสียงพูด AI ได้ 6 เสียง (`Aoede`, `Kore`, `Zephyr`, `Fenrir`, `Puck`, `Charon`), ตั้งชื่อ AI เองได้, เลือกคำลงท้ายชาย/หญิง
   - **Live Camera Vision (C1):** ส่งภาพกล้องสด 1fps ให้ AI มองเห็นสิ่งของและอ่านฉลากขณะคุย
   - **Standby Wake Gate (C3):** เฝ้าฟังในเครื่องแบบเงียบ (ไม่มีเสียงตึ๊กๆ ไม่เปลืองโควตา) พอพูดค่อยปลุก Gemini Live + รองรับโบกมือผ่านหัวเครื่อง (C6 Proximity)
   - **Real-Time Internet Tools:** พยากรณ์อากาศ GPS จริง, ราคาน้ำมันไทยวันนี้, ราคาทองคำไทยวันนี้, ข่าวล่าสุด, Wikipedia, นาฬิกา/ตั้งเตือน

2. **ตัวละครหุ่น 3D Pro (Google Filament + Mixamo 7–9 ท่าเต็มตัว)**
   - แสดงหุ่น `.glb` แบบพื้นหลังโปร่งใสในวงแหวน HUD พร้อม **Auto-Fit** ปรับขนาดและจุดศูนย์กลางอัตโนมัติ
   - ระบบ **Anti-Twitch Smooth Blend (0.45s)** + Hold 1.8 วิ กันหุ่นกระตุกตอนยืนฟัง
   - สลับหุ่นได้ใน 1 แตะ + สไลเดอร์ปรับขนาด/ความสูง/หมุน 90° จำค่าแยกแต่ละตัว

3. **Pro IR Blaster Studio (ยี่ห้อทั่วไป / โนเนม / สร้างรีโมตเอง)**
   - สร้างชุดรีโมตเองได้ไม่จำกัด (`พัดลมห้องนอน`, `ทีวี`, `ไฟเส้น LED`, `กล่อง PSI`, `แอร์`)
   - รองรับรหัส **NEC 32-bit Hex**, **NEC Address:Command**, **Pronto Hex**, **Raw µs Timings**, **Samsung32**, **Sony SIRC**
   - **Auto-Scan Code Finder:** ไล่ยิงหารหัสสำหรับพัดลม/ทีวี/ไฟ LED ยี่ห้อทั่วไป พอติดกดบันทึกเป็นปุ่มแล้ว **สั่งงานด้วยเสียง AI** ได้ทันที

4. **Smart Home Tuya + Routines & ตั้งเวลาอัตโนมัติ**
   - สั่งเปิด/ปิดไฟตามชื่อห้องและชื่อสวิตช์ที่ตั้งเอง + สร้าง Routine ตั้งเวลาประจำวัน (`AlarmManager`)

5. **แฟลชเฟิร์มแวร์ ESP32 จากในแอปมือถือ (USB-OTG & Wi-Fi OTA)**
   - แฟลชบอร์ด **ES3C28P 2.8" (แปลงเป็น Satellite)** และ **ESP32-S3 Super Mini** ผ่านสาย USB-OTG ได้โดยไม่ต้องใช้คอมพิวเตอร์ (รองรับ ESP32-S3 Native USB-CDC, CH340, CP210x, FTDI)
   - รองรับอัปเดตไร้สาย **Wi-Fi OTA** (`POST /ota`) + คู่มือการต่อสายในตัวแอป

6. **UI ระดับโปร & เครื่องมือเสริม**
   - แยกหน้าตั้งค่าเป็น **11 หน้าย่อย** (Settings Hub) ใช้งานง่ายไม่ต้องเลื่อนยาว
   - 4 ธีม HUD Iron Man + **AMOLED Night Stand** นาฬิกาตั้งโต๊ะกลางคืน + **BK Web Studio (`:8080`)** คุมจากคอม + สำรอง/กู้คืน `.zip` ในคลิกเดียว

---

## 📦 การติดตั้งแอป Android (BK)

1. ดาวน์โหลดไฟล์ **`BK.apk`** จากหน้า [Releases](https://github.com/BellBKT/javit-phone/releases)
2. เปิดไฟล์บนมือถือ Android 8.0+ (แนะนำ Android 13–14) แล้วกดติดตั้ง
   - *ตั้งแต่ `v1.3.0` เป็นต้นไป ใช้ใบรับรองถาวร สามารถกดติดตั้งอัปเดตทับเวอร์ชันใหม่ได้ทันทีโดยไม่ต้องถอนการติดตั้ง*
3. **การตั้งค่าครั้งแรกในแอป (เมนู ระบบ → เลือกหน้าย่อย):**
   - **สมอง AI · ชื่อ · เสียงพูด:** กรอก Gemini API Key (`AIza...`), ตั้งชื่อ AI และเลือกเสียงพูด
   - **ไมค์ระยะไกล · ปลุกด้วยเสียง:** เปิด `C3 Standby Gate` หรือ `ฟังอัตโนมัติระยะไกล` + กดปุ่ม **"สิทธิ์ปลุกจอดับ"** (สำหรับ HyperOS/MIUI เปิด "แสดงบนหน้าจอล็อก" และ "เปิดหน้าต่างใหม่ขณะทำงานเบื้องหลัง")
   - **Tuya Smart Home:** กรอก Access ID / Secret หรือนำเข้า `tuya.json`
   - **ตัวละคร 3D:** กด `+ เพิ่มไฟล์ .glb` หรือวางไฟล์ `.glb` ใน `/sdcard/Android/data/com.javit.companion/files/avatars/`

---

## 🔌 คู่มือการต่อสายและแฟลชบอร์ดรอง ESP32-S3

![ESP32 Satellite Wiring & ES3C28P Flash Guide](docs/images/esp32_satellite_wiring.jpg)

### 1) ตารางต่อสายบอร์ดรอง ESP32-S3 Super Mini + OLED 0.96"

| โมดูล | ขาโมดูล | ต่อกับขา ESP32-S3 Super Mini | หมายเหตุ |
|---|---|---|---|
| **ไมค์ I2S INMP441** | `SCK` / `WS` / `SD` | `GPIO 4` / `GPIO 5` / `GPIO 6` | สาย `L/R → GND`, `VDD → 3.3V`, `GND → GND` |
| **แอมป์ MAX98357A** | `BCLK` / `LRC` / `DIN` | `GPIO 7` / `GPIO 8` / `GPIO 9` | ไฟเลี้ยง `VIN → 5V`, `GND → GND`, ต่อลำโพง 4Ω 3W |
| **จอ OLED 0.96" SSD1306** | `SDA` / `SCL` | `GPIO 1` / `GPIO 2` | `VCC → 3.3V`, `GND → GND` (I2C `0x3C`) |
| **ปุ่มกดพูด (PTT)** | 2 ขา | `GPIO 10` ↔ `GND` | กดค้างเพื่อพูด / กดหยุดเสียง AI |

### 2) บอร์ดเดิม ES3C28P 2.8" (แปลงเป็นโหมด Satellite)

บอร์ด ES3C28P มีอุปกรณ์ครบในตัว (ไม่ต้องบัดกรีสายเพิ่ม):
- **เสียง (ES8311 + แอมป์ FM8002E):** `I2C SDA=16, SCL=15 (0x18)` · `I2S MCLK=4, BCLK=5, DIN=6, WS=7, DOUT=8` · `PA_ENABLE=GPIO 1 (Active LOW)`
- **จอ 2.8" ILI9341 + ทัช FT6336G:** `SPI2 SCK=12, MOSI=11, MISO=13, CS=10, DC=46, BL=45` · `Touch I2C 0x38` (ฝังหน้าหุ่นโหมดคลาสสิค `lineart.565` ลง Flash แล้ว **ไม่ต้องใส่ SD Card**)
- **ปุ่มกดพูดภายนอก (External PTT / Wake Button):** ต่อสวิตช์กดติดปล่อยดับ 2 ขาที่ **`GPIO 21` (`EXP_GPIO_4`) ↔ `GND`** (ไม่ต้องใส่ตัวต้านทานเพิ่ม ใช้ `INPUT_PULLUP` ในตัว — กดสั้นเริ่ม/หยุดพูด หรือกดค้างพูดแล้วปล่อยได้ทันที!)
- **การใช้งานหลังแฟลช:**
  1. เสียบไฟให้บอร์ด ES3C28P บอร์ดจะปล่อย Wi-Fi ชื่อ **`BK-ES3C28P-Setup`**
  2. เชื่อม Wi-Fi ดังกล่าวแล้วเปิดเบราว์เซอร์ไปที่ `http://192.168.4.1` กรอกชื่อและรหัสผ่าน Wi-Fi บ้าน แล้วกดบันทึก
  3. บอร์ดจะค้นหามือถือ BK อัตโนมัติผ่าน **UDP `:47810`** (ไม่ต้องกรอก IP) แตะที่หน้าจอ 2.8" หรือกดปุ่ม `BOOT` เพื่อเริ่มคุยได้เลย!

### 3) วิธีแฟลชเฟิร์มแวร์จากในแอป BK (ไม่ต้องใช้คอม!)
1. เปิดแอป **BK → ตั้งค่า → แฟลชเฟิร์มแวร์ ESP32 (USB / Wi-Fi)**
2. เสียบสาย **USB-C ↔ USB-C** (หรือหัวแปลง OTG) จากมือถือเข้ากับบอร์ด ESP32-S3
3. กด **"สแกน USB"** → อนุญาตสิทธิ์ USB-OTG → เลือกรุ่นเฟิร์มแวร์ที่ต้องการแล้วกด **"⚡ แฟลช USB-OTG"**
4. *เคล็ดลับ:* หากขึ้นไม่พบ Bootloader ให้ **กดปุ่ม `BOOT` (GPIO 0) บนบอร์ดค้างไว้** ขณะเสียบสาย USB แล้วปล่อย จากนั้นกดแฟลชใหม่
5. สำหรับแฟลชผ่านคอมด้วย `esptool`:
   ```bash
   python -m esptool --chip esp32s3 --port COM21 --baud 921600 write_flash 0x0 BK-ES3C28P-Satellite-factory.bin
   ```

---

## 🙌 เครดิตและโครงการต้นทาง (Credits)

ดูรายละเอียดเครดิตทั้งหมดใน [CREDITS.md](CREDITS.md) — ขอขอบคุณโครงการโอเพนซอร์สทุกส่วนที่นำมาศึกษาและต่อยอด:
- **[PersonalAIBot-ESP32](https://github.com/skyliner2008/PersonalAIBot-ESP32)** โดย `skyliner2008` — แนวทางสถาปัตยกรรมบอร์ด ES3C28P, การตั้งค่าโคเดก ES8311 และแรงบันดาลใจระบบแฟลชเฟิร์มแวร์จากแอป Android
- **[javit-robot-es3c28p](https://github.com/BellBKT/javit-robot-es3c28p)** โดย `BellBKT` — โปรโตคอล Satellite UDP `:47810`, เฟิร์มแวร์ ESP32-S3 Super Mini และโครงสร้างระบบหลักเดิม
- **Google Gemini Live API**, **Google Filament 3D**, **Mixamo**, **LovyanGFX**, **pioarduino / Espressif**, **Tuya IoT OpenAPI**, **Open-Meteo**
