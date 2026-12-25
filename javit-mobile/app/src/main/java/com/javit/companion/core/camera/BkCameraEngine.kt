package com.javit.companion.core.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import androidx.core.content.ContextCompat
import com.javit.companion.core.log.BkEventLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Pure unit-testable luma motion detector for C6-b Sentry Mode. */
object MotionDiffDetector {
    /** Computes mean absolute luma difference (0..255) over subsampled pixels. */
    fun computeMeanDelta(prev: ByteArray?, current: ByteArray, step: Int = 8): Float {
        if (prev == null || prev.size != current.size || current.isEmpty()) return 0f
        var sum = 0L
        var count = 0
        var i = 0
        val stride = step.coerceAtLeast(1)
        while (i < current.size) {
            val a = prev[i].toInt() and 0xFF
            val b = current[i].toInt() and 0xFF
            sum += abs(a - b)
            count++
            i += stride
        }
        return if (count == 0) 0f else sum.toFloat() / count.toFloat()
    }
}

/**
 * C1 (Live Camera Vision -> Gemini 4 Live) + C6-b (Sentry Motion Detection) via Android Camera2:
 * - Zero external dependencies; opens camera ONLY while Vision or Sentry is active.
 * - Vision mode streams ~1 fps 640x480 JPEG frames into Gemini 4 Live (`realtimeInput.video`).
 * - Sentry mode compares luma frames once per second and snaps JPEG evidence on motion.
 */
