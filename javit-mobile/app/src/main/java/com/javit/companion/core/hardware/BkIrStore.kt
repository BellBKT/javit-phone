package com.javit.companion.core.hardware

import com.javit.companion.storage.AtomicFileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

data class CustomIrButton(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,          // e.g. "เปิด/ปิด", "เบอร์แรง", "ส่าย", "เพิ่มเสียง"
    val protocol: String,      // nec | nec_addr_cmd | pronto | raw | samsung | sony
    val payload: String,       // e.g. "0x00FF807F", "00:45", "0000 006D ...", "9000,4500,..."
    val freqHz: Int = 38_000
)

data class CustomIrRemote(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,          // e.g. "พัดลมห้องนอน", "ทีวีห้องรับแขก", "ไฟเส้น LED"
    val category: String,      // fan | tv | ac | led | box | other
    val buttons: List<CustomIrButton> = emptyList()
)

data class IrScanCandidate(
    val category: String,      // fan | tv | led | box | ac
    val labelTh: String,
    val suggestedBtnName: String,
    val protocol: String,
    val payload: String,
    val freqHz: Int = 38_000
)

/**
 * Persistent storage for user-defined Custom IR Remotes & Buttons + Generic/Unbranded Auto-Scan Code Bank.
 * Lets users control ANY generic/Thai/Chinese TV, fan, LED strip, satellite box, or AC via UI or AI voice!
 */
class BkIrStore(private val store: AtomicFileStore) {
    private val lock = Any()
    private val _remotes = MutableStateFlow<List<CustomIrRemote>>(emptyList())
    val remotes: StateFlow<List<CustomIrRemote>> = _remotes.asStateFlow()

    init {
        load()
    }

    fun addRemote(name: String, category: String): CustomIrRemote = synchronized(lock) {
        val clean = name.trim().ifBlank { "รีโมทใหม่" }
        val r = CustomIrRemote(name = clean, category = category.lowercase(Locale.US))
        _remotes.value = _remotes.value + r
        saveLocked()
        r
    }

    fun deleteRemote(remoteId: String) = synchronized(lock) {
        _remotes.value = _remotes.value.filterNot { it.id == remoteId }
        saveLocked()
    }

    fun addOrUpdateButton(remoteId: String, btn: CustomIrButton): CustomIrButton = synchronized(lock) {
        val list = _remotes.value.map { r ->
            if (r.id != remoteId) r
            else {
                val exists = r.buttons.any { it.id == btn.id }
                val updated = if (exists) r.buttons.map { if (it.id == btn.id) btn else it } else r.buttons + btn
                r.copy(buttons = updated)
            }
        }
        _remotes.value = list
        saveLocked()
        btn
    }

    fun deleteButton(remoteId: String, buttonId: String) = synchronized(lock) {
        _remotes.value = _remotes.value.map { r ->
            if (r.id != remoteId) r else r.copy(buttons = r.buttons.filterNot { it.id == buttonId })
        }
        saveLocked()
    }

    /** Finds the best matching custom (remote, button) pair for voice commands like "เปิดพัดลมห้องนอน". */
    fun findMatchingButton(remoteQuery: String, buttonQuery: String): Pair<CustomIrRemote, CustomIrButton>? {
        val rq = remoteQuery.trim().lowercase(Locale.US)
        val bq = buttonQuery.trim().lowercase(Locale.US)
        val all = _remotes.value
        if (all.isEmpty()) return null

        val matchingRemotes = if (rq.isEmpty()) all else all.filter {
            it.name.lowercase(Locale.US).contains(rq) || rq.contains(it.name.lowercase(Locale.US)) ||
                it.category == rq
        }
        val pool = matchingRemotes.ifEmpty { all }

        // Exact or substring match on button name
        for (r in pool) {
            r.buttons.firstOrNull {
                val bn = it.name.lowercase(Locale.US)
                bq.isNotEmpty() && (bn == bq || bn.contains(bq) || bq.contains(bn))
            }?.let { return r to it }
        }
        // Semantic aliases for power / speed / swing / volume
        val aliasGroups = listOf(
            listOf("power", "เปิด", "ปิด", "on", "off", "เปิด/ปิด"),
            listOf("speed", "เบอร์", "แรงลม", "ลม", "พัด"),
            listOf("swing", "ส่าย", "หมุน"),
            listOf("vol_up", "เพิ่มเสียง", "เร่งเสียง", "ดังขึ้น"),
            listOf("vol_down", "ลดเสียง", "เบาเสียง"),
            listOf("mute", "เงียบ", "ปิดเสียง")
        )
        val group = aliasGroups.firstOrNull { g -> g.any { bq.contains(it) } }
        if (group != null) {
            for (r in pool) {
                r.buttons.firstOrNull { btn ->
                    val bn = btn.name.lowercase(Locale.US)
                    group.any { bn.contains(it) }
                }?.let { return r to it }
            }
        }
        return null
    }

