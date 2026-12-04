package com.veyra.camera

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Data kamera untuk EXIF (diambil dari hasil capture preview terakhir). */
class CaptureMeta(
    val exposureNs: Long = 0L,
    val iso: Int = 0,
    val aperture: Float = 0f,
    val focal: Float = 0f
)

class ExifData(val meta: CaptureMeta?, val loc: Location?, val time: Long, val w: Int, val h: Int)

object ExifWriter {
    /** Tulis EXIF ke foto yang sudah tersimpan. Gagal diam-diam (foto tetap tersimpan). */
    fun write(ctx: Context, uri: Uri?, path: String?, e: ExifData) {
        try {
            if (uri != null) {
                ctx.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    apply(ExifInterface(pfd.fileDescriptor), e)
                }
            } else if (path != null) {
                apply(ExifInterface(path), e)
            }
        } catch (_: Throwable) {
        }
    }

    private fun apply(ex: ExifInterface, e: ExifData) {
        val t = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(e.time))
        val offMin = TimeZone.getDefault().getOffset(e.time) / 60000
        val off = String.format(Locale.US, "%s%02d:%02d", if (offMin < 0) "-" else "+", Math.abs(offMin) / 60, Math.abs(offMin) % 60)
        ex.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
        ex.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
        ex.setAttribute(ExifInterface.TAG_SOFTWARE, "Veyra")
        ex.setAttribute(ExifInterface.TAG_DATETIME, t)
        ex.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, t)
        ex.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, t)
        ex.setAttribute(ExifInterface.TAG_OFFSET_TIME, off)
        ex.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, off)
        ex.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, e.w.toString())
        ex.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, e.h.toString())
        ex.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        e.meta?.let { m ->
            if (m.exposureNs > 0) ex.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, String.format(Locale.US, "%.6f", m.exposureNs / 1e9))
            if (m.iso > 0) ex.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, m.iso.toString())
            if (m.aperture > 0f) ex.setAttribute(ExifInterface.TAG_F_NUMBER, String.format(Locale.US, "%.2f", m.aperture))
            if (m.focal > 0f) ex.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, String.format(Locale.US, "%.2f", m.focal))
        }
        e.loc?.let { ex.setGpsInfo(it) }
        ex.saveAttributes()
    }
}

object Geo {
    /** Lokasi terakhir yang diketahui HP (null bila izin belum diberikan atau belum ada). */
    @SuppressLint("MissingPermission")
    fun last(ctx: Context): Location? {
        val ok = ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION) == 0 ||
            ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_COARSE_LOCATION) == 0
        if (!ok) return null
        return try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
                ?.takeIf { System.currentTimeMillis() - it.time < 30 * 60 * 1000L }
        } catch (e: Exception) {
            null
        }
    }
}
