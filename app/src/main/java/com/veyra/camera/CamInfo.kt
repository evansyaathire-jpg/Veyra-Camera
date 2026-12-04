package com.veyra.camera

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.media.MediaCodecList
import android.os.Build
import android.util.Range
import android.util.Size
import java.util.Locale

/** Ukuran stream kamera 16:9 (landscape, sensor). Video 9:16 = h x w. */
data class SizeOpt(val w: Int, val h: Int, val ok: Boolean = true) {
    val label: String get() = when {
        h >= 2160 -> "4K"
        h == 1440 -> "2K"
        else -> "${h}p"
    }
}

/** Pilihan resolusi foto: sumber sensor (sw x sh, YUV atau JPEG) dan hasil crop 9:16 (ow x oh). */
data class PhotoOpt(val sw: Int, val sh: Int, val jpeg: Boolean, val ow: Int, val oh: Int) {
    val key: String get() = "${ow}x$oh"
    val label: String
        get() = String.format(Locale.US, "%.1f MP · %d×%d", ow * oh / 1e6, ow, oh) + if (jpeg) " · sumber JPEG" else ""
}

class CamInfo(val id: String, val c: CameraCharacteristics) {
    val front = c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
    val sensorOrientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    val activeArray: Rect = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect(0, 0, 4000, 3000)
    val hasFlash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
    val minFocusDist = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
    val realtimeTs = c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
        CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
    val maxAfRegions = c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
    val maxAeRegions = c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
    val afModes: IntArray = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
    val canManualFocus = minFocusDist > 0f
    val evRange: android.util.Range<Int> =
        c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: android.util.Range(0, 0)
    val evStep: Float = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
    val nrModes: IntArray = c.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: intArrayOf()
    val edgeModes: IntArray = c.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: intArrayOf()
    val oisOk: Boolean = (c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: intArrayOf())
        .contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON)
    val eisOk: Boolean = (c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: intArrayOf())
        .contains(CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON)
    val awbModes: IntArray = c.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: intArrayOf()
    val aeLockOk: Boolean = c.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true
    val isoRange: Range<Int>? = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
    val expRange: Range<Long>? = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
    val manualSensor: Boolean = (c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf())
        .contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) && isoRange != null && expRange != null
    val rawSize: Size? = run {
        val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        if (!caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)) null
        else c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width.toLong() * it.height }
    }
    private val fpsRanges: Array<Range<Int>> =
        c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: arrayOf()
    private val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)

    val zoomMin: Float
    val zoomMax: Float

    init {
        var mn = 1f
        var mx = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        if (Build.VERSION.SDK_INT >= 30) {
            c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { mn = it.lower; mx = it.upper }
        }
        zoomMin = mn
        zoomMax = mx.coerceAtMost(10f)
    }

    private fun encoderOk(w: Int, h: Int, fps: Int): Boolean {
        // Hingga 1080p/30 fps semua HP modern mampu; jangan sembunyikan karena cek kapabilitas yang kaku.
        if (maxOf(w, h) <= 1920 && fps <= 30) return true
        return try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { ci ->
                ci.isEncoder && ci.supportedTypes.any { it.equals("video/avc", true) } &&
                    ci.getCapabilitiesForType("video/avc").videoCapabilities.let {
                        (it.isSizeSupported(w, h) && it.areSizeAndRateSupported(w, h, fps.toDouble())) ||
                            (it.isSizeSupported(h, w) && it.areSizeAndRateSupported(h, w, fps.toDouble()))
                    }
            }
        } catch (e: Exception) {
            true
        }
    }

    private val STEPS = listOf(360, 480, 720, 1080, 1440, 2160)

    private fun is169(s: Size) = Math.abs(s.width.toFloat() / s.height - 16f / 9f) < 0.02f

    private val hsSizes: Array<Size> = try {
        map?.highSpeedVideoSizes ?: arrayOf()
    } catch (e: Exception) {
        arrayOf()
    }

    /** Rentang fps untuk sesi high-speed (120 fps), atau null bila tidak ada. */
    fun highSpeedRange(size: Size, fps: Int): Range<Int>? = try {
        val r = map?.getHighSpeedVideoFpsRangesFor(size) ?: arrayOf()
        r.firstOrNull { it.lower == fps && it.upper == fps }
            ?: r.filter { it.upper == fps }.maxByOrNull { it.lower }
    } catch (e: Exception) {
        null
    }

    private fun fpsOkRegular(size: Size, f: Int): Boolean {
        val minDur = map?.getOutputMinFrameDuration(SurfaceTexture::class.java, size) ?: 0L
        return fpsRanges.any { it.lower <= f && it.upper >= f } &&
            (minDur <= 0L || minDur <= 1_000_000_000L / f + 1_000_000L)
    }

    /** Stream kamera 16:9 terkecil dengan tinggi >= h yang mendukung fps tsb (null bila tidak ada). */
    fun streamFor(h: Int, fps: Int): Size? =
        streamExact(h, fps) ?: STEPS.firstOrNull { it > h }?.let { streamFor(it, fps) }

    private fun streamExact(h: Int, fps: Int): Size? {
        if (fps > 60) {
            return hsSizes.filter { is169(it) && it.height >= h && highSpeedRange(it, fps) != null }
                .minByOrNull { it.height }
        }
        val all = map?.getOutputSizes(SurfaceTexture::class.java) ?: return null
        return all.filter { is169(it) && it.height >= h && fpsOkRegular(it, fps) }.minByOrNull { it.height }
    }

    /** Stream untuk preview mode foto (sekitar 1080p). */
    fun previewStream(): Size? = streamFor(1080, 30) ?: streamFor(360, 30)

    private fun evenW(h: Int) = ((h * 16 / 9.0) / 2).let { Math.round(it).toInt() * 2 }

    /** Frame rate (24/30/60/120) yang bisa dipakai pada resolusi tinggi h. */
    fun fpsOptionsFor(h: Int): List<Int> = listOf(24, 30, 60, 120).filter { f ->
        streamFor(h, f) != null && encoderOk(h, evenW(h), f)
    }

    /** Semua pilihan resolusi (360p..4K); ok=false bila HP tidak mendukung. */
    fun videoOptions(): List<SizeOpt> = listOf(360, 480, 720, 1080, 1440, 2160).map { h ->
        SizeOpt(evenW(h), h, fpsOptionsFor(h).isNotEmpty())
    }

    fun fpsOptions(size: SizeOpt): List<Int> = fpsOptionsFor(size.h).ifEmpty { listOf(30) }

    /** Rentang fps terkunci: prioritas [fps,fps], lalu rentang tersempit yang memuat fps. */
    fun fpsRangeFor(fps: Int): Range<Int> =
        fpsRanges.firstOrNull { it.lower == fps && it.upper == fps }
            ?: fpsRanges.filter { it.upper == fps }.maxByOrNull { it.lower }
            ?: fpsRanges.filter { it.lower <= fps && it.upper >= fps }.minByOrNull { it.upper - it.lower }
            ?: Range(fps, fps)

    /**
     * Mode video: rentang selebar mungkin (seperti mode foto) agar AE boleh memperpanjang exposure di tempat gelap,
     * sehingga kecerahan dan slider EV sama baiknya di semua fps. Frame ke file tetap dibuat konstan di GL.
     */
    fun fpsRangeVideo(fps: Int): Range<Int> {
        val c = fpsRanges.filter { it.upper >= fps && it.upper <= maxOf(fps, 30) }
        return c.minWithOrNull(compareBy<Range<Int>>({ it.lower }, { -it.upper }))
            ?: fpsRangeFor(fps)
    }

    /** Mode foto: rentang lebar (mis. 7-30) agar AE boleh memperpanjang waktu exposure di tempat gelap. */
    fun fpsRangeWide(): Range<Int> =
        fpsRanges.filter { it.upper in 24..30 }.minWithOrNull(compareBy<Range<Int>>({ it.lower }, { -it.upper }))
            ?: fpsRangeFor(30)

    private fun outSize(sw: Int, sh: Int): Pair<Int, Int> {
        val swap = sensorOrientation == 90 || sensorOrientation == 270
        return PhotoGeom.crop(if (swap) sh else sw, if (swap) sw else sh)
    }

    /** Opsi resolusi foto (maks. 4): besar ke kecil. Sumber YUV (mentah) diutamakan, JPEG bila hanya itu. */
    fun photoOptions(): List<PhotoOpt> {
        val m = map ?: return emptyList()
        val yuv = (m.getOutputSizes(ImageFormat.YUV_420_888).orEmpty().toList() +
            m.getHighResolutionOutputSizes(ImageFormat.YUV_420_888).orEmpty().toList()).toSet()
        val jpg = (m.getOutputSizes(ImageFormat.JPEG).orEmpty().toList() +
            m.getHighResolutionOutputSizes(ImageFormat.JPEG).orEmpty().toList()).toSet()
        val all = LinkedHashMap<String, PhotoOpt>()
        fun add(s: Size, jpeg: Boolean) {
            val px = s.width.toLong() * s.height
            if (px > 32_000_000L || px < 1_000_000L) return
            val (ow, oh) = outSize(s.width, s.height)
            val o = PhotoOpt(s.width, s.height, jpeg, ow, oh)
            val old = all[o.key]
            if (old == null || (old.jpeg && !jpeg) ||
                (old.jpeg == jpeg && px > old.sw.toLong() * old.sh)
            ) all[o.key] = o
        }
        yuv.forEach { add(it, false) }
        jpg.forEach { add(it, true) }
        val res = ArrayList<PhotoOpt>()
        for (o in all.values.sortedByDescending { it.ow.toLong() * it.oh }) {
            val px = o.ow.toLong() * o.oh
            val last = res.lastOrNull()
            if (last == null || px <= last.ow.toLong() * last.oh * 0.6) res.add(o)
            if (res.size >= 4) break
        }
        return res
    }

    private fun sizesStr(s: Array<Size>?): String =
        s?.sortedByDescending { it.width.toLong() * it.height }?.take(8)
            ?.joinToString { "${it.width}x${it.height}" }.orEmpty().ifEmpty { "-" }

    /** Ringkasan untuk layar "Info kamera". */
    fun describe(): String = buildString {
        appendLine("Kamera id=$id (${if (front) "depan" else "belakang"})")
        appendLine("Orientasi sensor: $sensorOrientation")
        appendLine("Sensor aktif: ${activeArray.width()}x${activeArray.height()}")
        appendLine("Resolusi video: " + videoOptions().joinToString { it.label + if (it.ok) "" else "(x)" })
        appendLine("Fps tersedia: " + videoOptions().filter { it.ok }.joinToString { it.label + "=" + fpsOptionsFor(it.h).joinToString("/") })
        appendLine("High-speed: " + hsSizes.joinToString { "${it.width}x${it.height}" }.ifEmpty { "-" })
        appendLine("Foto YUV: " + sizesStr(map?.getOutputSizes(ImageFormat.YUV_420_888)))
        appendLine("Foto YUV high-res: " + sizesStr(map?.getHighResolutionOutputSizes(ImageFormat.YUV_420_888)))
        appendLine("Foto JPEG: " + sizesStr(map?.getOutputSizes(ImageFormat.JPEG)))
        appendLine("Foto JPEG high-res: " + sizesStr(map?.getHighResolutionOutputSizes(ImageFormat.JPEG)))
        appendLine("Opsi foto: " + photoOptions().joinToString { it.label })
        appendLine("Rentang fps: " + fpsRanges.joinToString { "${it.lower}-${it.upper}" })
        appendLine("Edge modes: ${edgeModes.joinToString()}, NR modes: ${nrModes.joinToString()}, OIS: $oisOk, EIS: $eisOk, AE lock: $aeLockOk")
        appendLine("Manual sensor: $manualSensor, ISO: $isoRange, exposure: $expRange, AWB: ${awbModes.joinToString()}")
        appendLine("Zoom: $zoomMin - $zoomMax, fokus manual: $canManualFocus, flash: $hasFlash")
    }
}

/** True bila HP punya encoder HEVC (H.265) perangkat keras/lunak. */
fun hevcEncoderSupported(): Boolean = try {
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { ci ->
        ci.isEncoder && ci.supportedTypes.any { it.equals("video/hevc", true) }
    }
} catch (e: Exception) {
    false
}
