package com.javit.companion.core.market

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class MarketQuote(
    val symbol: String,
    val label: String,
    val price: Double,
    val changePct: Double,
    val currency: String = "USD",
    val sparkline: List<Double> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class MarketSnapshot(
    val goldUsd: Double = 0.0,
    val goldThbBaht: Double = 0.0,
    val goldChangePct: Double = 0.0,
    val usdThb: Double = 34.5,
    val quotes: List<MarketQuote> = emptyList(),
    val updatedAtMs: Long = 0L,
    val error: String = ""
)

data class MarketPriceAlert(
    val id: String,
    val symbol: String,          // e.g. "GOLD_THB", "GC=F", "BTC-USD", "NVDA", "PTT.BK"
    val operator: String,        // "above" | "below"
    val target: Double,
    val enabled: Boolean = true,
    val lastTriggeredMs: Long = 0L
)

/**
 * Live Gold (XAU/USD + Thai Gold Bar 96.5% Baht-weight), Stock, and Crypto tracker.
 * Uses free Yahoo Finance public chart API (zero API key required) and exposes an ultra-compact
 * LAN payload for ES3C28P 2.8" Satellite sparkline charts via BkWebStudioServer (`GET /api/market`).
 */
class BkMarketClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
) {
    private val _snapshot = MutableStateFlow(MarketSnapshot())
    val snapshot: StateFlow<MarketSnapshot> = _snapshot.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    suspend fun refresh(symbolsCsv: String): Result<MarketSnapshot> = withContext(Dispatchers.IO) {
        _loading.value = true
        val res = runCatching {
            val symbols = parseSymbols(symbolsCsv)
            val usdThbQuote = runCatching { fetchYahooChart("THB=X") }.getOrNull()
            val usdThb = usdThbQuote?.price?.takeIf { it in 20.0..60.0 } ?: _snapshot.value.usdThb.takeIf { it > 20.0 } ?: 34.5

            val fetched = mutableListOf<MarketQuote>()
            var goldQuote: MarketQuote? = null

            for (sym in symbols) {
                val q = runCatching { fetchYahooChart(sym) }.getOrNull() ?: continue
                fetched += q
                if (sym.equals("GC=F", ignoreCase = true) || sym.equals("XAUUSD=X", ignoreCase = true)) {
                    goldQuote = q
                }
            }
            if (goldQuote == null) {
                goldQuote = runCatching { fetchYahooChart("GC=F") }.getOrNull()
                if (goldQuote != null) fetched.add(0, goldQuote)
            }

            val goldUsd = goldQuote?.price ?: _snapshot.value.goldUsd
            val goldThb = if (goldUsd > 0.0) computeThaiGoldBaht965(goldUsd, usdThb) else _snapshot.value.goldThbBaht
            val snap = MarketSnapshot(
                goldUsd = goldUsd,
                goldThbBaht = goldThb,
                goldChangePct = goldQuote?.changePct ?: _snapshot.value.goldChangePct,
                usdThb = usdThb,
                quotes = fetched,
                updatedAtMs = System.currentTimeMillis(),
                error = if (fetched.isEmpty()) "ไม่สามารถดึงข้อมูลตลาดได้ชั่วคราว" else ""
            )
            _snapshot.value = snap
            snap
        }.onFailure { e ->
            _snapshot.value = _snapshot.value.copy(error = e.message ?: "โหลดตลาดไม่สำเร็จ")
        }
        _loading.value = false
        res
    }

    suspend fun fetchSingle(symbol: String): Result<MarketQuote> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = normalizeSymbolInput(symbol)
            fetchYahooChart(clean) ?: error("ไม่พบสัญลักษณ์ $clean")
        }
    }

    private fun fetchYahooChart(symbol: String): MarketQuote? {
        val enc = URLEncoder.encode(symbol, "UTF-8")
        val url = "https://query1.finance.yahoo.com/v8/finance/chart/$enc?range=5d&interval=1h"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            .header("Accept", "application/json")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val text = resp.body?.string().orEmpty()
            return parseYahooChartJson(symbol, text)
        }
    }

    fun toSatelliteJson(): JSONObject {
        val s = _snapshot.value
        val arr = JSONArray()
        // Always put Thai Gold 96.5% card first if we have gold data!
        val goldSpark = s.quotes.firstOrNull { it.symbol.equals("GC=F", true) }?.sparkline.orEmpty()
        if (s.goldThbBaht > 0.0) {
            arr.put(
                JSONObject()
                    .put("sym", "GOLD 96.5%")
                    .put("sub", "XAU \$${String.format(Locale.US, "%.0f", s.goldUsd)}")
                    .put("price", String.format(Locale.US, "%,.0f THB", s.goldThbBaht))
                    .put("chg", round2(s.goldChangePct))
                    .put("pts", JSONArray(normalizeSparkline(goldSpark, 24)))
            )
        }
        for (q in s.quotes.take(6)) {
            if (q.symbol.equals("GC=F", true)) continue
            arr.put(
                JSONObject()
                    .put("sym", q.label)
                    .put("sub", q.symbol)
                    .put("price", formatCompactPrice(q.price, q.currency))
                    .put("chg", round2(q.changePct))
                    .put("pts", JSONArray(normalizeSparkline(q.sparkline, 24)))
            )
        }
        return JSONObject()
            .put("ok", s.quotes.isNotEmpty() || s.goldThbBaht > 0.0)
            .put("gold_usd", round2(s.goldUsd))
            .put("gold_thb", s.goldThbBaht.roundToLong())
            .put("gold_chg", round2(s.goldChangePct))
            .put("usd_thb", round2(s.usdThb))
            .put("updated_ms", s.updatedAtMs)
            .put("items", arr)
    }

    companion object {
        const val DEFAULT_SYMBOLS = "GC=F,BTC-USD,NVDA,TSLA,PTT.BK,^SET.BK"
        const val ALERT_COOLDOWN_MS = 30 * 60_000L

        /**
         * Converts XAU/USD (USD per troy ounce) to Thai Gold Bar 96.5% (THB per Baht-weight = 15.244g),
         * rounded to nearest 50 THB matching Gold Traders Association convention.
         */
        fun computeThaiGoldBaht965(goldUsdPerOz: Double, usdThb: Double): Double {
            if (goldUsdPerOz <= 0.0 || usdThb <= 0.0) return 0.0
            val raw = goldUsdPerOz * usdThb * (15.244 / 31.1034768) * 0.965
            return (raw / 50.0).roundToLong() * 50.0
        }

        fun parseSymbols(csv: String): List<String> {
            val out = csv.split(',', ' ', '\n', ';')
                .map { it.trim().uppercase(Locale.US) }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(8)
            return if (out.isEmpty()) DEFAULT_SYMBOLS.split(',') else out
        }

        fun normalizeSymbolInput(raw: String): String {
            val t = raw.trim().uppercase(Locale.US)
            return when (t) {
                "GOLD", "XAU", "XAUUSD", "ทอง", "ทองคำ" -> "GC=F"
                "BTC", "BITCOIN" -> "BTC-USD"
                "ETH", "ETHEREUM" -> "ETH-USD"
                "SET", "SETINDEX" -> "^SET.BK"
                else -> t
            }
        }

        fun friendlyLabel(symbol: String): String = when (symbol.uppercase(Locale.US)) {
            "GC=F", "XAUUSD=X" -> "GOLD"
            "BTC-USD" -> "BTC"
            "ETH-USD" -> "ETH"
            "^SET.BK" -> "SET"
            else -> symbol.uppercase(Locale.US).removeSuffix(".BK")
        }

        fun parseYahooChartJson(symbol: String, rawJson: String): MarketQuote? {
            if (rawJson.isBlank()) return null
            val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
            val result = root.optJSONObject("chart")?.optJSONArray("result")?.optJSONObject(0) ?: return null
            val meta = result.optJSONObject("meta") ?: return null

            val closes = mutableListOf<Double>()
            val quoteObj = result.optJSONObject("indicators")?.optJSONArray("quote")?.optJSONObject(0)
            val closeArr = quoteObj?.optJSONArray("close")
            if (closeArr != null) {
                for (i in 0 until closeArr.length()) {
                    if (!closeArr.isNull(i)) {
                        val v = closeArr.optDouble(i, Double.NaN)
                        if (!v.isNaN() && v > 0.0) closes += v
                    }
                }
            }

            val price = meta.optDouble("regularMarketPrice", Double.NaN)
                .takeIf { !it.isNaN() && it > 0.0 }
                ?: closes.lastOrNull()
                ?: return null
            val prev = meta.optDouble("chartPreviousClose", Double.NaN)
                .takeIf { !it.isNaN() && it > 0.0 }
                ?: meta.optDouble("previousClose", Double.NaN).takeIf { !it.isNaN() && it > 0.0 }
                ?: closes.firstOrNull()
                ?: price
            val chgPct = if (prev > 0.0) ((price - prev) / prev) * 100.0 else 0.0
            val currency = meta.optString("currency", "USD").ifBlank { "USD" }

            // Downsample to at most 28 clean points for crisp sparkline rendering
            val spark = downsample(closes, 28)
            return MarketQuote(
                symbol = symbol.uppercase(Locale.US),
                label = friendlyLabel(symbol),
                price = price,
                changePct = chgPct,
                currency = currency,
                sparkline = spark,
                updatedAtMs = System.currentTimeMillis()
            )
        }

        fun downsample(pts: List<Double>, maxPoints: Int): List<Double> {
            if (pts.size <= maxPoints || maxPoints <= 1) return pts
            val out = ArrayList<Double>(maxPoints)
            val step = (pts.size - 1).toDouble() / (maxPoints - 1).toDouble()
            for (i in 0 until maxPoints) {
                val idx = (i * step).roundToInt().coerceIn(0, pts.lastIndex)
                out += pts[idx]
            }
            return out
        }

        /** Normalizes arbitrary price points to 0..100 integer range for lightweight ESP32 graph drawing. */
        fun normalizeSparkline(pts: List<Double>, count: Int = 24): List<Int> {
            if (pts.isEmpty()) return emptyList()
            val sampled = downsample(pts, count)
            val minV = sampled.minOrNull() ?: return emptyList()
            val maxV = sampled.maxOrNull() ?: return emptyList()
            val span = maxV - minV
            if (span < 1e-9) return List(sampled.size) { 50 }
            return sampled.map { (((it - minV) / span) * 100.0).roundToInt().coerceIn(0, 100) }
        }

        fun formatCompactPrice(price: Double, currency: String): String {
            val prefix = when (currency.uppercase(Locale.US)) {
                "THB" -> "฿"
                "USD" -> "$"
                else -> ""
            }
            return when {
                price >= 10_000.0 -> "$prefix${String.format(Locale.US, "%,.0f", price)}"
                price >= 100.0 -> "$prefix${String.format(Locale.US, "%,.2f", price)}"
                else -> "$prefix${String.format(Locale.US, "%.2f", price)}"
            }
        }

        fun parseAlertsJson(raw: String): List<MarketPriceAlert> {
            if (raw.isBlank()) return emptyList()
            val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
            val out = mutableListOf<MarketPriceAlert>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val sym = o.optString("symbol").trim().uppercase(Locale.US)
                val target = o.optDouble("target", 0.0)
                if (sym.isEmpty() || target <= 0.0) continue
                out += MarketPriceAlert(
                    id = o.optString("id").ifBlank { "a$i" },
                    symbol = sym,
                    operator = if (o.optString("op") == "below") "below" else "above",
                    target = target,
                    enabled = o.optBoolean("enabled", true),
                    lastTriggeredMs = o.optLong("lastTriggeredMs", 0L)
                )
            }
            return out
        }

        fun encodeAlertsJson(alerts: List<MarketPriceAlert>): String {
            val arr = JSONArray()
            alerts.forEach { a ->
                arr.put(
                    JSONObject()
                        .put("id", a.id)
                        .put("symbol", a.symbol)
                        .put("op", a.operator)
                        .put("target", a.target)
                        .put("enabled", a.enabled)
                        .put("lastTriggeredMs", a.lastTriggeredMs)
                )
            }
            return arr.toString()
        }

        /** Evaluates enabled alerts against current snapshot, respecting per-alert cooldown. */
        fun evaluateAlerts(
            snap: MarketSnapshot,
            alerts: List<MarketPriceAlert>,
            nowMs: Long = System.currentTimeMillis()
        ): Pair<List<Pair<MarketPriceAlert, Double>>, List<MarketPriceAlert>> {
            val fired = mutableListOf<Pair<MarketPriceAlert, Double>>()
            val updated = alerts.map { a ->
                if (!a.enabled || (a.lastTriggeredMs > 0L && (nowMs - a.lastTriggeredMs) < ALERT_COOLDOWN_MS)) {
                    a
                } else {
                    val cur = when (a.symbol) {
                        "GOLD_THB" -> snap.goldThbBaht
                        "GC=F", "GOLD" -> snap.goldUsd
                        else -> snap.quotes.firstOrNull {
                            it.symbol.equals(a.symbol, true) || it.label.equals(a.symbol, true)
                        }?.price ?: 0.0
                    }
                    val hit = cur > 0.0 && (
                        (a.operator == "above" && cur >= a.target) ||
                            (a.operator == "below" && cur <= a.target)
                        )
                    if (hit) {
                        val marked = a.copy(lastTriggeredMs = nowMs)
                        fired += marked to cur
                        marked
                    } else a
                }
            }
            return fired to updated
        }

        private fun round2(v: Double): Double = (v * 100.0).roundToLong() / 100.0
    }
}
