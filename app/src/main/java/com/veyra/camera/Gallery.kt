package com.veyra.camera

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size

/** Satu foto/video hasil Veyra di penyimpanan. */
data class MediaItem(val uri: Uri, val video: Boolean, val name: String, val path: String?)

/** Membaca hasil rekaman/foto Veyra sendiri dari MediaStore untuk pratinjau di dalam aplikasi. */
object Gallery {

    /** Item terbaru lebih dulu (maks [limit]). File DNG dilewati karena tidak bisa ditampilkan. */
    fun query(ctx: Context, limit: Int = 80): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        try {
            val proj = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.MEDIA_TYPE,
                MediaStore.Files.FileColumns.DATA
            )
            val sel = "(${MediaStore.Files.FileColumns.MEDIA_TYPE}=? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE}=?) AND " +
                "${MediaStore.Files.FileColumns.DATA} LIKE ?"
            val args = arrayOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
                "%/Veyra/%"
            )
            val sort = "${MediaStore.Files.FileColumns.DATE_ADDED} DESC, ${MediaStore.Files.FileColumns._ID} DESC"
            ctx.contentResolver.query(MediaStore.Files.getContentUri("external"), proj, sel, args, sort)?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val id = c.getLong(0)
                    val name = c.getString(1) ?: ""
                    if (name.endsWith(".dng", true)) continue
                    val video = c.getInt(2) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    out.add(MediaItem(ContentUris.withAppendedId(base, id), video, name, c.getString(3)))
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    /** Gambar kecil untuk tombol galeri. */
    fun thumb(ctx: Context, item: MediaItem, px: Int): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 29) {
            ctx.contentResolver.loadThumbnail(item.uri, Size(px, px), null)
        } else if (item.video) {
            @Suppress("DEPRECATION")
            item.path?.let { android.media.ThumbnailUtils.createVideoThumbnail(it, MediaStore.Images.Thumbnails.MINI_KIND) }
        } else decode(ctx, item.uri, px)
    } catch (_: Exception) {
        null
    }

    /** Decode gambar diperkecil agar sisi terpanjang sekitar [maxDim] piksel. */
    fun decode(ctx: Context, uri: Uri, maxDim: Int): Bitmap? = try {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, b) }
        var s = 1
        val longest = maxOf(b.outWidth, b.outHeight)
        while (longest / (s * 2) >= maxDim) s *= 2
        val o = BitmapFactory.Options().apply { inSampleSize = s }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
    } catch (_: Throwable) {
        null
    }

    /** Menghapus satu file hasil. Mengembalikan false bila gagal (mis. tidak diizinkan sistem). */
    fun delete(ctx: Context, item: MediaItem): Boolean = try {
        ctx.contentResolver.delete(item.uri, null, null) > 0
    } catch (_: Exception) {
        false
    }

    class Info(val size: Long, val w: Int, val h: Int, val dateSec: Long, val durMs: Long)

    /** Ukuran, resolusi, tanggal dan durasi (video) dari MediaStore. */
    fun info(ctx: Context, item: MediaItem): Info? = try {
        val cols = arrayOf(
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.DATE_ADDED
        )
        var out: Info? = null
        ctx.contentResolver.query(item.uri, cols, null, null, null)?.use { c ->
            if (c.moveToFirst()) out = Info(c.getLong(0), c.getInt(1), c.getInt(2), c.getLong(3), 0L)
        }
        var dur = 0L
        if (item.video) try {
            ctx.contentResolver.query(item.uri, arrayOf(MediaStore.Video.VideoColumns.DURATION), null, null, null)?.use { c ->
                if (c.moveToFirst()) dur = c.getLong(0)
            }
        } catch (_: Exception) {
        }
        out?.let { Info(it.size, it.w, it.h, it.dateSec, dur) }
    } catch (_: Exception) {
        null
    }
}
