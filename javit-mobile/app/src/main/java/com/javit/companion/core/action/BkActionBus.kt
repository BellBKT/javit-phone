package com.javit.companion.core.action

import com.javit.companion.core.agent.Tool
import com.javit.companion.ui.nav.BkScreen
import com.javit.companion.ui.nav.BkScreenParser
import com.javit.companion.ui.nav.id
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Unified Action Bus mirroring esp32s31's AgentTools:
 * Both Portrait UI taps and Gemini voice/text tool calls dispatch through this single channel
 * so screen state and domain actions always stay in sync.
 */
class BkActionBus {
    private val _screen = MutableStateFlow<BkScreen>(BkScreen.Home)
    val screen: StateFlow<BkScreen> = _screen.asStateFlow()

    /** True only when the current non-Home screen was opened automatically by an AI tool call (enables gentle auto-return to Home). */
    private val _openedByAi = MutableStateFlow(false)
    val openedByAi: StateFlow<Boolean> = _openedByAi.asStateFlow()

    fun openScreen(target: BkScreen, byAi: Boolean = false) {
        _openedByAi.value = byAi && target != BkScreen.Home && target != BkScreen.NightStand
        _screen.value = target
    }

    fun goHome() {
        _openedByAi.value = false
        _screen.value = BkScreen.Home
    }

    fun openScreenTool(): Tool = Tool(
        name = "open_screen",
        description = "Open one of BK's built-in portrait screens on the phone ONLY when the user explicitly asks to open or view that screen " +
            "(e.g. 'เปิดหน้าไฟบ้าน', 'ขอดูหน้าความจำ', 'เปิดหน้าตั้งค่า'). " +
            "IMPORTANT: Do NOT call open_screen('smart_home') when the user only asks to turn lights/AC on or off — use smart_home tool alone and stay on the 3D robot home screen!",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "screen":{"type":"string","description":"Target screen: smart_home, memory, tasks, apps, chat, system, or home (Thai aliases like สวิตช์ไฟ, ความจำ, งาน, ตั้งค่า also accepted)."},
                "filter":{"type":"string","description":"Optional room name or search query, e.g. 'ห้องนอน' or 'ห้องนั่งเล่น'."}
              },
              "required":["screen"]
            }"""
        )
    ) { args ->
        val rawScreen = args.optString("screen")
        val filter = args.optString("filter").trim().ifEmpty { null }
        val target = BkScreenParser.parse(rawScreen, filter)
        if (target == null) {
            JSONObject()
                .put("error", "unknown screen: $rawScreen")
                .put("available", JSONArray(BkScreenParser.supportedNames))
        } else {
            openScreen(target, byAi = true)
            JSONObject().apply {
                put("opened", target.id())
                if (filter != null) put("filter", filter)
            }
        }
    }

    fun goHomeTool(): Tool = Tool(
        name = "go_home",
        description = "Return BK to the main home screen with the 3D BK avatar.",
        parameters = JSONObject("""{"type":"object","properties":{}}""")
    ) {
        goHome()
        JSONObject().put("opened", "home")
    }
}
