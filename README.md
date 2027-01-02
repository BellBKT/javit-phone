# 🤖 BK Phone Main — AI Robot Ecosystem (`v2.8.2`)
### ระบบผู้ช่วยหุ่นยนต์ AI ครบวงจร สไตล์ Iron Man J.A.R.V.I.S. (Android Phone Hub + Godot 4.4 3D + Multi-Satellite ESP32-S3 + TWINCORE 3-Screen Desk Companion)

ย้ายสมอง AI หลักทั้งหมดมารันบนสมาร์ตโฟน Android 100% (ออกแบบและทดสอบจริงบน **Xiaomi 11T Pro** Wi-Fi-only แนวตั้ง) ขับเคลื่อนเวทีหุ่นยนต์ 3D **BK ต้นฉบับ** ด้วย **Godot Engine 4.4** เชื่อมต่อไร้สายกับ **บอร์ดรองเสียงพูด ESP32-S3 หลายตัวพร้อมกัน** (**ES3C28P 2.8" ทัชสกรีนภาษาไทย** และ **ESP32-S3 Super Mini + OLED 0.96"**) และ **บอร์ดโต๊ะคอม 3 จอ TWINCORE Desk Companion** พร้อม **กราฟแท่งเทียนทองคำโลก `XAU/USD` & ทองไทย 96.5% บนหน้าหุ่น 3D**, **กล้องวงจรปิด IP/RTSP หลายยี่ห้อ + AI วิเคราะห์ภาพสด**, **เครื่องเล่นเพลง YouTube ในแอปพร้อมหุ่นเต้น + Equalizer 28 แท่ง**, **เสียงออฟไลน์ Capy Nano TTS v0.3**, และ **โหมดพูดภาษาใต้สำเนียงสิชล (`🌴 แหลงใต้ (สิชล)`)**

![BK System Architecture v2.8.2](docs/images/bk_system_architecture.jpg)

---

## 📸 ภาพหน้าจอจริงจากระบบล่าสุด (`BK v2.8.2`)

### 1) หน้าจอหลักหุ่น 3D BK ต้นฉบับ · กราฟทองคำโลก `XAU/USD` ลอยบนหน้าหุ่น · ศูนย์ตั้งค่าใหม่ 18 เมนู (4 หมวด)

| หน้าโฮม 3D Cinema Hero (BK ต้นฉบับ) | กราฟแท่งเทียน `XAU/USD` ลอยบนหน้าหุ่น | ศูนย์ตั้งค่า 18 เมนู (หมวด 1–2) | ศูนย์ตั้งค่า 18 เมนู (หมวด 3–4) |
| :---: | :---: | :---: | :---: |
| <img src="docs/images/v28_home_bk_robot.png" width="210" alt="BK Home 3D Robot" /> | <img src="docs/images/v28_home_bk_gold_chart.png" width="210" alt="BK Home Gold Chart Overlay" /> | <img src="docs/images/v28_settings_18_menus.png" width="210" alt="Settings Hub 18 Menus Top" /> | <img src="docs/images/v28_settings_hub_bottom.png" width="210" alt="Settings Hub 18 Menus Bottom" /> |

### 2) กราฟตลาดสด OHLC · โหมดแหลงใต้ (สิชล) & Capy TTS · กล้องวงจรปิด IP/RTSP · จอโต๊ะคอม TWINCORE 3 จอ

| กราฟทองโลก `XAU/USD` & ทองไทย | เสียงพูด AI · แหลงใต้ (สิชล) · Capy TTS | กล้องวงจรปิด IP / RTSP หลายยี่ห้อ | จอโต๊ะคอม TWINCORE (3 จอ 2-Way UDP) |
| :---: | :---: | :---: | :---: |
| <img src="docs/images/v28_settings_market_xauusd.png" width="210" alt="Market XAU/USD Candlestick" /> | <img src="docs/images/v28_settings_voice_sichon.png" width="210" alt="Voice Sichon Southern Thai & Capy TTS" /> | <img src="docs/images/v28_settings_ip_cameras.png" width="210" alt="Universal IP RTSP Cameras" /> | <img src="docs/images/v28_settings_twincore.png" width="210" alt="TWINCORE 3-Screen Companion" /> |

