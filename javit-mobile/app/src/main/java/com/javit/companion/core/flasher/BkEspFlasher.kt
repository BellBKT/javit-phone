package com.javit.companion.core.flasher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import kotlin.coroutines.resume

data class FirmwareCatalogItem(
    val id: String,
    val titleTh: String,
    val boardTh: String,
    val descriptionTh: String,
    val fileName: String,
    val downloadUrl: String,
    val flashOffset: Long,   // 0x0 for -factory.bin, 0x10000 for -app.bin
    val isFactory: Boolean = true,
    val boardType: String = "ES3C28P",
    val latestVersion: String = "",
    val otaAppFileName: String? = null,
    val otaAppUrl: String? = null
)

data class DetectedUsbBoard(
    val deviceName: String,
    val vendorId: Int,
    val productId: Int,
    val driverKind: String,  // CDC_ESP32 | CH340 | CP210X | FTDI
    val labelTh: String
)

data class FlashProgress(
    val stage: String,
    val percent: Int,        // 0..100
    val detail: String = "",
    val running: Boolean = false,
    val error: String = "",
    val done: Boolean = false
)

/**
 * Pure Kotlin Android USB-OTG + Wi-Fi OTA ESP32/ESP32-S3 Firmware Flasher (zero external USB library needed!).
 * Implements Espressif's SLIP ROM Bootloader protocol:
 * - Native ESP32-S3 USB-CDC/JTAG (`0x303A:0x1001`) — ES3C28P & ESP32-S3 Super Mini
 * - CH340/CH341 (`0x1A86`), CP210x (`0x10C4`), FTDI (`0x0403`)
 * - SYNC -> READ_REG Chip Detect -> SPI_ATTACH -> zlib FLASH_DEFL_BEGIN/DATA/END -> Auto-Reboot!
 */
