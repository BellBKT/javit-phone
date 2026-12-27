/**
 * @file SatWebUi.h
 * @brief หน้าเว็บตั้งค่าผ่านมือถือ (Wi-Fi Captive Portal + Web UI + mDNS javit-sat.local)
 *        เก็บ HTML ใน Flash (PROGMEM) ไม่กิน RAM ตอนไม่ได้เปิดหน้าเว็บ
 */
#pragma once

#include <Arduino.h>
#include <DNSServer.h>
#include <ESPmDNS.h>
#include <WebServer.h>
#include <WiFi.h>

static const char kWebUiHtml[] PROGMEM = R"HTML(<!DOCTYPE html>
<html lang="th">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<title>JAVIT Satellite ตั้งค่า</title>
<style>
  :root{--bg:#0f172a;--card:#1e293b;--fg:#f1f5f9;--muted:#94a3b8;--accent:#38bdf8;--ok:#22c55e;--warn:#f59e0b;--err:#ef4444;--bdr:#334155}
  *{box-sizing:border-box;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif}
  body{margin:0;background:var(--bg);color:var(--fg);padding:14px;max-width:520px;margin:auto}
  h1{font-size:1.25rem;margin:4px 0 12px;display:flex;align-items:center;gap:8px}
  .badge{font-size:.75rem;padding:2px 8px;border-radius:999px;background:#0284c7;color:#fff}
  .card{background:var(--card);border:1px solid var(--bdr);border-radius:12px;padding:14px;margin-bottom:12px}
  .card h2{font-size:.95rem;margin:0 0 10px;color:var(--accent)}
  .row{display:flex;justify-content:space-between;align-items:center;padding:4px 0;font-size:.9rem}
  .muted{color:var(--muted);font-size:.82rem}
  .dot{display:inline-block;width:9px;height:9px;border-radius:50%;margin-right:6px;background:var(--warn)}
  .dot.ok{background:var(--ok)} .dot.err{background:var(--err)}
  label{display:block;font-size:.85rem;color:var(--muted);margin:10px 0 4px}
  input[type=text],input[type=password],select{width:100%;padding:10px;border-radius:8px;border:1px solid var(--bdr);background:#0b1220;color:var(--fg);font-size:.95rem}
  input[type=range]{width:100%;accent-color:var(--accent)}
  .btn{width:100%;padding:11px;border:none;border-radius:8px;font-size:.95rem;font-weight:600;cursor:pointer;margin-top:10px}
  .btn-p{background:var(--accent);color:#082f49}
  .btn-s{background:#334155;color:var(--fg)}
  .btn-row{display:grid;grid-template-columns:1fr 1fr;gap:8px}
  .nets{margin-top:8px;max-height:170px;overflow:auto;border:1px solid var(--bdr);border-radius:8px;display:none}
  .net{padding:8px 10px;border-bottom:1px solid var(--bdr);display:flex;justify-content:space-between;cursor:pointer;font-size:.9rem}
  .net:last-child{border-bottom:none}
  .net:hover{background:#0b1220}
  #msg{position:fixed;bottom:16px;left:50%;transform:translateX(-50%);background:#0284c7;color:#fff;padding:10px 18px;border-radius:999px;font-size:.9rem;display:none;box-shadow:0 4px 16px rgba(0,0,0,.4)}
</style>
</head>
<body>
<h1>JAVIT Satellite <span class="badge">v0.5.2 OLED</span></h1>

<div class="card">
  <h2>สถานะการทำงาน</h2>
  <div class="row"><span>Wi-Fi</span><span id="st_wifi">-</span></div>
  <div class="row"><span>บอร์ดหลัก (ES3C28P)</span><span id="st_main">-</span></div>
  <div class="row"><span>คำปลุก</span><span id="st_wake">-</span></div>
  <div class="row"><span>จอ OLED 0.96"</span><span id="st_oled">-</span></div>
  <div class="row"><span>โหมดแสงปัจจุบัน</span><span id="st_light" class="muted">-</span></div>
  <div class="row"><span>แพ็กเก็ตเสียง</span><span id="st_pkt" class="muted">-</span></div>
</div>

<div class="card">
  <h2>ตั้งค่า Wi-Fi</h2>
  <button class="btn btn-s" type="button" onclick="scanWifi()" id="scanBtn">สแกนหา Wi-Fi รอบตัว</button>
  <div class="nets" id="nets"></div>
  <label>ชื่อ Wi-Fi (SSID)</label>
  <input type="text" id="ssid" placeholder="เลือกจากรายการด้านบน หรือพิมพ์ชื่อ Wi-Fi">
  <label>รหัสผ่าน Wi-Fi</label>
  <input type="password" id="pass" placeholder="(เว้นว่างถ้าไม่เปลี่ยนรหัสเดิม)">
</div>

<div class="card">
  <h2>คำปลุกและเสียง</h2>
  <label>คำปลุก (Wake Word)</label>
  <select id="wake">
    <option value="hiesp">Hi ESP (แนะนำ — แม่นกับสำเนียงไทย)</option>
    <option value="jarvis">Jarvis</option>
    <option value="alexa">Alexa</option>
    <option value="off">ปิดคำปลุก (ใช้เฉพาะปุ่มกด)</option>
  </select>
  <label>ความไวคำปลุก: <b id="thr_v">0.55</b> <span class="muted">(ต่ำ = ตื่นง่าย, สูง = กันตื่นมั่ว)</span></label>
  <input type="range" id="wthr" min="0.40" max="0.90" step="0.01" value="0.55" oninput="thr_v.textContent=Number(this.value).toFixed(2)">
  <label>ความดังลำโพง: <b id="vol_v">80%</b></label>
  <input type="range" id="vol" min="0" max="100" step="5" value="80" oninput="vol_v.textContent=this.value+'%'">
  <label>ทิศทางจอ OLED 0.96"</label>
  <select id="oflip">
    <option value="1">หมุน 180° (กลับหัว)</option>
    <option value="0">ปกติ (0°)</option>
  </select>
</div>

<div class="card">
  <h2>แสงจอ OLED &amp; ไฟ LED (กลางวัน / กลางคืน)</h2>
  <label>แสงจอ OLED กลางวัน: <b id="obrt_v">80%</b> <span class="muted">(0% = ปิดจอ)</span></label>
  <input type="range" id="obrt" min="0" max="100" step="5" value="80" oninput="obrt_v.textContent=this.value+'%'">
  <label>แสงไฟ LED กลางวัน: <b id="lbrt_v">80%</b> <span class="muted">(0% = ปิดไฟ)</span></label>
  <input type="range" id="lbrt" min="0" max="100" step="5" value="80" oninput="lbrt_v.textContent=this.value+'%'">
  <label>โหมดกลางคืนอัตโนมัติ (ตามเวลาจริง)</label>
  <select id="nauto">
    <option value="1">เปิด — หรี่แสงอัตโนมัติตอนนอน</option>
    <option value="0">ปิด — ใช้ค่ากลางวันตลอด</option>
  </select>
  <div class="btn-row">
    <div><label>เริ่มกลางคืน (ชม.)</label><input type="text" id="nstart" value="22" placeholder="22"></div>
    <div><label>จบกลางคืน (ชม.)</label><input type="text" id="nend" value="6" placeholder="6"></div>
  </div>
  <label>ความสว่างตอนกลางคืน (เวลาพักจอ): <b id="nbrt_v">10%</b></label>
  <input type="range" id="nbrt" min="0" max="50" step="5" value="10" oninput="nbrt_v.textContent=this.value+'%'">
</div>

<div class="card">
  <h2>ขั้นสูง (บอร์ดหลัก)</h2>
  <label>IP บอร์ดหลัก <span class="muted">(เว้นว่าง = ค้นหาอัตโนมัติ)</span></label>
  <input type="text" id="host" placeholder="ปล่อยว่างไว้ (อัตโนมัติ)">
  <label>รหัสลับร่วมกับบอร์ดหลัก <span class="muted">(เว้นว่างได้)</span></label>
  <input type="text" id="key" placeholder="ปล่อยว่างไว้ถ้าบอร์ดหลักไม่ได้ตั้ง">
</div>

<button class="btn btn-p" type="button" onclick="saveCfg()">บันทึกการตั้งค่า</button>
<div class="btn-row">
  <button class="btn btn-s" type="button" onclick="testBeep()">ทดสอบเสียงบี๊ป</button>
  <button class="btn btn-s" type="button" onclick="doReboot()">รีบูตบอร์ด</button>
</div>
<p class="muted" style="text-align:center;margin-top:14px">เคล็ดลับ: กดปุ่มบนบอร์ดค้าง 5 วินาที เพื่อเข้าโหมดตั้งค่า Wi-Fi ใหม่ได้ตลอดเวลา</p>
<div id="msg"></div>

<script>
function toast(t,err){const m=document.getElementById('msg');m.textContent=t;m.style.background=err?'#dc2626':'#0284c7';m.style.display='block';setTimeout(()=>m.style.display='none',3000);}
let loaded=false;
async function loadStatus(){
  try{
    const r=await fetch('/api/status');const d=await r.json();
    const wDot=d.ap?'<span class="dot"></span>โหมดตั้งค่า (AP)':(d.wifi?'<span class="dot ok"></span>'+d.ssid+' ('+d.ip+')':'<span class="dot err"></span>ไม่ได้ต่อ');
    document.getElementById('st_wifi').innerHTML=wDot;
    document.getElementById('st_main').innerHTML=d.main?'<span class="dot ok"></span>'+d.main_ip:'<span class="dot"></span>ยังไม่พบ';
    document.getElementById('st_wake').textContent=d.wake_label+' ('+d.detections+' ครั้ง)';
    document.getElementById('st_oled').innerHTML=d.oled?'<span class="dot ok"></span>เชื่อมต่อแล้ว':'<span class="muted">ไม่ได้ต่อ (GP11/GP12)</span>';
    document.getElementById('st_light').textContent=d.is_night?('กลางคืน (หรี่ '+d.nbrt+'%)'):('กลางวัน (จอ '+d.obrt+'% / ไฟ '+d.lbrt+'%)');
    document.getElementById('st_pkt').textContent='MIC '+d.mic_tx+' / SPK '+d.spk_rx;
    if(!loaded){
      loaded=true;
      document.getElementById('ssid').value=d.ssid||'';
      document.getElementById('wake').value=d.wake||'hiesp';
      document.getElementById('wthr').value=d.wthr||0.55;
      document.getElementById('thr_v').textContent=Number(d.wthr||0.55).toFixed(2);
      document.getElementById('vol').value=d.vol??80;
      document.getElementById('vol_v').textContent=(d.vol??80)+'%';
      document.getElementById('oflip').value=String(d.oflip??1);
      document.getElementById('obrt').value=d.obrt??80;
      document.getElementById('obrt_v').textContent=(d.obrt??80)+'%';
      document.getElementById('lbrt').value=d.lbrt??80;
      document.getElementById('lbrt_v').textContent=(d.lbrt??80)+'%';
      document.getElementById('nauto').value=String(d.nauto??1);
      document.getElementById('nstart').value=d.nstart??22;
      document.getElementById('nend').value=d.nend??6;
      document.getElementById('nbrt').value=d.nbrt??10;
      document.getElementById('nbrt_v').textContent=(d.nbrt??10)+'%';
      document.getElementById('host').value=d.host||'';
      document.getElementById('key').value=d.key||'';
    }
  }catch(e){}
}
async function scanWifi(){
  const b=document.getElementById('scanBtn'),box=document.getElementById('nets');
  b.disabled=true;b.textContent='กำลังสแกน...';
  try{
    const r=await fetch('/api/scan');const list=await r.json();
    box.innerHTML='';
    if(!list.length){box.innerHTML='<div class="net">ไม่พบเครือข่าย Wi-Fi</div>';}
    list.forEach(n=>{
      const el=document.createElement('div');el.className='net';
      el.innerHTML='<span>'+n.ssid+'</span><span class="muted">'+n.rssi+' dBm</span>';
      el.onclick=()=>{document.getElementById('ssid').value=n.ssid;box.style.display='none';document.getElementById('pass').focus();};
      box.appendChild(el);
    });
    box.style.display='block';
  }catch(e){toast('สแกนไม่สำเร็จ',true);}
  b.disabled=false;b.textContent='สแกนหา Wi-Fi รอบตัว';
}
async function saveCfg(){
  const p=new URLSearchParams();
  p.set('ssid',document.getElementById('ssid').value.trim());
  p.set('pass',document.getElementById('pass').value);
  p.set('wake',document.getElementById('wake').value);
  p.set('wthr',document.getElementById('wthr').value);
  p.set('vol',document.getElementById('vol').value);
  p.set('oflip',document.getElementById('oflip').value);
  p.set('obrt',document.getElementById('obrt').value);
  p.set('lbrt',document.getElementById('lbrt').value);
  p.set('nauto',document.getElementById('nauto').value);
  p.set('nstart',document.getElementById('nstart').value.trim());
  p.set('nend',document.getElementById('nend').value.trim());
  p.set('nbrt',document.getElementById('nbrt').value);
  p.set('host',document.getElementById('host').value.trim());
  p.set('key',document.getElementById('key').value.trim());
  try{
    const r=await fetch('/api/save',{method:'POST',body:p});
    const d=await r.json();
    toast(d.msg||'บันทึกแล้ว');
    if(d.reboot) setTimeout(()=>toast('บอร์ดกำลังรีบูตเพื่อต่อ Wi-Fi...'),1200);
    else loadStatus();
  }catch(e){toast('บันทึกไม่สำเร็จ',true);}
}
async function testBeep(){await fetch('/api/beep',{method:'POST'});toast('ส่งเสียงบี๊ปแล้ว');}
async function doReboot(){await fetch('/api/reboot',{method:'POST'});toast('กำลังรีบูต...');}
loadStatus();setInterval(loadStatus,3000);
</script>
</body>
</html>)HTML";