<details>
<summary>🖼️ ดูภาพสรุปฟีเจอร์รวมเดิม (App Overview Guide)</summary>

![BK Phone Main UI Showcase](docs/images/bk_app_features_guide.jpg)

</details>

---

## ✨ ฟีเจอร์หลักของแอพมือถือ BK Phone Main (`v2.8.2`)

### 1. สมองเสียงสด Gemini Live (24kHz Real-Time Voice + Pre-Roll + Room-Aware AI)
- **ลำดับโมเดลอัตโนมัติ:** `gemini-4-live` → `gemini-3.8-live` → `gemini-3.1-flash-live-preview` พร้อม REST Fallback
- **Pre-Roll Audio Queue 2.5 วินาที (`v2.7.1`):** เก็บเสียงพูดจากบอร์ดรองระหว่างเชื่อมต่อ WebSocket (~750ms) แล้วส่งย้อนหลังให้ Gemini Live ครบทุกพยางค์ ไม่ตัดคำขึ้นต้น พร้อมกันเสียงก้องสะท้อนหลัง AI ตอบจบ และระบบกัน AI คิดไปเอง (Inject รายชื่อสวิตช์ไฟและชื่อกล้องจริงเข้า Prompt)
- **โหมดบุคลิกภาพ 5 สไตล์ รวม `🌴 แหลงใต้ (สิชล)` (`v2.8.2`):** เลือกคุยแบบเป็นทางการ, เพื่อนสนิท, กวนๆ, กระชับสั้น หรือ **แหลงใต้สำเนียงนครศรีธรรมราช–อำเภอสิชล** ที่ใช้คำศัพท์ถิ่นและจังหวะพูดใต้จริง (รองรับทั้งเสียงสด Gemini Live และแชทข้อความ)
- **เสียงพูดออฟไลน์ภาษาไทย–อังกฤษคุณภาพสูง (`Capy Nano TTS v0.3` — 24kHz, 1.99 MB):** เลือกได้ทั้ง `Capy ชาย` / `Capy หญิง` / `Android เดิม` ใช้ตอบสำรองตอนโควตาเต็ม (`429`), แจ้งเตือนราคาทอง/หุ้น, และประกาศเสียงออกบอร์ดรองทุกห้องแบบ 24kHz ตรงรุ่น
- **Room-Aware AI & Talker Arbitrator:** รู้ว่าคุณพูดจากห้องไหน (`"เปิดไฟห้องนี้"`) วางบอร์ดรองใกล้กันไม่แย่งกันตอบ และพักสาย Gemini Live อัตโนมัติหลังเงียบ (`ปิด / 20 / 30 / 60 วิ`) เพื่อประหยัดโควตาและปลุกจากหน้าพักจอ AMOLED ได้ทันที

### 2. เวทีหุ่น 3D Cinema Hero + กราฟทองคำโลก `XAU/USD` ลอยบนหน้าหุ่น
- **Godot Engine 4.4 3D Full-Bleed:** หุ่น **BK ต้นฉบับ (9 ท่าเต็ม)**, **Gundam Unicorn**, **Arcee Prime** หรือกด **`+ เพิ่ม .glb / .fbx`** นำเข้าหุ่น 3D เองพร้อม Auto-Retargeting และ Dynamic FPS (`30 / 45 / 5 FPS`) ลดภาระ CPU/GPU และความร้อน
- **กราฟแท่งเทียนจริง `XAU/USD` ลอยบนหน้าหุ่น 3D (`v2.8.0–v2.8.1`):** แตะปุ่ม **`กราฟทอง/หุ้น`** บนหน้าโฮม หรือสั่งด้วยเสียง *"เปิดกราฟทองคำ" / "ขอดูกราฟบิตคอยน์"* เพื่อกางกราฟแท่งเทียน OHLC แบบกระจกใสทับหน้าหุ่นได้ทันที สลับดู `XAU/USD · ทองไทย 96.5% · BTC · NVDA · TSLA · PTT` ได้ใน 1 แตะ พร้อมระบบดึงแท่งเทียนสำรองอัตโนมัติในวันหยุดตลาดโลก (`5d/1h → 1mo/1h → 1mo/1d`)

