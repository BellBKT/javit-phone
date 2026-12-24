# JAVIT Phone

Android = JAVIT Main System (Xiaomi 11T Pro) · `com.javit.companion`

- `javit-mobile/` แอป Android (คัดลอกจาก `BellBKT/javit-robot-es3c28p` @ `bb3d0f5`)
- `docs/` สถานะ, แผน, การทดสอบ, brief
- Firmware และ Satellite อยู่ repo เดิม (อ้างอิงอย่างเดียว)

โค้ดต้นทางเป็น MIT ของ skyliner2008 ดู `LICENSE` และ `CREDITS.md`

## สถานะโค้ด (v0.7.0)
- Phone Main: คุย Gemini จากมือถือ, tool `calculate` และ `open_app`, เก็บ API key ด้วย Android Keystore
- ตั้ง BK เป็นหน้าโฮมได้ (ตั้งค่า > แอป > แอปเริ่มต้น > แอปหน้าแรก) พร้อมลิ้นชักแอป
- ทดสอบแล้ว: unit test ส่วนที่ไม่พึ่ง Android. ยังไม่ได้ build APK หรือทดสอบบนเครื่อง
- v0.7.0: หน้าโฮม BK ใหม่, โมเดล BK 3D, พูดคุยด้วยเสียงผ่านบริการของ Android
- ยังไม่มี: ความจำ, Tuya, Satellite host

## แนวคิดอ้างอิง
https://github.com/wangzan101/mika (Apache-2.0) ใช้เป็นแนวทางเท่านั้น ไม่ได้คัดลอกโค้ด
