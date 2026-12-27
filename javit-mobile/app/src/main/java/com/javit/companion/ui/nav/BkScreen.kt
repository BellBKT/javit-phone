package com.javit.companion.ui.nav

/**
 * Portrait-first screen destinations for BK Phone Main.
 * Mirrors esp32s31's ActiveScreen enum with voice-friendly room/query filters.
 * Post-MVP slots (Routines, Cctv, MusicEq) can be added here without changing the action bus.
 */
sealed interface BkScreen {
    data object Home : BkScreen
    data class SmartHome(val filterRoom: String? = null) : BkScreen
    data class Memory(val query: String? = null) : BkScreen
    data object Tasks : BkScreen
    data class Apps(val query: String? = null) : BkScreen
    data object Chat : BkScreen
    data object System : BkScreen
    data object NightStand : BkScreen
}

fun BkScreen.id(): String = when (this) {
    BkScreen.Home -> "home"
    is BkScreen.SmartHome -> "smart_home"
    is BkScreen.Memory -> "memory"
    BkScreen.Tasks -> "tasks"
    is BkScreen.Apps -> "apps"
    BkScreen.Chat -> "chat"
    BkScreen.System -> "system"
    BkScreen.NightStand -> "night_stand"
}

fun BkScreen.titleTh(): String = when (this) {
    BkScreen.Home -> "BK"
    is BkScreen.SmartHome -> "สวิตช์ไฟ (Tuya)"
    is BkScreen.Memory -> "ความจำ"
    BkScreen.Tasks -> "งานและการเตือน"
    is BkScreen.Apps -> "แอปทั้งหมด"
    BkScreen.Chat -> "แชท"
    BkScreen.System -> "ตั้งค่าระบบ"
    BkScreen.NightStand -> "โหมดนาฬิกากลางคืน"
}

object BkScreenParser {
    val supportedNames = listOf("home", "smart_home", "memory", "tasks", "apps", "chat", "system", "night_stand")

    private val asciiWordRegex = Regex("[a-z0-9]+")

    fun parse(raw: String, filter: String? = null): BkScreen? {
        val trimmed = raw.trim().lowercase()
        if (trimmed.isEmpty()) return null
        val cleanFilter = filter?.trim()?.ifEmpty { null }

        // Split ASCII words BEFORE stripping separators so short tokens ("ac", "app", "main", "bk")
        // never falsely match substrings inside unrelated words like "spaceship" or "account".
        val words = asciiWordRegex.findAll(trimmed).map { it.value }.toSet()
        val compact = trimmed.replace(Regex("[\\s_\\-]+"), "")
        // Scrub Thai words containing "ไฟ" ("ไฟล์", "โปรไฟล์") so they never trigger SmartHome.
        val thaiScrubbed = compact.replace("โปรไฟล์", "").replace("ไฟล์", "")

        return when {
            hasExactWord(words, "smarthome", "tuya", "smartlife", "switch", "switches", "light", "lights", "ac") ||
                hasCompactExact(compact, "smarthome", "smartlife") ||
                hasThaiPhrase(
                    thaiScrubbed,
                    "สวิตช์", "สวิช", "สวิทช์", "ไฟ", "แอร์", "เครื่องปรับอากาศ",
                    "ปลั๊ก", "รีโมต", "รีโมท", "สมาร์ทโฮม", "ทูย่า", "อุปกรณ์บ้าน"
                ) -> BkScreen.SmartHome(cleanFilter)

            hasExactWord(words, "task", "tasks", "reminder", "reminders", "timer", "timers", "todo", "alarm") ||
                hasThaiPhrase(
                    thaiScrubbed,
                    "งาน", "เตือน", "แจ้งเตือน", "จับเวลา", "นัดหมาย", "นาฬิกาปลุก"
                ) -> BkScreen.Tasks

            hasExactWord(words, "memory", "memories", "ltm") ||
                hasThaiPhrase(thaiScrubbed, "ความจำ", "บันทึกความจำ", "โน้ต") -> BkScreen.Memory(cleanFilter)

            hasExactWord(words, "app", "apps", "drawer", "launcher") ||
                hasThaiPhrase(thaiScrubbed, "แอป", "แอพ") -> BkScreen.Apps(cleanFilter)

            hasExactWord(words, "chat", "history", "message", "messages") ||
                hasThaiPhrase(thaiScrubbed, "แชท", "สนทนา", "ประวัติ", "ข้อความ") -> BkScreen.Chat

            hasExactWord(words, "system", "setting", "settings", "config", "board", "satellite") ||
                hasThaiPhrase(thaiScrubbed, "ตั้งค่า", "ระบบ", "บอร์ด") -> BkScreen.System

            hasExactWord(words, "night", "nightstand", "clock", "sleep") ||
                hasCompactExact(compact, "nightstand") ||
                hasThaiPhrase(thaiScrubbed, "กลางคืน", "นาฬิกาตั้งโต๊ะ", "โหมดนอน") -> BkScreen.NightStand

            hasExactWord(words, "home", "main", "bk") ||
                hasThaiPhrase(thaiScrubbed, "หน้าแรก", "หน้าหลัก", "โฮม") -> BkScreen.Home

            else -> null
        }
    }

    private fun hasExactWord(words: Set<String>, vararg targets: String): Boolean =
        targets.any { it in words }

    private fun hasCompactExact(compact: String, vararg targets: String): Boolean =
        targets.any { compact == it || compact.contains(it) }

    private fun hasThaiPhrase(text: String, vararg phrases: String): Boolean =
        phrases.any { text.contains(it) }
}