### 3. กล้องวงจรปิด IP / RTSP หลายยี่ห้อ + AI วิเคราะห์ภาพสด (`v2.6.0–v2.6.3`)
- **รองรับกล้องหลายยี่ห้อและหลายรุ่นในหน้าเดียว:** มี Preset สำเร็จรูป 11 แบบ ครอบคลุม **EZVIZ C6N รุ่นเก่า v5.3.2 / รุ่นใหม่, กล้องภายนอก C3/C3W/C3N/C8C/H3/H8 (H.264 & H.265), TP-Link Tapo, Hikvision/HiLook DVR, Dahua/Imou, Reolink** และ Custom RTSP URL
- **สลับโปรโตคอลเชื่อมต่ออัตโนมัติ (`Direct TCP → Proxy C6N → Direct UDP`):** แก้ปัญหากล้องรุ่นเก่าส่ง RTSP Header ไม่สมบูรณ์โดยไม่ต้องตั้งค่าเอง พร้อมเปิดดู/ปิดตาตรวจสอบรหัสผ่านตอนกรอกได้
- **สั่งดูกล้องและให้ AI ส่องวิเคราะห์ด้วยเสียง:** รองรับ Fuzzy Matching ชื่อกล้องภาษาไทย สั่ง *"เปิดดูกล้องร้าน"* หรือ *"ดูกล้องศาลาให้หน่อย มีใครมาไหม"* แสดงภาพสดและให้ Gemini Vision อธิบายภาพเป็นเสียงทันที

### 4. เครื่องเล่นเพลง YouTube + หุ่นเต้นตามจังหวะ & บ้านอัจฉริยะครบวงจร
- **YouTube Mini Player + 3D Dancing + 28-Bar Neon Equalizer (`v2.5.0`):** สั่ง *"เปิดเพลง ... / หยุดเพลง / เพลงถัดไป"* จากมือถือหรือบอร์ดรองได้ทันที หุ่น 3D จะโยกเต้นตามจังหวะพร้อมแถบ Equalizer นีออน 28 แท่งเต็มความกว้างโดยไม่บังหุ่น + เสียงธรรมชาติกล่อมนอน (ฝนตก/คลื่นทะเล/Lo-Fi) และ Sleep Timer
- **Smart Home Tuya · Pro IR Blaster · Routines · Alarm/Timer · Morning Briefing · DND:** คุมไฟบ้านทุกห้อง, สร้างรีโมตอินฟราเรด, ตั้งปลุก/จับเวลากระจายออกทุกห้อง, สรุปข่าว/อากาศ/ทอง/น้ำมันตอนเช้า และตั้งเวลานอน (DND) อัตโนมัติ

---

## 🖥️ บอร์ดโต๊ะคอม TWINCORE 3-Screen Desk Companion (`v2.7.0`)

เชื่อมต่อบอร์ดจอ 3 จอ **ESP32 DevKit V1** บนโต๊ะคอมเข้ากับระบบ BK ผ่าน **Wi-Fi 2-Way UDP (`:37022` รับ Telemetry / `:37023` ส่งคำสั่งกลับ)** โดยยังคงใช้งานคู่กับโหมดมอนิเตอร์คอมพิวเตอร์เดิม (`UDP :37021`) ได้ครบ 100%:

- **จอหลัก CORE (`ILI9341 240×320`) สลับโหมดอัตโนมัติ:**
  - เมื่อ **BK กำลังทำงาน / ฟัง / พูด / เปิดเพลง / แจ้งเตือน** → สลับมาหน้า **BK AI Hub** (แสดงสถานะ AI, ราคาทองคำไทย 96.5%, **ราคาน้ำมันแก๊สโซฮอล์ 95 บางจากสด**, อุณหภูมิ, ชื่อไฟบ้านที่เปิด) หรือหน้า **Music EQ 12 แท่ง** อัตโนมัติ
  - เมื่อ **BK พักสาย / Standby** → สลับกลับไปแสดง **สถานะคอมพิวเตอร์ PC (CPU / GPU / RAM / Temp)** หรือ **นาฬิกา + สภาพอากาศ** ให้อัตโนมัติ
