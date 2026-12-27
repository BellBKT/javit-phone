package com.javit.companion.core.action

import com.javit.companion.smarthome.SmartDevice
import com.javit.companion.smarthome.TuyaSign
import com.javit.companion.ui.nav.BkScreen
import com.javit.companion.ui.nav.BkScreenParser

/**
 * Sub-5ms on-device fast-intent router so obvious voice/text commands execute instantly
 * without waiting for a Gemini cloud round-trip. Complex or ambiguous requests return null
 * and fall through seamlessly to Gemini Agent.
 */
sealed interface LocalIntent {
    data class OpenScreen(val screen: BkScreen, val replyTh: String) : LocalIntent
    data class ToggleSwitch(
        val deviceId: String,
        val deviceName: String,
        val on: Boolean,
        val channel: Int,
        val replyTh: String
    ) : LocalIntent
    data class SwitchAll(val on: Boolean, val replyTh: String) : LocalIntent
    data class OpenAppQuery(val appName: String) : LocalIntent
    data class ControlAvatar(val action: String, val target: String, val replyTh: String) : LocalIntent
    data object TellTime : LocalIntent
    data object TellDate : LocalIntent
    data object TellBattery : LocalIntent
}

object LocalCommandRouter {
    private val roomKeywords = listOf(
        "ห้องนอน", "ห้องนั่งเล่น", "ห้องทำงาน", "ห้องครัว", "ห้องน้ำ",
        "หน้าบ้าน", "หลังบ้าน", "โรงจอดรถ", "ระเบียง", "บันได"
    )
    private val channelRegex = Regex("(?:ช่อง(?:ที่)?|สวิตช์(?:ที่)?|สวิช(?:ที่)?|channel)\\s*([1-8])", RegexOption.IGNORE_CASE)

    private val compoundRegex = Regex("แล้ว(?:ก็|ค่อย|เปิด|ปิด|ไป|ตั้ง|ดู|ช่วย)|และ|กับ")

