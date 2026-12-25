package com.javit.companion

import com.javit.companion.core.log.BkEventLog
import com.javit.companion.core.web.BkWebTools
import com.javit.companion.core.web.WebHttp
import com.javit.companion.data.audio.JavitWakeListener
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WebToolsAndLogTest {
    @Test fun weatherOilGoldFxAndNewsParseRealFormats() {
        val http = WebHttp { url ->
            when {
                url.contains("api.open-meteo.com") -> 200 to """{
                    "current":{"temperature_2m":33.5,"apparent_temperature":37.2,"relative_humidity_2m":68,"wind_speed_10m":11.2,"precipitation":0.0,"weather_code":2,"time":"2026-12-25T19:00"},
                    "daily":{"time":["2026-12-25"],"weather_code":[2],"temperature_2m_max":[35.0],"temperature_2m_min":[25.0],"precipitation_probability_max":[20]}
                }"""
                url.contains("air-quality-api.open-meteo.com") -> 200 to """{"current":{"pm2_5":28.4,"us_aqi_pm2_5":85}}"""
                url.contains("oil-price.bangchak.co.th") -> 200 to """[{
                    "OilRemark2":"ราคามีผล ณ วันที่ 25 ธ.ค. 69 เวลา 05.00 น.",
                    "OilList":"[{\"OilName\":\"แก๊สโซฮอล์ 95 S EVO\",\"PriceToday\":35.85,\"PriceYesterday\":36.15,\"PriceTomorrow\":0}]"
                }]"""
                url.contains("OANDA%3AXAUUSD") -> 200 to """{"description":"Gold","close":3000.0,"change":1.2,"change_abs":35.0,"high":3010.0,"low":2960.0,"currency":"USD","current_session":"market"}"""
                url.contains("FX_IDC%3AUSDTHB") -> 200 to """{"description":"USD/THB","close":34.50,"change":0.1,"change_abs":0.03,"high":34.6,"low":34.4,"currency":"THB","current_session":"market"}"""
                url.contains("news.google.com/rss") -> 200 to """<rss><channel><item><title>ทองคำพุ่งทำสถิติใหม่ - ไทยรัฐ</title><pubDate>Fri, 25 Dec 2026 10:00:00 GMT</pubDate></item></channel></rss>"""
                else -> 404 to ""
            }
        }
        val tools = BkWebTools(http = http, googleSearchEnabledProvider = { false })

        val wx = tools.weatherTool().run(JSONObject("""{"location":"กรุงเทพ"}"""))
        assertEquals("กรุงเทพมหานคร", wx.getString("location"))
        assertEquals(33.5, wx.getJSONObject("now").getDouble("temp_c"), 0.01)
        assertEquals(28, wx.getInt("pm25"))

        val oil = tools.oilPriceTool().run(JSONObject())
        val firstOil = oil.getJSONArray("prices").getJSONObject(0)
        assertEquals("แก๊สโซฮอล์ 95 S EVO", firstOil.getString("name"))
        assertEquals(35.85, firstOil.getDouble("price_now"), 0.01)

        val gold = tools.marketQuoteTool().run(JSONObject("""{"symbols":"ทองคำ"}"""))
        assertTrue(gold.has("thai_gold_estimate"))
        assertTrue(gold.getJSONObject("thai_gold_estimate").getLong("bar_965_baht_per_baht_weight") > 40_000L)

        val fx = tools.currencyTool().run(JSONObject("""{"amount":100,"from":"USD","to":"THB"}"""))
        assertEquals(3450.0, fx.getDouble("converted"), 0.1)

        val news = tools.newsTool().run(JSONObject("""{"topic":"ทองคำ"}"""))
        val h0 = news.getJSONArray("headlines").getJSONObject(0)
        assertEquals("ทองคำพุ่งทำสถิติใหม่", h0.getString("title"))
        assertEquals("ไทยรัฐ", h0.getString("source"))

        // web_search falls back cleanly to Google News when Google Search Grounding is disabled/unavailable
        val search = tools.webSearchTool().run(JSONObject("""{"query":"ทองคำ"}"""))
        assertTrue(search.has("recent_news"))
    }

    @Test fun eventLogScrubsSecretsAndPersistsJsonl() {
        val dir = Files.createTempDirectory("bk-log").toFile()
        try {
            val file = File(dir, "bk_log.jsonl")
            val log = BkEventLog(file)
            log.info("GEMINI", "key=AIzaSyA123456789012345678901234567890 ok", 420L)
            log.error("TUYA", "access_secret=MY_TOP_SECRET_999 failed")

            val disk = file.readText(Charsets.UTF_8)
            assertFalse(disk.contains("AIzaSyA1234567890"))
            assertFalse(disk.contains("MY_TOP_SECRET_999"))
            assertTrue(disk.contains("[REDACTED"))

            val reloaded = BkEventLog(file)
            assertEquals(2, reloaded.entries.value.size)
            assertTrue(reloaded.exportText().contains("GEMINI"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun farFieldAgcBoostsQuietAudioAndProducesValidWavHeader() {
        val quiet = ShortArray(1600) { i -> ((i % 40) * 10 - 200).toShort() }
        val boosted = JavitWakeListener.applySoftwareAgc(quiet)
        val maxBoosted = boosted.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("Expected AGC to amplify quiet far-field voice, got $maxBoosted", maxBoosted >= 1500)

        val wav = JavitWakeListener.encodePcm16Wav(boosted, 16_000)
        assertEquals(44 + boosted.size * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
    }
}
