package com.javit.companion.core.hardware

import android.content.Context
import android.hardware.ConsumerIrManager
import com.javit.companion.core.agent.Tool
import com.javit.companion.core.log.BkEventLog
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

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
 * C2: Built-in Xiaomi 11T Pro IR Blaster controller (`ConsumerIrManager`).
 * Controls legacy non-Wi-Fi TVs, fans, and ACs directly from the phone's top IR LED via voice or UI.
 */
class BkIrBlaster(
    private val context: Context?,
    private val log: BkEventLog? = null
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

    fun transmitRawNec(necHex: String): Result<String> {
        val clean = necHex.trim().removePrefix("0x").removePrefix("0X")
        val code = clean.toLongOrNull(16)
            ?: return Result.failure(IllegalArgumentException("รหัส NEC Hex ไม่ถูกต้อง: $necHex"))
        val pattern = encodeNec32(code)
        return sendRaw(38_000, pattern, "NEC 0x${clean.uppercase(Locale.US)}")
    }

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
        description = "Control legacy IR appliances (TV, fan, AC without Wi-Fi) using Xiaomi 11T Pro's built-in hardware IR Blaster. " +
            "Point the top edge of the phone toward the appliance.",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "device":{"type":"string","enum":["tv","fan","ac"],"description":"Appliance type: tv, fan, or ac"},
                "brand":{"type":"string","description":"Brand name, e.g. samsung, lg, sony, tcl, hatari, mitsubishi, daikin"},
                "action":{"type":"string","enum":["power","vol_up","vol_down","mute","speed","swing","cool_25"],"description":"Remote button action"},
                "nec_hex":{"type":"string","description":"Optional raw 32-bit NEC hex code, e.g. 0x20DF10EF"}
              }
            }"""
        )
    ) { args ->
        val rawHex = args.optString("nec_hex").trim()
        if (rawHex.isNotEmpty()) {
            val r = transmitRawNec(rawHex)
            if (r.isSuccess) JSONObject().put("ok", true).put("sent", r.getOrNull())
            else JSONObject().put("error", r.exceptionOrNull()?.message ?: "ส่ง IR ไม่สำเร็จ")
        } else {
            val r = transmitByQuery(
                device = args.optString("device", "tv"),
                brand = args.optString("brand", "samsung"),
                action = args.optString("action", "power")
            )
            if (r.isSuccess) {
                val p = r.getOrThrow()
                JSONObject().put("ok", true).put("preset", p.id).put("sent", p.labelTh)
            } else {
                val avail = JSONArray(PRESETS.map { "${it.brand} ${it.device} ${it.action}" })
                JSONObject()
                    .put("error", r.exceptionOrNull()?.message ?: "ส่ง IR ไม่สำเร็จ")
                    .put("available", avail)
            }
        }
    }

    companion object {
        val PRESETS: List<IrPreset> = listOf(
            // Samsung TV (Samsung32 protocol)
            IrPreset("tv_samsung_power", "tv", "samsung", "power", "ทีวี Samsung เปิด/ปิด", "samsung", 0xE0E040BFL),
            IrPreset("tv_samsung_vol_up", "tv", "samsung", "vol_up", "ทีวี Samsung เพิ่มเสียง", "samsung", 0xE0E0E01FL),
            IrPreset("tv_samsung_vol_down", "tv", "samsung", "vol_down", "ทีวี Samsung ลดเสียง", "samsung", 0xE0E0D02FL),
            IrPreset("tv_samsung_mute", "tv", "samsung", "mute", "ทีวี Samsung ปิดเสียง", "samsung", 0xE0E0F00FL),
            // LG TV (NEC)
            IrPreset("tv_lg_power", "tv", "lg", "power", "ทีวี LG เปิด/ปิด", "nec", 0x20DF10EFL),
            IrPreset("tv_lg_vol_up", "tv", "lg", "vol_up", "ทีวี LG เพิ่มเสียง", "nec", 0x20DF40BFL),
            IrPreset("tv_lg_vol_down", "tv", "lg", "vol_down", "ทีวี LG ลดเสียง", "nec", 0x20DFC03FL),
            IrPreset("tv_lg_mute", "tv", "lg", "mute", "ทีวี LG ปิดเสียง", "nec", 0x20DF906FL),
            // Sony TV (Sony SIRC 12-bit, 40kHz)
            IrPreset("tv_sony_power", "tv", "sony", "power", "ทีวี Sony เปิด/ปิด", "sony", 0xA90L, 40_000),
            IrPreset("tv_sony_vol_up", "tv", "sony", "vol_up", "ทีวี Sony เพิ่มเสียง", "sony", 0x490L, 40_000),
            IrPreset("tv_sony_vol_down", "tv", "sony", "vol_down", "ทีวี Sony ลดเสียง", "sony", 0xC90L, 40_000),
            IrPreset("tv_sony_mute", "tv", "sony", "mute", "ทีวี Sony ปิดเสียง", "sony", 0x290L, 40_000),
            // TCL / Universal Android TV (NEC)
            IrPreset("tv_tcl_power", "tv", "tcl", "power", "ทีวี TCL เปิด/ปิด", "nec", 0x00FF02FDL),
            // Hatari / Universal Standing Fan (NEC)
            IrPreset("fan_hatari_power", "fan", "hatari", "power", "พัดลม Hatari เปิด/ปิด", "nec", 0x00FF807FL),
            IrPreset("fan_hatari_speed", "fan", "hatari", "speed", "พัดลม Hatari เปลี่ยนเบอร์", "nec", 0x00FF40BFL),
            IrPreset("fan_hatari_swing", "fan", "hatari", "swing", "พัดลม Hatari ส่าย", "nec", 0x00FFC03FL),
            // Legacy AC Quick Power (NEC-compatible universal IR bridge / Carrier / Mitsubishi / Daikin)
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

        fun encodePreset(preset: IrPreset): IntArray = when (preset.protocol) {
            "samsung" -> encodeSamsung32(preset.code)
            "sony" -> encodeSony12(preset.code.toInt())
            else -> encodeNec32(preset.code)
        }

        /** Standard 32-bit NEC IR pulse train in microseconds (38 kHz carrier). */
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

        /** Samsung32 IR pulse train in microseconds (4500/4500 header, 38 kHz carrier). */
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

        /** Sony SIRC 12-bit pulse train repeated 3x (40 kHz carrier). */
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
