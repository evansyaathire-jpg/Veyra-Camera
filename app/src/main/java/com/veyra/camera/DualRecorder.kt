package com.veyra.camera

import android.content.Context
import android.location.Location
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.roundToInt

private class Pending(val track: Int, val data: ByteArray, val info: MediaCodec.BufferInfo)

/** Menulis satu file MP4. Sampel yang datang sebelum semua track terdaftar ditahan dulu. */
private class Sink(val ctx: Context, val out: MediaSaver.Out, private var expected: Int, loc: Location?) {
    private val muxer: MediaMuxer =
        if (out.pfd != null) MediaMuxer(out.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        else MediaMuxer(out.file!!.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var added = 0
    private var finished = 0
    private var started = false
    private var wrote = false
    private var closed = false
    private val pending = ArrayList<Pending>()

    /** true hanya bila file benar-benar selesai ditulis dan disimpan. */
    @Volatile var saved = false
        private set

    init {
        try {
            loc?.let { muxer.setLocation(it.latitude.toFloat(), it.longitude.toFloat()) }
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun addTrack(f: MediaFormat): Int {
        val i = muxer.addTrack(f)
        added++
        startIfReady()
        return i
    }

    private fun startIfReady() {
        if (!started && !closed && expected > 0 && added == expected) {
            muxer.start()
            started = true
            for (p in pending) {
                muxer.writeSampleData(p.track, ByteBuffer.wrap(p.data), p.info)
                wrote = true
            }
            pending.clear()
        }
    }

    /** Sebuah track (mis. audio) ternyata tidak akan pernah ada: jangan menunggunya. */
    @Synchronized
    fun dropTrack() {
        expected--
        try { startIfReady() } catch (e: Exception) { Log.w("Sink", "start", e) }
        finishIfDone()
    }

    @Synchronized
    fun write(track: Int, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (closed) return
        if (started) {
            muxer.writeSampleData(track, buf, info)
            wrote = true
        } else {
            val d = ByteArray(info.size)
            buf.get(d)
            val bi = MediaCodec.BufferInfo()
            bi.set(0, info.size, info.presentationTimeUs, info.flags)
            pending.add(Pending(track, d, bi))
        }
    }

    @Synchronized
    fun trackDone() {
        finished++
        finishIfDone()
    }

    private fun finishIfDone() {
        if (closed || finished < expected) return
        closed = true
        var ok = false
        try {
            if (started) { muxer.stop(); ok = wrote }
        } catch (e: Exception) {
            Log.w("Sink", "stop", e)
        }
        try { muxer.release() } catch (_: Exception) {}
        try { MediaSaver.finishVideo(ctx, out, ok) } catch (e: Exception) { Log.w("Sink", "finish", e); ok = false }
        saved = ok
    }

    @Synchronized
    fun forceFail() {
        if (closed) return
        closed = true
        try { muxer.release() } catch (_: Exception) {}
        MediaSaver.finishVideo(ctx, out, false)
    }
}

private class Drain(val codec: MediaCodec, val sink: Sink, name: String, val video: Boolean = false) : Thread(name) {
    override fun run() {
        val info = MediaCodec.BufferInfo()
        var track = -1
        var started = !video
        val offUs = REC_OFF_NS / 1000L
        try {
            while (true) {
                val i = codec.dequeueOutputBuffer(info, 10_000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = sink.addTrack(codec.outputFormat)
                } else if (i >= 0) {
                    val buf = codec.getOutputBuffer(i)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    var keep = true
                    if (video && info.size > 0) {
                        // buang frame pemanasan, lalu mulai dari keyframe pertama
                        if (info.presentationTimeUs < offUs) keep = false
                        else if (!started) {
                            if (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) started = true else keep = false
                        }
                        if (keep) info.presentationTimeUs -= offUs
                    }
                    if (keep && buf != null && info.size > 0 && track >= 0) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        sink.write(track, buf, info)
                    }
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } catch (e: Exception) {
            Log.w("Drain", "drain error", e)
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            try { codec.release() } catch (_: Exception) {}
            // audio yang tidak pernah menghasilkan track tidak boleh menahan video: lepaskan dari hitungan
            if (!video && track < 0) sink.dropTrack() else sink.trackDone()
        }
    }
}

/**
 * Merekam dua file sekaligus: 9:16 penuh dan 16:9 (crop tengah).
 * pw x ph = ukuran portrait (mis. 1080 x 1920). Waktu rekam dihitung dari frame video pertama.
 */
class DualRecorder(
    private val ctx: Context,
    private val gl: GlCore,
    private val pw: Int,
    private val ph: Int,
    private val fps: Int,
    withAudio: Boolean,
    private val loc: Location?,
    private val bpp: Double,
    private val hevc: Boolean,
    private val outMode: Int,   // 0 dua file, 1 hanya 9:16, 2 hanya 16:9
    private val onLevel: (Float) -> Unit
) {
    private val lh = ((pw * 9 / 16.0) / 2).roundToInt() * 2
    private val wantAudio = withAudio
    private var audioOn = false
    private var micRec: AudioRecord? = null
    private var tracks = 1

    /** true bila rekaman ini benar-benar membawa suara (mikrofon berhasil dibuka). */
    val audioActive: Boolean get() = audioOn
    /** true bila mikrofon putus di tengah rekaman (sisa video tanpa suara). */
    @Volatile var audioLost = false
        private set
    private val wantP = outMode != 2
    private val wantL = outMode != 1
    private var vP: MediaCodec? = null
    private var vL: MediaCodec? = null
    private var aP: MediaCodec? = null
    private var aL: MediaCodec? = null
    private var sinkP: Sink? = null
    private var sinkL: Sink? = null
    private val threads = ArrayList<Thread>()
    @Volatile private var stopAudio = false
    private var audioThread: Thread? = null
    private var glStarted = false
    private val ats = AudioTimestamp()

    private fun videoEnc(w: Int, h: Int): MediaCodec {
        if (hevc) {
            try { return videoEncFor(MediaFormat.MIMETYPE_VIDEO_HEVC, w, h, 0.7) } catch (e: Exception) {
                Log.w("DualRecorder", "HEVC gagal, pakai H.264", e)
            }
        }
        return videoEncFor(MediaFormat.MIMETYPE_VIDEO_AVC, w, h, 1.0)
    }

    private fun videoEncFor(mime: String, w: Int, h: Int, brMul: Double): MediaCodec {
        val br = (w.toLong() * h * fps * bpp * brMul).toLong().coerceIn(4_000_000L, 150_000_000L).toInt()
        val f = MediaFormat.createVideoFormat(mime, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, br)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_PRIORITY, 0) // real-time
            setInteger(MediaFormat.KEY_OPERATING_RATE, maxOf(fps * 2, 60))
            if (android.os.Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LATENCY, 1)
        }
        var c = MediaCodec.createEncoderByType(mime)
        try {
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
            // beberapa encoder menolak kunci tambahan: ulangi tanpa itu
            try { c.release() } catch (_: Exception) {}
            f.removeKey(MediaFormat.KEY_PRIORITY)
            f.removeKey(MediaFormat.KEY_OPERATING_RATE)
            if (android.os.Build.VERSION.SDK_INT >= 30) f.removeKey(MediaFormat.KEY_LATENCY)
            c = MediaCodec.createEncoderByType(mime)
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        return c
    }

    fun setPaused(p: Boolean) = gl.setPaused(p)

    private fun audioEnc(): MediaCodec {
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK * 2)
        }
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        return c
    }

    /** Lempar exception bila gagal (panggil dari thread background). */
    fun start() {
        // Mikrofon dicoba dulu: bila gagal, rekam video saja (jangan menggagalkan seluruh rekaman)
        if (wantAudio) {
            micRec = try { openMic() } catch (e: Throwable) {
                Log.w("DualRecorder", "mikrofon gagal, video tanpa suara", e)
                null
            }
        }
        audioOn = micRec != null
        tracks = if (audioOn) 2 else 1

        val name = MediaSaver.stamp()
        var outP: MediaSaver.Out? = null
        var outL: MediaSaver.Out? = null
        try {
            if (wantP) outP = MediaSaver.createVideo(ctx, "${name}_9x16")
            if (wantL) outL = MediaSaver.createVideo(ctx, "${name}_16x9")
            sinkP = outP?.let { Sink(ctx, it, tracks, loc) }
            sinkL = outL?.let { Sink(ctx, it, tracks, loc) }
        } catch (e: Throwable) {
            // bersihkan entri MediaStore yang sudah terlanjur dibuat
            sinkP?.forceFail() ?: outP?.let { MediaSaver.finishVideo(ctx, it, false) }
            sinkL?.forceFail() ?: outL?.let { MediaSaver.finishVideo(ctx, it, false) }
            sinkP = null; sinkL = null
            releaseMic()
            throw e
        }
        try {
            if (wantP) vP = videoEnc(pw, ph)
            if (wantL) vL = videoEnc(pw, lh)
            val sP: Surface? = vP?.createInputSurface()
            val sL: Surface? = vL?.createInputSurface()
            vP?.start(); vL?.start()
            if (audioOn) {
                if (wantP) aP = audioEnc()
                if (wantL) aL = audioEnc()
                aP?.start(); aL?.start()
            }
            vP?.let { threads += Drain(it, sinkP!!, "drain-vP", true) }
            vL?.let { threads += Drain(it, sinkL!!, "drain-vL", true) }
            if (audioOn) {
                aP?.let { threads += Drain(it, sinkP!!, "drain-aP") }
                aL?.let { threads += Drain(it, sinkL!!, "drain-aL") }
            }
            threads.forEach { it.start() }
            if (audioOn) startAudio()
            gl.startRecording(sP, sL, pw, ph, lh, fps)
            glStarted = true
        } catch (e: Throwable) {
            abort()
            throw e
        }
    }

    private fun openMic(): AudioRecord {
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) throw IllegalStateException("Mikrofon tidak tersedia")
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, CHUNK * 4)
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release(); throw IllegalStateException("Mikrofon tidak bisa dibuka")
        }
        return rec
    }

    private fun releaseMic() {
        try { micRec?.release() } catch (_: Exception) {}
        micRec = null
    }

    private fun startAudio() {
        val rec = micRec ?: return
        micRec = null   // kepemilikan pindah ke thread audio
        audioThread = Thread({ audioLoop(rec) }, "audio-feed").also { it.start() }
    }

    /** Waktu monotonik (ns) frame audio ke-startFrame sejak AudioRecord dimulai. */
    private fun chunkStartNs(rec: AudioRecord, startFrame: Long, samples: Int): Long {
        if (rec.getTimestamp(ats, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
            return ats.nanoTime + (startFrame - ats.framePosition) * 1_000_000_000L / RATE
        }
        return System.nanoTime() - samples * 1_000_000_000L / RATE
    }

    private fun audioLoop(rec: AudioRecord) {
        val encs = listOfNotNull(aP, aL)
        val data = ByteArray(CHUNK)
        var framesRead = 0L
        var total = 0L
        var base = -1L
        var lastPts = 0L
        var errs = 0
        try {
            rec.startRecording()
            while (!stopAudio) {
                val n = rec.read(data, 0, CHUNK)
                if (n < 0) {
                    // error pembacaan (mic direbut aplikasi lain, dsb.): coba sebentar, lalu menyerah -> video lanjut tanpa suara
                    if (++errs > 50) {
                        Log.w("DualRecorder", "mikrofon error $n, audio dihentikan")
                        audioLost = true
                        break
                    }
                    try { Thread.sleep(20) } catch (_: InterruptedException) {}
                    continue
                }
                if (n == 0) {
                    try { Thread.sleep(5) } catch (_: InterruptedException) {}
                    continue
                }
                errs = 0
                val samples = n / 2
                val startFrame = framesRead
                framesRead += samples
                onLevel(level(data, samples))
                if (gl.isPaused()) continue
                val first = gl.firstFrameMono()
                if (first <= 0L) continue // video belum mulai: buang audio
                var off = 0
                if (base < 0) {
                    val startNs = chunkStartNs(rec, startFrame, samples)
                    val durNs = samples * 1_000_000_000L / RATE
                    if (startNs + durNs <= first) continue // seluruhnya sebelum frame pertama
                    if (startNs < first) off = (((first - startNs) * RATE / 1_000_000_000L).toInt() * 2).coerceIn(0, n - 2)
                    base = 0L
                }
                val len = n - off
                val pts = base + total * 1_000_000L / RATE
                total += len / 2
                lastPts = pts
                for (c in encs) feed(c, data, off, len, pts, 0, false)
            }
        } catch (e: Exception) {
            Log.w("DualRecorder", "audio loop", e)
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
            val endPts = lastPts + CHUNK / 2 * 1_000_000L / RATE
            for (c in encs) feed(c, data, 0, 0, endPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM, true)
            onLevel(0f)
        }
    }

    private fun feed(c: MediaCodec, d: ByteArray, off: Int, n: Int, pts: Long, flags: Int, must: Boolean) {
        try {
            var tries = if (must) 100 else 1
            while (tries-- > 0) {
                val i = c.dequeueInputBuffer(20_000)
                if (i >= 0) {
                    val b = c.getInputBuffer(i)!!
                    b.clear()
                    val len = min(n, b.capacity())
                    if (len > 0) b.put(d, off, len)
                    c.queueInputBuffer(i, 0, len, pts, flags)
                    return
                }
            }
        } catch (e: Exception) {
            Log.w("DualRecorder", "feed", e)
        }
    }

    private fun level(d: ByteArray, samples: Int): Float {
        val sb = ByteBuffer.wrap(d, 0, samples * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        var peak = 0
        for (i in 0 until samples) peak = maxOf(peak, abs(sb.get(i).toInt()))
        if (peak <= 0) return 0f
        val db = 20f * log10(peak / 32768f)
        return ((db + 60f) / 60f).coerceIn(0f, 1f)
    }

    /** Hentikan & finalisasi kedua file. onDone dipanggil di thread background. */
    fun stop(onDone: (Boolean) -> Unit) {
        Thread({
            try {
                if (glStarted) gl.stopRecording()
                stopAudio = true
                try { vP?.signalEndOfInputStream() } catch (_: Exception) {}
                try { vL?.signalEndOfInputStream() } catch (_: Exception) {}
                audioThread?.join(3000)
                threads.forEach { it.join(8000) }
                // sukses hanya bila semua thread selesai dan setiap file benar-benar tersimpan
                val sinks = listOfNotNull(sinkP, sinkL)
                onDone(sinks.isNotEmpty() && threads.none { it.isAlive } && sinks.all { it.saved })
            } catch (e: Exception) {
                Log.w("DualRecorder", "stop", e)
                onDone(false)
            }
        }, "rec-stop").start()
    }

    /** Batalkan saat start gagal. */
    fun abort() {
        stopAudio = true
        try { if (glStarted) gl.stopRecording() } catch (_: Exception) {}
        for (c in listOfNotNull(vP, vL, aP, aL)) {
            try { c.stop() } catch (_: Exception) {}
            try { c.release() } catch (_: Exception) {}
        }
        sinkP?.forceFail()
        sinkL?.forceFail()
        releaseMic()
    }

    companion object {
        private const val RATE = 44100
        private const val CHUNK = 4096

        /**
         * Perkiraan laju tulis total (byte/detik) semua file yang direkam, dari bitrate encoder.
         * Dipakai untuk menentukan ruang minimum sebelum dan selama merekam.
         */
        fun estimateBytesPerSec(
            pw: Int, ph: Int, fps: Int, bpp: Double, hevc: Boolean, outMode: Int, audio: Boolean
        ): Long {
            val lh = ((pw * 9 / 16.0) / 2).roundToInt() * 2
            val mul = if (hevc) 0.7 else 1.0
            fun br(w: Int, h: Int) = (w.toLong() * h * fps * bpp * mul).toLong().coerceIn(4_000_000L, 150_000_000L)
            var bits = 0L
            var files = 0
            if (outMode != 2) { bits += br(pw, ph); files++ }
            if (outMode != 1) { bits += br(pw, lh); files++ }
            if (audio) bits += 128_000L * files
            return bits / 8
        }
    }
}