class BkCameraEngine(
    private val context: Context,
    private val sentryDir: File,
    private val log: BkEventLog? = null,
    private val onVisionJpeg: (ByteArray) -> Unit = {},
    private val onSentryMotion: (File) -> Unit = {}
) {
    private val _visionActive = MutableStateFlow(false)
    val visionActive: StateFlow<Boolean> = _visionActive.asStateFlow()

    private val _sentryActive = MutableStateFlow(false)
    val sentryActive: StateFlow<Boolean> = _sentryActive.asStateFlow()

    private val _useFrontCamera = MutableStateFlow(false)
    val useFrontCamera: StateFlow<Boolean> = _useFrontCamera.asStateFlow()

    private val _lastPreviewJpeg = MutableStateFlow<ByteArray?>(null)
    val lastPreviewJpeg: StateFlow<ByteArray?> = _lastPreviewJpeg.asStateFlow()

    private val _sentryEventCount = MutableStateFlow(0)
    val sentryEventCount: StateFlow<Int> = _sentryEventCount.asStateFlow()

    private val lock = Any()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var lastFrameMs = 0L
    private var lastSentryTriggerMs = 0L
    private var prevLuma: ByteArray? = null

    fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun setVisionActive(enabled: Boolean): Boolean {
        if (enabled && !hasCameraPermission()) return false
        _visionActive.value = enabled
        if (!enabled) _lastPreviewJpeg.value = null
        syncCameraState()
        log?.info("CAM", if (enabled) "Live Camera Vision ON" else "Live Camera Vision OFF")
        return true
    }

    fun setSentryActive(enabled: Boolean): Boolean {
        if (enabled && !hasCameraPermission()) return false
        _sentryActive.value = enabled
        prevLuma = null
        syncCameraState()
        log?.info("SENTRY", if (enabled) "Sentry Motion Mode ARMED" else "Sentry Motion Mode DISARMED")
        return true
    }

    fun toggleFacing() {
        _useFrontCamera.value = !_useFrontCamera.value
        prevLuma = null
        if (_visionActive.value || _sentryActive.value) {
            closeCameraLocked()
            syncCameraState()
        }
    }

    fun stopAll() {
        _visionActive.value = false
        _sentryActive.value = false
        _lastPreviewJpeg.value = null
        synchronized(lock) { closeCameraLocked() }
    }

    fun listSentryFiles(): List<File> =
        sentryDir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    private fun syncCameraState() {
        synchronized(lock) {
            val need = _visionActive.value || _sentryActive.value
            if (!need) {
                closeCameraLocked()
            } else if (cameraDevice == null) {
                openCameraLocked()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCameraLocked() {
        if (!hasCameraPermission()) return
        val mgr = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val wantFacing = if (_useFrontCamera.value) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val camId = runCatching {
            mgr.cameraIdList.firstOrNull { id ->
                mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == wantFacing
            } ?: mgr.cameraIdList.firstOrNull()
        }.getOrNull() ?: return

        val ht = HandlerThread("bk-cam2").apply { start() }
        val h = Handler(ht.looper)
        thread = ht
        handler = h

        val reader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ r ->
                val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                try {
                    processImage(img)
                } finally {
                    img.close()
                }
            }, h)
        }
        imageReader = reader

        runCatching {
            mgr.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    synchronized(lock) {
                        if (!_visionActive.value && !_sentryActive.value) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        startSessionLocked(camera, reader)
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    synchronized(lock) { closeCameraLocked() }
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    log?.warn("CAM", "Camera2 error=$error")
                    synchronized(lock) { closeCameraLocked() }
                }
            }, h)
        }.onFailure { e ->
            log?.error("CAM", "openCamera failed: ${e.message}")
            closeCameraLocked()
        }
    }

    @Suppress("DEPRECATION")
    private fun startSessionLocked(camera: CameraDevice, reader: ImageReader) {
        val h = handler ?: return
        runCatching {
            camera.createCaptureSession(
                listOf(reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        synchronized(lock) {
                            if (cameraDevice !== camera) {
                                session.close()
                                return
                            }
                            captureSession = session
                            val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(reader.surface)
                            }
                            runCatching { session.setRepeatingRequest(req.build(), null, h) }
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        log?.warn("CAM", "Camera2 session configure failed")
                    }
                },
                h
            )
        }
    }

    private fun processImage(image: Image) {
        val now = System.currentTimeMillis()
        // Throttle to ~1 fps to keep CPU, heat, and bandwidth ultra-low
        if (now - lastFrameMs < 1100L) return
        lastFrameMs = now

        val vision = _visionActive.value
        val sentry = _sentryActive.value
        if (!vision && !sentry) return

        val yPlane = image.planes[0]
        val yBuf = yPlane.buffer
        val luma = ByteArray(yBuf.remaining())
        yBuf.get(luma)

        var jpegBytes: ByteArray? = null

        if (vision) {
            jpegBytes = yuv420ToJpeg(image, luma, 62)
            if (jpegBytes != null) {
                _lastPreviewJpeg.value = jpegBytes
                onVisionJpeg(jpegBytes)
            }
        }

        if (sentry) {
            val delta = MotionDiffDetector.computeMeanDelta(prevLuma, luma, step = 12)
            prevLuma = luma
            if (delta >= 18.0f && now - lastSentryTriggerMs >= 12_000L) {
                lastSentryTriggerMs = now
                val snap = jpegBytes ?: yuv420ToJpeg(image, luma, 75)
                if (snap != null) {
                    saveSentrySnapshot(snap)?.let { file ->
                        _sentryEventCount.value = _sentryEventCount.value + 1
                        log?.info("SENTRY", "Motion detected (delta=${delta.toInt()}) -> ${file.name}")
                        onSentryMotion(file)
                    }
                }
            }
        }
    }

    private fun saveSentrySnapshot(jpeg: ByteArray): File? = runCatching {
        sentryDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val dst = File(sentryDir, "sentry_$stamp.jpg")
        dst.writeBytes(jpeg)
        // Keep latest 25 snapshots
        listSentryFiles().drop(25).forEach { it.delete() }
        dst
    }.getOrNull()

    private fun yuv420ToJpeg(image: Image, yBytes: ByteArray, quality: Int): ByteArray? = runCatching {
        val w = image.width
        val h = image.height
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val nv21 = ByteArray(w * h * 3 / 2)

        // Copy Y plane respecting rowStride
        val yRowStride = image.planes[0].rowStride
        if (yRowStride == w && yBytes.size >= w * h) {
            System.arraycopy(yBytes, 0, nv21, 0, w * h)
        } else {
            var dst = 0
            for (row in 0 until h) {
                val src = row * yRowStride
                val len = minOf(w, yBytes.size - src)
                if (len > 0) System.arraycopy(yBytes, src, nv21, dst, len)
                dst += w
            }
        }

        // Interleave VU for NV21
        val uvRowStride = vPlane.rowStride
        val uvPixelStride = vPlane.pixelStride
        var outPos = w * h
        val uArr = ByteArray(uBuf.remaining()).also { uBuf.get(it) }
        val vArr = ByteArray(vBuf.remaining()).also { vBuf.get(it) }
        val halfH = h / 2
        val halfW = w / 2
        for (row in 0 until halfH) {
            val rowOff = row * uvRowStride
            for (col in 0 until halfW) {
                val off = rowOff + col * uvPixelStride
                if (outPos + 1 < nv21.size && off < vArr.size && off < uArr.size) {
                    nv21[outPos++] = vArr[off]
                    nv21[outPos++] = uArr[off]
                }
            }
        }

        val yuv = YuvImage(nv21, ImageFormat.NV21, w, h, null)
        val baos = ByteArrayOutputStream()
        yuv.compressToJpeg(Rect(0, 0, w, h), quality, baos)
        baos.toByteArray()
    }.getOrNull()

    private fun closeCameraLocked() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { thread?.quitSafely() }
        thread = null
        handler = null
        prevLuma = null
    }
}
