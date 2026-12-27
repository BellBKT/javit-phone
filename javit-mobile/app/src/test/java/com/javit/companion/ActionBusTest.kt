package com.javit.companion

import com.javit.companion.core.action.BkActionBus
import com.javit.companion.ui.nav.BkScreen
import com.javit.companion.ui.nav.BkScreenParser
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionBusTest {
    @Test fun parsesThaiAndEnglishScreenAliases() {
        assertEquals(BkScreen.SmartHome("ห้องนอน"), BkScreenParser.parse("สวิตช์ไฟ", "ห้องนอน"))
        assertEquals(BkScreen.SmartHome(null), BkScreenParser.parse("หน้าสวิชไฟ tuya"))
        assertEquals(BkScreen.SmartHome(null), BkScreenParser.parse("เครื่องปรับอากาศ"))
        assertEquals(BkScreen.SmartHome(null), BkScreenParser.parse("tuya"))
        assertEquals(BkScreen.SmartHome(null), BkScreenParser.parse("smart_home"))
        assertEquals(BkScreen.SmartHome(null), BkScreenParser.parse("ac"))
        assertEquals(BkScreen.Memory("กาแฟ"), BkScreenParser.parse("ความจำ", "กาแฟ"))
        assertEquals(BkScreen.Tasks, BkScreenParser.parse("งาน"))
        assertEquals(BkScreen.Tasks, BkScreenParser.parse("เตือนความจำ"))
        assertEquals(BkScreen.Apps("line"), BkScreenParser.parse("แอป", "line"))
        assertEquals(BkScreen.Chat, BkScreenParser.parse("แชท"))
        assertEquals(BkScreen.Chat, BkScreenParser.parse("ข้อความ"))
        assertEquals(BkScreen.System, BkScreenParser.parse("ตั้งค่า"))
        assertEquals(BkScreen.Home, BkScreenParser.parse("หน้าแรก"))
    }

    @Test fun rejectsUnrelatedWordsWithoutSubstringFalsePositives() {
        listOf(
            "spaceship", "back", "account", "action", "highlight", "flight",
            "apple", "mapping", "domain", "ไฟล์", "โปรไฟล์", "จำเป็น", "ประจำ", "   "
        ).forEach { bad ->
            assertNull("Expected null for '$bad'", BkScreenParser.parse(bad))
        }
    }

    @Test fun openScreenToolUpdatesReactiveState() {
        val bus = BkActionBus()
        assertEquals(BkScreen.Home, bus.screen.value)

        val res = bus.openScreenTool().run(
            JSONObject("""{"screen":"สวิตช์ไฟ Tuya","filter":"ห้องนั่งเล่น"}""")
        )
        assertEquals("smart_home", res.getString("opened"))
        assertEquals("ห้องนั่งเล่น", res.getString("filter"))
        assertEquals(BkScreen.SmartHome("ห้องนั่งเล่น"), bus.screen.value)

        val err = bus.openScreenTool().run(JSONObject("""{"screen":"spaceship"}"""))
        assertTrue(err.has("error"))
        assertTrue(err.getJSONArray("available").length() >= 7)
        // Failed navigation must not overwrite current screen
        assertEquals(BkScreen.SmartHome("ห้องนั่งเล่น"), bus.screen.value)

        val homeRes = bus.goHomeTool().run(JSONObject())
        assertEquals("home", homeRes.getString("opened"))
        assertEquals(BkScreen.Home, bus.screen.value)
    }
}