class BkEspFlasher(private val context: Context?) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    fun firmwareCacheDir(): File? = context?.let { File(it.filesDir, "firmware").apply { mkdirs() } }

    fun cachedFirmwareFile(item: FirmwareCatalogItem): File? {
        val dir = firmwareCacheDir() ?: return null
        val f = File(dir, item.fileName)
        return if (f.exists() && f.length() > 16_384L) f else null
    }

    /** Lists compatible ESP32 USB-OTG boards currently connected to the phone. */
    fun listUsbBoards(): List<DetectedUsbBoard> {
        val mgr = context?.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return mgr.deviceList.values.mapNotNull { dev -> classifyUsbDevice(dev) }
    }

    /** Downloads a catalog `.bin` into local app storage (`files/firmware/`) with live progress. */
    suspend fun downloadFirmware(
        item: FirmwareCatalogItem,
        onProgress: (FlashProgress) -> Unit
    ): Result<File> = downloadBinaryUrl(item.downloadUrl, item.fileName, onProgress)

    /** Downloads the OTA `-app.bin` for a catalog item (used for 1-Tap Wi-Fi OTA updates). */
    suspend fun downloadOtaApp(
        item: FirmwareCatalogItem,
        onProgress: (FlashProgress) -> Unit
    ): Result<File> {
        val url = item.otaAppUrl ?: return Result.failure(IllegalStateException("รุ่นนี้ไม่มีไฟล์ OTA -app.bin"))
        val name = item.otaAppFileName ?: "${item.id}-app.bin"
        return downloadBinaryUrl(url, name, onProgress)
    }

    private suspend fun downloadBinaryUrl(
        url: String,
        fileName: String,
        onProgress: (FlashProgress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val dir = firmwareCacheDir() ?: return@withContext Result.failure(IllegalStateException("ไม่มีพื้นที่เก็บไฟล์"))
        val dst = File(dir, fileName)
        val tmp = File(dir, "$fileName.part")
        onProgress(FlashProgress("กำลังดาวน์โหลดเฟิร์มแวร์...", 5, fileName, running = true))
        runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "BK-Flasher/1.5").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("ดาวน์โหลดไม่สำเร็จ (HTTP ${resp.code})")
                val body = resp.body ?: error("ไฟล์ว่างเปล่า")
                val total = body.contentLength().coerceAtLeast(1L)
                var got = 0L
                val buf = ByteArray(16_384)
                tmp.outputStream().use { out ->
                    body.byteStream().use { inp ->
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            got += n
                            val pct = ((got * 100L) / total).toInt().coerceIn(1, 99)
                            onProgress(
                                FlashProgress(
                                    stage = "ดาวน์โหลด $fileName",
                                    percent = pct,
                                    detail = "${got / 1024} / ${total / 1024} KB",
                                    running = true
                                )
                            )
                        }
                    }
                }
            }
            require(tmp.length() > 16_384L) { "ไฟล์เฟิร์มแวร์เล็กผิดปกติ (${tmp.length()} ไบต์)" }
            if (dst.exists()) dst.delete()
            check(tmp.renameTo(dst)) { "บันทึกไฟล์เฟิร์มแวร์ไม่สำเร็จ" }
            onProgress(FlashProgress("ดาวน์โหลดเสร็จแล้ว", 100, "${dst.length() / 1024} KB พร้อมใช้งาน", done = true))
            dst
        }.onFailure {
            tmp.delete()
            onProgress(FlashProgress("ดาวน์โหลดล้มเหลว", 0, error = it.message ?: "Error"))
        }
    }

    /** Flashes an ESP32/ESP32-S3 board directly via Android USB-OTG using Espressif SLIP ROM protocol. */
    suspend fun flashViaUsbOtg(
        firmwareBytes: ByteArray,
        flashOffset: Long = 0x0L,
        onProgress: (FlashProgress) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val ctx = context ?: return@withContext Result.failure(IllegalStateException("ไม่มี Android Context"))
        val mgr = ctx.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: return@withContext Result.failure(IllegalStateException("มือถือไม่รองรับ USB-OTG Host"))

        val targetPair = mgr.deviceList.values.firstNotNullOfOrNull { dev ->
            classifyUsbDevice(dev)?.let { dev to it }
        } ?: return@withContext Result.failure(
            IllegalStateException("ยังไม่พบบอร์ด ESP32 บนพอร์ต USB-OTG — เสียบสาย OTG แล้วลองกดสแกนใหม่")
        )
        val (usbDev, info) = targetPair

        if (!mgr.hasPermission(usbDev)) {
            onProgress(FlashProgress("กำลังขอสิทธิ์ USB-OTG...", 2, info.labelTh, running = true))
            val granted = requestUsbPermission(ctx, mgr, usbDev)
            if (!granted) {
                return@withContext Result.failure(IllegalStateException("ผู้ใช้ไม่อนุญาตสิทธิ์ USB-OTG"))
            }
        }

        val conn = mgr.openDevice(usbDev)
            ?: return@withContext Result.failure(IllegalStateException("เปิดพอร์ต USB ไม่ได้ กรุณาถอดเสียบใหม่"))

        var claimedIfaces = emptyList<UsbInterface>()
        try {
            onProgress(FlashProgress("กำลังเปิดพอร์ตสื่อสาร...", 5, info.labelTh, running = true))
            val transport = openSerialTransport(usbDev, conn, info.driverKind)
                ?: return@withContext Result.failure(IllegalStateException("ไม่พบ Bulk Endpoint บนอุปกรณ์ USB นี้"))
            claimedIfaces = transport.interfaces

            // Configure 115200 8N1 for ROM Bootloader handshake
            transport.configureBaud(115200)

            // Try gentle auto-bootloader DTR/RTS pulse first
            onProgress(FlashProgress("กำลังเชื่อม ROM Bootloader (SYNC)...", 8, "หากค้างให้กดปุ่ม BOOT ค้างแล้วกด Reset/เสียบสายใหม่", running = true))
            transport.pulseBootloader()
            Thread.sleep(120)
            transport.drainInput()

            var synced = false
            for (attempt in 1..10) {
                if (romSync(transport)) {
                    synced = true
                    break
                }
                Thread.sleep(80)
            }
            if (!synced) {
                return@withContext Result.failure(
                    IllegalStateException("ไม่พบ Bootloader — กรุณากดปุ่ม BOOT ค้างไว้ขณะเสียบสาย USB-OTG แล้วกดแฟลชอีกครั้ง")
                )
            }

            // Detect Chip Magic at 0x40001000
            val magic = romReadReg(transport, 0x40001000L) ?: 0L
            val isPlainEsp32 = (magic == 0x00F01D83L)
            val chipName = when (magic) {
                0x00000009L, 0x09000000L -> "ESP32-S3"
                0x00F01D83L -> "ESP32"
                0x6921506FL, 0x1B31506FL -> "ESP32-C3"
                0x000007C6L -> "ESP32-S2"
                else -> "ESP32-S3 (0x${magic.toString(16)})"
            }
            onProgress(FlashProgress("พบชิป $chipName!", 12, "กำลังเชื่อมต่อ SPI Flash...", running = true))

            // Attach SPI Flash (8 zero bytes)
            val attachOk = romCommand(transport, CMD_SPI_ATTACH, ByteArray(8), timeoutMs = 2000)
            if (!attachOk) {
                return@withContext Result.failure(IllegalStateException("SPI_ATTACH ไม่สำเร็จบน $chipName"))
            }

            // Compress firmware with zlib for 3x faster flashing via FLASH_DEFL_BEGIN/DATA/END
            onProgress(FlashProgress("กำลังบีบอัดเฟิร์มแวร์ (zlib)...", 15, "${firmwareBytes.size / 1024} KB", running = true))
            val compressed = zlibCompress(firmwareBytes)
            val blockSize = 4096
            val numBlocks = (compressed.size + blockSize - 1) / blockSize

            // FLASH_DEFL_BEGIN: ESP32-S3/C3 ROM takes 20 bytes (5th word = encrypted=0); classic ESP32 takes 16 bytes
            val beginPayload = buildFlashBeginPayload(
                uncompressedSize = firmwareBytes.size,
                numBlocks = numBlocks,
                blockSize = blockSize,
                offset = flashOffset,
                includeEncryptedWord = !isPlainEsp32
            )
            onProgress(
                FlashProgress(
                    "กำลังลบหน่วยความจำ Flash ($chipName)...",
                    18,
                    "บีบอัดแล้ว ${compressed.size / 1024} KB ($numBlocks บล็อก)",
                    running = true
                )
            )
            if (!romCommand(transport, CMD_FLASH_DEFL_BEGIN, beginPayload, timeoutMs = 15_000)) {
                return@withContext Result.failure(IllegalStateException("FLASH_DEFL_BEGIN ล้มเหลว (ตรวจสอบ offset 0x${flashOffset.toString(16)})"))
            }

            val startMs = System.currentTimeMillis()
            for (seq in 0 until numBlocks) {
                val from = seq * blockSize
                val to = minOf(compressed.size, from + blockSize)
                val chunk = compressed.copyOfRange(from, to)
                val pkt = buildFlashDataPayload(chunk, seq)
                val csum = espChecksum(chunk)
                if (!romCommand(transport, CMD_FLASH_DEFL_DATA, pkt, checksum = csum, timeoutMs = 6000)) {
                    return@withContext Result.failure(IllegalStateException("เขียนข้อมูลล้มเหลวที่บล็อก ${seq + 1}/$numBlocks"))
                }
                if (seq % 4 == 0 || seq == numBlocks - 1) {
                    val pct = 20 + ((seq + 1) * 76) / numBlocks
                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000.0).coerceAtLeast(0.1)
                    val kbps = (to / 1024.0) / elapsedSec
                    onProgress(
                        FlashProgress(
                            stage = "กำลังแฟลช $chipName...",
                            percent = pct.coerceIn(20, 96),
                            detail = "${to / 1024}/${compressed.size / 1024} KB · ${"%.1f".format(kbps)} KB/s",
                            running = true
                        )
                    )
                }
            }

            // Clear ESP32-S3 FORCE_DOWNLOAD_BOOT latch (RTC_CNTL_OPTION1_REG 0x6000812C = 0) before reboot!
            if (!isPlainEsp32) {
                val clearLatch = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(0x6000812C).putInt(0).putInt(1).putInt(0).array()
                romCommand(transport, CMD_WRITE_REG, clearLatch, timeoutMs = 1000)
            }
            // FLASH_DEFL_END: 0 = reboot into new firmware!
            onProgress(FlashProgress("กำลังรีสตาร์ตบอร์ดเข้าเฟิร์มแวร์ใหม่...", 98, chipName, running = true))
            val endPayload = leInt32(0)
            romCommand(transport, CMD_FLASH_DEFL_END, endPayload, timeoutMs = 3000)
            transport.hardReset()

            val msg = "แฟลช $chipName สำเร็จ (${firmwareBytes.size / 1024} KB)! หากจอไม่ติดให้ถอดสาย USB แล้วเสียบไฟใหม่ 1 ครั้ง"
            onProgress(FlashProgress("แฟลชสำเร็จแล้ว!", 100, msg, done = true))
            Result.success(msg)
        } catch (e: Throwable) {
            val err = e.message ?: "แฟลช USB-OTG ล้มเหลว"
            onProgress(FlashProgress("แฟลชไม่สำเร็จ", 0, error = err))
            Result.failure(e)
        } finally {
            claimedIfaces.forEach { runCatching { conn.releaseInterface(it) } }
            runCatching { conn.close() }
        }
    }

    /** Uploads an `-app.bin` firmware over Wi-Fi OTA (`POST http://<boardIp>/ota` or `/update`) with live progress. */
    suspend fun flashViaWifiOta(
        boardIp: String,
        appBinBytes: ByteArray,
        onProgress: (FlashProgress) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanIp = boardIp.trim().removePrefix("http://").removePrefix("https://").substringBefore("/")
        if (cleanIp.isBlank()) return@withContext Result.failure(IllegalArgumentException("กรุณาเลือกบอร์ดหรือกรอก IP ของบอร์ด"))
        onProgress(FlashProgress("กำลังเชื่อมต่อ Wi-Fi OTA...", 8, "http://$cleanIp/ota (${appBinBytes.size / 1024} KB)", running = true))
        val endpoints = listOf("/ota", "/update")
        var lastErr = "เชื่อมต่อบอร์ดไม่ได้"
        for (ep in endpoints) {
            val res = runCatching {
                val streamBody = object : RequestBody() {
                    override fun contentType(): MediaType = "application/octet-stream".toMediaType()
                    override fun contentLength(): Long = appBinBytes.size.toLong()
                    override fun writeTo(sink: BufferedSink) {
                        val total = appBinBytes.size.coerceAtLeast(1)
                        var off = 0
                        val chunk = 16_384
                        var lastPct = -1
                        while (off < appBinBytes.size) {
                            val n = minOf(chunk, appBinBytes.size - off)
                            sink.write(appBinBytes, off, n)
                            off += n
                            val pct = 10 + ((off.toLong() * 85L) / total).toInt()
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(
                                    FlashProgress(
                                        stage = "กำลังอัปโหลดเฟิร์มแวร์ OTA ($cleanIp)...",
                                        percent = pct.coerceIn(10, 95),
                                        detail = "${off / 1024} / ${total / 1024} KB",
                                        running = true
                                    )
                                )
                            }
                        }
                    }
                }
                val mp = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("firmware", "firmware.bin", streamBody)
                    .build()
                val req = Request.Builder().url("http://$cleanIp$ep").header("Connection", "close").post(mp).build()
                http.newCall(req).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty().take(120)
                    if (!resp.isSuccessful) error("HTTP ${resp.code}: $txt")
                    "อัปเดต OTA ผ่าน $cleanIp$ep สำเร็จ! บอร์ดกำลังรีสตาร์ตเข้าเวอร์ชันใหม่"
                }
            }
            if (res.isSuccess) {
                val msg = res.getOrThrow()
                onProgress(FlashProgress("อัปเดต Wi-Fi OTA สำเร็จ!", 100, msg, done = true))
                return@withContext Result.success(msg)
            }
            lastErr = res.exceptionOrNull()?.message ?: lastErr
        }
        onProgress(FlashProgress("อัปเดต Wi-Fi OTA ไม่สำเร็จ", 0, error = lastErr))
        Result.failure(IllegalStateException(lastErr))
    }

    private suspend fun requestUsbPermission(ctx: Context, mgr: UsbManager, dev: UsbDevice): Boolean =
        suspendCancellableCoroutine { cont ->
            val action = "${ctx.packageName}.USB_FLASH_PERM"
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    if (intent?.action != action) return
                    runCatching { ctx.unregisterReceiver(this) }
                    val ok = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (cont.isActive) cont.resume(ok)
                }
            }
            val filter = IntentFilter(action)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                ctx.registerReceiver(receiver, filter)
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(ctx, 0, Intent(action).setPackage(ctx.packageName), flags)
            mgr.requestPermission(dev, pi)
            cont.invokeOnCancellation { runCatching { ctx.unregisterReceiver(receiver) } }
        }

    // ---- Low-Level USB Serial Transport (ESP32-S3 CDC, CH340, CP210x, FTDI) ----

    private class UsbSerialTransport(
        val conn: UsbDeviceConnection,
        val driverKind: String,
        val interfaces: List<UsbInterface>,
        val epIn: UsbEndpoint,
        val epOut: UsbEndpoint,
        val ctrlIfaceIndex: Int
    ) {
        fun write(data: ByteArray, timeoutMs: Int = 2000): Boolean {
            var off = 0
            while (off < data.size) {
                val n = minOf(data.size - off, epOut.maxPacketSize.coerceAtLeast(64))
                val slice = data.copyOfRange(off, off + n)
                val sent = conn.bulkTransfer(epOut, slice, n, timeoutMs)
                if (sent <= 0) return false
                off += sent
            }
            return true
        }

        fun read(buf: ByteArray, timeoutMs: Int): Int {
            val n = conn.bulkTransfer(epIn, buf, buf.size, timeoutMs)
            return if (n < 0) 0 else n
        }

        fun drainInput() {
            val tmp = ByteArray(256)
            repeat(8) {
                if (read(tmp, 20) <= 0) return
            }
        }

        fun configureBaud(baud: Int) {
            when (driverKind) {
                "CDC_ESP32" -> {
                    val lineCoding = ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(baud).put(0).put(0).put(8).array()
                    conn.controlTransfer(0x21, 0x20, 0, ctrlIfaceIndex, lineCoding, 7, 500)
                }
                "CP210X" -> {
                    conn.controlTransfer(0x41, 0x00, 0x0001, ctrlIfaceIndex, null, 0, 500) // IFC_ENABLE
                    val b = leInt32(baud)
                    conn.controlTransfer(0x41, 0x1E, 0, ctrlIfaceIndex, b, 4, 500) // SET_BAUDRATE
                }
                "CH340" -> {
                    conn.controlTransfer(0x40, 0xA1, 0, 0, null, 0, 500) // INIT
                    // 115200 baud divisor for CH340
                    conn.controlTransfer(0x40, 0x9A, 0x1312, 0xCC03, null, 0, 500)
                    conn.controlTransfer(0x40, 0x9A, 0x0F2C, 0x0008, null, 0, 500)
                }
                "FTDI" -> {
                    conn.controlTransfer(0x40, 0x00, 0x0000, ctrlIfaceIndex + 1, null, 0, 500) // RESET
                    conn.controlTransfer(0x40, 0x03, 0x001A, ctrlIfaceIndex + 1, null, 0, 500) // 115200
                }
            }
        }

        fun setDtrRts(dtr: Boolean, rts: Boolean) {
            when (driverKind) {
                "CDC_ESP32" -> {
                    val v = (if (dtr) 1 else 0) or (if (rts) 2 else 0)
                    conn.controlTransfer(0x21, 0x22, v, ctrlIfaceIndex, null, 0, 500)
                }
                "CP210X" -> {
                    val v = (if (dtr) 0x0101 else 0x0100) or (if (rts) 0x0202 else 0x0200)
                    conn.controlTransfer(0x41, 0x07, v, ctrlIfaceIndex, null, 0, 500)
                }
                "CH340" -> {
                    val v = ((if (dtr) 0x20 else 0) or (if (rts) 0x40 else 0)).inv() and 0xFF
                    conn.controlTransfer(0x40, 0xA4, v, 0, null, 0, 500)
                }
                "FTDI" -> {
                    val v = (if (dtr) 0x0101 else 0x0100) or (if (rts) 0x0202 else 0x0200)
                    conn.controlTransfer(0x40, 0x01, v, ctrlIfaceIndex + 1, null, 0, 500)
                }
            }
        }

        fun pulseBootloader() {
            if (driverKind == "CDC_ESP32") {
                // Standard Espressif USB-Serial-JTAG ROM download sequence
                setDtrRts(false, false); Thread.sleep(20)
                setDtrRts(true, false); Thread.sleep(20)
                setDtrRts(true, true); Thread.sleep(20)
                setDtrRts(false, true); Thread.sleep(50)
                setDtrRts(false, false)
            } else {
                // Classic EN/IO0 auto-reset transistor circuit
                setDtrRts(false, true); Thread.sleep(100)
                setDtrRts(true, false); Thread.sleep(50)
                setDtrRts(false, false)
            }
        }

        fun hardReset() {
            setDtrRts(false, true); Thread.sleep(80)
            setDtrRts(false, false)
        }
    }

    private fun openSerialTransport(dev: UsbDevice, conn: UsbDeviceConnection, driverKind: String): UsbSerialTransport? {
        val claimed = mutableListOf<UsbInterface>()
        var epIn: UsbEndpoint? = null
        var epOut: UsbEndpoint? = null
        var ctrlIdx = 0

        for (i in 0 until dev.interfaceCount) {
            val iface = dev.getInterface(i)
            if (iface.interfaceClass == UsbConstants.USB_CLASS_COMM) {
                if (conn.claimInterface(iface, true)) {
                    claimed += iface
                    ctrlIdx = iface.id
                }
                continue
            }
            var foundIn: UsbEndpoint? = null
            var foundOut: UsbEndpoint? = null
            for (e in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) foundIn = ep else foundOut = ep
                }
            }
            if (foundIn != null && foundOut != null) {
                if (conn.claimInterface(iface, true)) {
                    claimed += iface
                    epIn = foundIn
                    epOut = foundOut
                    if (driverKind != "CDC_ESP32") ctrlIdx = iface.id
                    break
                }
            }
        }
        if (epIn == null || epOut == null) {
            claimed.forEach { conn.releaseInterface(it) }
            return null
        }
        return UsbSerialTransport(conn, driverKind, claimed, epIn, epOut, ctrlIdx)
    }

    // ---- Espressif SLIP ROM Bootloader Protocol ----

    private fun romSync(t: UsbSerialTransport): Boolean {
        val syncData = ByteArray(36)
        syncData[0] = 0x07; syncData[1] = 0x07; syncData[2] = 0x12; syncData[3] = 0x20
        for (i in 4 until 36) syncData[i] = 0x55
        return romCommand(t, CMD_SYNC, syncData, timeoutMs = 250)
    }

    private fun romReadReg(t: UsbSerialTransport, addr: Long): Long? {
        val pkt = buildSlipRequest(CMD_READ_REG, leInt32(addr.toInt()), 0)
        if (!t.write(pkt, 1000)) return null
        val resp = readSlipResponse(t, CMD_READ_REG, 1000) ?: return null
        if (resp.size < 8) return null
        return ByteBuffer.wrap(resp, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
    }

    private fun romCommand(
        t: UsbSerialTransport,
        op: Int,
        payload: ByteArray,
        checksum: Int = 0,
        timeoutMs: Int = 2000
    ): Boolean {
        val pkt = buildSlipRequest(op, payload, checksum)
        if (!t.write(pkt, timeoutMs)) return false
        val resp = readSlipResponse(t, op, timeoutMs) ?: return false
        // Status bytes sit at the end of ROM response payload (status[0] == 0 means OK)
        if (resp.size < 10) return false
        val statusByte = resp[resp.size - 2].toInt() and 0xFF
        return statusByte == 0
    }

    private fun readSlipResponse(t: UsbSerialTransport, expectedOp: Int, timeoutMs: Int): ByteArray? {
        val deadline = System.currentTimeMillis() + timeoutMs
        val rawBuf = ByteArray(512)
        val frame = ByteArrayOutputStream()
        var inFrame = false
        var escaping = false

        while (System.currentTimeMillis() < deadline) {
            val rem = (deadline - System.currentTimeMillis()).toInt().coerceIn(20, 400)
            val n = t.read(rawBuf, rem)
            if (n <= 0) continue
            for (i in 0 until n) {
                val b = rawBuf[i].toInt() and 0xFF
                if (b == 0xC0) {
                    if (inFrame && frame.size() >= 8) {
                        val decoded = frame.toByteArray()
                        if ((decoded[0].toInt() and 0xFF) == 0x01 && (decoded[1].toInt() and 0xFF) == expectedOp) {
                            return decoded
                        }
                    }
                    frame.reset()
                    inFrame = true
                    escaping = false
                } else if (inFrame) {
                    if (escaping) {
                        frame.write(if (b == 0xDC) 0xC0 else if (b == 0xDD) 0xDB else b)
                        escaping = false
                    } else if (b == 0xDB) {
                        escaping = true
                    } else {
                        frame.write(b)
                    }
                }
            }
        }
        return null
    }

    companion object {
        const val CMD_FLASH_BEGIN = 0x02
        const val CMD_FLASH_DATA = 0x03
        const val CMD_FLASH_END = 0x04
        const val CMD_SYNC = 0x08
        const val CMD_WRITE_REG = 0x09
        const val CMD_READ_REG = 0x0A
        const val CMD_SPI_ATTACH = 0x0D
        const val CMD_FLASH_DEFL_BEGIN = 0x10
        const val CMD_FLASH_DEFL_DATA = 0x11
        const val CMD_FLASH_DEFL_END = 0x12

        val FIRMWARE_CATALOG: List<FirmwareCatalogItem> = listOf(
            FirmwareCatalogItem(
                id = "es3c28p_satellite",
                titleTh = "บอร์ดเดิม ES3C28P 2.8\" → โหมด Satellite (แนะนำ!)",
                boardTh = "ES3C28P (ESP32-S3-N16R8 + จอ 2.8\" + ES8311 + ทัช)",
                descriptionTh = "แปลงบอร์ดหลักเดิมเป็นบอร์ดลูกไร้สาย หน้าหุ่นคลาสสิค + พักจอนาฬิกา/วันที่/สภาพอากาศ + หรี่แสงกลางคืนอัตโนมัติ + คำปลุก + Wi-Fi OTA 1 แตะ",
                fileName = "BK-ES3C28P-Satellite-factory.bin",
                downloadUrl = "https://github.com/BellBKT/javit-phone/releases/download/bk-latest/BK-ES3C28P-Satellite-factory.bin",
                flashOffset = 0x0L,
                isFactory = true,
                boardType = "ES3C28P",
                latestVersion = "1.6.3",
                otaAppFileName = "BK-ES3C28P-Satellite-app.bin",
                otaAppUrl = "https://github.com/BellBKT/javit-phone/releases/download/bk-latest/BK-ES3C28P-Satellite-app.bin"
            ),
            FirmwareCatalogItem(
                id = "s3_supermini_oled",
                titleTh = "บอร์ดรอง ESP32-S3 Super Mini + จอ OLED 0.96\"",
                boardTh = "ESP32-S3 Super Mini (INMP441 + MAX98357A + SSD1306)",
                descriptionTh = "เฟิร์มแวร์บอร์ดลูก v0.5.2 รองรับคำปลุก Hi ESP / Jarvis / Alexa + จอ OLED + ปรับหมุนจอ/แสงจากแอพได้ทันที",
                fileName = "JAVIT-satellite-v0.5.2-factory.bin",
                downloadUrl = "https://github.com/BellBKT/javit-robot-es3c28p/releases/download/satellite-v0.5.2/JAVIT-satellite-v0.5.2-factory.bin",
                flashOffset = 0x0L,
                isFactory = true,
                boardType = "S3_SUPER_MINI",
                latestVersion = "0.5.2",
                otaAppFileName = "JAVIT-satellite-v0.5.2-app.bin",
                otaAppUrl = "https://github.com/BellBKT/javit-robot-es3c28p/releases/download/satellite-v0.5.2/JAVIT-satellite-v0.5.2-app.bin"
            ),
            FirmwareCatalogItem(
                id = "s3_supermini_basic",
                titleTh = "บอร์ดรอง ESP32-S3 Super Mini (ไม่มีจอ)",
                boardTh = "ESP32-S3 Super Mini (INMP441 + MAX98357A)",
                descriptionTh = "เฟิร์มแวร์บอร์ดลูก v0.4.2 สำหรับชุดไม่มีจอ OLED",
                fileName = "JAVIT-satellite-v0.4.2-factory.bin",
                downloadUrl = "https://github.com/BellBKT/javit-robot-es3c28p/releases/download/satellite-v0.4.2/JAVIT-satellite-v0.4.2-factory.bin",
                flashOffset = 0x0L,
                isFactory = true,
                boardType = "S3_SUPER_MINI",
                latestVersion = "0.4.2",
                otaAppFileName = "JAVIT-satellite-v0.4.2-app.bin",
                otaAppUrl = "https://github.com/BellBKT/javit-robot-es3c28p/releases/download/satellite-v0.4.2/JAVIT-satellite-v0.4.2-app.bin"
            ),
            FirmwareCatalogItem(
                id = "es3c28p_main_orig",
                titleTh = "บอร์ดเดิม ES3C28P 2.8\" (เฟิร์มแวร์หลักเดิม v4.9.41)",
                boardTh = "ES3C28P (สำหรับย้อนกลับไปใช้เป็นบอร์ดหลักเดี่ยว)",
                descriptionTh = "เฟิร์มแวร์หลักดั้งเดิมจาก BellBKT/javit-robot-es3c28p เผื่ออยากแฟลชย้อนกลับ",
                fileName = "JAVIT-main-es3c28p-s3p-factory.bin",
                downloadUrl = "https://github.com/BellBKT/javit-robot-es3c28p/releases/download/v4.9.41-main/JAVIT-main-es3c28p-s3p-factory.bin",
                flashOffset = 0x0L,
                isFactory = true,
                boardType = "ES3C28P_MAIN",
                latestVersion = "4.9.41"
            )
        )

        fun catalogForBoardType(boardType: String): FirmwareCatalogItem? = when (boardType) {
            "ES3C28P" -> FIRMWARE_CATALOG.firstOrNull { it.id == "es3c28p_satellite" }
            "S3_SUPER_MINI" -> FIRMWARE_CATALOG.firstOrNull { it.id == "s3_supermini_oled" }
            else -> null
        }

        /** Dynamically updates a catalog entry with live GitHub Release version & `.bin` download URLs (never stuck on old tags!). */
        fun resolveWithRelease(
            item: FirmwareCatalogItem,
            release: com.javit.companion.core.satellite.RemoteReleaseInfo?
        ): FirmwareCatalogItem {
            if (release == null || release.boardType != item.boardType) return item
            // Keep legacy v0.4.2 basic item pinned unless specifically targeting the main OLED/latest entry
            if (item.id == "s3_supermini_basic") return item
            val newerOrSame = com.javit.companion.core.satellite.SatelliteRemoteClient.compareSemver(item.latestVersion, release.version) <= 0
            if (!newerOrSame && item.latestVersion.isNotBlank()) return item
            return item.copy(
                latestVersion = release.version.ifBlank { item.latestVersion },
                fileName = release.factoryFileName ?: item.fileName,
                downloadUrl = release.factoryUrl ?: item.downloadUrl,
                otaAppFileName = release.otaAppFileName ?: item.otaAppFileName,
                otaAppUrl = release.otaAppUrl ?: item.otaAppUrl
            )
        }

        fun classifyUsbDevice(dev: UsbDevice): DetectedUsbBoard? {
            val vid = dev.vendorId
            val pid = dev.productId
            return when {
                vid == 0x303A -> DetectedUsbBoard(dev.deviceName, vid, pid, "CDC_ESP32", "Espressif ESP32-S3 Native USB (0x303A:${pid.toString(16)})")
                vid == 0x1A86 -> DetectedUsbBoard(dev.deviceName, vid, pid, "CH340", "CH340/CH341 USB-Serial (0x1A86:${pid.toString(16)})")
                vid == 0x10C4 -> DetectedUsbBoard(dev.deviceName, vid, pid, "CP210X", "Silicon Labs CP210x (0x10C4:${pid.toString(16)})")
                vid == 0x0403 -> DetectedUsbBoard(dev.deviceName, vid, pid, "FTDI", "FTDI USB-Serial (0x0403:${pid.toString(16)})")
                else -> null
            }
        }

        fun slipEncode(raw: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(raw.size + 16)
            out.write(0xC0)
            for (b in raw) {
                when (val u = b.toInt() and 0xFF) {
                    0xC0 -> { out.write(0xDB); out.write(0xDC) }
                    0xDB -> { out.write(0xDB); out.write(0xDD) }
                    else -> out.write(u)
                }
            }
            out.write(0xC0)
            return out.toByteArray()
        }

        fun buildSlipRequest(op: Int, payload: ByteArray, checksum: Int = 0): ByteArray {
            val hdr = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
                .put(0x00)
                .put(op.toByte())
                .putShort(payload.size.toShort())
                .putInt(checksum)
                .put(payload)
                .array()
            return slipEncode(hdr)
        }

        fun buildFlashBeginPayload(
            uncompressedSize: Int,
            numBlocks: Int,
            blockSize: Int,
            offset: Long,
            includeEncryptedWord: Boolean
        ): ByteArray {
            val cap = if (includeEncryptedWord) 20 else 16
            val bb = ByteBuffer.allocate(cap).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(uncompressedSize)
                .putInt(numBlocks)
                .putInt(blockSize)
                .putInt(offset.toInt())
            if (includeEncryptedWord) bb.putInt(0)
            return bb.array()
        }

        fun buildFlashDataPayload(chunk: ByteArray, seq: Int): ByteArray =
            ByteBuffer.allocate(16 + chunk.size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(chunk.size)
                .putInt(seq)
                .putInt(0)
                .putInt(0)
                .put(chunk)
                .array()

        fun espChecksum(data: ByteArray): Int {
            var c = 0xEF
            for (b in data) c = c xor (b.toInt() and 0xFF)
            return c and 0xFF
        }

        fun zlibCompress(input: ByteArray): ByteArray {
            val deflater = Deflater(Deflater.BEST_SPEED)
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size / 2)
            val buf = ByteArray(8192)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n)
            }
            deflater.end()
            return out.toByteArray()
        }

        fun leInt32(v: Int): ByteArray =
            ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    }
}
