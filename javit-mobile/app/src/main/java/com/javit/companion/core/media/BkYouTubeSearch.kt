package com.javit.companion.core.media

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class YouTubeTrack(
    val videoId: String,
    val title: String,
    val channel: String = "",
    val duration: String = ""
) {
    val watchUrl: String get() = "https://m.youtube.com/watch?v=$videoId"
}

/**
 * Zero-API-Key YouTube search resolver using standard HTTPS search page parsing (`ytInitialData`)
 * with regex fallback so voice requests like "เปิดเพลง ..." always resolve to real playable video IDs.
 */
object BkYouTubeSearch {
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val initialDataRegex = Regex("""(?:var\s+ytInitialData|window\["ytInitialData"\])\s*=\s*(\{.+?\})\s*;\s*(?:</script>|var\s|window\[)""", RegexOption.DOT_MATCHES_ALL)
    private val videoIdFallbackRegex = Regex(""""videoId"\s*:\s*"([A-Za-z0-9_-]{11})"""")

    fun search(query: String, limit: Int = 6): List<YouTubeTrack> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val url = "https://www.youtube.com/results?search_query=$encoded&hl=th&gl=TH"
        val req = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            )
            .header("Accept-Language", "th-TH,th;q=0.9,en;q=0.8")
            .build()
        val list = runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val html = resp.body?.string().orEmpty()
                parseSearchHtml(html, limit)
            }
        }.getOrDefault(emptyList())
        if (list.isEmpty()) return emptyList()
        // If first track fell back to raw videoId title, resolve real title & channel via free YouTube oEmbed
        val first = list.first()
        if (first.title.startsWith("YouTube (")) {
            val resolved = fetchOEmbedMeta(first.videoId)
            if (resolved != null) {
                return listOf(first.copy(title = resolved.first, channel = resolved.second)) + list.drop(1)
            }
        }
        return list
    }

    private fun fetchOEmbedMeta(videoId: String): Pair<String, String>? = runCatching {
        val u = "https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$videoId&format=json"
        val req = Request.Builder().url(u).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val o = JSONObject(resp.body?.string().orEmpty())
            val title = o.optString("title", "").trim()
            val author = o.optString("author_name", "").trim()
            if (title.isNotEmpty()) title to author else null
        }
    }.getOrNull()

    /** Pure unit-testable parser for YouTube search HTML (`ytInitialData` JSON + regex fallback). */
    fun parseSearchHtml(html: String, limit: Int = 6): List<YouTubeTrack> {
        if (html.isBlank()) return emptyList()
        val results = mutableListOf<YouTubeTrack>()
        val seen = HashSet<String>()

        val match = initialDataRegex.find(html)
        if (match != null) {
            runCatching {
                val root = JSONObject(match.groupValues[1])
                collectVideoRenderers(root, results, seen, limit)
            }
        }

        if (results.isEmpty()) {
            for (m in videoIdFallbackRegex.findAll(html)) {
                val id = m.groupValues[1]
                if (seen.add(id)) {
                    results += YouTubeTrack(videoId = id, title = "YouTube ($id)")
                    if (results.size >= limit) break
                }
            }
        }
        return results
    }

    private fun collectVideoRenderers(
        node: Any?,
        out: MutableList<YouTubeTrack>,
        seen: MutableSet<String>,
        limit: Int
    ) {
        if (out.size >= limit || node == null) return
        when (node) {
            is JSONObject -> {
                val vr = node.optJSONObject("videoRenderer")
                if (vr != null) {
                    val id = vr.optString("videoId", "").trim()
                    if (id.length == 11 && seen.add(id)) {
                        val title = extractText(vr.optJSONObject("title")).ifBlank { "YouTube ($id)" }
                        val channel = extractText(vr.optJSONObject("ownerText"))
                            .ifBlank { extractText(vr.optJSONObject("longBylineText")) }
                        val duration = extractText(vr.optJSONObject("lengthText"))
                        out += YouTubeTrack(
                            videoId = id,
                            title = title,
                            channel = channel,
                            duration = duration
                        )
                        if (out.size >= limit) return
                    }
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) {
                    val k = keys.next()
                    collectVideoRenderers(node.opt(k), out, seen, limit)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= limit) return
                    collectVideoRenderers(node.opt(i), out, seen, limit)
                }
            }
        }
    }

    private fun extractText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText", "").trim()
        if (simple.isNotEmpty()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text", "").orEmpty())
        }
        return sb.toString().trim()
    }
}
