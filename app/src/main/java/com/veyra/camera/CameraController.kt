package com.veyra.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import kotlin.math.min

class CameraController(context: Context, private val gl: GlCore) {

    interface Listener {
        fun onInfo(
            ci: CamInfo, size: SizeOpt, fps: Int, sizes: List<SizeOpt>, fpsOpts: List<Int>,
            photoOpts: List<PhotoOpt>, photoSel: PhotoOpt?
        )

        /** Dipanggil di thread kamera; data sudah disalin, Image sudah ditutup. */
        fun onPhoto(data: PhotoData, rotation: Int, meta: CaptureMeta)

        /** Frame RAW + hasil capture; penerima wajib menutup [img]. */
        fun onRaw(img: Image, chars: CameraCharacteristics, res: TotalCaptureResult, orientation: Int)
        fun onError(msg: String)
        fun onCameraLost(msg: String)
    }

    var listener: Listener? = null

    private val mgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("veyra-cam", android.os.Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
    private val h = Handler(thread.looper)

    private var info: CamInfo? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var camSurf: Surface? = null
    @Volatile private var reader: ImageReader? = null
    @Volatile private var rawReader: ImageReader? = null
    private var rawOn = false
    private var pendRaw: Image? = null
    private var pendRes: TotalCaptureResult? = null
    private var ev = 0
    private var photoMode = false
    private var streamFps = 30
    private var highSpeed = false
    @Volatile var lowLightFps = true
    @Volatile var nrMode = 0      // 0 bawaan, 1 mati, 2 cepat, 3 tinggi
    @Volatile var edgeMode = 0    // 0 bawaan, 1 mati, 2 cepat, 3 tinggi
    @Volatile var stabMode = 0    // 0 mati, 1 OIS, 2 OIS + EIS
    private var aeLocked = false
    private var manIso = 0
    private var manExp = 0L
    private var awb = -1
    private var photoSel: PhotoOpt? = null
    @Volatile private var meta = CaptureMeta()

    private val metaCb = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, res: TotalCaptureResult) {
            meta = CaptureMeta(
                res.get(android.hardware.camera2.CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L,
                res.get(android.hardware.camera2.CaptureResult.SENSOR_SENSITIVITY) ?: 0,
                res.get(android.hardware.camera2.CaptureResult.LENS_APERTURE) ?: 0f,
                res.get(android.hardware.camera2.CaptureResult.LENS_FOCAL_LENGTH) ?: 0f
            )
            // Flash otomatis pada video: AE melaporkan butuh lampu -> senter menyala (tetap sampai diganti)
            if (flashMode == 2 && !photoMode && !autoTorch &&
                res.get(android.hardware.camera2.CaptureResult.CONTROL_AE_STATE) ==
                android.hardware.camera2.CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED
            ) {
                autoTorch = true
                h.post { update() }
            }
        }
    }

    /** Ringkasan kamera aktif untuk layar Info kamera. */
    fun describe(): String = info?.describe() ?: "Kamera belum dibuka"
    private var streamW = 1920
    private var streamH = 1080

    // state kontrol
    private var zoom = 1f
    private var flashMode = 0      // 0 mati, 1 nyala, 2 otomatis
    private var autoTorch = false
    private var afLocked = false
    private var afTapped = false
    private var manualFocus: Float? = null
    private var region: MeteringRectangle? = null
    private var token = 0

    val hasPhotoReader: Boolean get() = reader != null

    private fun pickId(front: Boolean): String {
        val want = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        return mgr.cameraIdList.firstOrNull {
            mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == want
        } ?: mgr.cameraIdList.first()
    }

    // ---------- open / close ----------
    /** Naik setiap open()/close() dari main thread; callback kamera lama dibuang bila angkanya sudah berbeda. */
    @Volatile private var gen = 0

    fun open(front: Boolean, resH: Int, fps: Int, photo: Boolean, photoKey: String, raw: Boolean = false) {
        val g = ++gen
        h.post { if (g == gen) openInternal(front, resH, fps, photo, photoKey, raw, g) }
    }

