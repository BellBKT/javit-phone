package com.javit.companion

import com.javit.companion.core.market.BkMarketClient
import com.javit.companion.core.market.MarketCandle
import com.javit.companion.core.market.MarketQuote
import com.javit.companion.core.settings.BkSettingsStore
import com.javit.companion.core.web.BkWebTools
import com.javit.companion.storage.AtomicFileStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BkV28FeaturesTest {

    @Test
    fun settingsStorePersistsSichonSouthernThaiPersona() {
        val dir = Files.createTempDirectory("bk-sichon").toFile()
        try {
            val store = BkSettingsStore(AtomicFileStore(File(dir, "settings.json")))
            val updated = store.update { it.copy(personaStyle = "sichon_south") }
            assertEquals("sichon_south", updated.personaStyle)
            assertEquals("sichon_south", store.load().personaStyle)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun holidayGoldFallbackTrimsRecentCandlesAndKeepsLiveMeta() {
        val primaryEmpty = MarketQuote(
            symbol = "GC=F",
            label = "GOLD",
            price = 3588.9,
            changePct = -0.39,
            currency = "USD",
            prevClose = 3603.1,
            candles = emptyList()
        )
        val raw1mo = (1..100).map { i ->
            MarketCandle(ts = 1_700_000_000L + i * 3600L, open = 3500.0 + i, high = 3510.0 + i, low = 3495.0 + i, close = 3505.0 + i)
        }
        val fallback = MarketQuote(
            symbol = "GC=F",
            label = "GOLD",
            price = 3588.9,
            changePct = -2.1,
            currency = "USD",
            prevClose = 3665.8,
            candles = raw1mo,
            rangeLabel = "1M · 1H"
        )
        val merged = BkMarketClient.trimToRecentCandles(fallback, 48, primaryEmpty)
        assertEquals(48, merged.candles.size)
        assertEquals(3588.9, merged.price, 0.001)
        assertEquals(3603.1, merged.prevClose, 0.001)
        assertEquals(-0.39, merged.changePct, 0.001)
        assertEquals(raw1mo.last().ts, merged.candles.last().ts)
    }

    @Test
    fun extractsBangchakThaiAndEnglishOilPrices() {
        val thaiJson = JSONObject().put(
            "prices",
            JSONArray()
                .put(JSONObject().put("name", "ดีเซล B20").put("price_now", 32.20))
                .put(JSONObject().put("name", "ไฮดีเซล S").put("price_now", 38.64))
                .put(JSONObject().put("name", "ไฮ พรีเมียม ดีเซล พลัส").put("price_now", 49.05))
                .put(JSONObject().put("name", "แก๊สโซฮอล์ 91 S EVO").put("price_now", 37.82))
                .put(JSONObject().put("name", "แก๊สโซฮอล์ 95 S EVO").put("price_now", 38.19))
        )
        assertEquals(38.19, BkWebTools.extractGasohol95Price(thaiJson), 0.001)
        assertEquals(38.64, BkWebTools.extractDieselPrice(thaiJson), 0.001)

        val enJson = JSONObject().put(
            "prices",
            JSONArray()
                .put(JSONObject().put("name", "Gasohol 95 S EVO").put("price_now", 35.95))
                .put(JSONObject().put("name", "Hi Diesel S").put("price_now", 32.94))
        )
        assertEquals(35.95, BkWebTools.extractGasohol95Price(enJson), 0.001)
        assertEquals(32.94, BkWebTools.extractDieselPrice(enJson), 0.001)
    }

    @Test
    fun resolvesThaiAndEnglishChartVoiceQueries() {
        assertEquals("GC=F", BkWebTools.resolveChartSymbol("ทองคำ"))
        assertEquals("GC=F", BkWebTools.resolveChartSymbol("ทองคำต่างประเทศ"))
        assertEquals("GC=F", BkWebTools.resolveChartSymbol("XAU/USD"))
        assertEquals("BTC-USD", BkWebTools.resolveChartSymbol("บิตคอยน์"))
        assertEquals("NVDA", BkWebTools.resolveChartSymbol("หุ้นอินวิเดีย"))
        assertEquals("TSLA", BkWebTools.resolveChartSymbol("เทสลา"))
        assertEquals("PTT.BK", BkWebTools.resolveChartSymbol("ปตท"))
        assertEquals("^SET.BK", BkWebTools.resolveChartSymbol("หุ้นไทย"))
    }
}