- **จอหุ่น SOUL (`ST7789 240×240`):** หุ่นยนต์ Javit เต้น/กะพริบตา/ขยับปากและเปลี่ยนสีอารมณ์ตามสถานะสดของ BK AI และจังหวะเพลง
- **จอสถานะ OLED (`SH1106 128×64`):** แสดง Wi-Fi, ความเร็วเน็ต, จำนวนบอร์ดรองที่ออนไลน์ และสถานะสดของ BK AI
- **แถบไฟ WS2812 (`12 LEDs` บน `GPIO 4`):** วิ่งตามจังหวะเพลง (Neon Music Wave), หายใจสีฟ้าตอน AI คิด/พูด, กะพริบเตือนตอนนาฬิกาปลุกดัง และหรี่แสงเหลือ 10% อัตโนมัติในโหมดกลางคืน (DND)
- **ปุ่มสัมผัส TTP223 (`GPIO 35`):**
  - **แตะ 1 ครั้ง:** โบกมือทักทาย + สลับหน้าจอบน CORE (`PC Stats ↔ Clock ↔ BK AI Hub ↔ Music EQ`)
  - **แตะ 2 ครั้ง (Double-Tap):** ส่งคำสั่งไร้สายกลับมือถือ BK (`หยุดเสียงปลุก` → `เล่น/หยุดเพลง` → `ปลุก AI คุยสด`)
  - **กดค้าง 1 วิ:** ปรับระดับความสว่างแถบไฟ WS2812

### ตารางต่อสายบอร์ด TWINCORE (`ESP32 DevKit V1` — `Huge APP 3MB`)

| โมดูล | ขาโมดูล | ต่อกับขา ESP32 DevKit V1 | หมายเหตุ |
|---|---|---|---|
| **จอ CORE `ILI9341` (240×320 VSPI)** | `CS` / `DC` / `RST` / `SCK` / `MOSI` | **`GPIO 27`** / **`21`** / **`22`** / **`18`** / **`23`** | ไฟ `3.3V`, `GND` |
| **จอ SOUL `ST7789` (240×240 HSPI)** | `SCK` / `MOSI` / `DC` / `RST` | **`GPIO 14`** / **`13`** / **`25`** / **`32`** | `CS` ไม่ใช้ (`-1`) |
| **จอ OLED `SH1106` (128×64 I2C)** | `SDA` / `SCL` | **`GPIO 26`** / **`33`** | Address `0x3C` |
| **แถบไฟ LED `WS2812` (12 ดวง)** | `DIN` | **`GPIO 4`** | `5V`, `GND` |
| **ปุ่มสัมผัส `TTP223`** | `SIG` | **`GPIO 35`** | Input-only pin |

---

## 🖥️ บอร์ดรองเสียงพูด ES3C28P 2.8" Classic Satellite (`v2.3.1`)

![ES3C28P 2.8-inch Wireless AI Satellite v2.3.1](docs/images/es3c28p_modes_guide.jpg)

แปลงบอร์ดจอ 2.8" **ES3C28P** ให้เป็นหุ่นยนต์ลูกไร้สายระดับโปร (ไม่ต้องใช้ SD Card) เชื่อมต่อกับมือถือ BK ผ่าน **UDP `:47810` / LAN HTTP `:8080`**:
- **ทัชสกรีน FT6336G ตรงนิ้ว 100% + ฟอนต์ภาษาไทย TH Sarabun:** ชดเชยพิกัดจอทัชกลับหัว 180° อัตโนมัติ พร้อมแถบล่างใหญ่ 40px (`หน้าหุ่น | เมนู | ไฟบ้าน`) และเมนูไอคอน 2×2 (`หน้าหุ่น AI · กราฟทอง/หุ้น · คุมไฟบ้าน · นาฬิกา`)
- **คุมไฟบ้าน Tuya ชื่อภาษาไทย & กราฟแท่งเทียน OHLC บนจอ 2.8":** แสดงแท่งเทียน 18 แท่ง + แกนราคา High/Mid/Low + เส้นประราคาปิดเดิม แตะตัวกราฟเพื่อสลับดูทอง/หุ้น/คริปโตตัวถัดไปได้ทันที
- **Mesh Wi-Fi Strongest-AP + Auto-Roam + Follow-up Mode + Wi-Fi Dual-OTA 1 แตะ** จากแอพมือถือ

