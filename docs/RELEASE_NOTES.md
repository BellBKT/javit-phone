# 🚀 BK v1.6.4 — Living Motion Pro 3D + All-in-One Production Release

อัปเกรดระบบการเคลื่อนไหวหุ่นยนต์ 3D บน **Google Filament (แนวทางที่ 1)** ให้หุ่นทั้ง 4 ตัว (**BK ต้นฉบับ · Gundam Unicorn · Iron Man Hulkbuster · Arcee Prime**) มีชีวิตชีวา สมจริง และตอบสนองการสัมผัส/เสียงพูดแบบเรียลไทม์ โดยยังคงขนาดแอพที่เบาและเสถียร พร้อมรวมเฟิร์มแวร์ครบทั้ง 2 บอร์ดรองใน Release เดียว!

![BK Phone Main UI Showcase](https://raw.githubusercontent.com/BellBKT/javit-phone/main/docs/images/bk_app_features_guide.jpg)

![ES3C28P 2.8-inch Wireless AI Satellite Modes](https://raw.githubusercontent.com/BellBKT/javit-phone/main/docs/images/es3c28p_modes_guide.jpg)

---

## ✨ สิ่งที่อัปเกรดใหม่ใน `v1.6.4` (Filament Living Motion Pro)
- **หันศีรษะและคอมองตามนิ้วจริง (Interactive Touch Look-At):** แตะหรือลากบนเวที 3D หุ่นทั้ง 4 ตัวจะหมุนกระดูก **Head (`65%`) + Neck (`35%`) + Upper Spine (`18%`)** มองสบตาตามนิ้วอย่างนุ่มนวลและค้างสบตา ~3 วินาทีก่อนค่อยๆ เหลือบมองรอบตัวตามธรรมชาติ
- **พยักหน้า & ขยับอกตามเสียงพูด 24kHz แบบเรียลไทม์:** วิเคราะห์ความดังเสียงพูด (`voiceRms` Attack/Release envelope) ขับเคลื่อนการพยักหน้า เอียงคอ และเน้นจังหวะช่วงอกซ้อนทับบนแอนิเมชัน Mixamo แบบ 120Hz
- **Spontaneous Micro-Idle Variety:** เมื่อยืนพักในโหมด `IDLE` นาน 15–21 วิ หุ่นจะสลับขยับท่าทางเบาๆ อัตโนมัติและเฟดกลับอย่างลื่นไหล ไม่วนลูปแข็งทื่อ
- **Cinematic Stage Dolly Zoom:** หุ่นขยับเข้าใกล้หน้าจอขึ้นเล็กน้อยอย่างนุ่มนวลเวลาฟัง/คุย (`LISTENING`/`SPEAKING`) และถอยกลับมาเต็มตัวในโหมด `IDLE`
- **ไฟ 3 ทิศทางเปลี่ยนสีและกระพริบตามเสียงพูด (Dynamic 3-Point Stark Lighting):** แสง Rim Light รอบเกราะโลหะ + ไฟโฮโลแกรมสะท้อนจากพื้นด้านล่างเปลี่ยนสีตามสถานะ AI (`Cyan` / `Emerald` / `Violet` หมุนรอบตัวตอนคิด / `Gold` / `Crimson`) + เปิด **FXAA Anti-Aliasing** และ Temporal Dithering ให้ขอบเกราะหุ่นคมกริบ

---

## 📦 ไฟล์ดาวน์โหลดใน Release นี้ (ครบทุกอุปกรณ์)

| ไฟล์ | ใช้สำหรับ |
|---|---|
| **`BK.apk`** | แอพ Android BK `v1.6.4` (ติดตั้งอัปเดตทับเวอร์ชันเดิมได้ทันที ไม่ต้องถอนการติดตั้ง) |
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
