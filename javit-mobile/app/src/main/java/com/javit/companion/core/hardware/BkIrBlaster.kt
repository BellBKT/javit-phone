package com.javit.companion.core.hardware

import android.content.Context
import android.hardware.ConsumerIrManager
import com.javit.companion.core.agent.Tool
import com.javit.companion.core.log.BkEventLog
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

data class IrPreset(
    val id: String,
    val device: String, // tv, fan, ac
    val brand: String,
    val action: String, // power, vol_up, vol_down, mute, speed, swing, cool_25
    val labelTh: String,
    val protocol: String, // nec, samsung, sony
    val code: Long,
    val freqHz: Int = 38_000
)

/**
 * C2 Pro: Built-in Xiaomi 11T Pro IR Blaster controller (`ConsumerIrManager`) with:
 * - Unlimited Custom Remotes & Custom Buttons (NEC 32-bit, NEC Addr:Cmd, Pronto Hex, Raw µs, Samsung32, Sony12)
 * - Generic/Unbranded Auto-Scan Code Bank for Thai/Chinese TVs, Fans, LED strips, Set-top boxes & ACs
 * - Full AI voice tool integration (checks user's custom remotes FIRST, then built-in presets)
 */
class BkIrBlaster(
    private val context: Context?,
    private val log: BkEventLog? = null,
    val customStore: BkIrStore? = null
) {
    private val irManager: ConsumerIrManager? by lazy {
        context?.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
    }

    fun hasIrEmitter(): Boolean = runCatching { irManager?.hasIrEmitter() == true }.getOrDefault(false)

    fun transmitPreset(presetId: String): Result<IrPreset> {
        val preset = PRESETS.firstOrNull { it.id.equals(presetId.trim(), ignoreCase = true) }
            ?: return Result.failure(IllegalArgumentException("ไม่พบชุดคำสั่ง IR '$presetId'"))
        return transmit(preset)
    }

    fun transmitByQuery(device: String, brand: String, action: String): Result<IrPreset> {
        val preset = findPreset(device, brand, action)
            ?: return Result.failure(IllegalArgumentException("ไม่พบรหัส IR สำหรับ $brand $device ($action)"))
        return transmit(preset)
    }

    fun transmitRawNec(necHex: String, freqHz: Int = 38_000): Result<String> {
        val clean = necHex.trim().removePrefix("0x").removePrefix("0X")
        val code = clean.toLongOrNull(16)
            ?: return Result.failure(IllegalArgumentException("รหัส NEC Hex ไม่ถูกต้อง: $necHex"))
        val pattern = encodeNec32(code)
        return sendRaw(freqHz, pattern, "NEC 0x${clean.uppercase(Locale.US)}")
    }

    /** Transmits any CustomIrButton or Auto-Scan candidate (supports nec, nec_addr_cmd, pronto, raw, samsung, sony). */
    fun transmitSignal(protocol: String, payload: String, freqHz: Int = 38_000, label: String = protocol): Result<String> {
        val decoded = encodeSignal(protocol, payload, freqHz)
            .getOrElse { return Result.failure(it) }
        return sendRaw(decoded.first, decoded.second, label)
    }

    fun transmitCustomButton(remoteName: String, btn: CustomIrButton): Result<String> =
        transmitSignal(btn.protocol, btn.payload, btn.freqHz, "$remoteName · ${btn.name}")

    private fun transmit(preset: IrPreset): Result<IrPreset> {
        val pattern = encodePreset(preset)
        val res = sendRaw(preset.freqHz, pattern, preset.labelTh)
        return res.map { preset }
    }

    private fun sendRaw(freqHz: Int, pattern: IntArray, label: String): Result<String> {
        val mgr = irManager
        if (mgr == null || !hasIrEmitter()) {
            return Result.failure(IllegalStateException("เครื่องนี้ไม่มีหลอดส่งสัญญาณ IR Blaster"))
        }
        return runCatching {
            mgr.transmit(freqHz, pattern)
            log?.info("IR", "Transmitted $label (${freqHz}Hz, ${pattern.size} pulses)")
            label
        }.onFailure { e ->
            log?.error("IR", "Transmit failed ($label): ${e.message}")
        }
    }

    fun irRemoteTool(): Tool = Tool(
        name = "ir_remote",
        description = "Control IR appliances (TV, fan, AC, LED strip, set-top box) using Xiaomi 11T Pro's built-in IR Blaster. " +
            "Supports user's custom saved remotes/buttons AND standard presets. Point top of phone toward the appliance.",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "remote_name":{"type":"string","description":"Custom remote name saved by user, e.g. พัดลมห้องนอน, ทีวี"},
                "button_name":{"type":"string","description":"Custom button name saved by user, e.g. เปิด/ปิด, ส่าย, เพิ่มลม"},
                "device":{"type":"string","enum":["tv","fan","ac","led","box"],"description":"Appliance type"},
                "brand":{"type":"string","description":"Brand name if using built-in preset"},
                "action":{"type":"string","enum":["power","vol_up","vol_down","mute","speed","swing","cool_25"],"description":"Standard action"},
                "nec_hex":{"type":"string","description":"Optional raw 32-bit NEC hex code, e.g. 0x00FF807F"}
              }
            }"""
        )
    ) { args ->
        val rawHex = args.optString("nec_hex").trim()
        if (rawHex.isNotEmpty()) {
            val r = transmitRawNec(rawHex)
            return@Tool if (r.isSuccess) JSONObject().put("ok", true).put("sent", r.getOrNull())
            else JSONObject().put("error", r.exceptionOrNull()?.message ?: "ส่ง IR ไม่สำเร็จ")
        }

        // 1. Check user's Custom Remotes FIRST!
        val remoteQ = args.optString("remote_name").ifBlank { args.optString("brand").ifBlank { args.optString("device") } }
        val buttonQ = args.optString("button_name").ifBlank { args.optString("action", "power") }
        val customMatch = customStore?.findMatchingButton(remoteQ, buttonQ)
        if (customMatch != null) {
            val (rem, btn) = customMatch
            val r = transmitCustomButton(rem.name, btn)
            return@Tool if (r.isSuccess) JSONObject().put("ok", true).put("remote", rem.name).put("button", btn.name).put("sent", r.getOrNull())
            else JSONObject().put("error", r.exceptionOrNull()?.message ?: "ส่ง IR ไม่สำเร็จ")
        }

        // 2. Fallback to built-in presets
        val r = transmitByQuery(
            device = args.optString("device", "tv"),
            brand = args.optString("brand", ""),
            action = args.optString("action", "power")
        )
        if (r.isSuccess) {
            val p = r.getOrThrow()
            JSONObject().put("ok", true).put("preset", p.id).put("sent", p.labelTh)
        } else {
            val customList = customStore?.remotes?.value?.map { "${it.name}: ${it.buttons.joinToString(",") { b -> b.name }}" }.orEmpty()
            JSONObject()
                .put("error", r.exceptionOrNull()?.message ?: "ไม่พบรหัส IR ที่ตรงกัน")
                .put("custom_remotes", JSONArray(customList))
        }
    }

    companion object {
        val PRESETS: List<IrPreset> = listOf(
            IrPreset("tv_samsung_power", "tv", "samsung", "power", "ทีวี Samsung เปิด/ปิด", "samsung", 0xE0E040BFL),
            IrPreset("tv_samsung_vol_up", "tv", "samsung", "vol_up", "ทีวี Samsung เพิ่มเสียง", "samsung", 0xE0E0E01FL),
            IrPreset("tv_samsung_vol_down", "tv", "samsung", "vol_down", "ทีวี Samsung ลดเสียง", "samsung", 0xE0E0D02FL),
            IrPreset("tv_samsung_mute", "tv", "samsung", "mute", "ทีวี Samsung ปิดเสียง", "samsung", 0xE0E0F00FL),
            IrPreset("tv_lg_power", "tv", "lg", "power", "ทีวี LG เปิด/ปิด", "nec", 0x20DF10EFL),
            IrPreset("tv_lg_vol_up", "tv", "lg", "vol_up", "ทีวี LG เพิ่มเสียง", "nec", 0x20DF40BFL),
            IrPreset("tv_lg_vol_down", "tv", "lg", "vol_down", "ทีวี LG ลดเสียง", "nec", 0x20DFC03FL),
            IrPreset("tv_lg_mute", "tv", "lg", "mute", "ทีวี LG ปิดเสียง", "nec", 0x20DF906FL),
            IrPreset("tv_sony_power", "tv", "sony", "power", "ทีวี Sony เปิด/ปิด", "sony", 0xA90L, 40_000),
            IrPreset("tv_sony_vol_up", "tv", "sony", "vol_up", "ทีวี Sony เพิ่มเสียง", "sony", 0x490L, 40_000),
            IrPreset("tv_sony_vol_down", "tv", "sony", "vol_down", "ทีวี Sony ลดเสียง", "sony", 0xC90L, 40_000),
            IrPreset("tv_sony_mute", "tv", "sony", "mute", "ทีวี Sony ปิดเสียง", "sony", 0x290L, 40_000),
            IrPreset("tv_tcl_power", "tv", "tcl", "power", "ทีวี TCL เปิด/ปิด", "nec", 0x00FF02FDL),
            IrPreset("fan_hatari_power", "fan", "hatari", "power", "พัดลม Hatari เปิด/ปิด", "nec", 0x00FF807FL),
            IrPreset("fan_hatari_speed", "fan", "hatari", "speed", "พัดลม Hatari เปลี่ยนเบอร์", "nec", 0x00FF40BFL),
            IrPreset("fan_hatari_swing", "fan", "hatari", "swing", "พัดลม Hatari ส่าย", "nec", 0x00FFC03FL),
            IrPreset("ac_lg_power", "ac", "lg", "power", "แอร์ LG เปิด/ปิด", "nec", 0x88C0051AL),
            IrPreset("ac_samsung_power", "ac", "samsung", "power", "แอร์ Samsung เปิด/ปิด", "samsung", 0xB24D7B84L)
        )

        fun findPreset(device: String, brand: String, action: String): IrPreset? {
            val d = device.trim().lowercase(Locale.US)
            val b = brand.trim().lowercase(Locale.US)
            val a = action.trim().lowercase(Locale.US)
            return PRESETS.firstOrNull {
                it.device == d && (b.isEmpty() || it.brand.contains(b) || b.contains(it.brand)) && it.action == a
            } ?: PRESETS.firstOrNull {
                it.device == d && it.action == a
            }
        }

        fun encodeSignal(protocol: String, payload: String, defaultFreqHz: Int = 38_000): Result<Pair<Int, IntArray>> {
            val p = protocol.trim().lowercase(Locale.US)
            val raw = payload.trim()
            if (raw.isEmpty()) return Result.failure(IllegalArgumentException("กรุณากรอกรหัส IR"))
            return when (p) {
                "nec" -> {
                    val code = raw.removePrefix("0x").removePrefix("0X").toLongOrNull(16)
                        ?: return Result.failure(IllegalArgumentException("รหัส NEC Hex ไม่ถูกต้อง (เช่น 0x00FF807F)"))
                    Result.success(defaultFreqHz to encodeNec32(code))
                }
                "nec_addr_cmd" -> {
                    val code = encodeNecAddrCmdToLong(raw)
                        ?: return Result.failure(IllegalArgumentException("รูปแบบ Address:Command ไม่ถูกต้อง (เช่น 00:45 หรือ 0x00,0x45)"))
                    Result.success(defaultFreqHz to encodeNec32(code))
                }
                "samsung" -> {
                    val code = raw.removePrefix("0x").removePrefix("0X").toLongOrNull(16)
                        ?: return Result.failure(IllegalArgumentException("รหัส Samsung32 Hex ไม่ถูกต้อง"))
                    Result.success(defaultFreqHz to encodeSamsung32(code))
                }
                "sony" -> {
                    val code = raw.removePrefix("0x").removePrefix("0X").toIntOrNull(16)
                        ?: return Result.failure(IllegalArgumentException("รหัส Sony SIRC Hex ไม่ถูกต้อง"))
                    Result.success(40_000 to encodeSony12(code))
                }
                "pronto" -> encodeProntoHex(raw)
                "raw" -> encodeRawTimings(raw, defaultFreqHz)
                else -> Result.failure(IllegalArgumentException("ไม่รองรับโปรโตคอล '$protocol'"))
            }
        }

        /** Converts "AA:CC" or "0xAA, 0xCC" into standard 32-bit NEC `[addr, ~addr, cmd, ~cmd]`. */
        fun encodeNecAddrCmdToLong(spec: String): Long? {
            val parts = spec.split(":", ",", " ", "/").map { it.trim().removePrefix("0x").removePrefix("0X") }.filter { it.isNotEmpty() }
            if (parts.size != 2) return null
            val addr = parts[0].toIntOrNull(16)?.and(0xFF) ?: return null
            val cmd = parts[1].toIntOrNull(16)?.and(0xFF) ?: return null
            val invAddr = addr.inv() and 0xFF
            val invCmd = cmd.inv() and 0xFF
            return (addr.toLong() shl 24) or (invAddr.toLong() shl 16) or (cmd.toLong() shl 8) or invCmd.toLong()
        }

        /** Parses standard Pronto Hex (`0000 006D 0022 0002 ...`) into `(freqHz, microsecondPulses)`. */
        fun encodeProntoHex(pronto: String): Result<Pair<Int, IntArray>> {
            val words = pronto.trim().split(Regex("[\\s,;]+")).filter { it.isNotEmpty() }
                .map { it.removePrefix("0x").removePrefix("0X").toIntOrNull(16) ?: return Result.failure(IllegalArgumentException("Pronto Hex มีตัวอักษรไม่ถูกต้อง: $it")) }
            if (words.size < 6 || words[0] != 0) {
                return Result.failure(IllegalArgumentException("Pronto Hex ต้องเริ่มด้วย 0000 และมีอย่างน้อย 6 คำ"))
            }
            val divider = words[1]
            if (divider <= 0) return Result.failure(IllegalArgumentException("ค่าความถี่ Pronto ไม่ถูกต้อง"))
            val freqHz = (1_000_000.0 / (divider * 0.241246)).roundToInt().coerceIn(20_000, 60_000)
            val periodUs = 1_000_000.0 / freqHz
            val oncePairs = words[2]
            val repPairs = words[3]
            val expectedPulses = (oncePairs + repPairs) * 2
            val data = words.drop(4)
            if (data.size < expectedPulses || expectedPulses <= 0) {
                return Result.failure(IllegalArgumentException("จำนวนพัลส์ Pronto ไม่ครบ (ต้องการ $expectedPulses ได้ ${data.size})"))
            }
            val pulses = IntArray(expectedPulses) { idx ->
                (data[idx] * periodUs).roundToInt().coerceAtLeast(20)
            }
            return Result.success(freqHz to pulses)
        }

        /** Parses raw microsecond timings (`9000,4500,562,1687,...`). */
        fun encodeRawTimings(csv: String, freqHz: Int = 38_000): Result<Pair<Int, IntArray>> {
            val nums = csv.trim().split(Regex("[\\s,;]+")).filter { it.isNotEmpty() }
                .map { it.toIntOrNull() ?: return Result.failure(IllegalArgumentException("ค่า Raw Timing ไม่ใช่ตัวเลข: $it")) }
            if (nums.size < 4 || nums.any { it <= 0 }) {
                return Result.failure(IllegalArgumentException("Raw Timing ต้องมีอย่างน้อย 4 ค่าและมากกว่า 0 µs"))
            }
            return Result.success(freqHz.coerceIn(20_000, 60_000) to nums.toIntArray())
        }

        fun encodePreset(preset: IrPreset): IntArray = when (preset.protocol) {
            "samsung" -> encodeSamsung32(preset.code)
            "sony" -> encodeSony12(preset.code.toInt())
            else -> encodeNec32(preset.code)
        }

        fun encodeNec32(code: Long): IntArray {
            val out = IntArray(2 + 32 * 2 + 1)
            out[0] = 9000
            out[1] = 4500
            var idx = 2
            for (bit in 31 downTo 0) {
                out[idx++] = 562
                out[idx++] = if (((code ushr bit) and 1L) == 1L) 1687 else 562
            }
            out[idx] = 562
            return out
        }

        fun encodeSamsung32(code: Long): IntArray {
            val out = IntArray(2 + 32 * 2 + 1)
            out[0] = 4500
            out[1] = 4500
            var idx = 2
            for (bit in 31 downTo 0) {
                out[idx++] = 560
                out[idx++] = if (((code ushr bit) and 1L) == 1L) 1690 else 560
            }
            out[idx] = 560
            return out
        }

        fun encodeSony12(code: Int): IntArray {
            val list = ArrayList<Int>(3 * 26)
            repeat(3) {
                list += 2400
                list += 600
                for (bit in 11 downTo 0) {
                    list += if (((code ushr bit) and 1) == 1) 1200 else 600
                    list += 600
                }
                list += 20_000
            }
            return list.toIntArray()
        }
    }
}