---

## 📟 บอร์ดรองเสียงพูด ESP32-S3 Super Mini + 0.96" OLED (`v0.5.5`)

![ESP32-S3 Super Mini + 0.96 OLED Satellite v0.5.5](docs/images/s3_supermini_oled_guide.jpg)

บอร์ดลูกขนาดกะทัดรัดสำหรับวางตามห้องต่างๆ (Flash 4MB, PSRAM 2MB):
- **จอ OLED 0.96" SSD1306 (I2C ตรวจจับอัตโนมัติ):** แสดงนาฬิกาตัวใหญ่ตอนพักจอ (หรี่แสงกลางคืนอัตโนมัติ) และเปลี่ยนเป็นหน้าหุ่นยนต์ขยับตา/ปากตามจังหวะเสียงพูดเมื่อคุยกับ AI
- **คำปลุกออฟไลน์ ESP-SR WakeNet9 (`Hi ESP` / `Jarvis` / `Alexa`) + เสียงพูด 24kHz + Mesh Wi-Fi Auto-Roam + Follow-up Mode** ตั้งค่าทุกจุดผ่านแอพ BK ได้จากระยะไกล

---

## ⚙️ ศูนย์ควบคุมการตั้งค่าในแอพ BK (`v2.8.0` — 18 เมนู แบ่ง 4 หมวดชัดเจน)

เข้าผ่านปุ่ม **ฟันเฟือง (ตั้งค่า)** บนหน้าโฮม แยกทุกฟีเจอร์ออกเป็นหน้าย่อยเฉพาะทาง **18 เมนู** (จำตำแหน่งการเลื่อนหน้าจอเมื่อกดย้อนกลับ):

| หมวดหมู่ | เมนูย่อย | รายละเอียดการทำงาน |
|---|---|---|
| **1. สมอง AI & เสียงพูด** *(4 เมนู)* | **API & โมเดล** · **เสียง & บุคลิก** · **ไมค์ & ปลุก** · **เพลง & ปลุก/DND** | จัดการ Gemini API Key, โมเดล Live/REST, บุคลิกรวม **`🌴 แหลงใต้ (สิชล)`**, เสียงออฟไลน์ **Capy Nano TTS v0.3**, Standby Wake Gate, เพลง YouTube, เสียงธรรมชาติ, นาฬิกาปลุกทุกห้อง, Morning Briefing และ DND |
| **2. หุ่นยนต์ · หน้าจอ · ตลาดสด** *(5 เมนู)* | **หุ่น 3D** · **ธีม & นาฬิกา** · **กล้อง IP/RTSP** · **กล้อง AI/Sentry** · **กราฟทอง/หุ้น** | สลับ/นำเข้าหุ่น `.glb`/`.fbx`, ธีม HUD & พักจอ AMOLED, จัดการกล้องวงจรปิด IP/RTSP หลายยี่ห้อ, กล้อง AI/Sentry และกราฟแท่งเทียน **`XAU/USD`** + ทองไทย + แจ้งเตือนราคา |
| **3. บ้านอัจฉริยะ & รีโมต** *(3 เมนู)* | **ไฟบ้าน Tuya** · **Routines** · **รีโมต IR** | เชื่อม Tuya OpenAPI/JSON + ซิงก์สวิตช์ไปบอร์ดรอง/TWINCORE, ชุดคำสั่งอัตโนมัติ และสตูดิโอรีโมตอินฟราเรด |
| **4. บอร์ด ESP32 & ระบบ** *(6 เมนู)* | **บอร์ดรองเสียง** · **จอ TWINCORE** · **อัปเดต OTA** · **Web Studio** · **สำรอง & โฮม** · **Log ระบบ** | คุมบอร์ดรองเสียงทุกห้อง (UDP `:47810`), เชื่อมต่อ/ทดสอบจอโต๊ะคอม **TWINCORE** (UDP `:37022/:37023`), อัปเดต Wi-Fi/USB OTA, เปิด Web Studio (`:8080`), Backup/Restore ZIP และดู `bk_log.jsonl` |

