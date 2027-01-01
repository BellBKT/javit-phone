package com.javit.companion.core.web

import com.javit.companion.core.agent.Tool
import com.javit.companion.core.ai.GeminiClient
import com.javit.companion.core.log.BkEventLog
import okhttp3.ConnectionPool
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

fun interface WebHttp {
    fun get(url: String): Pair<Int, String>
}

object OkHttpWebClient : WebHttp {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
        .build()

    override fun get(url: String): Pair<Int, String> {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "BK-Phone-Assistant/0.9.5")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            return resp.code to resp.body?.string().orEmpty()
        }
    }
}

/**
 * Real-time Internet tools ported directly from ESP32 firmware `WebTools.cpp`:
 * - `get_weather`: Open-Meteo current + 5-day forecast + PM2.5 air quality (zero API key)
 * - `get_oil_price`: Bangchak live Thailand retail fuel prices (Baht/Litre)
 * - `get_market_quote`: TradingView live quotes (Gold + auto Thai 96.5% baht-weight estimate, BTC, ETH, SET, stocks, USD/THB)
 * - `convert_currency`: TradingView live FX conversion
 * - `get_news`: Google News Thailand RSS (top headlines or 7-day topic search)
 * - `web_search`: Gemini Google Search Grounding with automatic Google News + Wikipedia fallback
 */
