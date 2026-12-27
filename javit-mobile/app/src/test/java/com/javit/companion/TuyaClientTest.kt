package com.javit.companion

import com.javit.companion.core.settings.BkSettingsStore
import com.javit.companion.security.SecretStore
import com.javit.companion.smarthome.SmartDevice
import com.javit.companion.smarthome.SmartHomeController
import com.javit.companion.smarthome.SmartHomeHttp
import com.javit.companion.smarthome.TuyaCloudClient
import com.javit.companion.smarthome.TuyaConfigImport
import com.javit.companion.smarthome.TuyaCredentials
import com.javit.companion.smarthome.TuyaException
import com.javit.companion.storage.AtomicFileStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

private class MemorySecretStore : SecretStore {
    val map = LinkedHashMap<String, String>()
    override fun put(name: String, value: String) {
        if (value.isEmpty()) map.remove(name) else map[name] = value
    }
    override fun get(name: String): String? = map[name]
}

private class ScriptedTuyaHttp(vararg responses: Pair<Int, String>) : SmartHomeHttp {
    private val queue = responses.toMutableList()
    val requests = mutableListOf<Triple<String, String, String>>() // method, url, body
    override fun request(method: String, url: String, headers: Map<String, String>, body: String): Pair<Int, String> {
        requests += Triple(method, url, body)
        return if (queue.size > 1) queue.removeAt(0) else queue[0]
    }
}

class TuyaClientTest {
    private val creds = TuyaCredentials("cid1234567", "SUPER_SECRET_NEVER_LEAK", "sg")
    private val tokOk = 200 to """{"success":true,"result":{"access_token":"TOK_SECRET_1","expire_time":7200}}"""
    private val tokOk2 = 200 to """{"success":true,"result":{"access_token":"TOK_SECRET_2","expire_time":7200}}"""

    @Test fun tokenFetchAndAutoRetryOn1010() {
        val http = ScriptedTuyaHttp(
            tokOk,
            200 to """{"success":false,"code":1010,"msg":"token invalid"}""",
            tokOk2,
            200 to """{"success":true,"result":{"devices":[{"id":"d1","name":"ไฟห้องนอน","category":"kg","online":true,"status":[{"code":"switch_1","value":true}]}]}}"""
        )
        val client = TuyaCloudClient(http, clockMs = { 1700000000000L })
        val list = client.listDevices(creds)
        assertEquals(1, list.size)
        assertEquals("ไฟห้องนอน", list[0].name)
        assertEquals("ห้องนอน", list[0].room)
        assertTrue(list[0].isOn(1))
        assertEquals(4, http.requests.size)
    }

    @Test fun errorMessagesScrubSecretsAndTokens() {
        val http = ScriptedTuyaHttp(
            200 to """{"success":false,"code":1004,"msg":"bad secret SUPER_SECRET_NEVER_LEAK"}"""
        )
        val client = TuyaCloudClient(http, clockMs = { 1700000000000L })
        val err = assertThrows(TuyaException::class.java) { client.listDevices(creds) }
        assertEquals(1004, err.apiCode)
        assertFalse(err.message!!.contains(creds.accessSecret))
        assertFalse(err.message!!.contains("TOK_SECRET"))
    }

    @Test fun listFallsBackToV1DevicesAndEnrichesIrHub() {
        val http = ScriptedTuyaHttp(
            tokOk,
            200 to """{"success":true,"result":{"devices":[]}}""",
            200 to """{"success":true,"result":[
                {"id":"hub1","name":"IR ห้องนอน","category":"wnykq","online":true,"status":[]},
                {"id":"ac1","name":"แอร์ห้องนอน","category":"infrared_ac","online":true,"status":[]}
            ]}""",
            200 to """{"success":true,"result":[{"remote_id":"ac1","brand_name":"Daikin","category_id":5}]}""",
            200 to """{"success":true,"result":{"power":"1","mode":"0","temp":"25","wind":"1"}}"""
        )
        val client = TuyaCloudClient(http, clockMs = { 1700000000000L })
        val list = client.listDevices(creds)
        assertEquals(2, list.size)
        val ac = list.first { it.id == "ac1" }
        assertEquals("hub1", ac.irHubId)
        assertEquals("Daikin", ac.brand)
        assertTrue(ac.hasAcState)
        assertEquals(25, ac.acTemp)
        assertEquals(1, ac.acPower)
    }

