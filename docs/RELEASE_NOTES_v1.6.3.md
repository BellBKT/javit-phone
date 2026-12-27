# 🚀 BK v1.6.3 — All-in-One Production Release (Phone Main + ES3C28P + ESP32-S3 Super Mini)

เวอร์ชันสมบูรณ์รวมจบครบทุกอุปกรณ์ใน Release เดียว ทั้ง **แอพมือถือ Android (`BK.apk`)**, **เฟิร์มแวร์บอร์ดรอง ES3C28P 2.8" (`v1.6.3`)** และ **เฟิร์มแวร์บอร์ดรอง ESP32-S3 Super Mini + OLED (`v0.5.2`)**

![BK Phone Main v1.6.3 UI Showcase](https://raw.githubusercontent.com/BellBKT/javit-phone/main/docs/images/bk_app_features_guide.jpg)

![ES3C28P 2.8-inch Wireless AI Satellite Modes](https://raw.githubusercontent.com/BellBKT/javit-phone/main/docs/images/es3c28p_modes_guide.jpg)

---

## ✨ สรุปฟีเจอร์เด่นใน `v1.6.3`

### 📱 แอพมือถือ Android (`BK.apk`)
- **สมองเสียงสด Gemini 4 Live 24kHz** + Standby Wake Gate ประหยัดโควตา + ตั้งชื่อ AI & เลือกเสียงพูด 6 เสียง + โบกมือผ่านหัวเครื่อง
- **ตัวละครหุ่น 3D เต็มตัว (Google Filament + Mixamo 7 ท่า)** พร้อม Auto-Fit และระบบลดอาการกระตุกตอนยืนฟัง
- **กล้อง AI แนวตั้งเต็มจอ** (บังหุ่น 3D ได้เลย, ลื่น ~4.5 fps, สลับกล้องหน้า-หลังและถ่ายเก็บได้ทันที)
- **โหมดกล้องเฝ้าบ้าน (Front Sentry Mode):** ใช้ **กล้องหน้าเป็นค่าเริ่มต้น** + วอร์มแสง 3 วิกันภาพปลอม + บันทึกลง **แกลเลอรีมือถือ (`Pictures/BK-Sentry`)** พร้อมดูและลบภาพในแอพได้ทันที
- **โหมดพักจอนาฬิกา AMOLED อัตโนมัติ & หรี่แสงกลางคืน:** ตั้งเวลาพักจออัตโนมัติ (`1/3/5/10 นาที`) และช่วงเวลากลางคืน (`22:00–06:00 น.`) พร้อมหรี่แสงจอมือถืออัตโนมัติ แตะที่ใดก็ได้ปลุกกลับหน้า 3D ทันที
- **ตั้งค่าบอร์ดรองทั้ง ES3C28P & S3 Super Mini จากในแอพ:** ปรับคำปลุก, หมุนจอ, ความสว่าง, เวลาพักจอ, หรี่แสงกลางคืน, เสียง, ไมค์, ทดสอบเสียง และรีบูตผ่าน Wi-Fi ได้เลยไม่ต้องเข้าหน้าเว็บ
- **Wi-Fi OTA 1 แตะ & USB-OTG Flasher:** เลือกบอร์ดออนไลน์ได้เลย แสดง **เวอร์ชันปัจจุบันเทียบล่าสุดบน GitHub อัตโนมัติ** ดึงไฟล์ `.bin` ของทั้ง 2 บอร์ดจาก Release นี้โดยตรง
- **Pro IR Blaster Studio** (สร้างรีโมตเอง + สแกนยี่ห้อทั่วไป) + **Tuya Smart Home** + **Routines** + **BK Web Studio (`:8080`)** + **Backup `.zip`**

### 🤖 เฟิร์มแวร์บอร์ดรอง ES3C28P 2.8" (`BK-ES3C28P-Satellite` `v1.6.3`)
- **ไม่ต้องใส่ SD Card:** ฝังหน้าหุ่นโหมดคลาสสิค (`lineart.565`) ใน Flash + ปุ่ม **`TALK`** สะอาดตาไม่มีข้อความรก
- **เสียงลื่นชัดไม่กระตุก:** แยก 3 FreeRTOS Tasks (`udpRxTask` + `spkTask` 200ms prebuffer + `micTask`) + `WiFi.setSleep(false)`
- **โหมดพักจอ นาฬิกา 7-Segment + วันที่ + สภาพอากาศสด** (NTP UTC+7 + Open-Meteo ไอคอนเวกเตอร์) + **แตะจอ `FT6336G` (`GPIO 17`) ปลุกหน้าหุ่นทันที**
- **หรี่แสงกลางคืนอัตโนมัติ** + **หมุนจอ 4 ทิศ (`0°/90°/180°/270°`)** + **คำปลุกออฟไลน์ 3 คำ (`Jarvis`/`Hi ESP`/`Alexa`)** + **ปุ่มภายนอก `GPIO 21` ↔ `GND`**
- **เว็บเซิร์ฟเวอร์แยก `webTask` บน Core 0 + แก้ Deadlock ตอนเปลี่ยนคำปลุก:** บันทึก NVS ก่อนเสมอ ตอบไว `< 15 ms` ไม่ค้าง ไม่ Timeout

### 🎙️ เฟิร์มแวร์บอร์ดรอง ESP32-S3 Super Mini + OLED 0.96" (`BK-S3-SuperMini` `v0.5.2`)
- **เสียงตอบลื่นไม่กระตุก** (บัฟเฟอร์เสียง 20 วิ + แยก Task รับ UDP) + **คำปลุกออฟไลน์ 3 คำ** (`Hi ESP` / `Jarvis` / `Alexa`) + **ปุ่มกด PTT (`GP1` ↔ `GND`)**
- **จอ OLED 0.96" SSD1306 (`GP11`/`GP12`):** แสดงนาฬิกา/วันที่ตอนว่าง, หน้าหุ่นขยับตา-ปากตอนฟัง/พูด (ตรวจจับจออัตโนมัติ ไม่ต่อจอก็ทำงานปกติ)
- **ตั้งค่าไร้สายจากแอพ BK ได้ทันที:** ปรับคำปลุก, หมุนจอ `0°/180°`, แสงจอ OLED, แสงไฟ LED (`GP48`), โหมดกลางคืนอัตโนมัติ และความดังเสียง

---

## 📦 ไฟล์ดาวน์โหลดใน Release นี้ (ครบทุกอุปกรณ์)

| ไฟล์ | ใช้สำหรับ |
|---|---|
| **`BK.apk`** | แอพ Android BK `v1.6.3` (ติดตั้งทับเวอร์ชันเดิมได้เลย ไม่ต้องถอนการติดตั้ง) |
| **`BK-ES3C28P-Satellite-factory.bin`** | แฟลชบอร์ด **ES3C28P 2.8"** ครั้งแรกที่ **`0x0`** (รวม Bootloader `dio 80m` + Partitions + คำปลุก 3 คำ + App) |
| **`BK-ES3C28P-Satellite-app.bin`** | อัปเดตบอร์ด **ES3C28P 2.8"** ไร้สายผ่าน **Wi-Fi OTA** (หรือแฟลชที่ `0x10000` โดยไม่ล้างค่า Wi-Fi) |
| **`BK-S3-SuperMini-v0.5.2-factory.bin`** | แฟลชบอร์ด **ESP32-S3 Super Mini + OLED** ครั้งแรกที่ **`0x0`** (4MB รวม Bootloader + Partitions + คำปลุก 3 คำ + App) |
| **`BK-S3-SuperMini-v0.5.2-app.bin`** | อัปเดตเฉพาะแอปบอร์ด **ESP32-S3 Super Mini** ผ่าน USB ที่ **`0x10000`** (ไม่ล้างค่า Wi-Fi เดิม) |
| **`SHA256SUMS.txt`** | ค่าแฮชตรวจสอบความถูกต้องของทุกไฟล์ |

---

## 🙌 เครดิตโมเดล 3D และโครงการต้นทาง
- **3D Models (Sketchfab):** [Gundam Unicorn](https://sketchfab.com/3d-models/gundam-unicorn-1410ff9dd1c94807a00b8a0936170196) · [Iron Man - Hulkbuster (RUBEN090909)](https://sketchfab.com/3d-models/iron-man-hulk-buster-4aa90228961a4eb9b2f286eed1c4a462) · [ARCEE PRIME // The Autobot Vanguard (Atahan3D)](https://sketchfab.com/3d-models/arcee-prime-the-autobot-vanguard-9053d6dc2a0745e0a00b35748ff7a9c0) + **Adobe Mixamo**
- **Hardware & Firmware:** [PersonalAIBot-ESP32](https://github.com/skyliner2008/PersonalAIBot-ESP32) (`skyliner2008`) · [javit-robot-es3c28p](https://github.com/BellBKT/javit-robot-es3c28p) (`BellBKT`) · **Google Gemini Live API** · **Google Filament** · **ESP-SR WakeNet9** · **LovyanGFX** · **Tuya IoT** · **Open-Meteo**

📖 คู่มือการใช้งานและการต่อสายฉบับเต็มดูได้ที่ [README.md](https://github.com/BellBKT/javit-phone/blob/main/README.md) และ [CREDITS.md](https://github.com/BellBKT/javit-phone/blob/main/CREDITS.md)