    @SuppressLint("MissingPermission")
    private fun openInternal(front: Boolean, resH: Int, fps: Int, photo: Boolean, photoKey: String, raw: Boolean, g: Int) {
        closeInternal()
        try {
            val id = pickId(front)
            val ci = CamInfo(id, mgr.getCameraCharacteristics(id))
            info = ci
            val sizes = ci.videoOptions()
            val okSizes = sizes.filter { it.ok }
            if (okSizes.isEmpty()) {
                listener?.onError(tr("This camera does not support a 16:9 stream", "Kamera ini tidak mendukung stream 16:9")); return
            }
            val size = okSizes.firstOrNull { it.h == resH } ?: okSizes.lastOrNull { it.h <= resH } ?: okSizes.first()
            val fpsOpts = ci.fpsOptions(size)
            val videoFps = if (fps in fpsOpts) fps else (fpsOpts.lastOrNull { it <= fps } ?: fpsOpts.first())
            val vStream = ci.streamFor(size.h, videoFps) ?: ci.streamFor(size.h, 30)
            val pStream = ci.previewStream()
            if (vStream == null || pStream == null) {
                listener?.onError(tr("This camera does not support a 16:9 stream", "Kamera ini tidak mendukung stream 16:9")); return
            }
            val popts = ci.photoOptions()
            val psel = popts.firstOrNull { it.key == photoKey } ?: popts.firstOrNull()
            photoSel = psel
            listener?.onInfo(ci, size, videoFps, sizes, fpsOpts, popts, psel)

            photoMode = photo
            rawOn = photo && raw && ci.rawSize != null
            ev = 0
            zoom = ci.zoomMin.coerceAtLeast(1f).coerceAtMost(ci.zoomMax)
            flashMode = 0; autoTorch = false; afLocked = false; afTapped = false; manualFocus = null; region = null
            aeLocked = false; manIso = 0; manExp = 0L; awb = -1
            val prev = if (photo) pStream else vStream
            streamW = prev.width; streamH = prev.height
            streamFps = if (photo) 30 else videoFps
            highSpeed = !photo && videoFps > 60

            mgr.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(c: CameraDevice) {
                    if (g != gen) { c.close(); return }   // sudah di-close/dibuka ulang selagi membuka
                    device = c
                    startSession(true)
                }

                override fun onDisconnected(c: CameraDevice) {
                    c.close(); if (device === c) device = null
                    if (g != gen) return   // perangkat lama (sudah diganti): abaikan
                    listener?.onCameraLost(tr("Camera disconnected (used by another app?)", "Kamera terputus (dipakai aplikasi lain?)"))
                }

                override fun onError(c: CameraDevice, error: Int) {
                    c.close(); if (device === c) device = null
                    if (g != gen) return
                    listener?.onCameraLost(tr("Camera error ($error)", "Kamera error ($error)"))
                }
            }, h)
        } catch (e: Exception) {
            Log.w(TAG, "open", e)
            listener?.onError(tr("Failed to open camera: ${e.message}", "Gagal membuka kamera: ${e.message}"))
        }
    }

    private fun startSession(withReader: Boolean) {
        val ci = info ?: return
        val dev = device ?: return
        try {
            val surf = gl.setCamera(streamW, streamH, ci.sensorOrientation, ci.front, ci.realtimeTs)
            camSurf = surf
            val outs = arrayListOf(surf)
            reader?.close(); reader = null
            rawReader?.close(); rawReader = null
            if (photoMode && withReader) {
                photoSel?.let { o ->
                    val r = ImageReader.newInstance(
                        o.sw, o.sh, if (o.jpeg) ImageFormat.JPEG else ImageFormat.YUV_420_888, 2
                    )
                    reader = r
                    outs.add(r.surface)
                }
                val rs = ci.rawSize
                if (rawOn && rs != null) {
                    val rr = ImageReader.newInstance(rs.width, rs.height, ImageFormat.RAW_SENSOR, 2)
                    rawReader = rr
                    outs.add(rr.surface)
                }
            }
            val cb = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (device !== dev) { s.close(); return }
                    session = s
                    update()
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (device !== dev) return
                    if (rawReader != null) {
                        rawOn = false
                        listener?.onError(tr("RAW is not supported together with this setup; saving without RAW", "RAW tidak didukung bersama pengaturan ini; menyimpan tanpa RAW"))
                        startSession(true)
                    } else if (reader != null) {
                        listener?.onError(tr("That photo resolution is not supported with the preview; using the preview resolution", "Resolusi foto itu tidak didukung bersama preview; memakai resolusi preview"))
                        startSession(false)
                    } else listener?.onError(
                        if (highSpeed) tr("120 fps mode failed; choose another fps", "Mode 120 fps gagal; pilih fps lain") else tr("Failed to configure camera", "Gagal mengonfigurasi kamera")
                    )
                }
            }
            @Suppress("DEPRECATION")
            if (highSpeed) dev.createConstrainedHighSpeedCaptureSession(listOf(surf), cb, h)
            else dev.createCaptureSession(outs, cb, h)
        } catch (e: Exception) {
            Log.w(TAG, "session", e)
            listener?.onError(tr("Failed to start preview: ${e.message}", "Gagal memulai preview: ${e.message}"))
        }
    }

    fun close() {
        gen++
        h.post { closeInternal() }
    }

    private fun closeInternal() {
        try { session?.close() } catch (_: Exception) {}
        session = null
        try { device?.close() } catch (_: Exception) {}
        device = null
        try { reader?.close() } catch (_: Exception) {}
        reader = null
        try { rawReader?.close() } catch (_: Exception) {}
        rawReader = null
        try { pendRaw?.close() } catch (_: Exception) {}
        pendRaw = null; pendRes = null
    }

    fun release() {
        gen++
        h.post { closeInternal(); thread.quitSafely() }
    }

    // ---------- request ----------
    private fun buildRequest(dev: CameraDevice, still: Boolean = false): CaptureRequest.Builder {
        val ci = info!!
        val tpl = when {
            still -> CameraDevice.TEMPLATE_STILL_CAPTURE
            photoMode -> CameraDevice.TEMPLATE_PREVIEW
            else -> CameraDevice.TEMPLATE_RECORD
        }
        val b = dev.createCaptureRequest(tpl)
        if (!still) {
            camSurf?.let { b.addTarget(it) }
            val hs = if (highSpeed) ci.highSpeedRange(Size(streamW, streamH), streamFps) else null
            b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, hs ?: (if (photoMode) ci.fpsRangeWide() else if (lowLightFps) ci.fpsRangeVideo(streamFps) else ci.fpsRangeFor(streamFps)))
        } else {
            b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, ci.fpsRangeWide())
        }
        b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
        val manual = manIso > 0 && manExp > 0 && ci.manualSensor && !highSpeed
        if (manual) {
            val ir = ci.isoRange!!
            val er = ci.expRange!!
            val ex = manExp.coerceIn(er.lower, er.upper)
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            b.set(CaptureRequest.SENSOR_SENSITIVITY, manIso.coerceIn(ir.lower, ir.upper))
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, ex)
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(ex, 1_000_000_000L / streamFps.coerceAtLeast(1)))
        } else {
            b.set(
                CaptureRequest.CONTROL_AE_MODE,
                if (flashMode == 2 && ci.hasFlash) CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH else CaptureRequest.CONTROL_AE_MODE_ON
            )
            b.set(CaptureRequest.CONTROL_AE_LOCK, aeLocked && ci.aeLockOk)
            if (ci.evRange.upper != 0 || ci.evRange.lower != 0) b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, ev.coerceIn(ci.evRange.lower, ci.evRange.upper))
        }
        if (awb >= 0 && ci.awbModes.contains(awb)) b.set(CaptureRequest.CONTROL_AWB_MODE, awb)
        if (!highSpeed) {
            val nm = when (nrMode) { 1 -> 0; 2 -> 1; 3 -> 2; else -> -1 }
            if (nm >= 0 && ci.nrModes.contains(nm)) b.set(CaptureRequest.NOISE_REDUCTION_MODE, nm)
            val em = when (edgeMode) { 1 -> 0; 2 -> 1; 3 -> 2; else -> -1 }
            if (em >= 0 && ci.edgeModes.contains(em)) b.set(CaptureRequest.EDGE_MODE, em)
            if (stabMode >= 1 && ci.oisOk) b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
            if (stabMode >= 2 && ci.eisOk && !photoMode && !still)
                b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
        }
        applyFocus(b, ci)
        applyZoom(b, ci)
        val torchOn = ci.hasFlash && (flashMode == 1 || (flashMode == 2 && autoTorch && !photoMode))
        b.set(CaptureRequest.FLASH_MODE, if (torchOn) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
        return b
    }

    private fun applyFocus(b: CaptureRequest.Builder, ci: CamInfo) {
        val mf = manualFocus
        when {
            mf != null && ci.canManualFocus -> {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, mf * ci.minFocusDist)
            }
            (afLocked || afTapped) && ci.afModes.contains(CaptureRequest.CONTROL_AF_MODE_AUTO) ->
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            else -> {
                val m = if (photoMode) CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                else CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                if (ci.afModes.contains(m)) b.set(CaptureRequest.CONTROL_AF_MODE, m)
            }
        }
        region?.let {
            if (ci.maxAfRegions > 0) b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(it))
            if (ci.maxAeRegions > 0) b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(it))
        }
    }

    private fun applyZoom(b: CaptureRequest.Builder, ci: CamInfo) {
        if (Build.VERSION.SDK_INT >= 30) {
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
        } else {
            val a = ci.activeArray
            val w = (a.width() / zoom).toInt()
            val hh = (a.height() / zoom).toInt()
            val x = a.left + (a.width() - w) / 2
            val y = a.top + (a.height() - hh) / 2
            b.set(CaptureRequest.SCALER_CROP_REGION, Rect(x, y, x + w, y + hh))
        }
    }

    private fun update() {
        val s = session ?: return
        val dev = device ?: return
        try {
            val req = buildRequest(dev).build()
            if (s is CameraConstrainedHighSpeedCaptureSession) {
                s.setRepeatingBurst(s.createHighSpeedRequestList(req), null, h)
            } else s.setRepeatingRequest(req, metaCb, h)
        } catch (e: CameraAccessException) {
            Log.w(TAG, "update", e)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "update", e)
        }
    }

    // ---------- kontrol ----------
    @Volatile private var zoomReq = 1f
    private val zoomPosted = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Cubit-zoom mengirim banyak event: gabungkan, hanya nilai terbaru yang dikirim ke kamera. */
    fun setZoom(z: Float) {
        zoomReq = z
        if (zoomPosted.compareAndSet(false, true)) h.post {
            zoomPosted.set(false)
            val ci = info ?: return@post
            zoom = zoomReq.coerceIn(ci.zoomMin, ci.zoomMax); update()
        }
    }

    /** 0 mati, 1 nyala, 2 otomatis (foto: lampu kilat bila perlu; video: senter menyala sendiri saat gelap). */
    fun setFlash(mode: Int) = h.post { flashMode = mode; autoTorch = false; update() }

    fun setEv(i: Int) = h.post { ev = i; update() }

    /** Nilai exposure terakhir dari kamera (untuk titik awal slider manual). */
    fun liveIso(): Int = meta.iso
    fun liveExposureNs(): Long = meta.exposureNs

    /** iso/exp = 0 → otomatis. */
    fun setManual(iso: Int, expNs: Long) = h.post { manIso = iso; manExp = expNs; update() }
    fun setWb(mode: Int) = h.post { awb = mode; update() }
    fun refresh() = h.post { update() }

    fun setAfLock(on: Boolean) = h.post {
        afLocked = on
        aeLocked = on
        if (on) manualFocus = null else { afTapped = false; region = null }
        update()
    }

    fun setManualFocus(v: Float?) = h.post {
        manualFocus = v
        if (v != null) { afLocked = false; afTapped = false; region = null }
        update()
    }

    /** px,py = posisi sentuh ternormalisasi pada frame potret tegak (py ke bawah). */
    fun tapFocus(px: Float, py: Float) = h.post {
        val ci = info ?: return@post
        val dev = device ?: return@post
        val s = session ?: return@post
        val a = ci.activeArray
        val sa = streamW.toFloat() / streamH
        var cw = a.width().toFloat()
        var chh = a.height().toFloat()
        if (cw / chh > sa) cw = chh * sa else chh = cw / sa
        cw /= zoom; chh /= zoom
        val cx0 = a.left + (a.width() - cw) / 2
        val cy0 = a.top + (a.height() - chh) / 2
        val (sxn, syn) = when (ci.sensorOrientation) {
            90 -> py to (1 - px)
            270 -> (1 - py) to px
            180 -> (1 - px) to (1 - py)
            else -> px to py
        }
        val x = cx0 + sxn * cw
        val y = cy0 + syn * chh
        val half = 0.07f * min(cw, chh)
        val r = Rect(
            (x - half).toInt().coerceAtLeast(a.left), (y - half).toInt().coerceAtLeast(a.top),
            (x + half).toInt().coerceAtMost(a.right - 1), (y + half).toInt().coerceAtMost(a.bottom - 1)
        )
        manualFocus = null
        region = MeteringRectangle(r, MeteringRectangle.METERING_WEIGHT_MAX)
        afTapped = true
        try {
            if (s !is CameraConstrainedHighSpeedCaptureSession) {
                val b = buildRequest(dev)
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                s.capture(b.build(), null, h)
            }
        } catch (e: Exception) {
            Log.w(TAG, "tapFocus", e)
        }
        update()
        val t = ++token
        if (!afLocked) h.postDelayed({
            if (t == token && !afLocked) { afTapped = false; region = null; update() }
        }, 3000)
    }

    private fun tryDng(ci: CamInfo) {
        val im = pendRaw
        val rs = pendRes
        if (im != null && rs != null) {
            pendRaw = null; pendRes = null
            listener?.onRaw(im, ci.c, rs, ci.sensorOrientation)
        }
    }

    /** Foto resolusi penuh (mode foto). */
    fun capture() = h.post {
        val ci = info ?: return@post
        val dev = device
        val s = session
        val r = reader
        if (dev == null || s == null || r == null) { listener?.onError(tr("Camera not ready", "Kamera belum siap")); return@post }
        try {
            r.setOnImageAvailableListener({ ir ->
                val img = try { ir.acquireLatestImage() } catch (e: Exception) { null }
                if (img != null) {
                    val data = try { PhotoData.from(img) } catch (e: Throwable) {
                        Log.w(TAG, "copy foto", e)
                        listener?.onError(tr("Failed to take photo", "Gagal mengambil foto"))
                        null
                    } finally { img.close() }
                    if (data != null) listener?.onPhoto(data, ci.sensorOrientation, meta)
                }
            }, h)
            val b = buildRequest(dev, still = true)
            b.addTarget(r.surface)
            if (photoSel?.jpeg == true) b.set(CaptureRequest.JPEG_QUALITY, 100.toByte())
            val rr = rawReader
            if (rr != null) {
                try { pendRaw?.close() } catch (_: Exception) {}
                pendRaw = null; pendRes = null
                rr.setOnImageAvailableListener({ ir ->
                    val img = try { ir.acquireLatestImage() } catch (e: Exception) { null }
                    if (img != null) { pendRaw = img; tryDng(ci) }
                }, h)
                b.addTarget(rr.surface)
                s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(ss: CameraCaptureSession, rq: CaptureRequest, res: TotalCaptureResult) {
                        pendRes = res; tryDng(ci)
                    }

                    override fun onCaptureFailed(ss: CameraCaptureSession, rq: CaptureRequest, f: android.hardware.camera2.CaptureFailure) {
                        listener?.onError(tr("Failed to take photo", "Gagal mengambil foto"))
                    }
                }, h)
            } else s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureFailed(ss: CameraCaptureSession, rq: CaptureRequest, f: android.hardware.camera2.CaptureFailure) {
                    listener?.onError(tr("Failed to take photo", "Gagal mengambil foto"))
                }
            }, h)
        } catch (e: Exception) {
            Log.w(TAG, "capture", e)
            listener?.onError(tr("Failed to take photo", "Gagal mengambil foto"))
        }
    }

    companion object {
        private const val TAG = "CameraController"
    }
}
