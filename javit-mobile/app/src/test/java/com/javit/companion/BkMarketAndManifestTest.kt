package com.javit.companion

import com.javit.companion.core.market.BkMarketClient
import com.javit.companion.core.market.MarketPriceAlert
import com.javit.companion.core.market.MarketQuote
import com.javit.companion.core.market.MarketSnapshot
import com.javit.companion.core.satellite.SatelliteBoardConfig
import com.javit.companion.core.satellite.SatelliteRemoteClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BkMarketAndManifestTest {

    @Test
    fun computesThaiGoldBar965RoundedTo50() {
        // 2650 USD/oz * 34.5 THB/USD * (15.244 / 31.1034768) * 0.965 = ~43,238.5 -> 43,250 THB
        val thb = BkMarketClient.computeThaiGoldBaht965(2650.0, 34.5)
        assertEquals(43250.0, thb, 0.01)
    }

    @Test
    fun evaluatesPriceAlertsWithCooldown() {
        val snap = MarketSnapshot(
            goldUsd = 2600.0,
            goldThbBaht = 42500.0,
            quotes = listOf(MarketQuote("NVDA", "NVDA", 145.0, 2.5))
        )
        val alerts = listOf(
            MarketPriceAlert("a1", "GOLD_THB", "below", 43000.0, enabled = true),
            MarketPriceAlert("a2", "NVDA", "above", 150.0, enabled = true)
        )
        val (fired, updated) = BkMarketClient.evaluateAlerts(snap, alerts, nowMs = 100_000L)
        assertEquals(1, fired.size)
        assertEquals("a1", fired[0].first.id)

        // Immediately evaluating again within 30m cooldown must NOT refire
        val (firedAgain, _) = BkMarketClient.evaluateAlerts(snap, updated, nowMs = 120_000L)
        assertTrue(firedAgain.isEmpty())
    }

    @Test
    fun manifestJsonOverridesTagVersionForEachBoard() {
        val releaseJson = JSONObject()
            .put("tag_name", "v2.3.1")
            .put(
                "assets",
                JSONArray()
                    .put(JSONObject().put("name", "BK-ES3C28P-Satellite-app.bin").put("browser_download_url", "https://example/es3c.bin"))
                    .put(JSONObject().put("name", "BK-S3-SuperMini-v0.5.5-factory.bin").put("browser_download_url", "https://example/mini.bin"))
            )
        val manifest = JSONObject()
            .put("apk", "2.3.1")
            .put("es3c28p", "2.3.0")
            .put("s3_supermini", "0.5.5")

        val es3c = SatelliteRemoteClient.parseGithubReleaseAssets(SatelliteBoardConfig.BOARD_ES3C28P, releaseJson, manifest)
        val mini = SatelliteRemoteClient.parseGithubReleaseAssets(SatelliteBoardConfig.BOARD_S3_MINI, releaseJson, manifest)
        assertNotNull(es3c)
        assertNotNull(mini)
        assertEquals("2.3.0", es3c!!.version)
        assertEquals("0.5.5", mini!!.version)
    }

    @Test
    fun parsesYahooOhlcCandlesAndAxisMetadata() {
        val raw = """
            {
              "chart": {
                "result": [{
                  "meta": {
                    "regularMarketPrice": 145.5,
                    "chartPreviousClose": 142.0,
                    "currency": "USD"
                  },
                  "timestamp": [1735000000, 1735003600, 1735007200],
                  "indicators": {
                    "quote": [{
                      "open": [141.0, 143.0, 144.0],
                      "high": [144.0, 145.0, 147.0],
                      "low": [140.5, 142.5, 143.5],
                      "close": [143.0, 144.0, 145.5]
                    }]
                  }
                }]
              }
            }
        """.trimIndent()
        val q = BkMarketClient.parseYahooChartJson("NVDA", raw)
        assertNotNull(q)
        assertEquals(3, q!!.candles.size)
        assertEquals(147.0, q.periodHigh, 0.01)
        assertEquals(140.5, q.periodLow, 0.01)
        assertEquals(142.0, q.prevClose, 0.01)
    }
}
