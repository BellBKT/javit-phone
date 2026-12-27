package com.javit.companion.core.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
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

/** Pure unit-testable luma motion detector & portrait orientation math for AI Camera + Sentry Mode. */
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

    /** Computes clockwise rotation degrees (0/90/180/270) to turn a raw Camera2 sensor frame upright in portrait mode. */
    fun computePortraitRotationDeg(sensorOrientationDeg: Int, displayRotationDeg: Int = 0, isFrontCamera: Boolean = false): Int {
        val raw = if (isFrontCamera) {
            (sensorOrientationDeg + displayRotationDeg) % 360
        } else {
            (sensorOrientationDeg - displayRotationDeg + 360) % 360
        }
        return ((raw % 360) + 360) % 360
    }

    /**
     * Maps a Camera2 hardware ISP face bounding box in sensor coordinates into upright portrait
     * normalized coordinates `(-1..+1, -1..+1)` matching Godot's look-at space (`+x` = right, `-y` = top).
     */
    fun mapFaceBoundsToPortraitNorm(
        faceLeft: Int,
        faceTop: Int,
        faceRight: Int,
        faceBottom: Int,
        sensorWidth: Int,
        sensorHeight: Int,
        sensorOrientationDeg: Int = 270,
        isFrontCamera: Boolean = true
    ): Pair<Float, Float> {
        if (sensorWidth <= 0 || sensorHeight <= 0) return 0f to 0f
        val u = (((faceLeft + faceRight) * 0.5f) / sensorWidth.toFloat()).coerceIn(0f, 1f)
        val v = (((faceTop + faceBottom) * 0.5f) / sensorHeight.toFloat()).coerceIn(0f, 1f)
        val rot = computePortraitRotationDeg(sensorOrientationDeg, 0, isFrontCamera)
        var px: Float
        val py: Float
        when (rot) {
            90 -> {
                px = 1f - v
                py = u
            }
            180 -> {
                px = 1f - u
                py = 1f - v
            }
            270 -> {
                px = v
                py = 1f - u
            }
            else -> {
                px = u
                py = v
            }
        }
        if (isFrontCamera) px = 1f - px
        val nx = (px * 2f - 1f).coerceIn(-1f, 1f)
        val ny = (py * 2f - 1f).coerceIn(-1f, 1f)
        return nx to ny
    }
}

/**
 * C1 (Live Camera Vision -> Gemini 4 Live) + C6-b (Sentry Motion Detection) via Android Camera2:
 * - Rotates raw landscape Camera2 buffers upright into Portrait (480x640) + mirrors front camera!
 * - Smooth ~4.5 fps UI preview when Vision is active, while throttling Gemini Live upload to ~1 fps.
 * - Saves Sentry snapshots to BOTH public Android Gallery (`Pictures/BK-Sentry`) AND app-local mirror.
 */
