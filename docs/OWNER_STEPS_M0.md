# งาน M0 ที่เจ้าของต้องทำเอง (Windows)

ห้ามส่ง keystore, รหัสผ่าน หรือ API key เข้าแชท

## A. สำรองความจำของ JAVIT
1. ปิดบอร์ดหลัก ถอด MicroSD
2. เสียบการ์ดเข้าคอม
3. คัดลอกโฟลเดอร์ `agent` ทั้งโฟลเดอร์ ไปที่ `D:\JAVIT-backup\agent` (ไม่มีไดรฟ์ D ให้ใช้ไดรฟ์อื่น)
4. เปิดดูว่ามี `ltm.jsonl` หรือโฟลเดอร์ `episodes` ถ้าไม่มีโฟลเดอร์ `agent` ให้แจ้งกลับ
5. ดีดการ์ดอย่างปลอดภัย แล้วใส่กลับบอร์ด

## B. สำรองประวัติในแอปมือถือ (ข้ามได้ถ้าไม่เคยติดตั้งแอปบนเครื่องนี้)
1. ในมือถือ: Settings → About phone → แตะ OS version (หรือ MIUI version) 7 ครั้ง
2. จดเลข Android version และ HyperOS/MIUI version จากหน้านี้
3. Settings → Additional settings → Developer options → เปิด USB debugging
4. บนคอม: ดาวน์โหลด SDK Platform-Tools จาก https://developer.android.com/tools/releases/platform-tools แล้วแตก zip
5. เปิดโฟลเดอร์ `platform-tools` คลิกช่องที่อยู่ด้านบน พิมพ์ `cmd` กด Enter
6. เสียบสาย USB กด Allow บนมือถือ
7. พิมพ์ `adb devices` ต้องเห็นหนึ่งเครื่องที่ลงท้ายว่า `device`
8. พิมพ์ (บรรทัดเดียว):
   `adb exec-out run-as com.javit.companion cat files/chat_history.json > D:\JAVIT-backup\chat_history.json`
9. เปิดไฟล์ด้วย Notepad ต้องเห็นข้อความแชทและภาษาไทยอ่านได้ ถ้าเห็นข้อความ error ให้ส่ง error นั้นมา
10. **ยังไม่ต้องถอนแอป** รอจน APK release ตัวใหม่พร้อมก่อน

## C. สร้าง keystore ถาวร
1. เปิด Command Prompt
2. `cd /d D:\JAVIT-backup`
3. พิมพ์ (บรรทัดเดียว ต้องมี Android Studio หรือ JDK 17):
   `"C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -v -keystore javit-release.jks -alias javit -keyalg RSA -keysize 4096 -validity 10000`
4. ตั้งรหัสผ่านที่ยาว ตอบคำถามชื่อ/องค์กร (ใส่อะไรก็ได้) แล้วพิมพ์ `yes`
5. เก็บ `javit-release.jks` และรหัสผ่านสำรองไว้อย่างน้อย 2 ที่ นอก repo ถ้าหายจะอัปเดตแอปทับไม่ได้อีก
6. พิมพ์ (บรรทัดเดียว) เพื่อคัดลอกไฟล์เป็นข้อความ:
   `powershell -Command "[Convert]::ToBase64String([IO.File]::ReadAllBytes('D:\JAVIT-backup\javit-release.jks')) | Set-Clipboard"`

## D. ใส่ GitHub Secrets
1. เปิด https://github.com/BellBKT/javit-phone
2. Settings → Secrets and variables → Actions → New repository secret
3. สร้างทีละรายการ แล้วกด Add secret:
   - `JAVIT_KEYSTORE_BASE64` = วาง (Ctrl+V) จากข้อ C6
   - `JAVIT_KEYSTORE_PASSWORD` = รหัสผ่านจากข้อ C4
   - `JAVIT_KEY_ALIAS` = `javit`
   - `JAVIT_KEY_PASSWORD` = รหัสผ่านเดียวกับข้อ C4
4. คัดลอกคำอื่นทับ clipboard เพื่อล้าง base64 ออก

## E. Gemini API key
สร้างหรือเตรียม key ที่ https://aistudio.google.com/apikey แล้วใส่ในหน้าตั้งค่าของแอปเมื่อ M1 เสร็จเท่านั้น