    fun route(rawText: String, devices: List<SmartDevice> = emptyList()): LocalIntent? {
        val text = rawText.trim()
        if (text.isEmpty()) return null
        val low = text.lowercase()

        // 1. Instant offline status queries (time / date / battery)
        if (low.contains("กี่โมง") || low == "เวลา" || low.contains("เวลาเท่าไหร่") || low.contains("what time")) {
            return LocalIntent.TellTime
        }
        if (low.contains("วันที่เท่าไหร่") || low.contains("วันนี้วันอะไร") || low.contains("what date")) {
            return LocalIntent.TellDate
        }
        if (low.contains("แบต") && (low.contains("กี่") || low.contains("เหลือ") || low.contains("เท่าไหร่"))) {
            return LocalIntent.TellBattery
        }

        // Multi-step compound commands ("เปิดหน้าสวิตช์ไฟแล้วปิดไฟห้องนอน") should go to Gemini
        if (compoundRegex.containsMatchIn(low)) return null

        // 2. Instant go home
        if (low == "กลับหน้าแรก" || low == "หน้าแรก" || low == "หน้าหลัก" || low == "กลับหน้าหลัก" || low == "go home") {
            return LocalIntent.OpenScreen(BkScreen.Home, "กลับหน้าแรกแล้วครับ")
        }

        // 2.5 Instant 3D Avatar voice switch & special gesture commands
        routeAvatarControl(low)?.let { return it }

        // 3. Instant open built-in BK screen (e.g. "เปิดหน้าสวิตช์ไฟ Tuya", "ดูไฟห้องนอน", "เปิดหน้าความจำ")
        val wantsScreen = low.startsWith("เปิดหน้า") || low.startsWith("ไปหน้า") || low.startsWith("ดูหน้า") ||
            low.startsWith("หน้า") || low.startsWith("แสดงหน้า") || low.startsWith("โชว์หน้า") ||
            low.contains("หน้าสวิตช์") || low.contains("หน้าสวิช") || low.contains("หน้าไฟ") ||
            low == "สวิตช์ไฟ" || low == "สวิตช์ไฟ tuya" || low == "ไฟบ้าน" ||
            low == "แอปทั้งหมด" || low == "เปิดแอปทั้งหมด" || low == "ตั้งค่า" || low == "เปิดตั้งค่า" ||
            low.contains("โหมดกลางคืน") || low.contains("นาฬิกากลางคืน") || low.contains("นาฬิกาตั้งโต๊ะ")
        if (wantsScreen) {
            val room = roomKeywords.firstOrNull { text.contains(it) }
            val screen = BkScreenParser.parse(text, room)
            if (screen != null) {
                val reply = when (screen) {
                    is BkScreen.SmartHome -> if (room != null) "เปิดหน้าสวิตช์ไฟ$room แล้วครับ" else "เปิดหน้าสวิตช์ไฟ Tuya แล้วครับ"
                    is BkScreen.Memory -> "เปิดหน้าความจำแล้วครับ"
                    BkScreen.Tasks -> "เปิดหน้างานและการเตือนแล้วครับ"
                    is BkScreen.Apps -> "เปิดหน้ารวมแอปแล้วครับ"
                    BkScreen.Chat -> "เปิดหน้าแชทแล้วครับ"
                    BkScreen.System -> "เปิดหน้าตั้งค่าระบบแล้วครับ"
                    BkScreen.NightStand -> "เข้าโหมดนาฬิกากลางคืนแล้วครับ"
                    BkScreen.Home -> "กลับหน้าแรกแล้วครับ"
                }
                return LocalIntent.OpenScreen(screen, reply)
            }
        }

        // 4. Instant direct Tuya switch / channel control (when devices are already loaded)
        if (devices.isNotEmpty()) {
            val isOnCmd = low.startsWith("เปิด") || low.startsWith("turn on")
            val isOffCmd = low.startsWith("ปิด") || low.startsWith("turn off")
            if (isOnCmd || isOffCmd) {
                val targetOn = isOnCmd
                val verbTh = if (targetOn) "เปิด" else "ปิด"

                // All lights / all switches
                if ((low.contains("ไฟ") || low.contains("สวิตช์") || low.contains("สวิช") || low.contains("ทุกช่อง")) &&
                    (low.contains("ทั้งหมด") || low.contains("ทุกดวง") || low.contains("ทุกช่อง"))
                ) {
                    return LocalIntent.SwitchAll(targetOn, "${verbTh}ไฟทั้งหมดแล้วครับ")
                }

                // Channel-specific command: e.g. "เปิดช่อง 1", "ปิดช่องที่ 2"
                val chMatch = channelRegex.find(text)
                if (chMatch != null) {
                    val ch = chMatch.groupValues[1].toIntOrNull() ?: 1
                    val multiDevs = devices.filter { it.channels >= ch }
                    val targetDev = when {
                        multiDevs.size == 1 -> multiDevs[0]
                        multiDevs.size > 1 -> multiDevs.firstOrNull {
                            text.contains(it.name, ignoreCase = true) || text.contains(it.room, ignoreCase = true)
                        }
                        else -> null
                    }
                    if (targetDev != null) {
                        val custom = targetDev.channelNames[ch]?.trim().orEmpty()
                        val label = if (custom.isNotEmpty()) custom else "${targetDev.name} ช่อง $ch"
                        return LocalIntent.ToggleSwitch(
                            deviceId = targetDev.id,
                            deviceName = label,
                            on = targetOn,
                            channel = ch,
                            replyTh = "${verbTh}${label} แล้วครับ"
                        )
                    }
                }

                // Named channel or switch match (avoid grabbing AC/dimmer complex instructions with temp/color)
                val stripped = text.removePrefix("เปิด").removePrefix("ปิด")
                    .removePrefix("turn on").removePrefix("turn off").trim()
                val key = TuyaSign.normWord(stripped)
                if (key.length >= 2) {
                    // 1) Custom channel names on multi-gang switches (e.g. "เปิดไฟหน้าบ้าน" -> channel 2)
                    val channelHits = mutableListOf<Triple<SmartDevice, Int, String>>()
                    for (dev in devices) {
                        if (!dev.isSwitchable() || dev.isAc() || dev.channelNames.isEmpty()) continue
                        for ((ch, customName) in dev.channelNames) {
                            val nk = TuyaSign.normWord(customName)
                            if (nk == key) {
                                channelHits += Triple(dev, ch, customName)
                            }
                        }
                    }
                    if (channelHits.isEmpty()) {
                        for (dev in devices) {
                            if (!dev.isSwitchable() || dev.isAc() || dev.channelNames.isEmpty()) continue
                            for ((ch, customName) in dev.channelNames) {
                                val nk = TuyaSign.normWord(customName)
                                if (nk.isNotEmpty() && (nk.contains(key) || key.contains(nk))) {
                                    channelHits += Triple(dev, ch, customName)
                                }
                            }
                        }
                    }
                    if (channelHits.size == 1) {
                        val (d, ch, label) = channelHits[0]
                        return LocalIntent.ToggleSwitch(
                            deviceId = d.id,
                            deviceName = label,
                            on = targetOn,
                            channel = ch,
                            replyTh = "${verbTh}${label} แล้วครับ"
                        )
                    }

                    // 2) Device name match
                    val matched = devices.filter { dev ->
                        dev.isSwitchable() && !dev.isAc() && (
                            TuyaSign.normWord(dev.name) == key ||
                                (TuyaSign.normWord(dev.name).isNotEmpty() &&
                                    (TuyaSign.normWord(dev.name).contains(key) || key.contains(TuyaSign.normWord(dev.name))))
                            )
                    }
                    if (matched.size == 1) {
                        val d = matched[0]
                        return LocalIntent.ToggleSwitch(
                            deviceId = d.id,
                            deviceName = d.name,
                            on = targetOn,
                            channel = 1,
                            replyTh = "${verbTh}${d.name} แล้วครับ"
                        )
                    }
                }
            }
        }

        // 5. Instant direct app launch: "เปิดแอป LINE", "เปิด YouTube"
        val appPrefix = listOf("เปิดแอป ", "เปิดแอป", "เปิดแอพ ", "เปิดแอพ", "open app ", "open ")
            .firstOrNull { low.startsWith(it) }
        if (appPrefix != null) {
            val candidate = text.substring(appPrefix.length).trim()
            if (candidate.length in 2..30 &&
                !candidate.startsWith("หน้า") &&
                !candidate.contains("ไฟ") &&
                !candidate.contains("สวิตช์") &&
                !candidate.contains("สวิช") &&
                !candidate.contains("แอร์") &&
                !candidate.contains("ช่อง")
            ) {
                return LocalIntent.OpenAppQuery(candidate)
            }
        }

        return null
    }

