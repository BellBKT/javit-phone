# JAVIT Phone — Phase 0 Audit: สถานะปัจจุบัน

Repo `BellBKT/javit-robot-es3c28p` · branch `main` · commit `bb3d0f5` (2026-12-23) · ตรวจเมื่อ 2026-12-24
ไม่ได้แก้ source, commit, push หรือ flash

ป้าย: **[ทดสอบ]** รันจริง · **[โค้ด]** อ่านจาก source · **[คาด]** ประเมิน ยังไม่พิสูจน์

## 1. เป้าหมายและข้อห้ามเปลี่ยน
- เป้าหมาย: Xiaomi 11T Pro เป็น Main System, `javit-satellite` เป็น Peripheral
- ห้ามเปลี่ยนโดยไม่อนุมัติ: Package ID `com.javit.companion`, Satellite protocol, firmware เดิม, ความสามารถ Memory, ดีไซน์ BK, ไม่มี backend ที่มีค่าใช้จ่าย, ไม่ฝัง API key

## 2. สรุปสิ่งที่มีจริง
| ส่วน | สถานะ |
|---|---|
| Firmware หลัก ES3C28P | สมองทั้งหมดอยู่ที่นี่ (Gemini, tools, memory, Tuya) ประมาณ 61,000 บรรทัด ไม่นับฟอนต์ [โค้ด] |
| แอป `javit-mobile` v0.5.1 | เป็น remote/companion ประมาณ 2,500 บรรทัด Kotlin [โค้ด] |
| `javit-satellite` v0.5.1 | ใช้กับ Phone host ได้โดยไม่ต้องแก้ firmware [คาด — อ่านโค้ดแล้ว ยังไม่ทดสอบ] |
| BK 3D | มี mesh + rig + 11 clips ยังไม่เป็น GLB [ทดสอบ: parse ไฟล์] |
| `es3c28p-robot/` | ชุดสำหรับ xiaozhi-esp32 README ระบุว่ายังไม่เคยคอมไพล์ ไม่เกี่ยวกับ Phone |
| branch `esp32s31` | **audit แล้ว (2026-12-25)** [โค้ด]: โครงสร้าง 3 ชั้นสะอาด (`board/` → `core/` → `ui/`), แยก 3 ลูป (`uiTask`/`audioTask`/`systemTask`), ใช้ `AgentTools` รวมปุ่มจอ+เสียง, เขียนไฟล์แบบ atomic `.tmp/.bak` — แต่ไส้ใน Tuya/Memory/Gemini Live ยังเป็น stub (ใช้ตรรกะจริงจาก `main`) |

**ความคืบหน้า branch `phone-main/s31-arch` (v0.8.0):**
- **[โค้ด]** ยกโครงสร้าง 3 ชั้นจาก `esp32s31`: `storage/AtomicFileStore` (`.tmp/.bak` กู้คืนอัตโนมัติ), `core/settings/BkSettingsStore`, `core/action/BkActionBus` + `ui/nav/BkScreen` (คำสั่งเสียง `open_screen`/`go_home`), `data/audio/BkAudioCoordinator`
- **[โค้ด]** พอร์ต Tuya Smart Home เต็มรูปแบบ (`smarthome/TuyaSign`, `TuyaCloudClient`, `SmartHomeController`, นำเข้า `tuya.json` แยก Secret ลง Keystore, AI tool `smart_home`, หน้าแนวตั้ง `SmartHomeCenter` เรียกเปิดและสั่งด้วยเสียงได้)
- **[ยังไม่ได้ทดสอบ]** ยังไม่ได้รัน `gradle testDebugUnitTest compileReleaseKotlin` บนเครื่องนี้ (ไม่มี JDK/Android SDK — รอรันบน GitHub Actions) และยังไม่ได้ทดสอบบน Xiaomi 11T Pro จริง

**แอปที่มีแล้ว:** ค้นหาบอร์ด, TCP client, แชทผ่านบอร์ด, เสียง UDP ไปบอร์ด, คำปลุกด้วย SpeechRecognizer, foreground service, Filament + cross-fade, เปลี่ยน GLB ได้จากในแอป
**ยังไม่มีเลย:** Gemini, Agent/Tool router, Tuya, Memory, Tasks/Reminders, Satellite host, Launcher/App Drawer, Keystore, unit test, Gradle wrapper

## 3. ผลทดสอบ
- Firmware host tests (รันบนสำเนา, g++, ArduinoJson 7.4.3): 130,319 checks, **fail 1** [ทดสอบ]
  - `tool_declarations_per_model`: ขนาด tool declarations 18,833 bytes เกินงบ 18,400 (`test_assistant.cpp:340`)
  - ผลกระทบ: ค่า token ต่อ turn บน ESP32 ไม่ใช่การทำงานผิด
  - test กลุ่ม Tuya signing/scaling ผ่าน
- ยังไม่ได้ build APK, ยังไม่ได้ build firmware, ยังไม่ได้ทดสอบบนอุปกรณ์จริง