class BkCameraEngine(
    private val context: Context,
    private val sentryDir: File,
    private val log: BkEventLog? = null,
    private val onVisionJpeg: (ByteArray) -> Unit = {},
    private val onSentryMotion: (File) -> Unit = {},
    private val onFaceDetected: (Float, Float) -> Unit = { _, _ -> }
) {
    private val _visionActive = MutableStateFlow(false)
    val visionActive: StateFlow<Boolean> = _visionActive.asStateFlow()

    private val _sentryActive = MutableStateFlow(false)
    val sentryActive: StateFlow<Boolean> = _sentryActive.asStateFlow()

    private val _faceTrackActive = MutableStateFlow(false)
    val faceTrackActive: StateFlow<Boolean> = _faceTrackActive.asStateFlow()

    private val _useFrontCamera = MutableStateFlow(false)
    val useFrontCamera: StateFlow<Boolean> = _useFrontCamera.asStateFlow()

    /** Sentry Mode defaults to FRONT camera so a phone standing screen-out watches the room instead of the wall! */
    private val _sentryUseFrontCamera = MutableStateFlow(true)
    val sentryUseFrontCamera: StateFlow<Boolean> = _sentryUseFrontCamera.asStateFlow()

    private val _lastPreviewJpeg = MutableStateFlow<ByteArray?>(null)
    val lastPreviewJpeg: StateFlow<ByteArray?> = _lastPreviewJpeg.asStateFlow()

    private val _sentryEventCount = MutableStateFlow(listSentryFiles().size)
    val sentryEventCount: StateFlow<Int> = _sentryEventCount.asStateFlow()

    private val _sentryPhotos = MutableStateFlow<List<File>>(listSentryFiles())
    val sentryPhotos: StateFlow<List<File>> = _sentryPhotos.asStateFlow()

    private val lock = Any()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    @Volatile private var openedFrontFacing: Boolean? = null
    @Volatile private var cameraOpenedMs: Long = 0L
    @Volatile private var sensorOrientationDeg: Int = 90
    @Volatile private var sensorActiveRect: Rect? = null
    @Volatile private var supportedFaceDetectMode: Int = CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF
    @Volatile private var manualSnapPending: Boolean = false
    private var lastPreviewMs = 0L
    private var lastVisionUploadMs = 0L
    private var lastSentryCheckMs = 0L
    private var lastSentryTriggerMs = 0L
    private var lastFaceEmitMs = 0L
    private var prevLuma: ByteArray? = null

    fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun publicGalleryPathLabel(): String = "Pictures/$SENTRY_GALLERY_FOLDER"

    /** Resolves which lens should be active: Vision's choice, then Sentry's choice, then Front camera for hardware Face Look-At. */
    fun desiredFrontFacing(): Boolean = when {
        _visionActive.value -> _useFrontCamera.value
        _sentryActive.value -> _sentryUseFrontCamera.value
        _faceTrackActive.value -> true
        else -> _sentryUseFrontCamera.value
    }

    /** Optional low-power front-camera hardware ISP face tracking (zero ML models, zero CPU JPEG work). */
    fun setFaceTrackingActive(enabled: Boolean): Boolean {
        if (enabled && !hasCameraPermission()) return false
        if (_faceTrackActive.value == enabled) return true
        _faceTrackActive.value = enabled
        syncCameraState()
        log?.info("CAM", if (enabled) "Hardware Face-Tracking Look-At ON (Front ISP)" else "Hardware Face-Tracking Look-At OFF")
        return true
    }

    fun setSentryFrontCamera(front: Boolean) {
        if (_sentryUseFrontCamera.value == front) return
        _sentryUseFrontCamera.value = front
        prevLuma = null
        if (_sentryActive.value && !_visionActive.value) {
            syncCameraState()
        }
        log?.info("SENTRY", "Sentry camera switched to ${if (front) "FRONT" else "BACK"}")
    }

    fun setVisionActive(enabled: Boolean): Boolean {
        if (enabled && !hasCameraPermission()) return false
        _visionActive.value = enabled
        if (!enabled) _lastPreviewJpeg.value = null
        prevLuma = null
        syncCameraState()
        log?.info("CAM", if (enabled) "Live Camera Vision ON (Portrait)" else "Live Camera Vision OFF")
        return true
    }

    fun setSentryActive(enabled: Boolean): Boolean {
        if (enabled && !hasCameraPermission()) return false
        _sentryActive.value = enabled
        prevLuma = null
        syncCameraState()
        val lens = if (desiredFrontFacing()) "FRONT" else "BACK"
        log?.info("SENTRY", if (enabled) "Sentry Motion Mode ARMED ($lens) -> Pictures/$SENTRY_GALLERY_FOLDER" else "Sentry Motion Mode DISARMED")
        return true
    }

    /** Captures an immediate upright photo to Pictures/BK-Sentry & in-app gallery on the next frame (or opens camera briefly). */
    fun requestManualSnapshot(): Boolean {
        if (!hasCameraPermission()) return false
        val existing = _lastPreviewJpeg.value
        if (existing != null) {
            saveSentrySnapshot(existing)?.let { file ->
                log?.info("SENTRY", "Manual snapshot saved -> ${file.name}")
                onSentryMotion(file)
            }
            return true
        }
        manualSnapPending = true
        syncCameraState()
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
        _faceTrackActive.value = false
        manualSnapPending = false
        _lastPreviewJpeg.value = null
        synchronized(lock) { closeCameraLocked() }
    }

    fun listSentryFiles(): List<File> =
        sentryDir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    fun refreshSentryPhotos() {
        val list = listSentryFiles()
        _sentryPhotos.value = list
        _sentryEventCount.value = list.size
    }

    fun deleteSentryFile(file: File) {
        runCatching { file.delete() }
        refreshSentryPhotos()
    }

    fun clearAllSentryFiles() {
        listSentryFiles().forEach { runCatching { it.delete() } }
        refreshSentryPhotos()
    }

    private fun syncCameraState() {
        synchronized(lock) {
            val need = _visionActive.value || _sentryActive.value || _faceTrackActive.value || manualSnapPending
            val wantFront = desiredFrontFacing()
            if (!need) {
                closeCameraLocked()
            } else if (cameraDevice != null && openedFrontFacing != wantFront) {
                // Lens changed (e.g. Sentry uses FRONT while Vision uses BACK) -> reopen cleanly
                closeCameraLocked()
                openCameraLocked()
            } else if (cameraDevice == null) {
                openCameraLocked()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCameraLocked() {
        if (!hasCameraPermission()) return
        val mgr = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val wantFront = desiredFrontFacing()
        val wantFacing = if (wantFront) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val camId = runCatching {
            mgr.cameraIdList.firstOrNull { id ->
                mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == wantFacing
            } ?: mgr.cameraIdList.firstOrNull()
        }.getOrNull() ?: return

        openedFrontFacing = wantFront
        cameraOpenedMs = System.currentTimeMillis()
        val chars = runCatching { mgr.getCameraCharacteristics(camId) }.getOrNull()
        sensorOrientationDeg = chars?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: if (wantFront) 270 else 90
        sensorActiveRect = chars?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val availFaceModes = chars?.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES) ?: intArrayOf()
        supportedFaceDetectMode = when {
            CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE in availFaceModes -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE
            CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL in availFaceModes -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL
            else -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF
        }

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
                        if (!_visionActive.value && !_sentryActive.value && !_faceTrackActive.value && !manualSnapPending) {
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
                                if (supportedFaceDetectMode != CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF) {
                                    set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, supportedFaceDetectMode)
                                }
                            }
                            val captureCb = object : CameraCaptureSession.CaptureCallback() {
                                override fun onCaptureCompleted(
                                    s: CameraCaptureSession,
                                    request: CaptureRequest,
                                    result: TotalCaptureResult
                                ) {
                                    if (!_faceTrackActive.value) return
                                    val now = System.currentTimeMillis()
                                    if (now - lastFaceEmitMs < 120L) return
                                    val faces = result.get(CaptureResult.STATISTICS_FACES)
                                    val activeRect = sensorActiveRect
                                    if (faces.isNullOrEmpty() || activeRect == null || activeRect.width() <= 0 || activeRect.height() <= 0) return
                                    // Pick largest visible face in frame
                                    val primary = faces.maxByOrNull { f ->
                                        val b = f.bounds
                                        b.width().toLong() * b.height().toLong()
                                    } ?: return
                                    val b = primary.bounds
                                    val isFront = openedFrontFacing ?: true
                                    val (nx, ny) = MotionDiffDetector.mapFaceBoundsToPortraitNorm(
                                        faceLeft = b.left - activeRect.left,
                                        faceTop = b.top - activeRect.top,
                                        faceRight = b.right - activeRect.left,
                                        faceBottom = b.bottom - activeRect.top,
                                        sensorWidth = activeRect.width(),
                                        sensorHeight = activeRect.height(),
                                        sensorOrientationDeg = sensorOrientationDeg,
                                        isFrontCamera = isFront
                                    )
                                    lastFaceEmitMs = now
                                    onFaceDetected(nx, ny)
                                }
                            }
                            runCatching { session.setRepeatingRequest(req.build(), captureCb, h) }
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
        val vision = _visionActive.value
        val sentry = _sentryActive.value
        val snapNow = manualSnapPending
        if (!vision && !sentry && !snapNow) return

        val needPreview = vision && (now - lastPreviewMs >= 220L)
        val needVisionUpload = vision && (now - lastVisionUploadMs >= 1050L)
        val needSentry = sentry && (now - lastSentryCheckMs >= 1000L)
        if (!needPreview && !needVisionUpload && !needSentry && !snapNow) return

        val yPlane = image.planes[0]
        val yBuf = yPlane.buffer
        val luma = ByteArray(yBuf.remaining())
        yBuf.get(luma)

        val isFront = openedFrontFacing ?: desiredFrontFacing()
        val rotDeg = MotionDiffDetector.computePortraitRotationDeg(
            sensorOrientationDeg = sensorOrientationDeg,
            displayRotationDeg = 0,
            isFrontCamera = isFront
        )
        val mirror = isFront

        var portraitJpeg: ByteArray? = null
        fun ensurePortraitJpeg(quality: Int): ByteArray? {
            if (portraitJpeg == null) {
                val raw = yuv420ToJpeg(image, luma, quality) ?: return null
                portraitJpeg = rotateAndMirrorJpeg(raw, rotDeg, mirror, quality) ?: raw
            }
            return portraitJpeg
        }

        if (needPreview || needVisionUpload) {
            val jpg = ensurePortraitJpeg(68)
            if (jpg != null) {
                if (needPreview) {
                    lastPreviewMs = now
                    _lastPreviewJpeg.value = jpg
                }
                if (needVisionUpload) {
                    lastVisionUploadMs = now
                    onVisionJpeg(jpg)
                }
            }
        }

        if (snapNow) {
            manualSnapPending = false
            val snap = ensurePortraitJpeg(82)
            if (snap != null) {
                saveSentrySnapshot(snap)?.let { file ->
                    log?.info("SENTRY", "Manual test snapshot -> Pictures/$SENTRY_GALLERY_FOLDER/${file.name}")
                    onSentryMotion(file)
                }
            }
            if (!vision && !sentry) {
                synchronized(lock) { closeCameraLocked() }
            }
        }

        if (needSentry) {
            lastSentryCheckMs = now
            // Skip first 3s after camera open so Auto-Exposure ramp-up never causes false motion alerts!
            if (now - cameraOpenedMs < SENTRY_AE_WARMUP_MS) {
                prevLuma = luma
            } else {
                val delta = MotionDiffDetector.computeMeanDelta(prevLuma, luma, step = 12)
                prevLuma = luma
                if (delta >= 14.0f && now - lastSentryTriggerMs >= 10_000L) {
                    lastSentryTriggerMs = now
                    val snap = ensurePortraitJpeg(80)
                    if (snap != null) {
                        saveSentrySnapshot(snap)?.let { file ->
                            log?.info("SENTRY", "Motion detected (delta=${delta.toInt()}) -> Pictures/$SENTRY_GALLERY_FOLDER/${file.name}")
                            onSentryMotion(file)
                        }
                    }
                }
            }
        }
    }

    private fun saveSentrySnapshot(jpeg: ByteArray): File? = runCatching {
        sentryDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "BK_Sentry_$stamp.jpg"
        val dst = File(sentryDir, fileName)
        dst.writeBytes(jpeg)
        // Also export to Android Public Gallery (`Pictures/BK-Sentry/`) so user sees photos right in Xiaomi Gallery!
        saveToPublicGallery(fileName, jpeg)
        // Keep latest 40 snapshots in local mirror
        listSentryFiles().drop(40).forEach { it.delete() }
        refreshSentryPhotos()
        dst
    }.getOrNull()

    private fun saveToPublicGallery(displayName: String, jpeg: ByteArray) {
        runCatching {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$SENTRY_GALLERY_FOLDER")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching
            resolver.openOutputStream(uri)?.use { out -> out.write(jpeg) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
        }
    }

    private fun rotateAndMirrorJpeg(rawJpeg: ByteArray, rotationDeg: Int, mirrorHorizontal: Boolean, quality: Int): ByteArray? =
        runCatching {
            if (rotationDeg == 0 && !mirrorHorizontal) return@runCatching rawJpeg
            val src = BitmapFactory.decodeByteArray(rawJpeg, 0, rawJpeg.size) ?: return@runCatching null
            val m = Matrix().apply {
                if (rotationDeg != 0) postRotate(rotationDeg.toFloat())
                if (mirrorHorizontal) postScale(-1f, 1f)
            }
            val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            if (rotated !== src) src.recycle()
            val out = ByteArrayOutputStream()
            rotated.compress(Bitmap.CompressFormat.JPEG, quality, out)
            rotated.recycle()
            out.toByteArray()
        }.getOrNull()

    companion object {
        const val SENTRY_GALLERY_FOLDER = "BK-Sentry"
        const val SENTRY_AE_WARMUP_MS = 3_000L
    }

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
        openedFrontFacing = null
        prevLuma = null
    }
}
