# 🚀 BK v2.0.3 — Godot 4.4 Iron Man J.A.R.V.I.S. 3D Stage (Adreno-Safe + Async Loader + 12 Gestures)

เวอร์ชันขัดเกลาสมบูรณ์แบบของเวทีหุ่นยนต์ 3D **Godot Engine 4.4** สำหรับหุ่นทั้ง 3 ตัว (**BK ต้นฉบับ · Gundam Unicorn · Arcee Prime**) พร้อมแก้ปัญหาจอกลับหัวและค้างตอนโหลดโมเดลขนาดใหญ่บนชิป Qualcomm Adreno 660 และเพิ่มท่าทางโต้ตอบหลากหลาย 12 รูปแบบ!

![BK Phone Main UI Showcase](https://raw.githubusercontent.com/BellBKT/javit-phone/main/docs/images/bk_app_features_guide.jpg)

![ES3C28P 2.8-inch Wireless AI Satellite Modes](https://raw.githubusercontent.com/BellBKT/javit-phone/main/docs/images/es3c28p_modes_guide.jpg)

---

## ✨ สิ่งที่แก้ไขและอัปเกรดใหม่ใน `v2.0.3`
- **แก้จอกลับหัว & สั่นค้างบน Adreno 660 (`msaa_3d=0`, `glow_enabled=false`):** ตัดบั๊ก MSAA+Glow FBO บน OpenGL ES 3.2 ออก 100% และย้ายเอฟเฟกต์แสงเรืองของวงแหวน Iron Man J.A.R.V.I.S. มาคำนวณใน GLSL Shader โดยตรง (ลื่นกว่าเดิมและไม่มีวันกลับหัว!)
- **โหลดไฟล์ `.glb` แบบ Async บน Background Thread:** ถอดไฟล์เก่าคืน VRAM ก่อนแล้วแตกไฟล์ `.glb` 52 MB บนเธรดพื้นหลังระหว่างวงแหวนโฮโลแกรมหมุน ไม่ค้างหน้าจอและกดเปลี่ยนหุ่นได้ตลอดเวลา
- **สีหุ่นตรงต้นฉบับ 100% (Studio PBR + Sky IBL):** ไฟสตูดิโอสีขาวเป็นกลาง + เงาสะท้อนเกราะโลหะจริง สีขาว-ทองของ Gundam Unicorn และชมพู-ขาวของ Arcee คมชัดไม่โดนแสงฟ้าสาดเพี้ยน
- **เพิ่มท่าทางโต้ตอบหลากหลาย 12 รูปแบบ:**
  - **แตะหุ่นสลับเล่น 6 ท่าพิเศษ:** โบกมือทักทาย · ชาร์จพลังฮีโร่ · พยักหน้า 2 จังหวะ · เอียงหัวสำรวจใกล้ชิด · หมุนโชว์ตัว 360° · สแกนเรดาร์ซ้าย-ขวา
  - **4 อารมณ์ยืนพัก IDLE หมุนเวียนอัตโนมัติ** + **สลับท่าแสดงออกระหว่างพูดประโยคยาว** + **หันหัวและคอมองสบตาตามนิ้วจริง**
- **สลับโหมดหน้า BK ใกล้ ↔ โหมด 3D ไม่จอมืด:** คง EGL `SurfaceView` ไว้ตลอดเวลา กลับมาแสดงผลทันทีใน 0ms

---

## 📦 ไฟล์ดาวน์โหลดใน Release นี้ (ครบทุกอุปกรณ์)

| ไฟล์ | ใช้สำหรับ |
|---|---|
| **`BK.apk`** | แอพ Android BK `v2.0.3` พร้อม Godot Engine 4.4 (ติดตั้งทับเวอร์ชันเดิมได้ทันที) |
| **`BK-ES3C28P-Satellite-factory.bin`** | แฟลชบอร์ด **ES3C28P 2.8"** ครั้งแรกที่ **`0x0`** |
| **`BK-ES3C28P-Satellite-app.bin`** | อัปเดตบอร์ด **ES3C28P 2.8"** ไร้สายผ่าน **Wi-Fi OTA** (หรือ `0x10000`) |
| **`BK-S3-SuperMini-v0.5.2-factory.bin`** | แฟลชบอร์ด **ESP32-S3 Super Mini + OLED** ครั้งแรกที่ **`0x0`** |
| **`BK-S3-SuperMini-v0.5.2-app.bin`** | อัปเดตเฉพาะแอปบอร์ด **ESP32-S3 Super Mini** ผ่าน USB ที่ **`0x10000`** |
| **`SHA256SUMS.txt`** | ค่าแฮชตรวจสอบความถูกต้องของทุกไฟล์ |

---

## 🙌 เครดิตเอนจิน โมเดล 3D และโครงการต้นทาง
- **3D Engine:** **Godot Engine 4.4** (MIT License) · **Google Filament** (Apache 2.0)
- **3D Models (Sketchfab):** [Gundam Unicorn](https://sketchfab.com/3d-models/gundam-unicorn-1410ff9dd1c94807a00b8a0936170196) · [ARCEE PRIME // The Autobot Vanguard (Atahan3D)](https://sketchfab.com/3d-models/arcee-prime-the-autobot-vanguard-9053d6dc2a0745e0a00b35748ff7a9c0) + **Adobe Mixamo**
- **Hardware & Firmware:** [PersonalAIBot-ESP32](https://github.com/skyliner2008/PersonalAIBot-ESP32) (`skyliner2008`) · [javit-robot-es3c28p](https://github.com/BellBKT/javit-robot-es3c28p) (`BellBKT`) · **Google Gemini Live API** · **ESP-SR WakeNet9** · **LovyanGFX** · **Tuya IoT** · **Open-Meteo**

📖 คู่มือการใช้งานและการต่อสายฉบับเต็มดูได้ที่ [README.md](https://github.com/BellBKT/javit-phone/blob/main/README.md) และ [CREDITS.md](https://github.com/BellBKT/javit-phone/blob/main/CREDITS.md)
