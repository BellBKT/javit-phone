package com.javit.companion

import com.javit.companion.core.web.BkWebTools
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class BkV28FeaturesTest {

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
