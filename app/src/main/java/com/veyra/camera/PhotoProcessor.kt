package com.veyra.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.location.Location
import android.media.Image
import java.io.ByteArrayOutputStream
import java.util.stream.IntStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.roundToInt

object PhotoGeom {
    /** Crop 9:16 tengah dari frame tegak pw x ph; sisi hasil kelipatan 16 seperti kamera bawaan. */
    fun crop(pw: Int, ph: Int): Pair<Int, Int> =
        if (pw * 16 > ph * 9) Pair(((ph * 9 / 16) / 16) * 16, ph)
        else Pair(pw, ((pw * 16 / 9) / 16) * 16)
}

/** Salinan data gambar kamera, agar Image bisa langsung ditutup. */
class PhotoData(
    val w: Int, val h: Int, val jpeg: ByteArray?, val y: ByteArray?, val u: ByteArray?, val v: ByteArray?,
    val yRow: Int, val uRow: Int, val uPix: Int, val vRow: Int, val vPix: Int
) {
    companion object {
        fun from(img: Image): PhotoData {
            val pl = img.planes
            fun bytes(i: Int): ByteArray = pl[i].buffer.let { b -> ByteArray(b.remaining()).also { b.get(it) } }
            return if (img.format == ImageFormat.JPEG)
                PhotoData(img.width, img.height, bytes(0), null, null, null, 0, 0, 0, 0, 0)
            else PhotoData(
                img.width, img.height, null, bytes(0), bytes(1), bytes(2),
                pl[0].rowStride, pl[1].rowStride, pl[1].pixelStride, pl[2].rowStride, pl[2].pixelStride
            )
        }
    }
}

/** Foto 9:16 siap simpan (piksel ARGB). Versi 16:9 diambil dari baris tengahnya. */
class Pixels(val px: IntArray, val w: Int, val h: Int)

object PhotoProcessor {

    /** Balik kiri-kanan (cermin) di tempat. Crop 9:16 simetris, jadi hasil 16:9 ikut benar. */
    fun mirror(p: Pixels): Pixels {
        val px = p.px
        val w = p.w
        IntStream.range(0, p.h).parallel().forEach { y ->
            var a = y * w
            var b = a + w - 1
            while (a < b) {
                val t = px[a]; px[a] = px[b]; px[b] = t
                a++; b--
            }
        }
        return p
    }

    fun toPixels(d: PhotoData, rot: Int): Pixels = if (d.jpeg != null) fromJpeg(d, rot) else fromYuv(d, rot)

    fun toPixels(b: Bitmap): Pixels {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        b.recycle()
        return Pixels(px, w, h)
    }

    private fun fromYuv(d: PhotoData, rot: Int): Pixels {
        val sw = d.w
        val sh = d.h
        val r = ((rot % 360) + 360) % 360
        val swap = r == 90 || r == 270
        val pw = if (swap) sh else sw
        val ph = if (swap) sw else sh
        val (cw, ch) = PhotoGeom.crop(pw, ph)
        val x0 = (pw - cw) / 2
        val y0 = (ph - ch) / 2
        val yb = d.y!!
        val ub = d.u!!
        val vb = d.v!!
        val out = IntArray(cw * ch)
        IntStream.range(0, ch).parallel().forEach { oy ->
            val py = y0 + oy
            var o = oy * cw
            for (ox in 0 until cw) {
                val px = x0 + ox
                val sx: Int
                val sy: Int
                when (r) {
                    90 -> { sx = py; sy = sh - 1 - px }
                    270 -> { sx = sw - 1 - py; sy = px }
                    180 -> { sx = sw - 1 - px; sy = sh - 1 - py }
                    else -> { sx = px; sy = py }
                }
                val yy = yb[sy * d.yRow + sx].toInt() and 0xFF
                val cx = sx shr 1
                val cy = sy shr 1
                val u = (ub[cy * d.uRow + cx * d.uPix].toInt() and 0xFF) - 128
                val v = (vb[cy * d.vRow + cx * d.vPix].toInt() and 0xFF) - 128
                var rr = yy + ((359 * v) shr 8)
                var gg = yy - ((88 * u + 183 * v) shr 8)
                var bb = yy + ((454 * u) shr 8)
                rr = if (rr < 0) 0 else if (rr > 255) 255 else rr
                gg = if (gg < 0) 0 else if (gg > 255) 255 else gg
                bb = if (bb < 0) 0 else if (bb > 255) 255 else bb
                out[o++] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
            }
        }
        return Pixels(out, cw, ch)
    }

