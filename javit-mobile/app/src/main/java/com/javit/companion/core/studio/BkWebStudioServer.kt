package com.javit.companion.core.studio

import com.javit.companion.core.backup.BkBackupManager
import com.javit.companion.core.log.BkEventLog
import com.javit.companion.core.memory.BkMemoryStore
import com.javit.companion.core.routines.BkRoutineStore
import com.javit.companion.core.satellite.SatelliteHub
import com.javit.companion.core.tasks.BkTasksStore
import com.javit.companion.smarthome.SmartHomeController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * D6: BK Web Studio — Lightweight embedded HTTP dashboard on Wi-Fi LAN (`http://<phone-ip>:8080`).
 * Lets the user manage Memory, Tasks, Routines, Tuya devices, Satellites, Live Logs, and 1-Click Backup ZIP
 * right from any PC browser on the same Wi-Fi (zero cloud relay, zero external HTTP library).
 */
class BkWebStudioServer(
    private val port: Int = DEFAULT_PORT,
    private val log: BkEventLog,
    private val memoryStore: BkMemoryStore,
    private val tasksStore: BkTasksStore,
    private val routineStore: BkRoutineStore,
    private val smartHome: SmartHomeController,
    private val satelliteHub: SatelliteHub,
    private val backupManager: BkBackupManager,
    private val marketProvider: () -> JSONObject = { JSONObject().put("ok", false).put("items", JSONArray()) },
    private val tuyaToggleHandler: (deviceId: String, channel: Int) -> Boolean = { _, _ -> false },
    private val sentryFilesProvider: () -> List<java.io.File> = { emptyList() },
    private val statusProvider: () -> JSONObject
) {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _url = MutableStateFlow("")
    val url: StateFlow<String> = _url.asStateFlow()

    private val active = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val pool = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "bk-web-studio").apply { isDaemon = true }
    }

    fun start(): Boolean {
        if (active.getAndSet(true)) return true
        return try {
            val ss = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(port))
            }
            serverSocket = ss
            val ip = detectLocalIpv4() ?: "localhost"
            val listenUrl = "http://$ip:$port"
            _url.value = listenUrl
            _running.value = true
            log.info("STUDIO", "BK Web Studio listening on $listenUrl")
            acceptThread = Thread({
                while (active.get() && !ss.isClosed) {
                    try {
                        val sock = ss.accept()
                        pool.execute { handleClient(sock) }
                    } catch (_: Throwable) {
                        if (!active.get()) break
                    }
                }
            }, "bk-web-accept").apply {
                isDaemon = true
                start()
            }
            true
        } catch (e: Exception) {
            active.set(false)
            _running.value = false
            log.warn("STUDIO", "Failed to start Web Studio on :$port: ${e.message}")
            false
        }
    }

    fun stop() {
        active.set(false)
        _running.value = false
        _url.value = ""
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
    }

    internal fun dispatch(method: String, rawTarget: String, body: String): HttpResult {
        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val query = if (qIdx >= 0) parseQuery(rawTarget.substring(qIdx + 1)) else emptyMap()

        return when {
            method == "GET" && (path == "/" || path == "/index.html") ->
                HttpResult(200, "text/html; charset=utf-8", DASHBOARD_HTML.toByteArray(Charsets.UTF_8))

            method == "GET" && path == "/api/status" ->
                jsonOk(statusProvider())

            method == "GET" && path == "/api/logs" -> {
                val arr = JSONArray()
                log.entries.value.takeLast(80).reversed().forEach { e ->
                    arr.put(JSONObject().put("line", e.formatLine()).put("level", e.level).put("tag", e.tag))
                }
                jsonOk(JSONObject().put("logs", arr))
            }

            method == "GET" && path == "/api/memory" -> {
                val arr = JSONArray()
                memoryStore.items.value.reversed().forEach { m ->
                    arr.put(JSONObject().put("id", m.id).put("category", m.category).put("text", m.text))
                }
                jsonOk(JSONObject().put("items", arr))
            }

            method == "POST" && path == "/api/memory" -> {
                val j = runCatching { JSONObject(body) }.getOrNull() ?: return jsonErr(400, "invalid json")
                val txt = j.optString("text").trim()
                if (txt.isEmpty()) return jsonErr(400, "empty text")
                val item = memoryStore.add(txt, j.optString("category", "fact"))
                jsonOk(JSONObject().put("ok", true).put("id", item.id))
            }

            method == "DELETE" && path == "/api/memory" -> {
                val id = query["id"].orEmpty()
                jsonOk(JSONObject().put("ok", memoryStore.delete(id)))
            }

            method == "GET" && path == "/api/tasks" -> {
                val arr = JSONArray()
                tasksStore.tasks.value.reversed().forEach { t ->
                    arr.put(JSONObject().put("id", t.id).put("title", t.title).put("done", t.done).put("dueAtMs", t.dueAtMs))
                }
                jsonOk(JSONObject().put("tasks", arr))
            }

            method == "POST" && path == "/api/tasks" -> {
                val j = runCatching { JSONObject(body) }.getOrNull() ?: return jsonErr(400, "invalid json")
                val title = j.optString("title").trim()
                if (title.isEmpty()) return jsonErr(400, "empty title")
                val mins = j.optInt("in_minutes", 0)
                val due = if (mins > 0) System.currentTimeMillis() + mins * 60_000L else 0L
                val t = tasksStore.addTask(title, due)
                jsonOk(JSONObject().put("ok", true).put("id", t.id))
            }

            method == "GET" && path == "/api/routines" -> {
                val arr = JSONArray()
                routineStore.routines.value.forEach { r ->
                    arr.put(
                        JSONObject()
                            .put("id", r.id)
                            .put("name", r.name)
                            .put("schedule", r.scheduleLabel())
                            .put("scheduleEnabled", r.scheduleEnabled)
                            .put("steps", r.actions.size)
                    )
                }
                jsonOk(JSONObject().put("routines", arr))
            }

            method == "POST" && path == "/api/routines/run" -> {
                val id = query["id"].orEmpty()
                val res = routineStore.runById(id)
                jsonOk(JSONObject().put("ok", true).put("result", res))
            }

            method == "GET" && path == "/api/market" ->
                jsonOk(marketProvider())

            method == "GET" && path == "/api/tuya/list" -> {
                val st = smartHome.state.value
                val tiles = JSONArray()
                for (d in st.devices) {
                    if (!d.isSwitchable() && !d.isAc()) continue
                    if (d.name.contains("gateway", ignoreCase = true) || d.name.contains("hub", ignoreCase = true)) continue
                    val chCount = d.channels.coerceAtLeast(1)
                    if (chCount == 1) {
                        tiles.put(
                            JSONObject()
                                .put("id", d.id)
                                .put("ch", 1)
                                .put("name", d.name)
                                .put("room", d.room)
                                .put("on", d.isOn(1))
                        )
                    } else {
                        for (ch in 1..chCount) {
                            val chLabel = d.channelNames[ch]?.ifBlank { null } ?: "${d.name} #$ch"
                            tiles.put(
                                JSONObject()
                                    .put("id", d.id)
                                    .put("ch", ch)
                                    .put("name", chLabel)
                                    .put("room", d.room)
                                    .put("on", d.isOn(ch))
                            )
                        }
                    }
                }
                jsonOk(JSONObject().put("configured", st.configured).put("tiles", tiles))
            }

            method == "POST" && path == "/api/tuya/toggle" -> {
                val id = query["id"].orEmpty().trim()
                val ch = query["ch"]?.toIntOrNull()?.coerceIn(1, 8) ?: 1
                if (id.isEmpty()) return jsonErr(400, "missing id")
                val ok = runCatching { tuyaToggleHandler(id, ch) }.getOrDefault(false)
                jsonOk(JSONObject().put("ok", ok).put("id", id).put("ch", ch))
            }

            method == "GET" && path == "/api/smarthome" -> {
                val st = smartHome.state.value
                val arr = JSONArray()
                st.devices.forEach { d ->
                    arr.put(
                        JSONObject()
                            .put("id", d.id)
                            .put("name", d.name)
                            .put("room", d.room)
                            .put("online", d.online)
                            .put("channels", d.channels)
                            .put("on", d.isOn(1))
                    )
                }
                jsonOk(JSONObject().put("configured", st.configured).put("devices", arr))
            }

            method == "GET" && path == "/api/satellites" -> {
                val arr = JSONArray()
                satelliteHub.peers.value.forEach { p ->
                    arr.put(
                        JSONObject()
                            .put("ip", p.ip)
                            .put("label", p.label)
                            .put("online", p.isOnline())
                            .put("micRxPkts", p.micRxPkts)
                            .put("spkTxPkts", p.spkTxPkts)
                    )
                }
                jsonOk(JSONObject().put("running", satelliteHub.running.value).put("peers", arr))
            }

            method == "GET" && path == "/api/sentry" -> {
                val arr = JSONArray()
                sentryFilesProvider().take(24).forEach { f ->
                    arr.put(
                        JSONObject()
                            .put("name", f.name)
                            .put("size", f.length())
                            .put("ts", f.lastModified())
                            .put("url", "/sentry/${f.name}")
                    )
                }
                jsonOk(JSONObject().put("photos", arr))
            }

            method == "GET" && path.startsWith("/sentry/") -> {
                val name = path.removePrefix("/sentry/").trim()
                if (name.isEmpty() || name.contains("..") || name.contains("/") || name.contains("\\")) {
                    jsonErr(400, "invalid filename")
                } else {
                    val file = sentryFilesProvider().firstOrNull { it.name == name }
                    if (file == null || !file.exists()) {
                        jsonErr(404, "photo not found")
                    } else {
                        HttpResult(200, "image/jpeg", file.readBytes())
                    }
                }
            }

            method == "GET" && path == "/api/backup.zip" -> {
                val zip = backupManager.createBackupZipBytes()
                HttpResult(
                    status = 200,
                    contentType = "application/zip",
                    body = zip,
                    extraHeaders = mapOf("Content-Disposition" to "attachment; filename=\"bk-backup.zip\"")
                )
            }

            else -> jsonErr(404, "not found")
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 5_000
            val inp = BufferedInputStream(s.getInputStream())
            val headerLines = readHeaderLines(inp)
            if (headerLines.isEmpty()) return
            val parts = headerLines[0].split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]

            var contentLength = 0
            for (i in 1 until headerLines.size) {
                val line = headerLines[i]
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(':').trim().toIntOrNull()?.coerceIn(0, 65_536) ?: 0
                }
            }
            val body = if (contentLength > 0) {
                val buf = ByteArray(contentLength)
                var got = 0
                while (got < contentLength) {
                    val n = inp.read(buf, got, contentLength - got)
                    if (n <= 0) break
                    got += n
                }
                String(buf, 0, got, Charsets.UTF_8)
            } else ""

            val result = runCatching { dispatch(method, target, body) }
                .getOrElse { e -> jsonErr(500, e.message ?: "internal error") }
            writeResponse(s.getOutputStream(), result)
        }
    }

    private fun readHeaderLines(inp: BufferedInputStream): List<String> {
        val lines = mutableListOf<String>()
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (lines.size < 40) {
            val b = inp.read()
            if (b < 0) break
            if (prev == '\r'.code && b == '\n'.code) {
                val raw = baos.toByteArray()
                val line = if (raw.isNotEmpty()) String(raw, 0, raw.size - 1, Charsets.UTF_8) else ""
                baos.reset()
                if (line.isEmpty()) break
                lines += line
            } else {
                baos.write(b)
                if (baos.size() > 8192) break
            }
            prev = b
        }
        return lines
    }

    private fun writeResponse(out: OutputStream, r: HttpResult) {
        val statusText = when (r.status) {
            200 -> "OK"
            400 -> "Bad Request"
            404 -> "Not Found"
            else -> "Error"
        }
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(r.status).append(' ').append(statusText).append("\r\n")
        sb.append("Content-Type: ").append(r.contentType).append("\r\n")
        sb.append("Content-Length: ").append(r.body.size).append("\r\n")
        sb.append("Connection: close\r\n")
        r.extraHeaders.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.US_ASCII))
        out.write(r.body)
        out.flush()
    }

    private fun parseQuery(q: String): Map<String, String> =
        q.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
        }.toMap()

    private fun jsonOk(obj: JSONObject) =
        HttpResult(200, "application/json; charset=utf-8", obj.toString().toByteArray(Charsets.UTF_8))

    private fun jsonErr(code: Int, msg: String) =
        HttpResult(code, "application/json; charset=utf-8", JSONObject().put("error", msg).toString().toByteArray(Charsets.UTF_8))

    data class HttpResult(
        val status: Int,
        val contentType: String,
        val body: ByteArray,
        val extraHeaders: Map<String, String> = emptyMap()
    )

    companion object {
        const val DEFAULT_PORT = 8080

        fun detectLocalIpv4(): String? = runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (ni in ifaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return@runCatching addr.hostAddress
                    }
                }
            }
            null
        }.getOrNull()

        private val DASHBOARD_HTML = """
<!doctype html>
<html lang="th">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1"/>
<title>BK Web Studio // J.A.R.V.I.S. Control</title>
<style>
  body{margin:0;font-family:system-ui,sans-serif;background:#020712;color:#eaf7ff;padding:18px}
  h1{margin:0 0 6px;color:#00e5ff;font-size:22px;letter-spacing:1px}
  .sub{color:#7fa6c9;font-size:13px;margin-bottom:16px}
  .grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(320px,1fr));gap:14px}
  .card{background:#07172e;border:1px solid #163b5e;border-radius:12px;padding:14px}
  .card h2{margin:0 0 10px;font-size:15px;color:#00e5ff;display:flex;justify-content:space-between;align-items:center}
  button{background:#00e5ff;color:#01050d;border:none;border-radius:8px;padding:6px 12px;font-weight:700;cursor:pointer}
  button.sec{background:#122a47;color:#eaf7ff;border:1px solid #264d75}
  input{background:#040d1d;color:#eaf7ff;border:1px solid #163b5e;border-radius:8px;padding:7px 10px;width:calc(100% - 90px)}
  pre{background:#030916;border:1px solid #112a45;border-radius:8px;padding:10px;max-height:260px;overflow:auto;font-size:11px;line-height:1.45;color:#93c5fd}
  .row{display:flex;justify-content:space-between;align-items:center;padding:6px 0;border-bottom:1px solid #0e2540;font-size:13px}
  .pill{display:inline-block;padding:2px 8px;border-radius:999px;font-size:11px;background:#0b2b4b;color:#00ffa3;margin-right:6px}
</style>
</head>
<body>
  <h1>BK WEB STUDIO // XIAOMI 11T PRO</h1>
  <div class="sub" id="statusBar">กำลังโหลดสถานะระบบ...</div>
  <div style="margin-bottom:14px;display:flex;gap:8px;flex-wrap:wrap">
    <button onclick="refreshAll()">รีเฟรชทั้งหมด</button>
    <a href="/api/backup.zip"><button class="sec">ดาวน์โหลด Backup (.zip)</button></a>
  </div>
  <div class="grid">
    <div class="card"><h2>บอร์ดรอง ESP32 (Multi-Satellite)</h2><div id="satBox">-</div></div>
    <div class="card"><h2>Routines & Scenes</h2><div id="rtBox">-</div></div>
    <div class="card"><h2>ความจำระยะยาว (BM25)</h2>
      <div style="display:flex;gap:6px;margin-bottom:8px"><input id="memIn" placeholder="เพิ่มความจำใหม่..."/><button onclick="addMem()">เพิ่ม</button></div>
      <div id="memBox">-</div>
    </div>
    <div class="card"><h2>งาน & การเตือน</h2>
      <div style="display:flex;gap:6px;margin-bottom:8px"><input id="taskIn" placeholder="เพิ่มงานใหม่..."/><button onclick="addTask()">เพิ่ม</button></div>
      <div id="taskBox">-</div>
    </div>
    <div class="card"><h2>ไฟบ้าน Tuya</h2><div id="tuyaBox">-</div></div>
    <div class="card" style="grid-column:1/-1"><h2>📷 ภาพกล้องเฝ้าบ้าน (Front Sentry)</h2><div id="sentryBox" style="display:flex;gap:8px;flex-wrap:wrap">-</div></div>
    <div class="card" style="grid-column:1/-1"><h2>Live Data Log (bk_log.jsonl)</h2><pre id="logBox">...</pre></div>
  </div>
<script>
async function j(url,opt){const r=await fetch(url,opt);return r.json();}
async function refreshAll(){
  const [st,sats,rts,mems,tasks,tuya,sentry,logs]=await Promise.all([
    j('/api/status'),j('/api/satellites'),j('/api/routines'),j('/api/memory'),j('/api/tasks'),j('/api/smarthome'),j('/api/sentry'),j('/api/logs')
  ]);
  document.getElementById('statusBar').innerHTML=
    `<span class="pill">BK v${'$'}{st.version||''}</span><span class="pill">Live: ${'$'}{st.liveModel} (${'$'}{st.liveState})</span>`+
    `<span class="pill">${'$'}{st.weather||'GPS'}</span><span class="pill">Vision: ${'$'}{st.vision?'ON':'OFF'}</span><span class="pill">Sentry: ${'$'}{st.sentry?'ARMED':'OFF'}</span>`;
  document.getElementById('satBox').innerHTML=(sats.peers||[]).map(p=>
    `<div class="row"><span>${'$'}{p.online?'🟢':'⚪'} ${'$'}{p.label} (${'$'}{p.ip})</span><span>MIC ${'$'}{p.micRxPkts} / SPK ${'$'}{p.spkTxPkts}</span></div>`
  ).join('')||'ยังไม่มีบอร์ดรองออนไลน์';
  document.getElementById('rtBox').innerHTML=(rts.routines||[]).map(r=>
    `<div class="row"><span>${'$'}{r.name} ${'$'}{r.schedule?('⏰ '+r.schedule):''}</span><button class="sec" onclick="runRt('${'$'}{r.id}')">รัน</button></div>`
  ).join('')||'-';
  document.getElementById('memBox').innerHTML=(mems.items||[]).slice(0,12).map(m=>
    `<div class="row"><span>[${'$'}{m.category}] ${'$'}{m.text}</span><button class="sec" onclick="delMem('${'$'}{m.id}')">ลบ</button></div>`
  ).join('')||'ยังไม่มีความจำ';
  document.getElementById('taskBox').innerHTML=(tasks.tasks||[]).slice(0,12).map(t=>
    `<div class="row"><span>${'$'}{t.done?'✅':'⬜'} ${'$'}{t.title}</span></div>`
  ).join('')||'ยังไม่มีงาน';
  document.getElementById('tuyaBox').innerHTML=(tuya.devices||[]).map(d=>
    `<div class="row"><span>${'$'}{d.on?'💡':'⚫'} ${'$'}{d.name} (${'$'}{d.room})</span><span>${'$'}{d.online?'Online':'Offline'}</span></div>`
  ).join('')||'ยังไม่ได้เชื่อมต่อ Tuya';
  document.getElementById('sentryBox').innerHTML=(sentry.photos||[]).slice(0,12).map(p=>
    `<a href="${'$'}{p.url}" target="_blank" style="text-decoration:none;color:#7fa6c9;font-size:10px;text-align:center"><img src="${'$'}{p.url}" style="width:120px;height:150px;object-fit:cover;border-radius:8px;border:1px solid #163b5e;display:block;margin-bottom:3px"/>${'$'}{p.name.slice(0,18)}</a>`
  ).join('')||'ยังไม่มีภาพจากกล้องเฝ้าบ้าน';
  document.getElementById('logBox').textContent=(logs.logs||[]).map(l=>l.line).join('\n');
}
async function addMem(){const el=document.getElementById('memIn');if(!el.value.trim())return;await j('/api/memory',{method:'POST',body:JSON.stringify({text:el.value})});el.value='';refreshAll();}
async function delMem(id){await j('/api/memory?id='+encodeURIComponent(id),{method:'DELETE'});refreshAll();}
async function addTask(){const el=document.getElementById('taskIn');if(!el.value.trim())return;await j('/api/tasks',{method:'POST',body:JSON.stringify({title:el.value})});el.value='';refreshAll();}
async function runRt(id){const r=await j('/api/routines/run?id='+encodeURIComponent(id),{method:'POST'});alert(r.result||'OK');refreshAll();}
refreshAll();setInterval(refreshAll,6000);
</script>
</body>
</html>
""".trimIndent()
    }
}
