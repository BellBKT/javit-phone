# BK Phone Main — สถาปัตยกรรมและแบบออกแบบ (เทียบโครงสร้าง ESP32-S31)

เอกสารนี้ออกแบบจากการตรวจโค้ดจริงของ `BellBKT/javit-phone` (`phone-main/m0-m1`), `BellBKT/javit-robot-es3c28p` (`esp32s31` v1.4.0-s31) และ `BellBKT/javit-robot-es3c28p` (`main` ES3C28P) เพื่อนำโครงสร้างการทำงานของ `esp32s31` มาใช้เป็นแกนหลักบน Xiaomi 11T Pro (จอแนวตั้ง 100% Phone-First)

## เป้าหมายและเหตุผล
- มือถือเป็นระบบหลัก 100% ปิด ESP32 แล้วใช้งานได้เต็มรูปแบบบนจอแนวตั้ง
- ใช้โครงสร้างการทำงานแบบเดียวกันกับ `esp32s31`: 3 ชั้น (`platform` → `core` → `ui`), 3 Runtime Pipelines, และ **Unified Action Bus (`BkActionBus`)** ที่ปุ่มบนจอกับคำสั่งเสียง/AI เรียกฟังก์ชันเดียวกัน
- เรียกหน้าเครื่องมือต่าง ๆ ขึ้นมาได้ด้วยคำสั่งเสียง (`open_screen`) เช่น *"เปิดหน้าสวิตช์ไฟ Tuya"*
- ผสานความสะอาดและ Atomic `.tmp/.bak` ของ `esp32s31` เข้ากับตรรกะที่ผ่าน host test ของ `main` (Tuya Cloud HMAC/AC/IR, BM25+GraphRAG Memory, Satellite Protocol 47810/47811)

## ข้อกำหนดที่ห้ามเปลี่ยน
- Package ID `com.javit.companion`, compileSdk 35, minSdk 26, build ผ่าน GitHub Actions
- รักษาโหมด Companion เดิมและ Satellite UDP 47810/47811 ไว้ครบ
- เก็บ API key และ Tuya secrets ด้วย Android Keystore (`KeyVault`) เท่านั้น ห้ามฝังใน source / APK / log / backup
- ไม่เพิ่ม backend ที่มีค่าใช้จ่ายประจำ
- คงดีไซน์ BK ตามโมเดลจริง (กรมท่า/ขาว/ดำ/ฟ้า)

## แนวทางที่อนุมัติ (Approach A)
1. **R1:** แยกโครงสร้าง 3 ชั้น + `AtomicFileStore` + `BkSettingsStore` + `BkScreen` + `BkActionBus` (`open_screen`, `go_home`, `calculate`, `open_app`) + `BkAudioCoordinator` + โครง Portrait Centers
2. **R2:** พอร์ต `TuyaSign` + `TuyaCloudClient` + `SmartHomeTransport` + `tuya.json` Import + หน้าแนวตั้ง `SmartHomeCenter` ที่เรียกเปิดและสั่งคุมไฟ/แอร์ด้วยเสียงได้จริง
3. **R3–R6:** Launcher เต็มรูปแบบ → Memory (BM25+GraphRAG+Episodic) + Tasks/Reminders → Gemini Live + Wake Word → Satellite Host
4. **Post-MVP:** Smart Routines, CCTV Viewer, Music + 15-Band EQ (จอง slot ไว้ใน `BkScreen` + `BkActionBus`)
