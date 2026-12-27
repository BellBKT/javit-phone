# คู่มือเตรียมโมเดล 3D จาก Blender (.fbx → .glb) สำหรับ JAVIT Mobile Companion

แอป JAVIT Mobile Companion ใช้ **Google Filament** รองรับไฟล์ **glTF 2.0 Binary (`.glb`)** โดยมาพร้อมโมเดลหุ่นยนต์ 3D เริ่มต้น (`javit_avatar.glb`) และคุณสามารถนำโมเดลตัวละครของคุณเองมาแทนได้ทันที **โดยไม่ต้องคอมไพล์แอปใหม่**

## 1. ขั้นตอนใน Blender
1. **นำเข้าไฟล์ FBX:** `File → Import → FBX (.fbx)`
2. **ตรวจ Rig และ Skeleton:**
   - ตรวจสอบว่าทุก Animation ใช้ **Armature / ชื่อ Bone เดียวกัน**
   - ใช้ **Action Editor** หรือ **NLA Editor** รวมทุกท่าเข้าไว้ใน Armature เดียวกัน
3. **ตั้งชื่อ Animation Clip ให้ตรงตามนี้** (ตัวพิมพ์ใหญ่หรือมีคำนี้ในชื่อก็ได้):
   - `IDLE` — ยืนพัก/หายใจ
   - `LISTENING` — กำลังฟัง
   - `THINKING` — กำลังคิด
   - `SPEAKING` — กำลังพูด
   - `HAPPY` — ดีใจ/ยิ้ม
   - `CURIOUS` — สงสัย/เอียงคอ
   - `ALERT` — แจ้งเตือน/ตกใจ
   - `SURPRISED` — ว้าว/ประหลาดใจ
4. **Export เป็น `.glb`:**
   - `File → Export → glTF 2.0 (.glb/.gltf)`
   - Format: **glTF Binary (`.glb`)**
   - Include: ติ๊ก **Selected Objects** (เลือกเฉพาะ Mesh + Armature)
   - Animation: ติ๊ก **Animations**, **Group by NLA Track**, และ **Always Sample Animations**
   - แนะนำขนาดไฟล์ไม่เกิน **15 MB** และลด Texture ไม่เกิน 1024×1024 เพื่อให้โหลดลื่นบนมือถือ

## 2. วิธีนำไฟล์ `.glb` เข้าแอป (ไม่ต้องสร้าง APK ใหม่!)
1. ส่งไฟล์ `.glb` เข้ามือถือ Android
2. เปิดแอป **JAVIT Companion** → ไปที่แท็บ **ระบบ**
3. กดปุ่ม **"เปลี่ยนโมเดล 3D (.glb)"** แล้วเลือกไฟล์ของคุณ
4. กลับไปที่แท็บ **หน้าหลัก** โมเดล 3D ของคุณจะแสดงผลและเล่น Animation ตามอารมณ์ของ JAVIT ทันที!
   *(สามารถกดปุ่ม "ใช้โมเดลเริ่มต้น" เพื่อกลับมาใช้หุ่นยนต์เดิมได้ตลอดเวลา)*