---

## 🔌 คู่มือการต่อสายและข้อมูลเฟิร์มแวร์ครบทั้ง 4 อุปกรณ์

![ESP32 Satellite Wiring & ES3C28P Flash Guide](docs/images/esp32_satellite_wiring.jpg)

### 1) ตารางสรุปเฟิร์มแวร์ล่าสุด

| อุปกรณ์ / บอร์ด | โฟลเดอร์ซอร์สโค้ด | เวอร์ชันล่าสุด | ไฟล์ติดตั้ง / แฟลชครั้งแรก | วิธีอัปเดต |
|---|---|---|---|---|
| **มือถือหลัก Android (arm64-v8a)** | `javit-mobile/` | **`v2.8.2`** | `BK.apk` | ติดตั้งทับเวอร์ชันเดิมได้เลย (ไม่เสียค่าตั้งค่า) |
| **ES3C28P 2.8"** *(Flash 16MB, PSRAM 8MB)* | `firmware/es3c28p-satellite/` | **`v2.3.1`** | `BK-ES3C28P-Satellite-factory.bin` / `-app.bin` | **Wi-Fi OTA 1 แตะ** ในแอพ BK (หรือ USB-OTG) |
| **ESP32-S3 Super Mini + OLED** *(4MB/2MB)* | `firmware/s3-supermini-satellite/` | **`v0.5.5`** | `BK-S3-SuperMini-v0.5.5-factory.bin` / `-app.bin` | **USB-OTG จากมือถือ** หรือ `esptool --baud 115200` |
| **TWINCORE 3-Screen Desk Companion** *(ESP32)* | `firmware/twincore-bk-companion/` | **`v2.7.0`** | `TWINCORE_BK_COMPANION.ino` *(Arduino / `Huge APP`)* | แก้ `WIFI_SSID`/`WIFI_PASS` แล้วอัปโหลดผ่าน USB (`COM`) |

### 2) ตารางต่อสายบอร์ดรองเสียงพูด ESP32-S3 Super Mini (`v0.5.5`)

| โมดูล | ขาโมดูล | ต่อกับขา ESP32-S3 Super Mini | หมายเหตุ |
|---|---|---|---|
| **ไมค์ I2S INMP441** | `SCK` / `WS` / `SD` | **`GP4`** / **`GP5`** / **`GP6`** | `L/R → GND`, `VDD → 3.3V`, `GND → GND` |
| **แอมป์ MAX98357A** | `BCLK` / `LRC` / `DIN` / `SD` | **`GP7`** / **`GP8`** / **`GP9`** / **`GP10`** | `VIN → 5V` (+ cap `470–1000µF`), ลำโพง 4–8Ω 3W |
| **จอ OLED 0.96" SSD1306** | `SDA` / `SCL` | **`GP11`** / **`GP12`** | `VCC → 3.3V`, `GND → GND` (I2C `0x3C`) |
| **ปุ่มกดพูด (PTT)** | 2 ขา | **`GP1`** ↔ `GND` | กดค้างพูด / กดค้าง 5 วิรีเซ็ต Wi-Fi |
| **LED สถานะ WS2812** | บนบอร์ด | **`GP48`** | ไม่ต้องต่อเพิ่ม |

### 3) ข้อมูลฮาร์ดแวร์บอร์ด ES3C28P 2.8" (`v2.3.1`)
- **จอ 2.8" ILI9341 (`SPI2_HOST`):** `SCK=12, MOSI=11, MISO=13, CS=10, DC=46, BL=45 (PWM 5kHz)`
- **ทัชสกรีน FT6336G (`0x38`):** `SDA=16, SCL=15, INT=17 (Active LOW), RST=18` *(ชดเชยพิกัดกลับหัว 180° อัตโนมัติ)*
- **เสียง ES8311 (`0x18`) + แอมป์ FM8002E:** `I2S MCLK=4, BCLK=5, DIN=6, WS=7, DOUT=8` · `PA_ENABLE=GPIO 1 (Active LOW)`
- **ปุ่มกดพูดภายนอก (เสริม):** ต่อสวิตช์ 2 ขาที่ **`GPIO 21` (`EXP_GPIO_4`) ↔ `GND`**

