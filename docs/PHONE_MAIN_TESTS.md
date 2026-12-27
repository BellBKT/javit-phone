# Tests

## ผล Baseline (Phase 0)
| รายการ | ผล |
|---|---|
| Firmware host tests | 130,319 checks, fail 1 (`tool_declarations_per_model` 18,833 > 18,400) |
| Android unit tests | ไม่มี |
| APK build / อุปกรณ์จริง / satellite / Tuya จริง | ยังไม่ทดสอบ |

รันซ้ำ: `cd firmware && pio run && bash host_tests/run_tests.sh`

## Test Plan (ทั้งหมดยังไม่รัน)
| ID | M | ทดสอบ | เกณฑ์ผ่าน |
|---|---|---|---|
| T01 | 0 | ติดตั้ง APK ใหม่ทับเวอร์ชันก่อน | ข้อมูลยังอยู่ |
| T02 | 0 | ค้น key ใน repo และ APK | ไม่พบ |
| T03 | 1 | แชทโดยปิด ESP32 | ได้คำตอบ |
| T04 | 1 | ถามคำนวณ | เรียก `calculate` ผลถูก |
| T05 | 1 | ปิดเน็ต / key ผิด / 429 | แจ้งข้อผิดพลาด ไม่ crash |
| T06 | 1 | ปิดเปิดแอป | key และประวัติยังอยู่ |
| T07 | 1 | โหมด companion เดิม | ยังใช้ได้ |
| T10 | 2 | ลายเซ็น Tuya เทียบตัวอย่างใน `test_tuya.cpp` (`TuyaSignTest.kt`, `TuyaClientTest.kt`) | ตรงทุกค่าใน CI (`gradle testDebugUnitTest`) |
| T11 | 2 | switch / ไฟ / AC / IR จริง + พูด *"เปิดหน้าสวิตช์ไฟ Tuya"* บนเครื่อง | เปิดหน้า `SmartHomeCenter` และเปลี่ยนสถานะอุปกรณ์จริง |
| T12 | 2 | token หมดอายุ (`1010`/`1011`) + นำเข้า `tuya.json` | ขอ token ใหม่เอง (`TuyaClientTest`), Secret อยู่ใน Keystore เท่านั้น |
| T13 | R1 | Atomic `.tmp/.bak` กู้คืนไฟล์เสีย (`AtomicFileStoreTest.kt`) + `open_screen` ไทย/อังกฤษ (`ActionBusTest.kt`) | ผ่านใน CI |
| T20 | 3 | hash + อันดับ BM25 เทียบ firmware ด้วยข้อมูลไทยชุดเดียวกัน | ตรงกัน |
| T21 | 3 | import `agent/` จาก SD | จำนวน record ตรง |
| T22 | 3 | reminder ตอนจอดับและหลัง reboot | เตือนตามเวลา |
| T30 | 4 | Live voice + พูดแทรก | หยุดและฟังใหม่ |
| T31 | 4 | wake word ล็อกจอค้างคืน | บันทึกอัตราพลาด, false wake, แบต |
| T40 | 5 | packet/tag เทียบ `SatelliteProtocol.h` | ตรง, packet ผิดถูกทิ้ง |
| T41 | 5 | satellite จริง: HELLO→พูด→ตอบ | ครบรอบ |
| T42 | 5 | คำตอบยาวเกิน 30 วิ | เสียงไม่ขาด |
| T43 | 5 | Wi-Fi หลุดแล้วกลับ | ต่อเองได้ |
| T50 | 6 | BK ทุก state บนเครื่อง | ไม่ทะลุ/ลื่นผิดปกติ, ≥30 fps |