    private fun load() = synchronized(lock) {
        val raw = store.readText { runCatching { JSONArray(it) }.isSuccess } ?: return
        val parsed = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val btnsArr = o.optJSONArray("buttons") ?: JSONArray()
                val btns = (0 until btnsArr.length()).mapNotNull { j ->
                    val bo = btnsArr.optJSONObject(j) ?: return@mapNotNull null
                    CustomIrButton(
                        id = bo.optString("id", UUID.randomUUID().toString().take(8)),
                        name = bo.optString("name", "ปุ่ม"),
                        protocol = bo.optString("protocol", "nec"),
                        payload = bo.optString("payload", ""),
                        freqHz = bo.optInt("freqHz", 38_000).coerceIn(20_000, 60_000)
                    )
                }
                CustomIrRemote(
                    id = o.optString("id", UUID.randomUUID().toString().take(8)),
                    name = o.optString("name", "รีโมท"),
                    category = o.optString("category", "other"),
                    buttons = btns
                )
            }
        }.getOrNull() ?: return
        _remotes.value = parsed
    }

    private fun saveLocked() {
        val arr = JSONArray()
        _remotes.value.forEach { r ->
            val btns = JSONArray()
            r.buttons.forEach { b ->
                btns.put(
                    JSONObject()
                        .put("id", b.id)
                        .put("name", b.name)
                        .put("protocol", b.protocol)
                        .put("payload", b.payload)
                        .put("freqHz", b.freqHz)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("name", r.name)
                    .put("category", r.category)
                    .put("buttons", btns)
            )
        }
        store.writeText(arr.toString())
    }

    companion object {
        val CATEGORIES: List<Pair<String, String>> = listOf(
            "fan" to "พัดลมทั่วไป",
            "tv" to "ทีวีทั่วไป",
            "led" to "ไฟเส้น LED",
            "box" to "กล่องทีวี/PSI",
            "ac" to "แอร์ทั่วไป",
            "other" to "อุปกรณ์อื่น"
        )

        /**
         * Curated Auto-Scan Code Bank covering popular Thai/Chinese generic & unbranded IR devices!
         * Users point the phone at their device and tap "ยิงลองรหัสถัดไป"; when the device responds,
         * 1 tap saves that exact working code into their Custom Remote!
         */
        val GENERIC_SCAN_BANK: List<IrScanCandidate> = listOf(
            // ---- Generic / Thai / Chinese Fans ----
            IrScanCandidate("fan", "พัดลมทั่วไป ชุดที่ 1 (NEC 0x00FF807F - Hatari/ทั่วไป)", "เปิด/ปิด", "nec", "0x00FF807F"),
            IrScanCandidate("fan", "พัดลมทั่วไป ชุดที่ 2 (NEC 0x00FF00FF - จีนยอดนิยม A)", "เปิด/ปิด", "nec", "0x00FF00FF"),
            IrScanCandidate("fan", "พัดลมทั่วไป ชุดที่ 3 (NEC 0x00FFA25D - จีนยอดนิยม B)", "เปิด/ปิด", "nec", "0x00FFA25D"),
            IrScanCandidate("fan", "พัดลมทั่วไป ชุดที่ 4 (NEC 0x00FF40BF - เปลี่ยนเบอร์/เปิด)", "เปิด/ปิด", "nec", "0x00FF40BF"),
            IrScanCandidate("fan", "พัดลมทั่วไป ชุดที่ 5 (NEC 0x807F807F - Sharp/Victor)", "เปิด/ปิด", "nec", "0x807F807F"),
            IrScanCandidate("fan", "พัดลมทั่วไป ชุดที่ 6 (NEC 0x807F00FF - Mitsumaru/Accord)", "เปิด/ปิด", "nec", "0x807F00FF"),
            IrScanCandidate("fan", "พัดลมทั่วไป ชุดที่ 7 (NEC 0x02FD807F - Clarte/Masterkool)", "เปิด/ปิด", "nec", "0x02FD807F"),
            IrScanCandidate("fan", "พัดลมทั่วไป ชุดที่ 8 (NEC 0x00FF609F - พัดลมไอเย็น/ตั้งพื้น)", "เปิด/ปิด", "nec", "0x00FF609F"),
            IrScanCandidate("fan", "พัดลมทั่วไป ชุดที่ 9 (NEC 0x00FFE01F - จีน 0x00/0x07)", "เปิด/ปิด", "nec", "0x00FFE01F"),
            IrScanCandidate("fan", "พัดลมทั่วไป ชุดที่ 10 (NEC 0x00FFC03F - ส่าย/เปิด)", "ส่าย", "nec", "0x00FFC03F"),
            IrScanCandidate("fan", "พัดลมทั่วไป ชุดที่ 11 (NEC 0x00FF20DF - ปุ่มสปีดจีน)", "เปลี่ยนเบอร์", "nec", "0x00FF20DF"),
            IrScanCandidate("fan", "พัดลมทั่วไป ชุดที่ 12 (NEC 0x01FE48B7 - พัดลมติดผนังจีน)", "เปิด/ปิด", "nec", "0x01FE48B7"),

            // ---- Generic / Chinese / Thai / Major TVs ----
            IrScanCandidate("tv", "ทีวีทั่วไป จีน/Android ชุดที่ 1 (NEC 0x00FF02FD - TCL/ทั่วไป)", "เปิด/ปิด", "nec", "0x00FF02FD"),
            IrScanCandidate("tv", "ทีวีทั่วไป จีน/Aconatic ชุดที่ 2 (NEC 0x00FF00FF)", "เปิด/ปิด", "nec", "0x00FF00FF"),
            IrScanCandidate("tv", "ทีวีทั่วไป Hisense/Skyworth ชุดที่ 3 (NEC 0x04FB08F7)", "เปิด/ปิด", "nec", "0x04FB08F7"),
            IrScanCandidate("tv", "ทีวีทั่วไป Altron/Prismapro ชุดที่ 4 (NEC 0x08F700FF)", "เปิด/ปิด", "nec", "0x08F700FF"),
            IrScanCandidate("tv", "ทีวีทั่วไป Toshiba/Sharp ชุดที่ 5 (NEC 0x02FD48B7)", "เปิด/ปิด", "nec", "0x02FD48B7"),
            IrScanCandidate("tv", "ทีวีทั่วไป NEC 0x40BF (NEC 0x40BF48B7 - จีน/OEM)", "เปิด/ปิด", "nec", "0x40BF48B7"),
            IrScanCandidate("tv", "ทีวีทั่วไป NEC 0x20DF (NEC 0x20DF10EF - LG/OEM)", "เปิด/ปิด", "nec", "0x20DF10EF"),
            IrScanCandidate("tv", "ทีวีทั่วไป Samsung32 (0xE0E040BF)", "เปิด/ปิด", "samsung", "0xE0E040BF"),
            IrScanCandidate("tv", "ทีวีทั่วไป Sony SIRC (0xA90 · 40kHz)", "เปิด/ปิด", "sony", "0xA90", 40_000),
            IrScanCandidate("tv", "ทีวีทั่วไป จีน ชุดที่ 10 (NEC 0x00FFA25D)", "เปิด/ปิด", "nec", "0x00FFA25D"),
            IrScanCandidate("tv", "ทีวีทั่วไป จีน ชุดที่ 11 (NEC 0x807F02FD)", "เปิด/ปิด", "nec", "0x807F02FD"),
            IrScanCandidate("tv", "ทีวีทั่วไป จีน ชุดที่ 12 (NEC 0xBF00FF00)", "เปิด/ปิด", "nec", "0xBF00FF00"),

            // ---- LED RGB Strips (24-key / 44-key Chinese standard) ----
            IrScanCandidate("led", "ไฟเส้น LED RGB 24/44 ปุ่ม — เปิด (0x00F7C03F)", "เปิดไฟ", "nec", "0x00F7C03F"),
            IrScanCandidate("led", "ไฟเส้น LED RGB 24/44 ปุ่ม — ปิด (0x00F740BF)", "ปิดไฟ", "nec", "0x00F740BF"),
            IrScanCandidate("led", "ไฟเส้น LED RGB — สีขาว (0x00F7E01F)", "สีขาว", "nec", "0x00F7E01F"),
            IrScanCandidate("led", "ไฟเส้น LED RGB — สีแดง (0x00F720DF)", "สีแดง", "nec", "0x00F720DF"),
            IrScanCandidate("led", "ไฟเส้น LED RGB — สีเขียว (0x00F7A05F)", "สีเขียว", "nec", "0x00F7A05F"),
            IrScanCandidate("led", "ไฟเส้น LED RGB — สีน้ำเงิน (0x00F7609F)", "สีน้ำเงิน", "nec", "0x00F7609F"),
            IrScanCandidate("led", "ไฟเส้น LED RGB ชุดสำรอง — เปิด/ปิด (0x00FF02FD)", "เปิด/ปิด", "nec", "0x00FF02FD"),

            // ---- Thai Set-Top Boxes (PSI / IPM / GMMZ / TrueID / Android Box) ----
            IrScanCandidate("box", "กล่อง PSI / ดาวเทียม ชุดที่ 1 (NEC 0x00FF807F)", "เปิด/ปิด", "nec", "0x00FF807F"),
            IrScanCandidate("box", "กล่อง PSI / IPM ชุดที่ 2 (NEC 0x00FF00FF)", "เปิด/ปิด", "nec", "0x00FF00FF"),
            IrScanCandidate("box", "กล่อง Android Box X96/MXQ ชุดที่ 3 (NEC 0x40BF40BF)", "เปิด/ปิด", "nec", "0x40BF40BF"),
            IrScanCandidate("box", "กล่อง Android Box ชุดที่ 4 (NEC 0x807F02FD)", "เปิด/ปิด", "nec", "0x807F02FD"),
            IrScanCandidate("box", "กล่องทีวีดิจิทัล ชุดที่ 5 (NEC 0x00FFA25D)", "เปิด/ปิด", "nec", "0x00FFA25D"),

            // ---- Generic AC ----
            IrScanCandidate("ac", "แอร์ทั่วไป ชุดที่ 1 (LG NEC 0x88C0051A)", "เปิด/ปิด", "nec", "0x88C0051A"),
            IrScanCandidate("ac", "แอร์ทั่วไป ชุดที่ 2 (Samsung/OEM 0xB24D7B84)", "เปิด/ปิด", "samsung", "0xB24D7B84"),
            IrScanCandidate("ac", "แอร์ทั่วไป ชุดที่ 3 (Midea/TCL/OEM 0xB24D7B84 NEC)", "เปิด/ปิด", "nec", "0xB24D7B84"),
            IrScanCandidate("ac", "แอร์ทั่วไป ชุดที่ 4 (Carrier/Generic 0x00FF807F)", "เปิด/ปิด", "nec", "0x00FF807F")
        )
    }
}
