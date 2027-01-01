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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class MarketCandle(
    val ts: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double
)

data class MarketQuote(
    val symbol: String,
    val label: String,
    val price: Double,
    val changePct: Double,
    val currency: String = "USD",
    val sparkline: List<Double> = emptyList(),
    val prevClose: Double = 0.0,
    val periodHigh: Double = 0.0,
    val periodLow: Double = 0.0,
    val candles: List<MarketCandle> = emptyList(),
    val rangeLabel: String = "5D · 1H",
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

    private fun fetchYahooChartRaw(
        symbol: String,
        range: String,
        interval: String,
        rangeLabel: String
    ): MarketQuote? {
        val enc = URLEncoder.encode(symbol, "UTF-8")
        val url = "https://query1.finance.yahoo.com/v8/finance/chart/$enc?range=$range&interval=$interval"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            .header("Accept", "application/json")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val text = resp.body?.string().orEmpty()
            return parseYahooChartJson(symbol, text)?.copy(rangeLabel = rangeLabel)
        }
    }

    private fun fetchYahooChart(symbol: String): MarketQuote? {
        val primary = fetchYahooChartRaw(symbol, "5d", "1h", "5D · 1H")
        if (primary != null && primary.candles.size >= 2) return primary

        // Holiday / weekend fallback (e.g. COMEX GC=F returns 0 candles on 5d/1h during holidays)
        val fallback1h = fetchYahooChartRaw(symbol, "1mo", "1h", "1M · 1H")
            ?.let { trimToRecentCandles(it, 48, primary) }
        if (fallback1h != null && fallback1h.candles.size >= 2) return fallback1h

        val fallback1d = fetchYahooChartRaw(symbol, "1mo", "1d", "1M · 1D")
            ?.let { trimToRecentCandles(it, 30, primary) }
        if (fallback1d != null && fallback1d.candles.size >= 2) return fallback1d

        return primary ?: fallback1h ?: fallback1d
    }

    fun toSatelliteJson(): JSONObject {
        val s = _snapshot.value
        val arr = JSONArray()
        // Always put Thai Gold 96.5% card first if we have gold data, scaled to real THB/Baht prices!
        val goldQuote = s.quotes.firstOrNull { it.symbol.equals("GC=F", true) }
        if (s.goldThbBaht > 0.0) {
            val scale = if (s.goldUsd > 0.0) (s.goldThbBaht / s.goldUsd) else 1.0
            arr.put(
                buildSatelliteItem(
                    sym = "GOLD 96.5%",
                    sub = "XAU \$${String.format(Locale.US, "%.0f", s.goldUsd)}",
                    priceText = String.format(Locale.US, "%,.0f THB", s.goldThbBaht),
                    chg = s.goldChangePct,
                    candles = goldQuote?.candles.orEmpty(),
                    spark = goldQuote?.sparkline.orEmpty(),
                    prevClose = goldQuote?.prevClose ?: 0.0,
                    currency = "THB",
                    scale = scale
                )
            )
        }
        for (q in s.quotes.take(6)) {
            if (q.symbol.equals("GC=F", true)) continue
            arr.put(
                buildSatelliteItem(
                    sym = q.label,
                    sub = q.symbol,
                    priceText = formatCompactPrice(q.price, q.currency),
                    chg = q.changePct,
                    candles = q.candles,
                    spark = q.sparkline,
                    prevClose = q.prevClose,
                    currency = q.currency,
                    scale = 1.0
                )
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

    private fun buildSatelliteItem(
        sym: String,
        sub: String,
        priceText: String,
        chg: Double,
        candles: List<MarketCandle>,
        spark: List<Double>,
        prevClose: Double,
        currency: String,
        scale: Double
    ): JSONObject {
        val scaledCandles = candles.map {
            MarketCandle(it.ts, it.open * scale, it.high * scale, it.low * scale, it.close * scale)
        }
        val sampled = downsampleCandles(scaledCandles, 18)
        val scaledSpark = spark.map { it * scale }
        val prevScaled = if (prevClose > 0.0) prevClose * scale else 0.0

        val rawHi = sampled.maxOfOrNull { it.high } ?: scaledSpark.maxOrNull() ?: prevScaled
        val rawLo = sampled.minOfOrNull { it.low } ?: scaledSpark.minOrNull() ?: prevScaled
        val maxV = if (prevScaled > 0.0) max(rawHi, prevScaled) else rawHi
        val minV = if (prevScaled > 0.0) min(rawLo, prevScaled) else rawLo
        val span = (maxV - minV).takeIf { it > 1e-9 } ?: 1.0
        fun norm(v: Double): Int = (((v - minV) / span) * 100.0).roundToInt().coerceIn(0, 100)

        val ohlcArr = JSONArray()
        sampled.forEach { c ->
            ohlcArr.put(JSONArray().put(norm(c.open)).put(norm(c.high)).put(norm(c.low)).put(norm(c.close)))
        }
        val ptsArr = if (sampled.isNotEmpty()) {
            JSONArray(sampled.map { norm(it.close) })
        } else {
            JSONArray(normalizeSparkline(scaledSpark, 24))
        }
        val t0 = formatShortDate(sampled.firstOrNull()?.ts ?: 0L, "5D")
        return JSONObject()
            .put("sym", sym)
            .put("sub", sub)
            .put("price", priceText)
            .put("chg", round2(chg))
            .put("hi_s", formatAxisPrice(maxV, currency))
            .put("mid_s", formatAxisPrice((maxV + minV) / 2.0, currency))
            .put("lo_s", formatAxisPrice(minV, currency))
            .put("prev_s", if (prevScaled > 0.0) formatAxisPrice(prevScaled, currency) else "")
            .put("prev_y", if (prevScaled > 0.0) norm(prevScaled) else -1)
            .put("t0", t0)
            .put("t1", "Now")
            .put("ohlc", ohlcArr)
            .put("pts", ptsArr)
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

        /** Keeps the most recent N candles from a 1mo holiday fallback while preserving live 5d price/change. */
        fun trimToRecentCandles(
            fallback: MarketQuote,
            maxCandles: Int,
            primary: MarketQuote? = null
        ): MarketQuote {
            val recent = if (fallback.candles.size > maxCandles) {
                fallback.candles.takeLast(maxCandles)
            } else {
                fallback.candles
            }
            val spark = recent.map { it.close }
            val hi = recent.maxOfOrNull { it.high } ?: fallback.periodHigh
            val lo = recent.minOfOrNull { it.low } ?: fallback.periodLow
            return fallback.copy(
                price = primary?.price?.takeIf { it > 0.0 } ?: fallback.price,
                prevClose = primary?.prevClose?.takeIf { it > 0.0 } ?: fallback.prevClose,
                changePct = if (primary != null && primary.price > 0.0) primary.changePct else fallback.changePct,
                candles = recent,
                sparkline = if (spark.isNotEmpty()) spark else fallback.sparkline,
                periodHigh = hi,
                periodLow = lo
            )
        }

        fun parseYahooChartJson(symbol: String, rawJson: String): MarketQuote? {
            if (rawJson.isBlank()) return null
            val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
            val result = root.optJSONObject("chart")?.optJSONArray("result")?.optJSONObject(0) ?: return null
            val meta = result.optJSONObject("meta") ?: return null

            val closes = mutableListOf<Double>()
            val rawCandles = mutableListOf<MarketCandle>()
            val tsArr = result.optJSONArray("timestamp")
            val quoteObj = result.optJSONObject("indicators")?.optJSONArray("quote")?.optJSONObject(0)
            val openArr = quoteObj?.optJSONArray("open")
            val highArr = quoteObj?.optJSONArray("high")
            val lowArr = quoteObj?.optJSONArray("low")
            val closeArr = quoteObj?.optJSONArray("close")
            if (closeArr != null) {
                for (i in 0 until closeArr.length()) {
                    if (!closeArr.isNull(i)) {
                        val c = closeArr.optDouble(i, Double.NaN)
                        if (!c.isNaN() && c > 0.0) {
                            closes += c
                            val oRaw = if (openArr != null && !openArr.isNull(i)) openArr.optDouble(i, c) else c
                            val o = if (!oRaw.isNaN() && oRaw > 0.0) oRaw else c
                            val hRaw = if (highArr != null && !highArr.isNull(i)) highArr.optDouble(i, max(o, c)) else max(o, c)
                            val lRaw = if (lowArr != null && !lowArr.isNull(i)) lowArr.optDouble(i, min(o, c)) else min(o, c)
                            val h = max(if (!hRaw.isNaN() && hRaw > 0.0) hRaw else max(o, c), max(o, c))
                            val l = min(if (!lRaw.isNaN() && lRaw > 0.0) lRaw else min(o, c), min(o, c))
                            val ts = tsArr?.optLong(i, 0L) ?: 0L
                            rawCandles += MarketCandle(ts = ts, open = o, high = h, low = l, close = c)
                        }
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
            val periodHigh = rawCandles.maxOfOrNull { it.high } ?: closes.maxOrNull() ?: price
            val periodLow = rawCandles.minOfOrNull { it.low } ?: closes.minOrNull() ?: price

            // Downsample to 28 OHLC candles preserving true high/low wicks in every bucket
            val spark = downsample(closes, 28)
            val candles = downsampleCandles(rawCandles, 28)
            return MarketQuote(
                symbol = symbol.uppercase(Locale.US),
                label = friendlyLabel(symbol),
                price = price,
                changePct = chgPct,
                currency = currency,
                sparkline = spark,
                prevClose = prev,
                periodHigh = periodHigh,
                periodLow = periodLow,
                candles = candles,
                rangeLabel = "5D · 1H",
                updatedAtMs = System.currentTimeMillis()
            )
        }

        fun downsampleCandles(candles: List<MarketCandle>, maxCandles: Int): List<MarketCandle> {
            if (candles.size <= maxCandles || maxCandles <= 1) return candles
            val out = ArrayList<MarketCandle>(maxCandles)
            val n = candles.size
            for (b in 0 until maxCandles) {
                val start = (b * n) / maxCandles
                val end = (((b + 1) * n) / maxCandles).coerceAtLeast(start + 1).coerceAtMost(n)
                var hi = Double.NEGATIVE_INFINITY
                var lo = Double.POSITIVE_INFINITY
                for (i in start until end) {
                    hi = max(hi, candles[i].high)
                    lo = min(lo, candles[i].low)
                }
                out += MarketCandle(
                    ts = candles[end - 1].ts,
                    open = candles[start].open,
                    high = hi,
                    low = lo,
                    close = candles[end - 1].close
                )
            }
            return out
        }

        fun formatAxisPrice(price: Double, currency: String = ""): String {
            if (price <= 0.0 || price.isNaN()) return "-"
            val prefix = when (currency.uppercase(Locale.US)) {
                "USD" -> "$"
                else -> ""
            }
            return when {
                price >= 10_000.0 -> "$prefix${String.format(Locale.US, "%,.0f", price)}"
                price >= 1_000.0 -> "$prefix${String.format(Locale.US, "%,.0f", price)}"
                price >= 100.0 -> "$prefix${String.format(Locale.US, "%.1f", price)}"
                else -> "$prefix${String.format(Locale.US, "%.2f", price)}"
            }
        }

        fun formatShortDate(epochSec: Long, fallback: String = "5D"): String {
            if (epochSec <= 0L) return fallback
            return runCatching {
                SimpleDateFormat("d MMM", Locale.US).format(Date(epochSec * 1000L))
            }.getOrDefault(fallback)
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
