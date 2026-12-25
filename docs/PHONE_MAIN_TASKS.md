# Tasks

**สถานะ:** Phase 0 เสร็จ · อนุมัติ M0+M1 แล้ว (2026-12-24)

## การตัดสินใจ (อนุมัติแล้ว)
- [x] D1 MVP = AI + Tuya + Memory + Tasks + Voice + Satellite + BK ส่วน tools อื่นเลื่อนหลัง MVP
- [x] D2 สีตามโมเดลจริง (น้ำเงิน/ขาว/cyan)
- [x] D3 เอา Iron Man ออกจากแอปเมื่อ BK พร้อม
- [x] D4 ใช้ release keystore ถาวร เก็บใน GitHub Secrets และสำรองนอก repo

## Milestones
| M | งาน | ผ่านเมื่อ |
|---|---|---|
| 0 | keystore, สำรอง `agent/` จาก SD, ระบุ Android/HyperOS version, APK เดิม build ได้ | ติดตั้งทับได้ 2 รอบ |
| 1 | Gradle wrapper, โครง module, Keystore, Gemini Text, Tool router | แชทได้โดยปิด ESP32 |
| R1 | โครงสร้าง 3 ชั้นเทียบ `esp32s31`, `AtomicFileStore`, `BkActionBus` + คำสั่งเสียง `open_screen`, `BkAudioCoordinator`, โครง Portrait Centers (`phone-main/s31-arch`) | ผ่าน CI unit test + เรียกเปิดหน้าจอด้วยเสียงได้ |
| 2 / R2 | Tuya: token auto-refresh, list, status, switch, light, AC, IR, `tuya.json` import, Portrait `SmartHomeCenter` (`phone-main/s31-arch`) | ผ่าน CI `TuyaSignTest`/`TuyaClientTest` + สั่งอุปกรณ์จริงได้ |
| 3 | Memory, episodic, import, tasks/reminders | ผลค้นหาตรงกับ firmware, เตือนได้ตอนจอดับ |
| 4 | Gemini Live, audio, wake word | คุยเสียงได้, ไม่ได้ยินเสียงตัวเอง |
| 5 | Satellite host | satellite เดิม (ไม่ flash ใหม่) คุยได้ครบรอบ |
| 6 | BK GLB, Launcher, App Drawer, System Center | ใช้งานจริงบน 11T Pro |

แผน 21 วันเดิม: Week 1 = M0–M2, Week 2 = M3–M4, Week 3 = M5–M6 (ตึงมาก ให้ตัด Launcher/System Center ก่อนถ้าช้า)

งานขนานที่ไม่ชนกัน: แปลง BK เป็น GLB แล้วลองผ่านปุ่ม "เปลี่ยนโมเดล 3D" ของแอปเดิมได้เลย

งาน Custom ROM แยกจากแอป: การปลดล็อก bootloader ล้างข้อมูลเครื่อง ให้สำรองก่อน

## Implementation Brief
ดู `BRIEF_M0_M1.md`
