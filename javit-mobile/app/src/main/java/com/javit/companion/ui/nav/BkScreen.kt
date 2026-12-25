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
}

fun BkScreen.id(): String = when (this) {
    BkScreen.Home -> "home"
    is BkScreen.SmartHome -> "smart_home"
    is BkScreen.Memory -> "memory"
    BkScreen.Tasks -> "tasks"
    is BkScreen.Apps -> "apps"
    BkScreen.Chat -> "chat"
    BkScreen.System -> "system"
}

fun BkScreen.titleTh(): String = when (this) {
    BkScreen.Home -> "BK"
    is BkScreen.SmartHome -> "สวิตช์ไฟ (Tuya)"
    is BkScreen.Memory -> "ความจำ"
    BkScreen.Tasks -> "งานและการเตือน"
    is BkScreen.Apps -> "แอปทั้งหมด"
    BkScreen.Chat -> "แชท"
    BkScreen.System -> "ตั้งค่าระบบ"
}

object BkScreenParser {
    val supportedNames = listOf("home", "smart_home", "memory", "tasks", "apps", "chat", "system")

    fun parse(raw: String, filter: String? = null): BkScreen? {
        val norm = raw.trim().lowercase().replace(Regex("[\\s_\\-]+"), "")
        if (norm.isEmpty()) return null
        val cleanFilter = filter?.trim()?.ifEmpty { null }

        return when {
            matchesAny(
                norm,
                "smarthome", "tuya", "smartlife", "switch", "switches", "light", "lights", "ac",
                "สวิตช์", "สวิช", "สวิทช์", "ไฟ", "แอร์", "สมาร์ทโฮม", "ทูย่า", "อุปกรณ์บ้าน"
            ) -> BkScreen.SmartHome(cleanFilter)

            matchesAny(
                norm,
                "task", "tasks", "reminder", "reminders", "timer", "timers", "todo",
                "งาน", "เตือน", "แจ้งเตือน", "จับเวลา", "นัดหมาย"
            ) -> BkScreen.Tasks

            matchesAny(
                norm,
                "memory", "memories", "ltm", "ความจำ", "จำ"
            ) -> BkScreen.Memory(cleanFilter)

            matchesAny(
                norm,
                "app", "apps", "drawer", "launcher", "แอป", "แอพ"
            ) -> BkScreen.Apps(cleanFilter)

            matchesAny(
                norm,
                "chat", "history", "message", "messages", "แชท", "สนทนา", "ประวัติ"
            ) -> BkScreen.Chat

            matchesAny(
                norm,
                "system", "setting", "settings", "config", "board", "satellite",
                "ตั้งค่า", "ระบบ", "บอร์ด"
            ) -> BkScreen.System

            matchesAny(
                norm,
                "home", "main", "bk", "หน้าแรก", "หน้าหลัก", "โฮม"
            ) -> BkScreen.Home

            else -> null
        }
    }

    private fun matchesAny(norm: String, vararg tokens: String): Boolean {
        return tokens.any { tok -> norm == tok || (tok.length >= 2 && norm.contains(tok)) }
    }
}