### 4) วิธีติดตั้งและแฟลชเฟิร์มแวร์
- **มือถือ Android:** ดาวน์โหลด **`BK.apk`** จากหน้า [Releases ล่าสุด](https://github.com/BellBKT/javit-phone/releases/latest) แล้วกดติดตั้งทับได้เลย
- **อัปเดตบอร์ดผ่านคอม (`esptool` / `arduino-cli`):**
  ```bash
  # บอร์ด ES3C28P 2.8" (16MB) — แฟลชครั้งแรก (ครั้งต่อไปใช้ Wi-Fi OTA 1 แตะจากแอพ BK ได้เลย)
  python -m esptool --chip esp32s3 --port COM21 --baud 460800 write-flash --flash-mode dio --flash-freq 80m --flash-size 16MB 0x0 BK-ES3C28P-Satellite-factory.bin

  # บอร์ด ESP32-S3 Super Mini + OLED (4MB) — แฟลชครั้งแรก (0x0) หรืออัปเดตแอป (0x10000)
  python -m esptool --chip esp32s3 --port COM20 --baud 115200 write-flash -z --flash-size 4MB 0x0 BK-S3-SuperMini-v0.5.5-factory.bin

  # บอร์ดโต๊ะคอม 3 จอ TWINCORE (ESP32 DevKit V1 — Huge APP)
  arduino-cli compile --fqbn "esp32:esp32:esp32:PartitionScheme=huge_app" firmware/twincore-bk-companion/TWINCORE_BK_COMPANION
  arduino-cli upload  --fqbn "esp32:esp32:esp32:PartitionScheme=huge_app" -p COM4 firmware/twincore-bk-companion/TWINCORE_BK_COMPANION
  ```

---

## 📝 ประวัติการอัปเดตล่าสุด (Changelog `v2.4.0 → v2.8.2`)
- **`v2.8.2`:** เพิ่มโหมดบุคลิกภาพ **`🌴 แหลงใต้ (สิชล)`** (`sichon_south`) พูดภาษาใต้สำเนียงนครศรีธรรมราช–อำเภอสิชลได้ทั้งโหมดเสียงสด Gemini Live และแชทข้อความ
- **`v2.8.1`:** แก้กราฟแท่งเทียนทองคำ (`GC=F`) หายในวันหยุดตลาดโลกด้วยระบบดึงข้อมูลสำรองอัตโนมัติ (`5d/1h → 1mo/1h → 1mo/1d`) แสดงกราฟครบทุกวันไม่เว้นวันหยุด
- **`v2.8.0`:** แยกหน้าตั้งค่าเป็น **18 เมนูย่อย 4 หมวดชัดเจน** · อัปเกรดกราฟทองคำเริ่มต้นเป็น **ทองคำโลก `XAU/USD`** (สลับดูทองไทย 96.5% ได้ใน 1 แตะ) · เพิ่ม **Overlay กราฟแท่งเทียนลอยบนหน้าหุ่น 3D** (เปิดได้ทั้งแตะปุ่มและสั่งเสียง) · แก้ **ราคาน้ำมันแก๊สโซฮอล์ 95 บางจาก** บนจอ TWINCORE ให้ซิงก์ราคาสดแม่นยำ
- **`v2.7.1`:** เพิ่ม **Pre-Roll Audio Queue 2.5 วินาที** แก้คำสั่งเสียงจากบอร์ดรองถูกตัดหัว/ฟังเพี้ยน · ฉีดรายชื่อสวิตช์ไฟบ้านและชื่อกล้องจริงเข้า System Prompt กัน AI คิดไปเอง · เพิ่ม Fuzzy Matching ชื่อกล้องภาษาไทย + กันเสียงสะท้อนหลังตอบจบ
- **`v2.7.0`:** เปิดตัวการเชื่อมต่อ **บอร์ดโต๊ะคอม 3 จอ TWINCORE Desk Companion** 2 ทางผ่าน Wi-Fi UDP (`:37022/:37023`) สลับหน้าจอบน CORE ระหว่าง BK AI/Music EQ ↔ PC Stats อัตโนมัติ, แถบไฟ WS2812 12 ดวง และปุ่มสัมผัส TTP223 Double-Tap สั่งงานกลับมือถือ
- **`v2.6.0 – v2.6.3`:** ระบบ **กล้องวงจรปิด IP / RTSP หลายยี่ห้อ** (EZVIZ C6N รุ่นเก่า v5.3.2 / รุ่นใหม่ / กล้องภายนอก C3/C8/H3/H8, Tapo, Hikvision, Dahua/Imou, Reolink) + สลับเชื่อมต่ออัตโนมัติ `Direct TCP → Proxy C6N → Direct UDP` + ปุ่มแสดงรหัสผ่านตอนกรอก + Gemini Vision วิเคราะห์ภาพกล้องสด + แกลเลอรี Front Sentry บน Web Studio
- **`v2.5.0 – v2.5.2`:** เครื่องเล่นเพลง **YouTube Mini Player** ในแอป + **หุ่น 3D เต้นตามจังหวะ (`DANCING`)** + **แถบ Equalizer นีออน 28 แท่ง** + สั่งขอเพลงจากบอร์ดรองได้ + เสียงธรรมชาติกล่อมนอน + นาฬิกาปลุก/จับเวลาทุกห้อง + Morning Briefing + โหมดเวลานอน (DND)
- **`v2.4.0 – v2.4.1`:** ฝังเสียงสังเคราะห์ออฟไลน์ **Capy Nano TTS v0.3** (`24kHz`, 1.99 MB, เลือกเสียงชาย/หญิงได้) + ระบบสำรองบอร์ดรองสั่งไฟบ้านตอนโควตา Gemini Live เต็ม (`429`) + พักสาย Live อัตโนมัติหลังเงียบ

<details>
<summary>📜 ประวัติรุ่นก่อนหน้า (`v2.2.8 → v2.3.3`)</summary>

- **`v2.3.3`:** แก้ต้นเหตุหุ่น 3D ค้างบน HyperOS SurfaceFlinger 100% + ลดโหลด GPU ลง ~50%+ (`scaling_3d_scale = 0.75`) + ระบบเด้งกลับหน้าหุ่นอัตโนมัติเมื่อ AI เปิดหน้าย่อย
- **`v2.3.1 – v2.3.2`:** กราฟแท่งเทียนจริง OHLC ทั้งบนมือถือและจอ 2.8" ES3C28P + ฝังฟอนต์ไทย TH Sarabun + แก้พิกัดทัชกลับหัว 180° + เมนู 2×2 บนบอร์ดรอง
- **`v2.2.8 – v2.3.0`:** Talker Arbitrator กันบอร์ดรองแย่งกันตอบ + Room-Aware AI + Mesh Wi-Fi Strongest-AP & Auto-Roam + `manifest.json` เทียบเวอร์ชันแยกบอร์ด

</details>

---

## 🙌 เครดิตโมเดล 3D และโครงการต้นทาง (Credits)

ดูรายละเอียดทั้งหมดใน [CREDITS.md](CREDITS.md):
- **Gundam Unicorn** — [Sketchfab (`1410ff9dd1c94807a00b8a0936170196`)](https://sketchfab.com/3d-models/gundam-unicorn-1410ff9dd1c94807a00b8a0936170196)
- **ARCEE PRIME // The Autobot Vanguard** โดย **Atahan3D** — [Sketchfab (`9053d6dc2a0745e0a00b35748ff7a9c0`)](https://sketchfab.com/3d-models/arcee-prime-the-autobot-vanguard-9053d6dc2a0745e0a00b35748ff7a9c0)
- **Capy Nano TTS v0.3** (`redeian/capy-nano-tts`), **Adobe Mixamo**, **[PersonalAIBot-ESP32](https://github.com/skyliner2008/PersonalAIBot-ESP32)**, **[javit-robot-es3c28p](https://github.com/BellBKT/javit-robot-es3c28p)**, **Google Gemini Live API**, **Godot Engine 4.4**, **Espressif ESP-SR (WakeNet9)**, **LovyanGFX**, **Tuya IoT OpenAPI**, **Open-Meteo**
