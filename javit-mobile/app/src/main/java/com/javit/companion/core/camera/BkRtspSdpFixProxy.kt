package com.javit.companion.core.camera

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight local loopback RTSP proxy (`127.0.0.1:<ephemeral>`) that transparently fixes
 * EZVIZ C6N / Hikvision legacy firmware (`v5.3.2`) quirks for Google Media3 ExoPlayer:
 * 1. Patches empty `sprop-parameter-sets=` in SDP `200 OK` (prevents `IllegalArgumentException: empty sprop value`),
 *    letting MediaCodec auto-reconfigure to real in-band SPS/PPS frames on the first IDR!
 * 2. Rewrites `Content-Base` & `a=control` authorities for loopback routing and recalculates `Content-Length`.
 * 3. Keeps Basic auth cleanly when camera advertises both Digest and Basic so loopback URI rewrite never breaks auth.
 * 4. Passes interleaved RTP-over-TCP (`$` 0x24) frames through as raw binary with zero decoding overhead.
 */
class BkRtspSdpFixProxy(
    private val targetRtspUrl: String
) : Closeable {
    private val parsed: URI = URI(targetRtspUrl)
    private val remoteHost: String = parsed.host ?: throw IllegalArgumentException("Invalid RTSP host")
    private val remotePort: Int = if (parsed.port > 0) parsed.port else 554
    private val remoteAuthority: String = "$remoteHost:$remotePort"

    private val running = AtomicBoolean(true)
    private val server: ServerSocket = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val localPort: Int = server.localPort
    private val localAuthority: String = "127.0.0.1:$localPort"

    val localRtspUrl: String = buildLocalUrl()

    private val acceptThread: Thread = Thread({ acceptLoop() }, "bk-rtsp-proxy").apply {
        isDaemon = true
        start()
    }

    private fun buildLocalUrl(): String {
        val userInfo = parsed.rawUserInfo?.let { "$it@" }.orEmpty()
        val path = parsed.rawPath.orEmpty().ifBlank { "/h264_stream" }
        val query = parsed.rawQuery?.let { "?$it" }.orEmpty()
        return "rtsp://$userInfo$localAuthority$path$query"
    }

    private fun acceptLoop() {
        while (running.get() && !server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: Throwable) {
                break
            }
            Thread({ bridgeSession(client) }, "bk-rtsp-sess").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun bridgeSession(client: Socket) {
        var upstream: Socket? = null
        try {
            client.tcpNoDelay = true
            upstream = Socket(remoteHost, remotePort).apply {
                tcpNoDelay = true
                soTimeout = 15_000
            }
            val cIn = BufferedInputStream(client.getInputStream(), 16_384)
            val cOut = client.getOutputStream()
            val uIn = BufferedInputStream(upstream.getInputStream(), 32_768)
            val uOut = upstream.getOutputStream()

            val c2u = Thread({ forwardClientToCamera(cIn, uOut) }, "bk-rtsp-c2u").apply {
                isDaemon = true
                start()
            }
            forwardCameraToClient(uIn, cOut)
            c2u.interrupt()
        } catch (_: Throwable) {
            // Normal teardown
        } finally {
            runCatching { client.close() }
            runCatching { upstream?.close() }
        }
    }

    private fun forwardClientToCamera(inp: BufferedInputStream, out: OutputStream) {
        try {
            while (running.get()) {
                inp.mark(1)
                val first = inp.read()
                if (first < 0) break
                if (first == 0x24) { // Interleaved RTCP/RTP binary frame '$'
                    if (!forwardInterleavedFrame(inp, out)) break
                    continue
                }
                inp.reset()
                val headerBytes = readUntilHeaderEnd(inp) ?: break
                val headers = headerBytes.toString(Charsets.ISO_8859_1)
                val contentLen = extractContentLength(headers)
                val body = if (contentLen > 0) readExact(inp, contentLen) ?: break else ByteArray(0)
                val rewrittenHeaders = rewriteClientRequest(headers, localAuthority, remoteAuthority)
                out.write(rewrittenHeaders.toByteArray(Charsets.ISO_8859_1))
                if (body.isNotEmpty()) out.write(body)
                out.flush()
            }
        } catch (_: Throwable) {
            // Session closed
        }
    }

    private fun forwardCameraToClient(inp: BufferedInputStream, out: OutputStream) {
        try {
            while (running.get()) {
                inp.mark(1)
                val first = inp.read()
                if (first < 0) break
                if (first == 0x24) { // Interleaved RTP/RTCP binary frame '$'
                    if (!forwardInterleavedFrame(inp, out)) break
                    continue
                }
                inp.reset()
                val headerBytes = readUntilHeaderEnd(inp) ?: break
                val headers = headerBytes.toString(Charsets.ISO_8859_1)
                val contentLen = extractContentLength(headers)
                val bodyBytes = if (contentLen > 0) readExact(inp, contentLen) ?: break else ByteArray(0)
                val bodyText = if (bodyBytes.isNotEmpty()) bodyBytes.toString(Charsets.ISO_8859_1) else ""
                val (patchedHeaders, patchedBody) = patchRtspResponse(headers, bodyText, remoteAuthority, localAuthority)
                out.write(patchedHeaders.toByteArray(Charsets.ISO_8859_1))
                if (patchedBody.isNotEmpty()) {
                    out.write(patchedBody.toByteArray(Charsets.ISO_8859_1))
                }
                out.flush()
            }
        } catch (_: Throwable) {
            // Session closed
        }
    }

    private fun forwardInterleavedFrame(inp: InputStream, out: OutputStream): Boolean {
        val hdr3 = readExact(inp, 3) ?: return false
        val len = ((hdr3[1].toInt() and 0xFF) shl 8) or (hdr3[2].toInt() and 0xFF)
        out.write(0x24)
        out.write(hdr3)
        if (len > 0) {
            val payload = readExact(inp, len) ?: return false
            out.write(payload)
        }
        out.flush()
        return true
    }

    private fun readUntilHeaderEnd(inp: InputStream): ByteArray? {
        val buf = ByteArrayOutputStream(512)
        var state = 0
        while (true) {
            val b = inp.read()
            if (b < 0) return if (buf.size() > 0) buf.toByteArray() else null
            buf.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> return buf.toByteArray()
                b == '\r'.code -> 1
                else -> 0
            }
            if (buf.size() > 65_536) return null
        }
    }

    private fun readExact(inp: InputStream, count: Int): ByteArray? {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = inp.read(out, offset, count - offset)
            if (n < 0) return null
            offset += n
        }
        return out
    }

    override fun close() {
        running.set(false)
        runCatching { server.close() }
        acceptThread.interrupt()
    }

    companion object {
        // Valid H.264 Baseline SPS+PPS fallback; MediaCodec immediately reconfigures when EZVIZ sends in-band IDR SPS/PPS!
        const val FALLBACK_H264_SPROP = "Z0IAKeKQFge2BqwYBBuHiRFQ,aM48gA=="
        private val contentLengthRegex = Regex("(?im)^Content-Length\\s*:\\s*(\\d+)")
        // Use [ \t]* (NEVER \s*) so \r\n line endings are strictly preserved for Media3 SessionDescriptionParser!
        private val emptySpropRegex = Regex("(?i)sprop-parameter-sets=[ \\t]*(?=;|\\r|\\n|$)")

        fun extractContentLength(headers: String): Int =
            contentLengthRegex.find(headers)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0

        fun rewriteClientRequest(headers: String, localAuthority: String, remoteAuthority: String): String {
            return headers.replace("rtsp://$localAuthority", "rtsp://$remoteAuthority")
        }

        /** Pure unit-testable RTSP response patcher (fixes EZVIZ C6N empty `sprop-parameter-sets=` & loopback URIs). */
        fun patchRtspResponse(
            headers: String,
            body: String,
            remoteAuthority: String,
            localAuthority: String
        ): Pair<String, String> {
            var h = headers
            // If 401 advertises BOTH Digest and Basic (as EZVIZ C6N does), keep Basic so loopback URI rewrite never breaks auth
            if (h.contains("401") && h.contains("WWW-Authenticate: Digest", ignoreCase = true) &&
                h.contains("WWW-Authenticate: Basic", ignoreCase = true)
            ) {
                h = h.replace(Regex("(?im)^WWW-Authenticate\\s*:\\s*Digest[^\\r\\n]*\\r?\\n"), "")
            }
            h = h.replace("rtsp://$remoteAuthority", "rtsp://$localAuthority")

            var b = body
            if (b.isNotEmpty()) {
                b = b.replace("rtsp://$remoteAuthority", "rtsp://$localAuthority")
                b = emptySpropRegex.replace(b, "sprop-parameter-sets=$FALLBACK_H264_SPROP")
                val newLen = b.toByteArray(Charsets.ISO_8859_1).size
                if (contentLengthRegex.containsMatchIn(h)) {
                    h = contentLengthRegex.replace(h, "Content-Length: $newLen")
                }
            }
            return h to b
        }
    }
}
