# 🚀 BK v2.1.0 — Ultimate Godot 4.4 Stage (Direct Mixamo `.fbx` Auto-Retarget + Matrix Rain + Voice Avatar Control + Slim `arm64-v8a`)

เวอร์ชันครบเครื่องสมบูรณ์แบบที่สุดของ **BK AI Robot Companion** บน Android พร้อม **Godot Engine 4.4**, ฉากหลัง **Iron Man J.A.R.V.I.S. + ฝนรหัส The Matrix**, การ์ดข้อมูลปิดอัตโนมัติ, นำเข้า **Mixamo `.fbx`** ได้โดยตรงพร้อมโคลน 9 ท่าอัตโนมัติ, สั่งเปลี่ยนหุ่นและทำท่าด้วยเสียง, จีบ 2 นิ้วซูม, โหมดหุ่นมองตามใบหน้าจริง และบีบขนาดไฟล์ `BK.apk` ลง ~35%!

![BK Phone Main UI Showcase](https://raw.githubusercontent.com/BellBKT/javit-phone/main/docs/images/bk_app_features_guide.jpg)

![ES3C28P 2.8-inch Wireless AI Satellite Modes](https://raw.githubusercontent.com/BellBKT/javit-phone/main/docs/images/es3c28p_modes_guide.jpg)

---

## ✨ สิ่งใหม่และอัปเกรดทั้งหมดใน `v2.1.0`

1. **นำเข้าไฟล์ Mixamo `.fbx` ได้ตรงๆ ในแอพ + Auto-Retarget 9 ท่าอัตโนมัติ!**
   - กด **`+ เพิ่ม .glb / .fbx`** เลือกไฟล์ `.fbx` ที่ดาวน์โหลดจาก Adobe Mixamo ได้ทันทีโดยไม่ต้องแปลงผ่านคอม
   - เอนจิน **Godot 4.4 (`FBXDocument`)** อ่าน `.fbx` บน Background Thread และโคลนแอนิเมชันทั้ง **9 ท่าของ BK** (`IDLE / LISTENING / THINKING / SPEAKING / HAPPY / CURIOUS / ALERT / SURPRISED / WAVING`) ลงบนกระดูก Mixamo/Humanoid ให้อัตโนมัติ!
   - แม้เป็นโมเดลนิ่ง 0 ท่าที่ไม่มีกระดูก ระบบจะเปิดโหมด **Living Hologram Hover** ให้หุ่นลอย หายใจ โน้มตัว และขยับตามจังหวะเสียงพูดได้ทันที
2. **สั่งเปลี่ยนหุ่นและสั่งหุ่นทำท่าทางด้วยเสียงได้จริง (`control_avatar` + Instant Local Router):**
   - พูดสั่งได้ทันทีทั้งแบบ Local (<5ms) และผ่าน Gemini Live เช่น *"เปลี่ยนเป็นกันดั้ม"*, *"เปลี่ยนเป็นอาร์ซี"*, *"สลับหุ่น"*, *"หมุนโชว์ตัว"*, *"ชาร์จพลัง"*, *"โบกมือ"*, *"พยักหน้า"*, *"สแกนเรดาร์"*
3. **จีบ 2 นิ้วซูมเข้า-ออก (`0.55x–1.35x`) + ลากขึ้น-ลงปรับมุมก้ม-เงยกล้อง:**
   - ซูมดูดีเทลเกราะหุ่น 3D ใกล้ๆ ได้เต็มที่ และค้างมุมกล้องไว้ ~12 วินาทีก่อนค่อยๆ เลื่อนกลับตำแหน่งมาตรฐานอย่างนุ่มนวล
4. **โหมดหุ่นหันมองตามใบหน้าจริง (Optional Front-Camera Hardware ISP Face Look-At):**
   - เปิด/ปิดได้ 1 แตะใน **ตั้งค่า → ตัวละคร 3D** ใช้ฮาร์ดแวร์ Camera2 ISP จับตำแหน่งใบหน้าแบบประหยัดไฟ (0 MB โมเดลเพิ่ม, ทำงานเฉพาะตอนอยู่หน้าหุ่น 3D และไม่ได้เปิดกล้อง AI/เฝ้าบ้าน)
5. **ฉากหลัง Iron Man J.A.R.V.I.S. + ฝนรหัส The Matrix 2 ชั้น & การ์ด HUD ปิดอัตโนมัติ:**
   - ฝนรหัส Matrix ตัวเล็กคมชัด 2 ชั้นความลึก เปลี่ยนสีและความเร็วตามสถานะ AI (ฟ้าคิดเร็ว, เขียวฟัง, ทองดีใจ)
   - การ์ดสภาพอากาศ / ราคาน้ำมัน / ราคาทอง / ข่าว / เฝ้าบ้าน ปิดลงเองอย่างนุ่มนวลหลังครบ 12–15 วินาที (รอจน AI พูดจบก่อนค่อยซ่อน)
6. **ไฟล์ `BK.apk` เล็กลง ~35% (`arm64-v8a` Only):**
   - ตัดไลบรารี 32-bit เก่า (`armeabi-v7a`) ออก เหลือเฉพาะ `arm64-v8a` สำหรับมือถือ 64-bit รุ่นปัจจุบัน ดาวน์โหลดและติดตั้งทับได้เร็วขึ้นมากโดยฟีเจอร์ครบ 100%

---

## 📦 ไฟล์ดาวน์โหลดใน Release นี้ (ครบทุกอุปกรณ์)

| ไฟล์ | ใช้สำหรับ |
|---|---|
| **`BK.apk`** | แอพ Android BK `v2.1.0` (`arm64-v8a`) พร้อม Godot Engine 4.4 (ติดตั้งทับเวอร์ชันเดิมได้ทันที) |
| **`BK-ES3C28P-Satellite-factory.bin`** | แฟลชบอร์ด **ES3C28P 2.8"** ครั้งแรกที่ **`0x0`** |
| **`BK-ES3C28P-Satellite-app.bin`** | อัปเดตบอร์ด **ES3C28P 2.8"** ไร้สายผ่าน **Wi-Fi OTA** (หรือ `0x10000`) |
| **`BK-S3-SuperMini-v0.5.2-factory.bin`** | แฟลชบอร์ด **ESP32-S3 Super Mini + OLED** ครั้งแรกที่ **`0x0`** |
| **`BK-S3-SuperMini-v0.5.2-app.bin`** | อัปเดตเฉพาะแอปบอร์ด **ESP32-S3 Super Mini** ผ่าน USB ที่ **`0x10000`** |
| **`SHA256SUMS.txt`** | ค่าแฮชตรวจสอบความถูกต้องของทุกไฟล์ |

---

## 🙌 เครดิตเอนจิน โมเดล 3D และโครงการต้นทาง
- **3D Engine:** **Godot Engine 4.4** (MIT License) · **Google Filament** (Apache 2.0)
- **3D Models (Sketchfab):** [Gundam Unicorn](https://sketchfab.com/3d-models/gundam-unicorn-1410ff9dd1c94807a00b8a0936170196) · [ARCEE PRIME // The Autobot Vanguard (Atahan3D)](https://sketchfab.com/3d-models/arcee-prime-the-autobot-vanguard-9053d6dc2a0745e0a00b8a0936170196) + **Adobe Mixamo**
- **Hardware & Firmware:** [PersonalAIBot-ESP32](https://github.com/skyliner2008/PersonalAIBot-ESP32) (`skyliner2008`) · [javit-robot-es3c28p](https://github.com/BellBKT/javit-robot-es3c28p) (`BellBKT`) · **Google Gemini Live API** · **ESP-SR WakeNet9** · **LovyanGFX** · **Tuya IoT** · **Open-Meteo**

📖 คู่มือการใช้งานและการต่อสายฉบับเต็มดูได้ที่ [README.md](https://github.com/BellBKT/javit-phone/blob/main/README.md) และ [CREDITS.md](https://github.com/BellBKT/javit-phone/blob/main/CREDITS.md)
