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

    @Test fun errorMessagesNeverLeakSecrets() {
        val http = ScriptedTuyaHttp(
            200 to """{"success":false,"code":1004,"msg":"sign invalid"}"""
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

    @Test fun irAcFallsBackToV1CommandsOn1106() {
        val http = ScriptedTuyaHttp(
            tokOk,
            200 to """{"success":false,"code":1106,"msg":"permission deny"}""",
            200 to """{"success":true,"result":true}"""
        )
        val client = TuyaCloudClient(http, clockMs = { 1700000000000L })
        val ac = SmartDevice(id = "ac1", name = "แอร์ห้องนอน", category = "infrared_ac", irHubId = "hub1", irCategoryId = 5)
        assertTrue(client.sendAc(creds, ac, temp = 24, mode = "cool", fan = "low"))
        assertTrue(http.requests[1].second.contains("/v2.0/infrareds/hub1/air-conditioners/ac1/scenes/command"))
        assertTrue(http.requests[2].second.contains("/v1.0/devices/ac1/commands"))
        assertTrue(http.requests[2].third.contains("\"PowerOn\""))
        assertTrue(http.requests[2].third.contains("\"T\""))
    }

    @Test fun importTuyaJsonSealsSecretsAndKeepsOnlyRoomHintsOnDisk() {
        val dir = Files.createTempDirectory("bk-tuya-import").toFile()
        try {
            val vault = MemorySecretStore()
            val settingsStore = BkSettingsStore(AtomicFileStore(File(dir, "settings.json")))
            val metaFile = File(dir, "tuya_meta.json")
            val controller = SmartHomeController(vault, settingsStore, AtomicFileStore(metaFile))

            val json = """
            {
              "cloud": { "region": "sg", "access_id": "real_id_1234", "access_secret": "REAL_SECRET_999" },
              "devices": [
                { "id": "bf_01", "name": "ไฟเพดาน", "room": "ห้องนั่งเล่น", "dp": "switch_1", "via": "cloud" }
              ]
            }
            """.trimIndent()

            val msg = controller.importTuyaJson(json)
            assertTrue(msg.contains("Keystore"))
            assertTrue(controller.configured())
            assertEquals("real_id_1234", vault.get("tuya_access_id"))
            assertEquals("REAL_SECRET_999", vault.get("tuya_access_secret"))
            assertTrue(metaFile.exists())
            val diskText = metaFile.readText(Charsets.UTF_8)
            assertTrue(diskText.contains("ห้องนั่งเล่น"))
            assertFalse(diskText.contains("REAL_SECRET_999"))
            assertFalse(diskText.contains("real_id_1234"))

            // Placeholder example file must not produce credentials
            val placeholder = TuyaConfigImport.parse("""{"cloud":{"region":"sg","access_id":"YOUR_TUYA_ACCESS_ID","access_secret":"YOUR_TUYA_ACCESS_SECRET"}}""")
            assertNull(placeholder.credentials)
            assertThrows(IllegalArgumentException::class.java) { TuyaConfigImport.parse("{not-json") }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun smartHomeToolListsAndSetsDeviceState() {
        val dir = Files.createTempDirectory("bk-tuya-tool").toFile()
        try {
            val vault = MemorySecretStore()
            val settingsStore = BkSettingsStore(AtomicFileStore(File(dir, "settings.json")))
            val http = ScriptedTuyaHttp(
                tokOk,
                200 to """{"success":true,"result":{"devices":[{"id":"d1","name":"ไฟเพดานหลัก","category":"kg","online":true,"status":[{"code":"switch_1","value":false}]}]}}""",
                200 to """{"success":true,"result":true}"""
            )
            val controller = SmartHomeController(vault, settingsStore, AtomicFileStore(File(dir, "meta.json")), TuyaCloudClient(http, { 1700000000000L }))
            controller.saveCredentials(creds.accessId, creds.accessSecret, creds.region)

            val listed = controller.smartHomeTool().run(JSONObject("""{"action":"list"}"""))
            assertEquals(1, listed.getJSONArray("devices").length())
            assertNotNull(controller.state.value.devices.firstOrNull())

            val setRes = controller.smartHomeTool().run(JSONObject("""{"action":"set","name":"ไฟเพดานหลัก","value":"เปิด"}"""))
            assertTrue(setRes.optBoolean("ok"))
            assertTrue(controller.state.value.devices.first().isOn(1))
        } finally {
            dir.deleteRecursively()
        }
    }
}