    @Test fun irAcFallsBackToV1CommandsOn1106AndCoercesFanMode() {
        val http = ScriptedTuyaHttp(
            tokOk,
            200 to """{"success":false,"code":1106,"msg":"permission deny"}""",
            200 to """{"success":true,"result":true}"""
        )
        val client = TuyaCloudClient(http, clockMs = { 1700000000000L })
        // AC currently in fan mode (3); setting temp without explicit mode must coerce to cool (0)
        val ac = SmartDevice(
            id = "ac1", name = "แอร์ห้องนอน", category = "infrared_ac",
            irHubId = "hub1", irCategoryId = 5, hasAcState = true, acPower = 1, acMode = 3, acTemp = 25
        )
        assertTrue(client.sendAc(creds, ac, temp = 24))
        assertTrue(http.requests[1].second.contains("/v2.0/infrareds/hub1/air-conditioners/ac1/scenes/command"))
        assertTrue(http.requests[2].second.contains("/v1.0/devices/ac1/commands"))
        assertTrue(http.requests[2].third.contains("\"PowerOn\""))
        assertTrue(http.requests[2].third.contains("\"M\""))
        assertTrue(http.requests[2].third.contains("\"T\""))
    }

    @Test fun importTuyaJsonHandlesBomUppercaseRegionAndSealsSecrets() {
        val dir = Files.createTempDirectory("bk-tuya-import").toFile()
        try {
            val vault = MemorySecretStore()
            val settingsStore = BkSettingsStore(AtomicFileStore(File(dir, "settings.json")))
            val metaFile = File(dir, "tuya_meta.json")
            val controller = SmartHomeController(vault, settingsStore, AtomicFileStore(metaFile))

            val jsonWithBom = "\uFEFF" + """
            {
              "cloud": { "region": "SG", "access_id": "real_id_1234", "access_secret": "REAL_SECRET_999" },
              "devices": [
                { "id": "bf_01", "name": "ไฟเพดาน", "room": "ห้องนั่งเล่น", "dp": "switch_1", "via": "cloud" }
              ]
            }
            """.trimIndent()

            val msg = controller.importTuyaJson(jsonWithBom)
            assertTrue(msg.contains("Keystore"))
            assertTrue(controller.configured())
            assertEquals("sg", settingsStore.load().tuyaRegion)
            assertEquals("real_id_1234", vault.get("tuya_access_id"))
            assertEquals("REAL_SECRET_999", vault.get("tuya_access_secret"))
            assertTrue(metaFile.exists())
            val diskText = metaFile.readText(Charsets.UTF_8)
            assertTrue(diskText.contains("ห้องนั่งเล่น"))
            assertFalse(diskText.contains("REAL_SECRET_999"))
            assertFalse(diskText.contains("real_id_1234"))

            // Placeholder example file (any casing) must not produce credentials and throws on import
            val placeholderJson = """{"cloud":{"region":"sg","access_id":"your_tuya_access_id","access_secret":"YOUR_TUYA_ACCESS_SECRET"}}"""
            assertNull(TuyaConfigImport.parse(placeholderJson).credentials)
            assertThrows(IllegalArgumentException::class.java) { controller.importTuyaJson(placeholderJson) }
            assertThrows(IllegalArgumentException::class.java) { TuyaConfigImport.parse("{not-json") }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun smartHomeToolUpdatesAllChannelsBrightnessAndRejectsBadAcValue() {
        val dir = Files.createTempDirectory("bk-tuya-tool").toFile()
        try {
            val vault = MemorySecretStore()
            val settingsStore = BkSettingsStore(AtomicFileStore(File(dir, "settings.json")))
            val http = ScriptedTuyaHttp(
                tokOk,
                200 to """{"success":true,"result":{"devices":[
                    {"id":"d1","name":"ไฟเพดานหลัก","category":"kg","online":true,"status":[{"code":"switch_1","value":false},{"code":"switch_2","value":false}]},
                    {"id":"b1","name":"หลอดไฟโต๊ะ","category":"dj","online":true,"status":[{"code":"switch_led","value":false},{"code":"bright_value_v2","value":100}]},
                    {"id":"ac1","name":"แอร์ห้องนอน","category":"infrared_ac","online":true,"status":[]}
                ]}}""",
                200 to """{"success":true,"result":true}""",
                200 to """{"success":true,"result":true}"""
            )
            val controller = SmartHomeController(vault, settingsStore, AtomicFileStore(File(dir, "meta.json")), TuyaCloudClient(http, { 1700000000000L }))
            controller.saveCredentials(creds.accessId, creds.accessSecret, creds.region)

            val listed = controller.smartHomeTool().run(JSONObject("""{"action":"list"}"""))
            assertEquals(3, listed.getJSONArray("devices").length())
            assertNotNull(controller.state.value.devices.firstOrNull())

            // channel=0 turns ON all channels and updates local UI state for both channels
            val setAll = controller.smartHomeTool().run(JSONObject("""{"action":"set","name":"ไฟเพดานหลัก","value":"เปิด","channel":0}"""))
            assertTrue(setAll.optBoolean("ok"))
            val sw = controller.state.value.devices.first { it.id == "d1" }
            assertTrue(sw.isOn(1))
            assertTrue(sw.isOn(2))

            // brightness updates local UI state immediately
            val setBright = controller.smartHomeTool().run(JSONObject("""{"action":"set","name":"หลอดไฟโต๊ะ","brightness":80}"""))
            assertTrue(setBright.optBoolean("ok"))
            val bulb = controller.state.value.devices.first { it.id == "b1" }
            assertTrue(bulb.isOn(1))
            assertEquals(80, bulb.brightnessPct())

            // invalid value on AC must return error instead of silently turning AC ON
            val badAc = controller.smartHomeTool().run(JSONObject("""{"action":"set","name":"แอร์ห้องนอน","value":"banana"}"""))
            assertTrue(badAc.has("error"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun customChannelNamesPersistAndResolveInSmartHomeTool() {
        val dir = Files.createTempDirectory("bk-tuya-chnames").toFile()
        try {
            val vault = MemorySecretStore()
            val settingsStore = BkSettingsStore(AtomicFileStore(File(dir, "settings.json")))
            val metaStore = AtomicFileStore(File(dir, "meta.json"))
            val http = ScriptedTuyaHttp(
                tokOk,
                200 to """{"success":true,"result":{"devices":[
                    {"id":"d1","name":"สวิตช์3ช่อง","category":"kg","online":true,"status":[
                        {"code":"switch_1","value":false},
                        {"code":"switch_2","value":false},
                        {"code":"switch_3","value":false}
                    ]}
                ]}}""",
                200 to """{"success":true,"result":true}"""
            )
            val controller = SmartHomeController(vault, settingsStore, metaStore, TuyaCloudClient(http, { 1700000000000L }))
            controller.saveCredentials(creds.accessId, creds.accessSecret, creds.region)
            controller.refreshBlocking()

            controller.setChannelNames("d1", mapOf(1 to "ไฟหน้าบ้าน", 2 to "ไฟห้องนั่งเล่น"))
            val dev = controller.state.value.devices.first { it.id == "d1" }
            assertEquals("ไฟหน้าบ้าน", dev.channelLabel(1))
            assertEquals("ไฟห้องนั่งเล่น", dev.channelLabel(2))
            assertEquals("ช่อง 3", dev.channelLabel(3))

            // SmartHome tool resolves custom channel name directly to channel 2
            val res = controller.smartHomeTool().run(JSONObject("""{"action":"set","name":"ไฟห้องนั่งเล่น","value":"เปิด"}"""))
            assertTrue(res.optBoolean("ok"))
            assertEquals(2, res.optInt("channel"))
            assertEquals("ไฟห้องนั่งเล่น", res.optString("channel_name"))
            assertTrue(http.requests.last().third.contains("\"switch_2\""))
            assertTrue(controller.state.value.devices.first { it.id == "d1" }.isOn(2))

            // Reloading controller from disk preserves custom channel names
            val http2 = ScriptedTuyaHttp(
                tokOk,
                200 to """{"success":true,"result":{"devices":[
                    {"id":"d1","name":"สวิตช์3ช่อง","category":"kg","online":true,"status":[
                        {"code":"switch_1","value":false},
                        {"code":"switch_2","value":true},
                        {"code":"switch_3","value":false}
                    ]}
                ]}}"""
            )
            val reloaded = SmartHomeController(vault, settingsStore, metaStore, TuyaCloudClient(http2, { 1700000000000L }))
            val list2 = reloaded.refreshBlocking()
            assertEquals("ไฟหน้าบ้าน", list2[0].channelLabel(1))
            assertEquals("ไฟห้องนั่งเล่น", list2[0].channelLabel(2))
        } finally {
            dir.deleteRecursively()
        }
    }
}