    private fun routeAvatarControl(low: String): LocalIntent.ControlAvatar? {
        // Switch robot commands
        val wantsSwitch = low.contains("เปลี่ยนหุ่น") || low.contains("สลับหุ่น") ||
            low.contains("เปลี่ยนตัวละคร") || low.contains("สลับตัวละคร") ||
            low.contains("เปลี่ยนเป็น") || low.contains("ใช้หุ่น") ||
            low.contains("เรียกหุ่น") || low.startsWith("switch avatar") ||
            low.startsWith("change avatar")
        if (wantsSwitch) {
            return when {
                low.contains("กันดั้ม") || low.contains("ยูนิคอร์น") || low.contains("gundam") || low.contains("unicorn") ->
                    LocalIntent.ControlAvatar("switch", "gundam", "เปลี่ยนตัวละครเป็น Gundam Unicorn แล้วครับ")
                low.contains("อาร์ซี") || low.contains("อาซี") || low.contains("arcee") ->
                    LocalIntent.ControlAvatar("switch", "arcee", "เปลี่ยนตัวละครเป็น Arcee Prime แล้วครับ")
                low.contains("บีเค") || low.contains("ต้นฉบับ") || low.contains("เดิม") || low.contains("bk") || low.contains("default") ->
                    LocalIntent.ControlAvatar("switch", "bk", "เปลี่ยนกลับเป็นหุ่น BK ต้นฉบับแล้วครับ")
                else ->
                    LocalIntent.ControlAvatar("switch", "next", "สลับตัวละคร 3D ตัวถัดไปให้แล้วครับ")
            }
        }
        if (low == "หุ่นตัวต่อไป" || low == "ตัวละครถัดไป") {
            return LocalIntent.ControlAvatar("switch", "next", "สลับตัวละคร 3D ตัวถัดไปให้แล้วครับ")
        }

        // Special 3D stage gestures
        return when {
            low.contains("หมุนโชว์") || low.contains("หมุนตัว") || low.contains("โชว์ตัว") || low == "spin" ->
                LocalIntent.ControlAvatar("gesture", "spin", "หมุนโชว์ตัว 360 องศาให้ชมเลยครับ")
            low.contains("ชาร์จพลัง") || low.contains("เบ่งพลัง") || low.contains("ปล่อยพลัง") || low == "power up" ->
                LocalIntent.ControlAvatar("gesture", "powerup", "กำลังชาร์จพลัง Arc Reactor เต็มพิกัดครับ")
            low.contains("โบกมือ") || low == "ทักทายหน่อย" || low == "wave" ->
                LocalIntent.ControlAvatar("gesture", "wave", "สวัสดีครับ ยินดีรับใช้เสมอครับ")
            low.contains("พยักหน้า") || low == "nod" ->
                LocalIntent.ControlAvatar("gesture", "nod", "รับทราบครับผม")
            low.contains("สแกนเรดาร์") || low.contains("สแกนรอบ") || low.contains("สแกนพื้นที่") || low == "radar scan" ->
                LocalIntent.ControlAvatar("gesture", "scan", "กำลังสแกนเรดาร์รอบพื้นที่ครับ")
            low.contains("เข้ามาใกล้") || low.contains("เอียงหัว") ->
                LocalIntent.ControlAvatar("gesture", "curious", "ขยับเข้ามาใกล้ขึ้นแล้วครับ")
            else -> null
        }
    }
}
