# 🚀 BK v2.0.0 — Godot Engine 4.4 AAA 3D Robot Stage + All-in-One Release

อัปเกรดครั้งใหญ่ (แนวทางที่ 2) ฝัง **Godot Engine 4.4 (`org.godotengine:godot:4.4.1.stable`)** เป็นเวทีหุ่นยนต์ 3D หลักของแอพ BK เพื่อขับเคลื่อนหุ่นทั้ง 4 ตัว (**BK ต้นฉบับ · Gundam Unicorn · Iron Man Hulkbuster · Arcee Prime**) ให้เคลื่อนไหวลื่นไหลไร้รอยต่อ แสงเงาสมจริงระดับเกมมือถือ พร้อมรวมเฟิร์มแวร์ครบทั้ง 2 บอร์ดรองใน Release เดียว!

![BK Phone Main UI Showcase](https://raw.githubusercontent.com/BellBKT/javit-phone/main/docs/images/bk_app_features_guide.jpg)

![ES3C28P 2.8-inch Wireless AI Satellite Modes](https://raw.githubusercontent.com/BellBKT/javit-phone/main/docs/images/es3c28p_modes_guide.jpg)

---

## ✨ ไฮไลต์ใหม่ใน `v2.0.0` (Godot Engine 4.4 Pro 3D Stage)
- **Automatic Seamless Loop Welder (แก้กระตุกปลายคลิป 100%):** เชื่อมช่วงท้ายทุกคลิปแอนิเมชัน Mixamo กลับไปเฟรมแรกด้วย Quaternion Slerp แบบ Smoothstep + ล็อกแกน X/Z ของสะโพก (`Hips`) ไม่ให้ตัวหุ่นกระโดดหรือเลื่อนหลุดแท่นเวลาเปลี่ยนท่า
- **Godot 4.4 `AnimationTree` (`StateMachine` 0.65s Cubic Cross-Fade + `CalmBlend`):** ผสมท่า `IDLE` ประคองท่าที่ขยับแรง (เช่น `LISTENING` ผสม `IDLE` 42%) เปลี่ยนท่าทางทุกสถานะได้อย่างนุ่มนวลเป็นธรรมชาติ พร้อม **Spontaneous Micro-Idle** ทุก 18 วิ
- **Native `LookAtModifier3D` Chain (`Spine2` → `Neck` → `Head`):** แตะหรือลากนิ้วบนเวที 3D หุ่นหันศีรษะและคอสบตามองตามนิ้วจริง + พยักหน้าตามจังหวะเสียงพูด 24kHz สดๆ + ลากหมุนดูรอบตัวแบบมีแรงเฉื่อยและคืนมุมหน้าตรงอัตโนมัติ
- **เวทีโฮโลแกรม 3D สไตล์ Iron Man เต็มรูปแบบ:**
  - **Real HDR Glow / Bloom + ACES Tonemap + 4x MSAA**
  - **วงแหวนโฮโลแกรม 3D เรืองแสง 3 ชั้น** หมุนสวนทางกันใต้เท้าหุ่น + เงาตกกระทบพื้นจริง
  - **อนุภาคพลังงาน `GPUParticles3D`** ลอยขึ้นรอบตัวหุ่นและเร่งจังหวะตามเสียงพูด
  - **ไฟ 4 ทิศทางเปลี่ยนสีตามอารมณ์ AI** (Key Light + Rim Light หมุนรอบตัวตอนคิด + Fill Light + Omni Floor Glow ใต้เท้าหุ่น)
  - **กล้อง 3D ซูมเข้าหาอย่างนุ่มนวล** ตอนฟัง/พูด และถอยเต็มตัวตอนพัก
- **สลับเอนจินได้ใน 1 แตะ:** เลือกสลับระหว่าง **Godot 4.4 Pro** และ **Google Filament (เบา)** ได้ตลอดเวลาใน **ตั้งค่า → ตัวละคร 3D**

---

## 📦 ไฟล์ดาวน์โหลดใน Release นี้ (ครบทุกอุปกรณ์)

| ไฟล์ | ใช้สำหรับ |
|---|---|
| **`BK.apk`** | แอพ Android BK `v2.0.0` พร้อม Godot Engine 4.4 (ติดตั้งอัปเดตทับเวอร์ชันเดิมได้เลย ไม่ต้องถอนการติดตั้ง) |
| **`BK-ES3C28P-Satellite-factory.bin`** | แฟลชบอร์ด **ES3C28P 2.8"** ครั้งแรกที่ **`0x0`** (รวม Bootloader `dio 80m` + Partitions + คำปลุก 3 คำ + App) |
| **`BK-ES3C28P-Satellite-app.bin`** | อัปเดตบอร์ด **ES3C28P 2.8"** ไร้สายผ่าน **Wi-Fi OTA** (หรือแฟลชที่ `0x10000` โดยไม่ล้างค่า Wi-Fi) |
| **`BK-S3-SuperMini-v0.5.2-factory.bin`** | แฟลชบอร์ด **ESP32-S3 Super Mini + OLED** ครั้งแรกที่ **`0x0`** (4MB รวม Bootloader + Partitions + คำปลุก 3 คำ + App) |
| **`BK-S3-SuperMini-v0.5.2-app.bin`** | อัปเดตเฉพาะแอปบอร์ด **ESP32-S3 Super Mini** ผ่าน USB ที่ **`0x10000`** (ไม่ล้างค่า Wi-Fi เดิม) |
| **`SHA256SUMS.txt`** | ค่าแฮชตรวจสอบความถูกต้องของทุกไฟล์ |

---

## 🙌 เครดิตเอนจิน โมเดล 3D และโครงการต้นทาง
- **3D Engine:** **Godot Engine 4.4** (MIT License) · **Google Filament** (Apache 2.0)
- **3D Models (Sketchfab):** [Gundam Unicorn](https://sketchfab.com/3d-models/gundam-unicorn-1410ff9dd1c94807a00b8a0936170196) · [Iron Man - Hulkbuster (RUBEN090909)](https://sketchfab.com/3d-models/iron-man-hulk-buster-4aa90228961a4eb9b2f286eed1c4a462) · [ARCEE PRIME // The Autobot Vanguard (Atahan3D)](https://sketchfab.com/3d-models/arcee-prime-the-autobot-vanguard-9053d6dc2a0745e0a00b35748ff7a9c0) + **Adobe Mixamo**
- **Hardware & Firmware:** [PersonalAIBot-ESP32](https://github.com/skyliner2008/PersonalAIBot-ESP32) (`skyliner2008`) · [javit-robot-es3c28p](https://github.com/BellBKT/javit-robot-es3c28p) (`BellBKT`) · **Google Gemini Live API** · **ESP-SR WakeNet9** · **LovyanGFX** · **Tuya IoT** · **Open-Meteo**

📖 คู่มือการใช้งานและการต่อสายฉบับเต็มดูได้ที่ [README.md](https://github.com/BellBKT/javit-phone/blob/main/README.md) และ [CREDITS.md](https://github.com/BellBKT/javit-phone/blob/main/CREDITS.md)