    private fun fromJpeg(d: PhotoData, rot: Int): Pixels {
        val jpg = d.jpeg!!
        // sensor sangat besar (> ~50 MP): decode setengah resolusi agar tidak kehabisan memori
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpg, 0, jpg.size, bounds)
        val sample = if (bounds.outWidth.toLong() * bounds.outHeight > 50_000_000L) 2 else 1
        val src = BitmapFactory.decodeByteArray(jpg, 0, jpg.size, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inSampleSize = sample
        }) ?: throw IllegalStateException("JPEG tidak bisa didecode")
        val sw = src.width
        val sh = src.height
        val r = ((rot % 360) + 360) % 360
        val swap = r == 90 || r == 270
        val pw = if (swap) sh else sw
        val ph = if (swap) sw else sh
        val (cw, ch) = PhotoGeom.crop(pw, ph)
        val x0 = (pw - cw) / 2
        val y0 = (ph - ch) / 2
        // area di bitmap sumber yang setara dengan crop di frame tegak
        val left: Int
        val top: Int
        val rw: Int
        val rh: Int
        when (r) {
            90 -> { left = y0; top = sh - x0 - cw; rw = ch; rh = cw }
            270 -> { left = sw - y0 - ch; top = x0; rw = ch; rh = cw }
            180 -> { left = sw - x0 - cw; top = sh - y0 - ch; rw = cw; rh = ch }
            else -> { left = x0; top = y0; rw = cw; rh = ch }
        }
        val m = Matrix().apply { postRotate(r.toFloat()) }
        val out = Bitmap.createBitmap(src, left, top, rw, rh, m, true)
        if (out !== src) src.recycle()
        return toPixels(out)
    }

    /** Simpan 9:16 dan 16:9. Mengembalikan true bila keduanya berhasil. */
    /** [outMode]: 0 dua file, 1 hanya 9:16, 2 hanya 16:9. */
    fun save(ctx: Context, p: Pixels, png: Boolean, meta: CaptureMeta?, loc: Location?, name: String = MediaSaver.stamp(), outMode: Int = 0): Boolean {
        val lh = (((p.w * 9 / 16.0) / 2).roundToInt() * 2).coerceAtMost(p.h)
        val ly = (p.h - lh) / 2
        val now = System.currentTimeMillis()
        if (outMode == 1) {
            val b = if (png) PngWriter.encode(p.px, p.w, 0, p.h) else jpeg(p, 0, p.h)
            return MediaSaver.savePhotoBytes(ctx, "${name}_9x16", png, b, ExifData(meta, loc, now, p.w, p.h))
        }
        if (outMode == 2) {
            val b = if (png) PngWriter.encode(p.px, p.w, ly, lh) else jpeg(p, ly * p.w, lh)
            return MediaSaver.savePhotoBytes(ctx, "${name}_16x9", png, b, ExifData(meta, loc, now, p.w, lh))
        }
        var bl: ByteArray? = null
        var err: Throwable? = null
        val bp: ByteArray
        val t = Thread {
            try {
                bl = if (png) PngWriter.encode(p.px, p.w, ly, lh) else jpeg(p, ly * p.w, lh)
            } catch (e: Throwable) {
                err = e
            }
        }
        t.start()
        try {
            bp = if (png) PngWriter.encode(p.px, p.w, 0, p.h) else jpeg(p, 0, p.h)
        } catch (e: Throwable) {
            t.join()
            throw e
        }
        t.join()
        err?.let { throw it }
        val lbytes = bl ?: return false
        val a = MediaSaver.savePhotoBytes(ctx, "${name}_9x16", png, bp, ExifData(meta, loc, now, p.w, p.h))
        val b = MediaSaver.savePhotoBytes(ctx, "${name}_16x9", png, lbytes, ExifData(meta, loc, now, p.w, lh))
        return a && b
    }

    private fun jpeg(p: Pixels, offset: Int, h: Int): ByteArray {
        val bm = Bitmap.createBitmap(p.px, offset, p.w, p.w, h, Bitmap.Config.ARGB_8888)
        val bos = ByteArrayOutputStream(1 shl 20)
        bm.compress(Bitmap.CompressFormat.JPEG, 95, bos)
        bm.recycle()
        return bos.toByteArray()
    }
}

/** Penulis PNG lossless cepat (RGB 8-bit, filter Sub, deflate level 1). */
object PngWriter {
    private val SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val tb = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32()
        crc.update(tb)
        crc.update(data)
        out.write(be(data.size.toLong()))
        out.write(tb)
        out.write(data)
        out.write(be(crc.value))
    }

    private fun be(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    /** Enkode h baris mulai dari baris rowStart pada array piksel selebar w. */
    fun encode(px: IntArray, w: Int, rowStart: Int, h: Int): ByteArray {
        val idat = ByteArrayOutputStream(w * h)
        val def = Deflater(1)
        DeflaterOutputStream(idat, def, 64 * 1024).use { dos ->
            val row = ByteArray(1 + w * 3)
            row[0] = 1
            for (y in 0 until h) {
                val base = (rowStart + y) * w
                var o = 1
                for (x in 0 until w) {
                    val c = px[base + x]
                    row[o++] = (c shr 16).toByte()
                    row[o++] = (c shr 8).toByte()
                    row[o++] = c.toByte()
                }
                for (i in row.size - 1 downTo 4) row[i] = (row[i] - row[i - 3]).toByte()
                dos.write(row)
            }
        }
        def.end()
        val out = ByteArrayOutputStream(idat.size() + 128)
        out.write(SIG)
        val ihdr = ByteArray(13)
        be(w.toLong()).copyInto(ihdr, 0)
        be(h.toLong()).copyInto(ihdr, 4)
        ihdr[8] = 8   // bit depth
        ihdr[9] = 2   // RGB
        chunk(out, "IHDR", ihdr)
        chunk(out, "IDAT", idat.toByteArray())
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }
}