## 4. BK 3D Model [ทดสอบ: parse FBX และ render คร่าว ๆ]
- `T-Pose.fbx`: ไฟล์หลัก 6,171 vertices / 7,453 triangles, 65 bones (`mixamorig:`), skin 52 clusters, material 1, texture 1024×1024 ฝังในไฟล์
- `0002.fbx`: mesh เดียวกันแบบไม่มี rig (ต้นฉบับ)
- อีก 11 ไฟล์: skeleton + animation ไม่มี mesh ชื่อกระดูกตรงกันทุกไฟล์ → รวมเป็น GLB เดียวได้
- รูปทรงและสีตรงกับภาพ concept
- ข้อจำกัด:
  - ไม่มี blendshape → ขยับปาก/กระพริบตาด้วย morph ไม่ได้
  - พบ texture เดียว → ถ้าต้องการให้แถบ cyan เรืองแสงต้องทำ emissive map เพิ่ม
  - ยังไม่ได้เปิดดูการเคลื่อนไหวของแต่ละ clip (mesh ทะลุ, เท้าลื่น, root motion)
- สีจริงคือ **น้ำเงินเข้ม/ขาว/ดำ + cyan** แต่ handover เขียน Titanium/Graphite/Silver → ถือตามโมเดลจริง (ไม่ออกแบบใหม่) รอยืนยัน

| State | Clip ที่เสนอ (เลือกจากชื่อไฟล์) |
|---|---|
| IDLE | Warrior_Idle (ท่าอาจดูตั้งการ์ด ต้องดูจริง) |
| LISTENING | Lengthy_Head_Nod |
| THINKING | Looking_Around (ไม่มี clip คิดโดยตรง) |
| SPEAKING | Talking |
| HAPPY | Cheering / Joyful_Jump |
| CURIOUS | Looking_Around |
| ALERT | Reacting |
| SURPRISED (มีในแอปเดิม) | Surprised |
| เสริม | Head_Nod_Yes, Quick_Informal_Bow, Listening_To_Music |

## 5. ปัญหาและความเสี่ยง

### ต้องแก้ก่อนเริ่มพัฒนา
1. **ลายเซ็น APK** — CI build แบบ `assembleDebug` และไม่มี signing config [โค้ด] debug key ของ runner แต่ละรอบไม่คงที่ [คาด] → ติดตั้งทับไม่ได้ ถ้าต้องถอนแอป ข้อมูลเดิมจะหาย
2. **โมเดลในแอปเป็น Iron Man** (`javit_avatar.glb` material `Iron_Man_...`, มี HUD/ข้อความ Stark) ขัดกับข้อกำหนด และอยู่ใน repo สาธารณะ

### ความปลอดภัย [โค้ด]
3. Companion TCP ส่งรหัสลับเป็น plaintext; ถ้าไม่ตั้งรหัสจะรับทุก client
4. UDP: ไม่ตั้ง key = tag เป็นศูนย์; ไม่ตรวจ sequence (replay ได้); packet ที่ผ่าน tag จากเครื่องอื่นยึดช่อง satellite ได้
5. แอปเก็บรหัสใน DataStore แบบ plaintext และ `allowBackup="true"`

### บั๊กในแอปเดิม
6. เสียง UDP ใช้รหัส companion (`comp`) แต่บอร์ดตรวจด้วยรหัส satellite (`sat`) → ถ้าสองค่าไม่เท่ากัน เสียงจากมือถือจะถูกทิ้งเงียบ ๆ [โค้ด]

### ความเสี่ยงทางเทคนิค
7. **จังหวะส่งเสียง:** satellite buffer 160,000 bytes (~3.3 วิ) และทิ้งส่วนเกิน [โค้ด] Phone รับเสียงจาก Gemini เร็วกว่า real-time ได้ → ต้อง pace การส่ง มิฉะนั้นคำตอบยาวจะขาด [คาด]
8. **คำปลุก:** ตอนนี้ใช้ SpeechRecognizer วนรีสตาร์ตและ mute เสียงระบบ ไม่เหมาะกับ always-on → ต้องใช้ wake-word engine บนเครื่อง
9. **Android background:** ข้อจำกัด microphone foreground service / เปิดหน้าจอจากเบื้องหลัง และการฆ่าแอปของ MIUI/HyperOS [คาด ต้องทดสอบบนเครื่อง]; wake lock ปัจจุบันหมดอายุใน 4 ชม. [โค้ด]
10. **Gemini model:** ชื่อ model ใน firmware ยังไม่ได้ตรวจกับเอกสาร Google ต้องยืนยันก่อนเขียน client
11. **Tuya:** โควต้า/อายุบริการของ cloud project ยังไม่ได้ตรวจ
12. **Scope 21 วัน:** firmware มี tools จำนวนมากนอกเหนือจาก handover (ตลาดหุ้น, น้ำ, วิทยุ, แปลสด, บันทึกประชุม, บทเรียนภาษา ฯลฯ) การพอร์ตทั้งหมดใน 21 วันไม่สมจริง
13. **License:** โค้ดต้นทางเป็น MIT (skyliner2008) ต้องคง notice เมื่อพอร์ต