class BkWebTools(
    private val http: WebHttp = OkHttpWebClient,
    private val geminiClient: GeminiClient = GeminiClient(),
    private val apiKeyProvider: () -> String? = { null },
    private val defaultCityProvider: () -> String = { "" },
    private val gpsProvider: () -> Triple<Double, Double, String>? = { null },
    private val googleSearchEnabledProvider: () -> Boolean = { true },
    private val onDataCard: (LiveHudCard) -> Unit = {},
    private val log: BkEventLog? = null
) {
    fun allTools(): List<Tool> = listOf(
        weatherTool(),
        oilPriceTool(),
        marketQuoteTool(),
        currencyTool(),
        newsTool(),
        webSearchTool()
    )

    fun weatherTool(): Tool = Tool(
        name = "get_weather",
        description = "Get live current weather, temperature, rain chance, 5-day forecast, and PM2.5 air quality for Thailand or any city worldwide.",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "location":{"type":"string","description":"City or Thai province name, e.g. 'กรุงเทพ', 'เชียงใหม่', 'ชลบุรี'. Leave blank for default city."}
              }
            }"""
        )
    ) { args ->
        timed("get_weather") { runWeather(args.optString("location")) }
    }

    fun oilPriceTool(): Tool = Tool(
        name = "get_oil_price",
        description = "Get today's live retail fuel / oil prices in Thailand (Bangchak Baht per litre: Gasohol 95, 91, E20, E85, Diesel, Hi-Premium).",
        parameters = JSONObject("""{"type":"object","properties":{}}""")
    ) { _ ->
        timed("get_oil_price") { runOilPrice() }
    }

    fun marketQuoteTool(): Tool = Tool(
        name = "get_market_quote",
        description = "Get live market prices from TradingView: gold (ทองคำ — includes estimated Thai 96.5% gold bar Baht/baht-weight), Bitcoin/BTC, ETH, SET index, Thai/US stocks (PTT, AOT, NVDA, AAPL), USDTHB, oil WTI/Brent.",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "symbols":{"type":"string","description":"Comma-separated symbols or Thai aliases, e.g. 'ทองคำ', 'btc', 'SET,PTT', 'usdthb'"}
              },
              "required":["symbols"]
            }"""
        )
    ) { args ->
        timed("get_market_quote") { runMarketQuote(args.optString("symbols")) }
    }

    fun currencyTool(): Tool = Tool(
        name = "convert_currency",
        description = "Convert between currencies using live exchange rates (e.g. USD to THB, JPY to THB, EUR to THB).",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "amount":{"type":"number","description":"Amount to convert (default 1)"},
                "from":{"type":"string","description":"Source currency ISO code, e.g. USD, JPY, EUR"},
                "to":{"type":"string","description":"Target currency ISO code, e.g. THB, USD"}
              },
              "required":["from","to"]
            }"""
        )
    ) { args ->
        timed("convert_currency") {
            val amount = if (args.has("amount") && !args.isNull("amount")) args.optDouble("amount", 1.0) else 1.0
            runConvertCurrency(amount, args.optString("from", "USD"), args.optString("to", "THB"))
        }
    }

    fun newsTool(): Tool = Tool(
        name = "get_news",
        description = "Get latest Thailand & world news headlines from Google News RSS. Leave topic empty for top headlines today, or provide any topic (sports, lottery, politics, tech, gold, football).",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "topic":{"type":"string","description":"Optional search topic in Thai or English"}
              }
            }"""
        )
    ) { args ->
        timed("get_news") { runNews(args.optString("topic")) }
    }

    fun webSearchTool(): Tool = Tool(
        name = "web_search",
        description = "Search the live internet for any up-to-date information, facts, lottery results, sports scores, events, or general knowledge not covered by weather/oil/market tools.",
        parameters = JSONObject(
            """{
              "type":"object",
              "properties":{
                "query":{"type":"string","description":"Search query in Thai or English"}
              },
              "required":["query"]
            }"""
        )
    ) { args ->
        timed("web_search") { runWebSearch(args.optString("query")) }
    }

    internal fun runWeather(rawLocation: String): JSONObject {
        val explicit = rawLocation.trim()
        val (lat, lon, label) = if (explicit.isNotEmpty()) {
            resolveLocation(explicit)
        } else {
            gpsProvider() ?: resolveLocation(defaultCityProvider().trim())
        }

        val wxUrl = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,precipitation,weather_code,wind_speed_10m" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&forecast_days=5&timezone=Asia%%2FBangkok",
            lat, lon
        )
        val (code, body) = http.get(wxUrl)
        if (code != 200) return JSONObject().put("error", "ดึงข้อมูลสภาพอากาศไม่สำเร็จ (HTTP $code)")
        val doc = JSONObject(body)
        val cur = doc.optJSONObject("current") ?: return JSONObject().put("error", "ไม่พบข้อมูลอากาศปัจจุบัน")
        val daily = doc.optJSONObject("daily")

        val wxCode = cur.optInt("weather_code", 0)
        val nowObj = JSONObject()
            .put("condition", describeWmo(wxCode))
            .put("temp_c", cur.optDouble("temperature_2m", 0.0))
            .put("feels_like_c", cur.optDouble("apparent_temperature", 0.0))
            .put("humidity_pct", cur.optInt("relative_humidity_2m", 0))
            .put("wind_kmh", cur.optDouble("wind_speed_10m", 0.0))
            .put("rain_mm", cur.optDouble("precipitation", 0.0))
            .put("time", cur.optString("time", ""))

        val result = JSONObject()
            .put("location", label)
            .put("now", nowObj)

        // Optional PM2.5 lookup (do not fail weather if AQ API hiccups)
        runCatching {
            val aqUrl = String.format(
                Locale.US,
                "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=%.4f&longitude=%.4f&current=pm2_5,us_aqi_pm2_5&timezone=Asia%%2FBangkok",
                lat, lon
            )
            val (aqCode, aqBody) = http.get(aqUrl)
            if (aqCode == 200) {
                val aqCur = JSONObject(aqBody).optJSONObject("current")
                val pm = aqCur?.optDouble("pm2_5", -1.0) ?: -1.0
                if (pm >= 0) result.put("pm25", pm.roundToInt())
                val aqi = aqCur?.optInt("us_aqi_pm2_5", -1) ?: -1
                if (aqi >= 0) result.put("us_aqi_pm25", aqi)
            }
        }

        if (daily != null) {
            val times = daily.optJSONArray("time")
            val codes = daily.optJSONArray("weather_code")
            val maxs = daily.optJSONArray("temperature_2m_max")
            val mins = daily.optJSONArray("temperature_2m_min")
            val pops = daily.optJSONArray("precipitation_probability_max")
            val forecast = JSONArray()
            val n = minOf(times?.length() ?: 0, 5)
            for (i in 0 until n) {
                forecast.put(
                    JSONObject()
                        .put("date", times?.optString(i).orEmpty())
                        .put("condition", describeWmo(codes?.optInt(i, 0) ?: 0))
                        .put("max_c", maxs?.optDouble(i, 0.0) ?: 0.0)
                        .put("min_c", mins?.optDouble(i, 0.0) ?: 0.0)
                        .put("rain_chance_pct", pops?.optInt(i, -1) ?: -1)
                )
            }
            result.put("forecast", forecast)
        }
        val pmText = if (result.has("pm25")) " · PM2.5 ${result.optInt("pm25")} µg/m³" else ""
        onDataCard(
            LiveHudCard(
                kind = "WEATHER",
                tag = "OPEN-METEO LIVE • $label",
                title = "${String.format(Locale.US, "%.1f", cur.optDouble("temperature_2m", 0.0))}°C · ${describeWmo(wxCode)}",
                subtitle = "ความชื้น ${cur.optInt("relative_humidity_2m", 0)}% · ลม ${String.format(Locale.US, "%.0f", cur.optDouble("wind_speed_10m", 0.0))} กม./ชม.$pmText"
            )
        )
        return result
    }

    internal fun fetchOilPriceSilent(): JSONObject {
        val (code, body) = http.get("https://oil-price.bangchak.co.th/ApiOilPrice2/th")
        if (code != 200) return JSONObject().put("error", "ดึงราคาน้ำมันไม่สำเร็จ (HTTP $code)")
        val arr = JSONArray(body)
        if (arr.length() == 0) return JSONObject().put("error", "ไม่พบข้อมูลราคาน้ำมัน")
        val root = arr.getJSONObject(0)
        val oilList = JSONArray(root.optString("OilList", "[]"))
        val items = JSONArray()
        for (i in 0 until oilList.length()) {
            val o = oilList.optJSONObject(i) ?: continue
            val today = o.optDouble("PriceToday", 0.0)
            val before = o.optDouble("PriceYesterday", today)
            val tomorrow = o.optDouble("PriceTomorrow", 0.0)
            val diff = ((today - before) * 100.0).roundToInt() / 100.0
            val item = JSONObject()
                .put("name", o.optString("OilName", ""))
                .put("price_now", today)
                .put("change_last_adjust", diff)
            if (tomorrow > 0.0 && abs(tomorrow - today) > 0.001) {
                item.put("price_tomorrow", tomorrow)
            }
            items.put(item)
        }
        return JSONObject()
            .put("source", "บางจาก (ราคาขายปลีก กทม. บาท/ลิตร)")
            .put("effective", root.optString("OilRemark2", root.optString("OilPriceDate", "")))
            .put("prices", items)
    }

    internal fun runOilPrice(): JSONObject {
        val out = fetchOilPriceSilent()
        if (out.has("error")) return out
        val items = out.optJSONArray("prices") ?: return out
        val topRows = (0 until minOf(items.length(), 4)).mapNotNull { i ->
            val it = items.optJSONObject(i) ?: return@mapNotNull null
            it.optString("name").replace(" S EVO", "").take(18) to String.format(Locale.US, "%.2f ฿", it.optDouble("price_now", 0.0))
        }
        onDataCard(
            LiveHudCard(
                kind = "OIL",
                tag = "BANGCHAK OIL LIVE",
                title = "ราคาน้ำมันขายปลีกวันนี้ (บาท/ลิตร)",
                subtitle = out.optString("effective", "").take(48),
                rows = topRows
            )
        )
        return out
    }

    internal fun runMarketQuote(rawSymbols: String): JSONObject {
        val tokens = rawSymbols.split(",").map { it.trim() }.filter { it.isNotEmpty() }.take(6)
        if (tokens.isEmpty()) return JSONObject().put("error", "กรุณาระบุชื่อสินทรัพย์หรือสัญลักษณ์หุ้น")

        val quotes = JSONArray()
        var xau = 0.0
        var usdThb = 0.0

        for (tok in tokens) {
            val hit = fetchSingleQuote(tok)
            quotes.put(hit)
            val sym = hit.optString("symbol")
            if (sym.contains("XAUUSD")) xau = hit.optDouble("price", 0.0)
            if (sym.contains("USDTHB")) usdThb = hit.optDouble("price", 0.0)
        }

        val out = JSONObject().put("quotes", quotes)
        // Auto-compute Thai 96.5% gold bar estimate (Baht per 15.244g baht-weight) just like ESP32!
        if (xau > 0.0) {
            if (usdThb <= 0.0) {
                usdThb = fetchRawTv("FX_IDC:USDTHB")?.optDouble("close", 0.0) ?: 0.0
            }
            if (usdThb > 0.0) {
                val est = (xau / 31.1034768) * 15.244 * 0.965 * usdThb
                val rounded = (est / 10.0).roundToLong() * 10L
                out.put(
                    "thai_gold_estimate",
                    JSONObject()
                        .put("bar_965_baht_per_baht_weight", rounded)
                        .put("usd_thb", usdThb)
                        .put("note", "ราคาประมาณทองคำแท่ง 96.5% จากทองโลก x ค่าเงินบาท (ราคาสมาคมค้าทองคำจริงอาจต่างเล็กน้อย)")
                )
            }
        }
        if (quotes.length() > 0) {
            val first = quotes.optJSONObject(0)
            val rows = mutableListOf<Pair<String, String>>()
            if (out.has("thai_gold_estimate")) {
                val g = out.getJSONObject("thai_gold_estimate")
                rows += "ทองแท่ง 96.5% (ประมาณ)" to "${g.optLong("bar_965_baht_per_baht_weight")} ฿"
            }
            for (i in 0 until minOf(quotes.length(), 3)) {
                val q = quotes.optJSONObject(i) ?: continue
                if (!q.has("error")) {
                    val pct = q.optDouble("change_pct", 0.0)
                    val sign = if (pct >= 0) "+" else ""
                    rows += q.optString("name").take(18) to String.format(Locale.US, "%.2f (%s%.1f%%)", q.optDouble("price", 0.0), sign, pct)
                }
            }
            if (rows.isNotEmpty()) {
                onDataCard(
                    LiveHudCard(
                        kind = "MARKET",
                        tag = "TRADINGVIEW LIVE",
                        title = first?.optString("name", "ราคาตลาด") ?: "ราคาตลาด",
                        subtitle = "อัปเดตสดจาก TradingView",
                        rows = rows
                    )
                )
            }
        }
        return out
    }

    internal fun runConvertCurrency(amount: Double, rawFrom: String, rawTo: String): JSONObject {
        val from = rawFrom.trim().uppercase(Locale.US).ifEmpty { "USD" }
        val to = rawTo.trim().uppercase(Locale.US).ifEmpty { "THB" }
        var rate = 0.0
        val direct = fetchRawTv("FX_IDC:$from$to")
        if (direct != null) {
            rate = direct.optDouble("close", 0.0)
        } else {
            val inv = fetchRawTv("FX_IDC:$to$from")?.optDouble("close", 0.0) ?: 0.0
            if (inv > 0.0) rate = 1.0 / inv
        }
        if (rate <= 0.0) return JSONObject().put("error", "ไม่พบอัตราแลกเปลี่ยน $from/$to")
        return JSONObject()
            .put("amount", amount)
            .put("from", from)
            .put("to", to)
            .put("rate", rate)
            .put("converted", amount * rate)
    }

    internal fun runNews(rawTopic: String): JSONObject {
        val topic = rawTopic.trim()
        var items = emptyList<NewsHeadline>()
        var used7d = topic.isNotEmpty()
        for (attempt in 0 until 2) {
            val url = if (topic.isNotEmpty()) {
                val q = if (used7d) "$topic when:7d" else topic
                "https://news.google.com/rss/search?hl=th&gl=TH&ceid=TH:th&q=${enc(q)}"
            } else {
                "https://news.google.com/rss?hl=th&gl=TH&ceid=TH:th"
            }
            val (code, body) = http.get(url)
            if (code != 200) return JSONObject().put("error", "ดึงข่าวไม่สำเร็จ (HTTP $code)")
            items = parseRssHeadlines(body, max = 8)
            if (items.isNotEmpty() || topic.isEmpty()) break
            used7d = false
        }
        if (items.isEmpty()) return JSONObject().put("error", "ไม่พบข่าวที่ตรงกับ '$topic'")
        val arr = JSONArray()
        items.forEach {
            arr.put(
                JSONObject()
                    .put("title", it.title)
                    .put("source", it.source)
                    .put("published", it.pubDate)
            )
        }
        val newsOut = JSONObject()
            .put("source", if (used7d) "Google News (7 วันล่าสุด)" else "Google News")
            .put("headlines", arr)
        onDataCard(
            LiveHudCard(
                kind = "NEWS",
                tag = if (topic.isEmpty()) "GOOGLE NEWS THAILAND" else "NEWS • $topic",
                title = items.firstOrNull()?.title?.take(64) ?: "ข่าวล่าสุด",
                subtitle = items.drop(1).firstOrNull()?.title?.take(64) ?: ""
            )
        )
        return newsOut
    }

    internal fun runWebSearch(rawQuery: String): JSONObject {
        val query = rawQuery.trim()
        if (query.isEmpty()) return JSONObject().put("error", "กรุณาระบุคำค้นหา")

        // 1. Try Gemini Google Search Grounding first when enabled and key is available
        val key = apiKeyProvider()?.trim().orEmpty()
        if (googleSearchEnabledProvider() && key.isNotEmpty()) {
            val grounded = runCatching {
                val req = JSONObject()
                    .put(
                        "contents",
                        JSONArray().put(
                            JSONObject()
                                .put("role", "user")
                                .put("parts", JSONArray().put(JSONObject().put("text", "ค้นหาและสรุปข้อมูลล่าสุดเป็นภาษาไทยอย่างกระชับและแม่นยำ: $query")))
                        )
                    )
                    .put("tools", JSONArray().put(JSONObject().put("googleSearch", JSONObject())))
                val (content, modelUsed) = geminiClient.generate(key, req)
                val parts = content.optJSONArray("parts") ?: JSONArray()
                val text = (0 until parts.length()).mapNotNull { parts.optJSONObject(it) }
                    .filter { !it.optBoolean("thought") }
                    .joinToString("") { it.optString("text") }
                    .trim()
                if (text.isNotEmpty()) {
                    JSONObject()
                        .put("source", "Google Search ($modelUsed)")
                        .put("summary", text)
                } else null
            }.getOrNull()
            if (grounded != null) return grounded
        }

        // 2. Fallback: combine Wikipedia Thai/EN summary + Google News RSS (100% free, zero quota needed)
        val out = JSONObject().put("query", query)
        val wiki = fetchWikipediaSummary(query, "th") ?: fetchWikipediaSummary(query, "en")
        if (wiki != null) out.put("wikipedia", wiki)
        val news = runCatching { runNews(query) }.getOrNull()
        if (news != null && news.has("headlines")) {
            out.put("recent_news", news.getJSONArray("headlines"))
        }
        if (!out.has("wikipedia") && !out.has("recent_news")) {
            return JSONObject().put("error", "ค้นหาข้อมูล '$query' จากอินเทอร์เน็ตไม่สำเร็จ")
        }
        return out
    }

    private fun fetchWikipediaSummary(query: String, lang: String): JSONObject? = runCatching {
        val searchUrl = "https://$lang.wikipedia.org/w/api.php?action=opensearch&search=${enc(query)}&limit=1&format=json"
        val (sc, sb) = http.get(searchUrl)
        if (sc != 200) return@runCatching null
        val titles = JSONArray(sb).optJSONArray(1)
        val title = titles?.optString(0)?.trim().orEmpty()
        if (title.isEmpty()) return@runCatching null
        val sumUrl = "https://$lang.wikipedia.org/api/rest_v1/page/summary/${enc(title.replace(' ', '_'))}"
        val (c, b) = http.get(sumUrl)
        if (c != 200) return@runCatching null
        val j = JSONObject(b)
        val extract = j.optString("extract").trim()
        if (extract.isEmpty()) return@runCatching null
        JSONObject()
            .put("title", j.optString("title", title))
            .put("extract", extract.take(700))
    }.getOrNull()

    private fun fetchSingleQuote(rawToken: String): JSONObject {
        val low = rawToken.trim().lowercase(Locale.US)
        val alias = MARKET_ALIASES[low]
        val candidates = when {
            alias != null -> listOf(alias.first)
            rawToken.contains(':') -> listOf(rawToken.trim().uppercase(Locale.US))
            else -> {
                val up = rawToken.trim().uppercase(Locale.US)
                if (up.endsWith("USDT") || up.endsWith("USDC")) listOf("BINANCE:$up")
                else listOf("SET:$up", "NASDAQ:$up", "NYSE:$up")
            }
        }
        for (sym in candidates) {
            val q = fetchRawTv(sym) ?: continue
            return JSONObject()
                .put("symbol", sym)
                .put("name", alias?.second ?: q.optString("description", sym))
                .put("price", q.optDouble("close", 0.0))
                .put("currency", q.optString("currency", ""))
                .put("change", q.optDouble("change_abs", 0.0))
                .put("change_pct", q.optDouble("change", 0.0))
                .put("day_high", q.optDouble("high", 0.0))
                .put("day_low", q.optDouble("low", 0.0))
                .put("session", q.optString("current_session", ""))
        }
        return JSONObject().put("symbol", rawToken).put("error", "ไม่พบสัญลักษณ์นี้ใน TradingView")
    }

    private fun fetchRawTv(symbol: String): JSONObject? = runCatching {
        val url = "https://scanner.tradingview.com/symbol?symbol=${enc(symbol)}&fields=description,close,change,change_abs,high,low,currency,current_session"
        val (code, body) = http.get(url)
        if (code != 200) return@runCatching null
        val j = JSONObject(body)
        if (j.isNull("close")) null else j
    }.getOrNull()

    private fun resolveLocation(query: String): Triple<Double, Double, String> {
        if (query.isEmpty()) return Triple(13.7563, 100.5018, "กรุงเทพมหานคร")
        THAI_CITIES[query.lowercase(Locale.US)]?.let { return it }
        THAI_CITIES.entries.firstOrNull { query.contains(it.key, ignoreCase = true) }?.let { return it.value }
        val geo = runCatching {
            val url = "https://geocoding-api.open-meteo.com/v1/search?count=1&language=th&format=json&name=${enc(query)}"
            val (code, body) = http.get(url)
            if (code != 200) return@runCatching null
            val first = JSONObject(body).optJSONArray("results")?.optJSONObject(0) ?: return@runCatching null
            val lat = first.optDouble("latitude", Double.NaN)
            val lon = first.optDouble("longitude", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) return@runCatching null
            val name = first.optString("name", query)
            val admin = first.optString("admin1", "")
            val full = if (admin.isNotEmpty() && !name.contains(admin)) "$name $admin" else name
            Triple(lat, lon, full)
        }.getOrNull()
        return geo ?: Triple(13.7563, 100.5018, "กรุงเทพมหานคร")
    }

    private fun timed(name: String, block: () -> JSONObject): JSONObject {
        val t0 = System.currentTimeMillis()
        return try {
            val res = block()
            val dt = System.currentTimeMillis() - t0
            if (res.has("error")) log?.warn("WEB", "$name failed: ${res.optString("error")}", dt)
            else log?.info("WEB", "$name ok", dt)
            res
        } catch (e: Exception) {
            val dt = System.currentTimeMillis() - t0
            val msg = e.message ?: e.javaClass.simpleName
            log?.error("WEB", "$name error: $msg", dt)
            JSONObject().put("error", "เรียกข้อมูล $name ไม่สำเร็จ: $msg")
        }
    }

    private data class NewsHeadline(val title: String, val source: String, val pubDate: String)

    private fun parseRssHeadlines(xml: String, max: Int): List<NewsHeadline> {
        val out = mutableListOf<NewsHeadline>()
        var pos = 0
        while (out.size < max) {
            val item = xml.indexOf("<item>", pos)
            if (item < 0) break
            val t0 = xml.indexOf("<title>", item)
            val t1 = if (t0 >= 0) xml.indexOf("</title>", t0) else -1
            if (t0 < 0 || t1 < 0) break
            pos = t1
            val nextItem = xml.indexOf("<item>", t1)
            val d0 = xml.indexOf("<pubDate>", t1)
            val d1 = if (d0 >= 0) xml.indexOf("</pubDate>", d0) else -1
            val pub = if (d0 >= 0 && d1 > d0 && (nextItem < 0 || d0 < nextItem)) {
                xml.substring(d0 + 9, d1).trim()
            } else ""
            val rawTitle = decodeXml(xml.substring(t0 + 7, t1)).trim()
            val dash = rawTitle.lastIndexOf(" - ")
            val (title, src) = if (dash > 0) {
                rawTitle.substring(0, dash).trim() to rawTitle.substring(dash + 3).trim()
            } else rawTitle to ""
            if (title.isNotEmpty()) out += NewsHeadline(title, src, pub)
        }
        return out
    }

    private fun decodeXml(s: String): String = s
        .replace("<![CDATA[", "")
        .replace("]]>", "")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun describeWmo(code: Int): String = when (code) {
        0 -> "ท้องฟ้าแจ่มใส"
        1 -> "แจ่มใสเป็นส่วนใหญ่"
        2 -> "มีเมฆบางส่วน"
        3 -> "เมฆมาก"
        45, 48 -> "มีหมอก"
        51, 53, 55 -> "ฝนปรอยๆ"
        61 -> "ฝนตกเล็กน้อย"
        63 -> "ฝนตกปานกลาง"
        65 -> "ฝนตกหนัก"
        80, 81, 82 -> "ฝนฟ้าคะนองเป็นแห่งๆ"
        95, 96, 99 -> "พายุฝนฟ้าคะนอง"
        else -> "สภาพอากาศปกติ (WMO $code)"
    }

    private companion object {
        val THAI_CITIES = mapOf(
            "กรุงเทพ" to Triple(13.7563, 100.5018, "กรุงเทพมหานคร"),
            "กทม" to Triple(13.7563, 100.5018, "กรุงเทพมหานคร"),
            "bangkok" to Triple(13.7563, 100.5018, "กรุงเทพมหานคร"),
            "เชียงใหม่" to Triple(18.7883, 98.9853, "เชียงใหม่"),
            "เชียงราย" to Triple(19.9105, 99.8406, "เชียงราย"),
            "ภูเก็ต" to Triple(7.8804, 98.3923, "ภูเก็ต"),
            "ชลบุรี" to Triple(13.3611, 100.9847, "ชลบุรี"),
            "พัทยา" to Triple(12.9236, 100.8825, "พัทยา ชลบุรี"),
            "ขอนแก่น" to Triple(16.4419, 102.8360, "ขอนแก่น"),
            "โคราช" to Triple(14.9799, 102.0977, "นครราชสีมา"),
            "นครราชสีมา" to Triple(14.9799, 102.0977, "นครราชสีมา"),
            "หาดใหญ่" to Triple(7.0086, 100.4747, "หาดใหญ่ สงขลา"),
            "สงขลา" to Triple(7.1898, 100.5954, "สงขลา"),
            "ระยอง" to Triple(12.6814, 101.2816, "ระยอง"),
            "นนทบุรี" to Triple(13.8621, 100.5144, "นนทบุรี"),
            "ปทุมธานี" to Triple(14.0208, 100.5250, "ปทุมธานี"),
            "สมุทรปราการ" to Triple(13.5991, 100.5998, "สมุทรปราการ"),
            "อยุธยา" to Triple(14.3532, 100.5689, "พระนครศรีอยุธยา"),
            "อุดรธานี" to Triple(17.4138, 102.7872, "อุดรธานี"),
            "อุบลราชธานี" to Triple(15.2287, 104.8567, "อุบลราชธานี"),
            "สุราษฎร์ธานี" to Triple(9.1382, 99.3217, "สุราษฎร์ธานี"),
            "สิชล" to Triple(9.0067, 99.9006, "สิชล นครศรีธรรมราช"),
            "นครศรีธรรมราช" to Triple(8.4304, 99.9631, "นครศรีธรรมราช"),
            "กระบี่" to Triple(8.0863, 98.9063, "กระบี่"),
            "ตรัง" to Triple(7.5594, 99.6114, "ตรัง"),
            "ชุมพร" to Triple(10.4930, 99.1800, "ชุมพร"),
            "พัทลุง" to Triple(7.6167, 100.0740, "พัทลุง")
        )

        val MARKET_ALIASES = mapOf(
            "ทองคำ" to ("OANDA:XAUUSD" to "ทองคำโลก (USD/ออนซ์)"),
            "ทอง" to ("OANDA:XAUUSD" to "ทองคำโลก (USD/ออนซ์)"),
            "ราคาทอง" to ("OANDA:XAUUSD" to "ทองคำโลก (USD/ออนซ์)"),
            "gold" to ("OANDA:XAUUSD" to "ทองคำโลก (USD/ออนซ์)"),
            "xauusd" to ("OANDA:XAUUSD" to "ทองคำโลก (USD/ออนซ์)"),
            "เงิน" to ("TVC:SILVER" to "โลหะเงิน"),
            "silver" to ("TVC:SILVER" to "โลหะเงิน"),
            "บิทคอยน์" to ("BINANCE:BTCUSDT" to "บิทคอยน์ (BTC)"),
            "bitcoin" to ("BINANCE:BTCUSDT" to "บิทคอยน์ (BTC)"),
            "btc" to ("BINANCE:BTCUSDT" to "บิทคอยน์ (BTC)"),
            "อีเธอเรียม" to ("BINANCE:ETHUSDT" to "อีเธอเรียม (ETH)"),
            "ethereum" to ("BINANCE:ETHUSDT" to "อีเธอเรียม (ETH)"),
            "eth" to ("BINANCE:ETHUSDT" to "อีเธอเรียม (ETH)"),
            "หุ้นไทย" to ("SET:SET" to "ดัชนี SET"),
            "ดัชนีหุ้นไทย" to ("SET:SET" to "ดัชนี SET"),
            "set" to ("SET:SET" to "ดัชนี SET"),
            "set50" to ("SET:SET50" to "SET50"),
            "ดอลลาร์" to ("FX_IDC:USDTHB" to "ดอลลาร์/บาท"),
            "ค่าเงินบาท" to ("FX_IDC:USDTHB" to "ดอลลาร์/บาท"),
            "usdthb" to ("FX_IDC:USDTHB" to "ดอลลาร์/บาท"),
            "น้ำมันดิบ" to ("NYMEX:CL1!" to "น้ำมันดิบ WTI"),
            "wti" to ("NYMEX:CL1!" to "น้ำมันดิบ WTI"),
            "brent" to ("ICEEUR:BRN1!" to "น้ำมันดิบ Brent"),
            "s&p500" to ("SP:SPX" to "S&P 500"),
            "sp500" to ("SP:SPX" to "S&P 500"),
            "nasdaq" to ("NASDAQ:NDX" to "Nasdaq 100"),
            "dow" to ("DJ:DJI" to "Dow Jones")
        )

        /** Extracts Gasohol 95 price from Bangchak API JSON (handles both Thai "แก๊สโซฮอล์ 95" & English "gasohol 95"). */
        fun extractGasohol95Price(oilJson: JSONObject?): Double {
            val prices = oilJson?.optJSONArray("prices") ?: return 0.0
            for (i in 0 until prices.length()) {
                val item = prices.optJSONObject(i) ?: continue
                val n = item.optString("name", "").lowercase()
                val p = item.optDouble("price_now", 0.0)
                if (p > 0.0 && n.contains("95") && (n.contains("แก๊สโซฮอล์") || n.contains("gasohol"))) {
                    return p
                }
            }
            return 0.0
        }

        /** Extracts standard Diesel price from Bangchak API JSON (Thai "ไฮดีเซล" / "ดีเซล" or English "diesel"). */
        fun extractDieselPrice(oilJson: JSONObject?): Double {
            val prices = oilJson?.optJSONArray("prices") ?: return 0.0
            for (i in 0 until prices.length()) {
                val item = prices.optJSONObject(i) ?: continue
                val n = item.optString("name", "").lowercase()
                val p = item.optDouble("price_now", 0.0)
                val isPremium = n.contains("premium") || n.contains("พรีเมียม") || n.contains("b20")
                if (p > 0.0 && !isPremium && (n.contains("ดีเซล") || n.contains("diesel"))) {
                    return p
                }
            }
            return 0.0
        }

        /** Maps Thai/English voice queries to Yahoo Finance watchlist chart symbols for the Home chart overlay. */
        fun resolveChartSymbol(rawQuery: String): String {
            val q = rawQuery.trim().lowercase()
            return when {
                q.isEmpty() || q.contains("ทอง") || q.contains("gold") || q.contains("xau") -> "GC=F"
                q.contains("บิตคอย") || q.contains("บิทคอย") || q.contains("bitcoin") || q.contains("btc") -> "BTC-USD"
                q.contains("อินวิเดีย") || q.contains("nvidia") || q.contains("nvda") -> "NVDA"
                q.contains("เทสลา") || q.contains("tesla") || q.contains("tsla") -> "TSLA"
                q.contains("ปตท") || q.contains("ptt") -> "PTT.BK"
                q.contains("หุ้นไทย") || q.contains("set") -> "^SET.BK"
                q.contains("แอปเปิล") || q.contains("apple") || q.contains("aapl") -> "AAPL"
                else -> rawQuery.trim().uppercase().ifBlank { "GC=F" }
            }
        }
    }
}
