# JAVIT Mobile Companion (Phase 1)

แอป Android คู่หูของ **JAVIT ESP32-S3 (ES3C28P)** พัฒนาด้วย **Kotlin + Jetpack Compose**

## ความสามารถใน Phase 1
- ค้นหาบอร์ดหลัก JAVIT อัตโนมัติใน Wi-Fi เดียวกันผ่าน UDP Broadcast (`47820`) หรือใส่ IP / `javit.local` เอง
- เชื่อมต่อแบบเรียลไทม์ผ่าน TCP JSON-Lines (`47820`) พร้อม Heartbeat และ Auto-Reconnect
- แสดงสถานะ (`idle`, `listening`, `thinking`, `speaking`, `sleep`) และอารมณ์ (`Emotion` 14 แบบ) แบบเรียลไทม์
- แชทข้อความและดูประวัติสนทนาล่าสุดจาก `EpisodicLog` ของบอร์ดหลัก (ใช้ AI + บุคลิก + ความจำเดียวกัน)
- ควบคุมบอร์ดหลักเบื้องต้น: ปลุก, พักหน้าจอ, ปิด/เปิดไมค์, หยุดเสียง AI, ปรับความดังลำโพง

## วิธีเปิดและสร้างไฟล์ `.apk`
1. เปิดโฟลเดอร์ `javit-mobile/` ด้วย **Android Studio** (รุ่น Ladybug ขึ้นไป, ใช้ JDK 17)
2. กด **Sync Project with Gradle Files**
3. กด **Build → Build Bundle(s) / APK(s) → Build APK(s)** หรือเสียบมือถือ Android แล้วกด **Run**

## ฝั่งบอร์ดหลัก ES3C28P
- ใช้เฟิร์มแวร์ที่มีโมดูล `firmware/src/companion/CompanionLink` (พอร์ต TCP/UDP `47820`)
- คำสั่ง Serial บนบอร์ดหลัก:
  - `comp` — ดูสถานะการเชื่อมต่อของแอปมือถือ
  - `comp key <รหัสลับ>` / `comp key clear` — ตั้งหรือล้างรหัสลับ
