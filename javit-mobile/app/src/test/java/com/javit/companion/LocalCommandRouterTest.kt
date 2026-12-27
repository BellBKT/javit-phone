package com.javit.companion

import com.javit.companion.core.action.LocalCommandRouter
import com.javit.companion.core.action.LocalIntent
import com.javit.companion.smarthome.SmartDevice
import com.javit.companion.ui.nav.BkScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalCommandRouterTest {
    private val sampleDevices = listOf(
        SmartDevice(
            id = "sw1",
            name = "สวิตช์ห้องนั่งเล่น",
            category = "kg",
            room = "ห้องนั่งเล่น",
            online = true,
            state = mapOf("switch_1" to false, "switch_2" to true, "switch_3" to false),
            channelNames = mapOf(1 to "ไฟหน้าบ้าน", 2 to "ไฟกลางห้อง", 3 to "ไฟระเบียง")
        ),
        SmartDevice(
            id = "sw2",
            name = "ไฟหัวเตียง",
            category = "kg",
            room = "ห้องนอน",
            online = true,
            state = mapOf("switch_1" to false)
        )
    )

    @Test fun routesScreenSummoningInstantly() {
        val r1 = LocalCommandRouter.route("เปิดหน้าสวิตช์ไฟ Tuya")
        assertTrue(r1 is LocalIntent.OpenScreen)
        assertEquals(BkScreen.SmartHome(null), (r1 as LocalIntent.OpenScreen).screen)

        val r2 = LocalCommandRouter.route("เปิดหน้าไฟห้องนอน")
        assertEquals(BkScreen.SmartHome("ห้องนอน"), (r2 as LocalIntent.OpenScreen).screen)

        val r3 = LocalCommandRouter.route("กลับหน้าแรก")
        assertEquals(BkScreen.Home, (r3 as LocalIntent.OpenScreen).screen)
    }

    @Test fun routesDirectChannelAndNamedSwitchControl() {
        val ch = LocalCommandRouter.route("เปิดช่องที่ 2", sampleDevices)
        assertTrue(ch is LocalIntent.ToggleSwitch)
        val ts = ch as LocalIntent.ToggleSwitch
        assertEquals("sw1", ts.deviceId)
        assertEquals(2, ts.channel)
        assertTrue(ts.on)
        assertTrue(ts.replyTh.contains("ไฟกลางห้อง"))

        val customCh = LocalCommandRouter.route("เปิดไฟหน้าบ้าน", sampleDevices)
        assertTrue(customCh is LocalIntent.ToggleSwitch)
        val cts = customCh as LocalIntent.ToggleSwitch
        assertEquals("sw1", cts.deviceId)
        assertEquals(1, cts.channel)
        assertTrue(cts.on)
        assertEquals("เปิดไฟหน้าบ้าน แล้วครับ", cts.replyTh)

        val named = LocalCommandRouter.route("ปิดไฟหัวเตียง", sampleDevices)
        assertTrue(named is LocalIntent.ToggleSwitch)
        assertEquals("sw2", (named as LocalIntent.ToggleSwitch).deviceId)
        assertEquals(false, named.on)

        val allOff = LocalCommandRouter.route("ปิดไฟทั้งหมด", sampleDevices)
        assertEquals(LocalIntent.SwitchAll(false, "ปิดไฟทั้งหมดแล้วครับ"), allOff)
    }

    @Test fun routesClockBatteryAndAppLaunch() {
        assertEquals(LocalIntent.TellTime, LocalCommandRouter.route("ตอนนี้กี่โมงแล้ว"))
        assertEquals(LocalIntent.TellDate, LocalCommandRouter.route("วันนี้วันที่เท่าไหร่"))
        assertEquals(LocalIntent.TellBattery, LocalCommandRouter.route("แบตเหลือกี่เปอร์เซ็นต์"))

        val app = LocalCommandRouter.route("เปิดแอป YouTube")
        assertEquals(LocalIntent.OpenAppQuery("YouTube"), app)
    }

    @Test fun routesAvatarSwitchAndSpecialGesturesInstantly() {
        val swGundam = LocalCommandRouter.route("เปลี่ยนเป็นกันดั้ม")
        assertTrue(swGundam is LocalIntent.ControlAvatar)
        assertEquals("switch", (swGundam as LocalIntent.ControlAvatar).action)
        assertEquals("gundam", swGundam.target)

        val swArcee = LocalCommandRouter.route("เปลี่ยนหุ่นเป็นอาร์ซี")
        assertEquals("arcee", (swArcee as LocalIntent.ControlAvatar).target)

        val swNext = LocalCommandRouter.route("สลับหุ่น")
        assertEquals("next", (swNext as LocalIntent.ControlAvatar).target)

        val gSpin = LocalCommandRouter.route("หมุนโชว์ตัวหน่อย")
        assertEquals("gesture", (gSpin as LocalIntent.ControlAvatar).action)
        assertEquals("spin", gSpin.target)

        val gPower = LocalCommandRouter.route("ชาร์จพลัง")
        assertEquals("powerup", (gPower as LocalIntent.ControlAvatar).target)

        val gScan = LocalCommandRouter.route("สแกนเรดาร์รอบพื้นที่")
        assertEquals("scan", (gScan as LocalIntent.ControlAvatar).target)
    }

    @Test fun leavesCompoundAndConversationalQueriesForGemini() {
        assertNull(LocalCommandRouter.route("เปิดหน้าสวิตช์ไฟแล้วปิดไฟห้องนอน", sampleDevices))
        assertNull(LocalCommandRouter.route("วันนี้อากาศเป็นยังไงบ้าง", sampleDevices))
        assertNull(LocalCommandRouter.route("คำนวณ 1500 คูณ 12", sampleDevices))
    }
}
