# Migration Map: Firmware → Android

หลักการ: พอร์ต logic เป็น Kotlin ทีละโมดูล ใช้ host test เดิมเป็นค่าอ้างอิง ไม่แก้ firmware เดิม

## โมดูล
| ความสามารถ | ต้นทาง (`firmware/src/`) | ปลายทาง (`com.javit.companion.`) | M |
|---|---|---|---|
| Gemini Live | `ai/GeminiLiveClient`, `ai/ModelFallback` | `core.ai` | 1, 4 |
| Gemini Text | `ai/TextModelClient` | `core.ai` | 1 |
| Agent / Tool router | `agent/AgentController`, `AgentSession`, `AgentTools` | `core.agent` | 1 |
| Persona | `agent/Personas` | `core.agent` | 1 |
| Tuya + IR | `agent/SmartHome`, `util/TuyaSign.h` + `esp32s31: tuya_switch` | `smarthome` (`TuyaSign`, `TuyaCloudClient`, `SmartHomeController`, `ui.centers.SmartHomeCenter`) | R2 (โค้ดแล้ว) |
| Atomic Storage / Settings | `esp32s31: memory_store (.tmp/.bak)`, `settings` | `storage.AtomicFileStore`, `core.settings.BkSettingsStore` | R1 (โค้ดแล้ว) |
| Unified Action Bus & Voice Nav | `esp32s31: agent_tools`, `ui_types (ActiveScreen)` | `core.action.BkActionBus`, `ui.nav.BkScreen` (`open_screen`, `go_home`) | R1 (โค้ดแล้ว) |
| Audio Pipeline | `esp32s31: audioTask` | `data.audio.BkAudioCoordinator` | R1 (โค้ดแล้ว) |
| Secrets | `app/SecretBox` | `security` (Android Keystore) | 1 |
| Facts / Graph / BM25 | `memory/MemoryStore`, `TextFeatures` | `memory` | 3 |
| Episodic | `memory/EpisodicLog` | `memory` | 3 |
| Consolidation | `agent/Consolidation` | `memory` | 3 |
| Tasks / Reminders | `agent/TaskList`, `Scheduler` | `tasks` (+ AlarmManager) | 3 |
| เสียง / echo | `agent/AgentMic`, `util/EchoCanceller.h` | `audio` (AEC ของ Android) | 4 |
| Wake word | `audio/WakeWord` (ESP-SR) | `audio` (engine ใหม่ ESP-SR ใช้บน Android ไม่ได้ตรง ๆ) | 4 |
| Satellite host | `satellite/SatelliteLink`, `SatelliteProtocol.h` | `satellite` | 5 |
| Avatar | แอปเดิม `ui/avatar3d` | ใช้ต่อ เปลี่ยนโมเดลและพื้นหลัง | 6 |
| Weather, currency, calc, news ฯลฯ | `agent/WebTools*` | `tools` | หลัง MVP |
| Market / Water / Radio / แปลสด / ประชุม / บทเรียน | `Market*`, `WaterTools`, `RadioPlayer`, `AgentLiveModes` | รอตัดสินใจ | หลัง MVP |

แอปเดิม: `JavitTcpClient`, `JavitDiscovery` และเส้นทางเสียงแบบ client **คงไว้** จนกว่าโหมด Phone Main ผ่านทดสอบ (สลับโหมดได้)

## ข้อมูล
| ข้อมูล | ที่อยู่เดิม (SD / LittleFS) | รูปแบบ |
|---|---|---|
| Facts/Relations | `agent/ltm.jsonl` | op log `{op,id,k,c,i,t,u,x}` หรือ `{...,s,r,o}` |
| บทสนทนา | `agent/episodes/YYYY-MM-DD.jsonl` | `{t,r,x}` |
| Tasks / Reminders | `agent/tasks.json`, `agent/reminders.json` | JSON |
| Notes / Price alerts | `agent/notes.json`, `agent/alerts.json` | JSON |
| ประวัติในแอปเดิม | `filesDir/chat_history.json` | `[{r,x,t}]` |

วิธีย้าย: สำรองโฟลเดอร์ `agent/` จาก SD ก่อน แล้วทำปุ่ม Import ในแอป (อ่านรูปแบบเดิมตรง ๆ) ถ้าบอร์ดไม่มี SD ข้อมูลอยู่ใน LittleFS ต้องมีวิธีดึงออกแยกต่างหาก

พฤติกรรม Memory ที่ต้องรักษา: สูงสุด 2,000 records, merge เมื่อ Jaccard > 0.75, minCoverage 0.25, BM25 บน character bigram (ตัดวรรณยุกต์), graph 1 hop, consolidation ให้ importance ไม่เกิน 3

## Satellite Protocol (ยืนยันจาก source แล้ว)
| รายการ | ค่า |
|---|---|
| Main / Satellite UDP port | 47810 / 47811 |
| Header 8 B | `'J' 'V'`, ver=1, type, seq u16, len u16 (little-endian) |
| Tag 8 B | HMAC-SHA256 ตัด 8 B; key ว่าง = ศูนย์; key ยาวสุด 47 ตัว |
| Mic / Speaker | PCM16 mono 16 kHz 640 B / 24 kHz 960 B (20 ms) |
| Type | 1 HELLO, 2 HELLO_ACK, 3 MIC, 4 SPK, 5 CTRL, 6 PING, 7 PONG |
| CTRL | 1 START, 2 STOP, 3 INTERRUPT, 4 SPEAK_START, 5 SPEAK_END, 6 ERROR |
| เวลา | HELLO 2 วิ, PING 3 วิ, satellite timeout 10 วิ, host timeout 15 วิ |

แก้ความเข้าใจใน handover: **TCP JSON Lines (47820) และ UDP discovery (47820) เป็นของแอปมือถือ ไม่ใช่ของ satellite** และ HMAC ใช้เฉพาะ UDP เสียง

Phone เป็น host: ฟัง 47810, ตอบ HELLO_ACK/PONG ไป 47811, ขอ MulticastLock/broadcast ให้รับ HELLO ได้, ใช้รหัส `sat` เดิม, ล้างช่อง IP บอร์ดหลักบน satellite, ปิดบอร์ดหลักเดิมระหว่างทดสอบ (ไม่งั้นแย่งกันตอบ)

Satellite OLED เป็นจอ 128×64 ขาวดำ แสดง BK 3D ไม่ได้ → ถ้าต้องการให้ใช้ sprite 2D (ต้องแก้ firmware satellite ภายหลัง)
