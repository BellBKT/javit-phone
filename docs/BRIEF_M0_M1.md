# Implementation Brief: JAVIT Phone M0 + M1 (Phone Core)

## 1. ชื่องาน
JAVIT Phone M0+M1: release signing, โครง Android Core, Gemini Text, Agent / Tool Router

## 2. เป้าหมาย
แอป `com.javit.companion` บน Xiaomi 11T Pro แชทข้อความกับ Gemini และเรียก tool ได้เองโดยปิด ESP32 โดยโหมด companion เดิมยังใช้ได้

## 3. ฮาร์ดแวร์และซอฟต์แวร์
- Xiaomi 11T Pro (เจ้าของจะแจ้ง Android / HyperOS version)
- Kotlin 2.1.0, AGP 8.7.3, Gradle 8.11.1, JDK 17, Compose BOM 2025.01.00
- compileSdk/targetSdk 35, minSdk 26
- repo ยังไม่มี Gradle wrapper และ unit test

## 4. อ้างอิง
- **Repo ทำงาน:** `BellBKT/javit-phone` (private), base `main` = สำเนา `javit-mobile/` จาก commit `bb3d0f5`
- **Repo อ้างอิง (อ่านอย่างเดียว):** `BellBKT/javit-robot-es3c28p` สำหรับ `firmware/` และ `javit-satellite/`
- `javit-mobile/`, `.github/workflows/android-companion.yml`
- `firmware/src/ai/` (GeminiLiveClient, TextModelClient, ModelFallback)
- `firmware/src/agent/` (AgentTools, AgentSession, Personas)
- `firmware/src/util/Calc.h` และ host tests ของมัน
- เอกสาร `PHONE_MAIN_STATUS / TASKS / TESTS / MIGRATION_MAP` (แนบมาด้วย ให้ใส่ใน `docs/` ของ branch)

## 5. ข้อกำหนดที่ต้องรักษา
- Package ID เดิม, โหมด companion เดิม, รูปแบบ `chat_history.json` (`[{r,x,t}]`)
- ห้ามแก้ `firmware/`, `javit-satellite/`, Satellite protocol
- ห้ามมี API key / keystore / password ใน source, APK, log
- ไม่เพิ่ม backend ที่มีค่าใช้จ่าย
- ทำใน branch `phone-main/m0-m1` เปิด PR ห้าม merge เอง
- ยังไม่ทำ Tuya, Memory, Voice, Satellite host, BK

## 6. สิ่งที่ส่งมอบ (ทำตามลำดับ)
**M0**
1. เพิ่ม Gradle wrapper 8.11.1
2. CI สร้าง `assembleRelease` ลงลายเซ็นจาก GitHub Secrets: `JAVIT_KEYSTORE_BASE64`, `JAVIT_KEYSTORE_PASSWORD`, `JAVIT_KEY_ALIAS`, `JAVIT_KEY_PASSWORD`
   - ถ้า Secrets ไม่ครบ ให้ build release fail พร้อมข้อความชัดเจน ห้าม fallback ไป debug key
   - `release` อ้าง `proguard-rules.pro` ให้ตรวจว่ามีไฟล์จริง
3. `versionCode` เพิ่มจาก 11
4. ปุ่ม Import `chat_history.json` (เจ้าของต้องถอนแอป debug เดิมหนึ่งครั้ง) ไฟล์เสียต้องไม่ทับประวัติที่มีอยู่

**M1**
5. แยก package: `core.ai`, `core.agent`, `security` (ไม่ต้องแยก Gradle module)
6. หน้าตั้งค่า Gemini API key: เข้ารหัสด้วย Android Keystore, ตัดออกจาก backup, ส่งผ่าน header ไม่ใส่ใน URL
7. Gemini Text client + function calling + fallback model ตรวจชื่อ model จาก https://ai.google.dev/gemini-api/docs/models ก่อนใช้ (ห้ามคัดลอกจาก firmware โดยไม่ตรวจ)
8. Agent / Tool Router: ลงทะเบียน tool, ส่งผลกลับ model, จำกัดจำนวนรอบ, tool ผิดพลาดต้องไม่ crash
9. Tool แรก `calculate` เทียบพฤติกรรมกับ `Calc.h`
10. หน้าแชทมีสวิตช์ Phone Main / Companion
11. Unit tests: router, calculate, การอ่าน response, import ประวัติ

## 7. วิธีตรวจความสำเร็จ
| ID | ทดสอบ | ผ่านเมื่อ |
|---|---|---|
| T01 | ติดตั้ง release APK ทับ release ก่อนหน้า | ข้อมูลยังอยู่ |
| T02 | ค้น key ใน repo และ APK | ไม่พบ |
| T03 | แชทโดยปิด ESP32 | ได้คำตอบ |
| T04 | ถามคำนวณ | log แสดงว่าเรียก `calculate` และผลถูก |
| T05 | ปิดเน็ต / key ผิด / 429 | แจ้งข้อผิดพลาด ไม่ crash |
| T06 | ปิดเปิดแอป | key และประวัติยังอยู่ |
| T07 | โหมด companion | เชื่อมบอร์ดและแชทได้เหมือนเดิม |

## การรายงานกลับ
แยก "ทดสอบแล้ว (แนบ log/ภาพ)" กับ "ยังไม่ได้ทดสอบ" ให้ชัด การทดสอบบนเครื่องจริงและบอร์ดให้เขียนขั้นตอนครบทุกขั้นให้เจ้าของทำ
