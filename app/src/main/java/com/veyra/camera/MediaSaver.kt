package com.veyra.camera

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object MediaSaver {
    const val DIR = "Veyra"

    class Out(val uri: Uri?, val file: File?, val pfd: ParcelFileDescriptor?)

    /** Ruang kosong (byte) di penyimpanan utama; Long.MAX_VALUE bila tidak bisa diukur. */
    fun freeBytes(): Long = try {
        android.os.StatFs(Environment.getExternalStorageDirectory().path).availableBytes
    } catch (_: Exception) {
        Long.MAX_VALUE
    }

    fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun publicDir(type: String): File =
        File(Environment.getExternalStoragePublicDirectory(type), DIR).apply { mkdirs() }

    /** Nama file yang belum dipakai (Android 8–9 tidak mengganti nama otomatis). */
    private fun uniqueFile(dir: File, name: String, ext: String): File {
        var f = File(dir, "$name.$ext")
        var i = 1
        while (f.exists()) { f = File(dir, "${name}_$i.$ext"); i++ }
        return f
    }

    fun createVideo(ctx: Context, name: String): Out {
        return if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.mp4")
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/$DIR")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
                ?: throw IllegalStateException("Gagal membuat file video")
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "rw")
                ?: throw IllegalStateException("Gagal membuka file video")
            Out(uri, null, pfd)
        } else {
            Out(null, uniqueFile(publicDir(Environment.DIRECTORY_MOVIES), name, "mp4"), null)
        }
    }

    fun finishVideo(ctx: Context, out: Out, ok: Boolean) {
        try { out.pfd?.close() } catch (_: Exception) {}
        if (out.uri != null) {
            if (ok) {
                val cv = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                ctx.contentResolver.update(out.uri, cv, null, null)
            } else {
                ctx.contentResolver.delete(out.uri, null, null)
            }
        } else if (out.file != null) {
            if (ok) MediaScannerConnection.scanFile(ctx, arrayOf(out.file.absolutePath), arrayOf("video/mp4"), null)
            else out.file.delete()
        }
    }

    fun savePhotoBytes(ctx: Context, name: String, png: Boolean, bytes: ByteArray, exif: ExifData?): Boolean {
        val ext = if (png) "png" else "jpg"
        val mime = if (png) "image/png" else "image/jpeg"
        var created: Uri? = null
        var createdFile: File? = null
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.$ext")
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/$DIR")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                    ?: return false
                created = uri
                val os = ctx.contentResolver.openOutputStream(uri) ?: throw java.io.IOException("stream null")
                os.use { it.write(bytes) }
                if (exif != null) ExifWriter.write(ctx, uri, null, exif)
                cv.clear()
                cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
                ctx.contentResolver.update(uri, cv, null, null)
            } else {
                val f = uniqueFile(publicDir(Environment.DIRECTORY_PICTURES), name, ext)
                createdFile = f
                FileOutputStream(f).use { it.write(bytes) }
                if (exif != null) ExifWriter.write(ctx, null, f.absolutePath, exif)
                MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(mime), null)
            }
            true
        } catch (e: Exception) {
            try { created?.let { ctx.contentResolver.delete(it, null, null) } } catch (_: Exception) {}
            try { createdFile?.delete() } catch (_: Exception) {}
            false
        }
    }

    /** Simpan file DNG (RAW) ke Pictures/Veyra; isi ditulis oleh [write]. */
    fun saveDng(ctx: Context, name: String, write: (java.io.OutputStream) -> Unit): Boolean {
        var created: Uri? = null
        var createdFile: File? = null
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.dng")
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/x-adobe-dng")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/$DIR")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return false
                created = uri
                val os = ctx.contentResolver.openOutputStream(uri) ?: throw java.io.IOException("stream null")
                os.use { write(it) }
                cv.clear()
                cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
                ctx.contentResolver.update(uri, cv, null, null)
            } else {
                val f = uniqueFile(publicDir(Environment.DIRECTORY_PICTURES), name, "dng")
                createdFile = f
                FileOutputStream(f).use { write(it) }
                MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf("image/x-adobe-dng"), null)
            }
            true
        } catch (e: Exception) {
            try { created?.let { ctx.contentResolver.delete(it, null, null) } } catch (_: Exception) {}
            try { createdFile?.delete() } catch (_: Exception) {}
            false
        }
    }
}
