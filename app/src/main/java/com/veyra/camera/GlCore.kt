package com.veyra.camera

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch

/**
 * Satu stream kamera (SurfaceTexture OES) digambar ke 4 tujuan:
 * preview 9:16, preview 16:9, encoder 9:16, encoder 16:9 (crop tengah).
 */
/** Offset pts untuk frame asli; frame pemanasan encoder memakai pts di bawah ini dan dibuang saat penyimpanan. */
const val REC_OFF_NS = 2_000_000_000L

class GlCore {
    enum class Kind { PREV_P, PREV_L, REC_P, REC_L }

    private class Target {
        var surf: EGLSurface = EGL14.EGL_NO_SURFACE
        var intervalSet = false
    }

    private val thread = HandlerThread("veyra-gl", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY).also { it.start() }
    private val h = Handler(thread.looper)
    private val targets = Kind.values().associateWith { Target() }

    private var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var cfg: EGLConfig? = null
    private var idle: EGLSurface = EGL14.EGL_NO_SURFACE
    private var prog = 0
    private var aPos = 0
    private var aUv = 0
    private var uM = 0
    private var uTex = 0
    private var camTex = 0
    private var st: SurfaceTexture? = null
    private var camSurface: Surface? = null
    private val texM = FloatArray(16)
    private val mm = FloatArray(16)
    private val aff4 = FloatArray(16)

    @Volatile private var rot = 90
    @Volatile private var bufW = 1920
    @Volatile private var bufH = 1080
    @Volatile private var tsOffset = 0L
    @Volatile private var recording = false
    @Volatile private var texRot = 0
    private var firstTs = -1L
    private var frameNo = 0
    private var lastRecIdx = -1L   // indeks slot frame keluaran terakhir (waktu = indeks x 1/fps)
    private var recFrameDur = 33_333_333L
    @Volatile private var firstFrameMono = 0L
    @Volatile private var paused = false
    private var pausedNs = 0L
    private var pauseStartMono = 0L
    @Volatile private var recPH = 0
    @Volatile private var recPW = 0
    @Volatile private var recLH = 0
    private var snapCb: ((Bitmap?) -> Unit)? = null

    /** Cermin horizontal untuk kamera depan (preview, foto-bingkai, dan video). Berlaku langsung tanpa membuka ulang kamera. */
    @Volatile var mirrorFront = false
    @Volatile private var frontCam = false

    /** Pesan bila EGL gagal dibuat (preview akan hitam). Pendengar dipanggil juga untuk kegagalan yang sudah terjadi. */
    @Volatile var initError: String? = null
    @Volatile var onInitError: ((String) -> Unit)? = null
        set(v) {
            field = v
            initError?.let { v?.invoke(it) }
        }

    private val posBuf = fb(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val uvBuf = fb(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

    init {
        // tidak memblok main thread; semua pemanggilan berikutnya antre di thread GL yang sama
        h.post {
            try {
                initEgl()
            } catch (e: Throwable) {
                Log.w(TAG, "initEgl", e)
                val m = e.message ?: e.javaClass.simpleName
                initError = m
                onInitError?.invoke(m)
            }
        }
    }

    // ---------- util thread ----------
    private fun <T> sync(block: () -> T): T {
        if (Looper.myLooper() == thread.looper) return block()
        val latch = CountDownLatch(1)
        var res: Result<T>? = null
        h.post {
            res = runCatching(block)
            latch.countDown()
        }
        if (!latch.await(4, java.util.concurrent.TimeUnit.SECONDS)) throw IllegalStateException("GL thread timeout")
        return (res ?: throw IllegalStateException("GL thread no result")).getOrThrow()
    }

    private fun fb(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

    // ---------- EGL ----------
    private fun chooseCfg(recordable: Boolean): EGLConfig? {
        val attrs = ArrayList<Int>().apply {
            addAll(listOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT
            ))
            if (recordable) { add(0x3142); add(1) } // EGL_RECORDABLE_ANDROID
            add(EGL14.EGL_NONE)
        }.toIntArray()
        val cfgs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        EGL14.eglChooseConfig(dpy, attrs, 0, cfgs, 0, 1, n, 0)
        return if (n[0] > 0) cfgs[0] else null
    }

    private fun initEgl() {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        EGL14.eglInitialize(dpy, v, 0, v, 1)
        cfg = chooseCfg(true) ?: chooseCfg(false) ?: throw IllegalStateException("EGL config tidak ditemukan")
        ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        idle = EGL14.eglCreatePbufferSurface(dpy, cfg, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            ?: EGL14.EGL_NO_SURFACE
        makeIdle()
        prog = buildProgram()
        aPos = GLES20.glGetAttribLocation(prog, "aPos")
        aUv = GLES20.glGetAttribLocation(prog, "aUv")
        uM = GLES20.glGetUniformLocation(prog, "uM")
        uTex = GLES20.glGetUniformLocation(prog, "uTex")
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        camTex = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun makeIdle() {
        EGL14.eglMakeCurrent(dpy, idle, idle, ctx)
    }

    private fun buildProgram(): Int {
        val vs = """
            attribute vec4 aPos; attribute vec2 aUv; uniform mat4 uM; varying vec2 vUv;
            void main(){ gl_Position = aPos; vUv = (uM * vec4(aUv, 0.0, 1.0)).xy; }
        """.trimIndent()
        val fs = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float; varying vec2 vUv; uniform samplerExternalOES uTex;
            void main(){ gl_FragColor = texture2D(uTex, vUv); }
        """.trimIndent()
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs))
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs))
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("Link shader gagal: " + GLES20.glGetProgramInfoLog(p))
        return p
    }

    private fun shader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("Compile shader gagal: " + GLES20.glGetShaderInfoLog(s))
        return s
    }

    // ---------- API ----------
    /** Atur stream kamera baru; mengembalikan Surface untuk Camera2. */
    fun setCamera(w: Int, hh: Int, rotation: Int, front: Boolean, realtimeTs: Boolean): Surface = sync {
        makeIdle()
        st?.release()
        camSurface?.release()
        bufW = w; bufH = hh; rot = rotation; frontCam = front
        tsOffset = if (realtimeTs) SystemClock.elapsedRealtimeNanos() - System.nanoTime() else 0L
        val s = SurfaceTexture(camTex)
        s.setDefaultBufferSize(w, hh)
        s.setOnFrameAvailableListener({ drawFrame() }, h)
        st = s
        camSurface = Surface(s)
        camSurface!!
    }

    fun setPreview(kind: Kind, surface: Surface?) {
        if (surface != null) {
            h.post { setSurfaceInternal(kind, surface) }
            return
        }
        // Surface akan di-release pemanggil begitu fungsi ini kembali: pastikan thread GL sudah melepasnya lebih dulu
        val latch = CountDownLatch(1)
        val posted = h.post {
            try { setSurfaceInternal(kind, null) } finally { latch.countDown() }
        }
        if (posted && Looper.myLooper() != thread.looper) {
            try { latch.await(500, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}
        }
    }

    private fun setSurfaceInternal(kind: Kind, surface: Surface?) {
        val t = targets[kind]!!
        if (t.surf != EGL14.EGL_NO_SURFACE) {
            makeIdle()
            EGL14.eglDestroySurface(dpy, t.surf)
            t.surf = EGL14.EGL_NO_SURFACE
        }
        t.intervalSet = false
        if (surface != null && surface.isValid) {
            val s = EGL14.eglCreateWindowSurface(dpy, cfg, surface, intArrayOf(EGL14.EGL_NONE), 0)
            if (s != null && s != EGL14.EGL_NO_SURFACE) t.surf = s
        }
    }

    /** Ukuran encoder: portrait pw x ph, landscape pw x lh. */
    fun startRecording(sP: Surface?, sL: Surface?, pw: Int, ph: Int, lh: Int, fps: Int) = sync {
        recPW = pw; recPH = ph; recLH = lh
        setSurfaceInternal(Kind.REC_P, sP)
        setSurfaceInternal(Kind.REC_L, sL)
        firstTs = -1L; lastRecIdx = -1L; firstFrameMono = 0L
        paused = false; pausedNs = 0L; pauseStartMono = 0L
        recFrameDur = 1_000_000_000L / fps.coerceAtLeast(1)
        recording = true
    }

    /** Waktu monotonik (ns) frame video pertama yang direkam; 0 bila belum ada. */
    fun firstFrameMono(): Long = firstFrameMono

    fun setPaused(p: Boolean) { paused = p }
    fun isPaused(): Boolean = paused

    /** Rotasi efektif: orientasi sensor dikurangi rotasi yang sudah dibawa matriks SurfaceTexture. */
    private fun effRot(): Int = (((rot - texRot) % 360) + 360) % 360

    private fun detectTexRot(m: FloatArray): Int {
        val l00 = m[0]; val l01 = m[4]; val l10 = -m[1]; val l11 = -m[5]
        var best = 0
        var bd = Float.MAX_VALUE
        for (r in intArrayOf(0, 90, 180, 270)) {
            val a = rotA(r)
            val d = Math.abs(l00 - a[0]) + Math.abs(l01 - a[1]) + Math.abs(l10 - a[3]) + Math.abs(l11 - a[4])
            if (d < bd) { bd = d; best = r }
        }
        return best
    }

    fun debugInfo(): String =
        "GL: sensor=$rot, rotasi di matriks=$texRot, efektif=${effRot()}, stream=${bufW}x$bufH, " +
            "depan=$frontCam, cermin=$mirrorFront, dasarTercermin=${baseMirrored()}, texM=[${texM[0]}, ${texM[4]}, ${texM[1]}, ${texM[5]}]"

    fun stopRecording() = sync {
        recording = false
        setSurfaceInternal(Kind.REC_P, null)
        setSurfaceInternal(Kind.REC_L, null)
        recPW = 0; recPH = 0; recLH = 0
    }

    /** Ambil frame 9:16 saat ini (untuk foto saat merekam / fallback). Callback di thread GL. */
    fun snapshot(cb: (Bitmap?) -> Unit) {
        h.post { snapCb = cb }
        // bila tidak ada frame yang datang, jangan biarkan pemanggil menunggu selamanya
        h.postDelayed({
            if (snapCb === cb) {
                snapCb = null
                cb(null)
            }
        }, 3000)
    }

    fun release() {
        // asinkron: jangan memblok main thread (onCleared); quitSafely tetap menjalankan pekerjaan yang sudah antre
        h.post {
            try {
                makeIdle()
                targets.values.forEach { if (it.surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, it.surf) }
                st?.release(); camSurface?.release()
                EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (idle != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, idle)
                EGL14.eglDestroyContext(dpy, ctx)
                EGL14.eglTerminate(dpy)
            } catch (e: Throwable) {
                Log.w(TAG, "release", e)
            }
        }
        thread.quitSafely()
    }

    // ---------- transform (affine 2D: [a,b,c, d,e,f]) ----------
    private fun cmp(o: FloatArray, i: FloatArray) = floatArrayOf(
        o[0] * i[0] + o[1] * i[3], o[0] * i[1] + o[1] * i[4], o[0] * i[2] + o[1] * i[5] + o[2],
        o[3] * i[0] + o[4] * i[3], o[3] * i[1] + o[4] * i[4], o[3] * i[2] + o[4] * i[5] + o[5]
    )

    private fun rotA(r: Int) = when (((r % 360) + 360) % 360) {
        90 -> floatArrayOf(0f, -1f, 1f, 1f, 0f, 0f)
        180 -> floatArrayOf(-1f, 0f, 1f, 0f, -1f, 1f)
        270 -> floatArrayOf(0f, 1f, 0f, -1f, 0f, 1f)
        else -> floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f)
    }

    private fun cropA(f: Float) = floatArrayOf(1f, 0f, 0f, 0f, f, 0.5f - 0.5f * f)
    private val flipVA = floatArrayOf(1f, 0f, 0f, 0f, -1f, 1f)
    private val flipHA = floatArrayOf(-1f, 0f, 1f, 0f, 1f, 0f)

    private fun invA(a: FloatArray): FloatArray {
        val det = a[0] * a[4] - a[1] * a[3]
        if (Math.abs(det) < 1e-6f) return floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f)
        val ia = a[4] / det; val ib = -a[1] / det; val id = -a[3] / det; val ie = a[0] / det
        return floatArrayOf(ia, ib, -(ia * a[2] + ib * a[5]), id, ie, -(id * a[2] + ie * a[5]))
    }

    /**
     * Transformasi dasar tegak: membatalkan seluruh transformasi SurfaceTexture (rotasi / flip apa pun
     * yang dibawa HP) lalu menerapkan rotasi sensor. Tidak ada efek cermin (apa adanya).
     */
    private fun baseAff(): FloatArray {
        val t = floatArrayOf(texM[0], texM[4], texM[12], texM[1], texM[5], texM[13])
        var want = cmp(flipVA, rotA(rot))
        // Kamera depan: sistem bisa menandai frame sebagai "sudah dicerminkan" lewat matriks SurfaceTexture, dan membalikkan
        // matriks itu (invA) memunculkan cermin tak sengaja di keluaran. Kita ukur apakah dasar keluaran sedang tercermin,
        // lalu balik kiri-kanan HANYA bila status itu berbeda dari yang diminta pengguna (mirrorFront).
        if (frontCam && baseMirrored() != mirrorFront) want = cmp(want, flipHA)
        return cmp(invA(t), want)
    }

    /**
     * true bila keluaran dasar (tanpa koreksi apa pun) tercermin dibanding gambar sebenarnya.
     * Matriks SurfaceTexture normal (hanya flip vertikal / plus rotasi) berdeterminan -1; determinan +1 berarti ada flip tambahan.
     */
    private fun baseMirrored(): Boolean = (texM[0] * texM[5] - texM[4] * texM[1]) > 0f

    private fun affFor(k: Kind): FloatArray {
        val r = baseAff()
        val pf = (bufH * 9f / 16f) / bufW
        val rf = if (recPH > 0 && recLH > 0) recLH.toFloat() / recPH else pf
        return when (k) {
            Kind.PREV_P -> r
            Kind.PREV_L -> cmp(r, cropA(pf))
            Kind.REC_P -> r
            Kind.REC_L -> cmp(r, cropA(rf))
        }
    }

    // ---------- render ----------
    /** Gambar ke encoder yang aktif (satu atau dua file). */
    private fun renderRec(pts: Long) {
        if (targets[Kind.REC_P]!!.surf != EGL14.EGL_NO_SURFACE) renderTarget(Kind.REC_P, pts)
        if (targets[Kind.REC_L]!!.surf != EGL14.EGL_NO_SURFACE) renderTarget(Kind.REC_L, pts)
    }

    private fun drawQuad(aff: FloatArray) {
        java.util.Arrays.fill(aff4, 0f)
        aff4[0] = aff[0]; aff4[1] = aff[3]; aff4[4] = aff[1]; aff4[5] = aff[4]
        aff4[10] = 1f; aff4[15] = 1f; aff4[12] = aff[2]; aff4[13] = aff[5]
        Matrix.multiplyMM(mm, 0, texM, 0, aff4, 0)
        GLES20.glUseProgram(prog)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
        GLES20.glUniform1i(uTex, 0)
        GLES20.glUniformMatrix4fv(uM, 1, false, mm, 0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 8, posBuf)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 8, uvBuf)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawFrame() {
        val s = st ?: return
        try {
            makeIdle()
            s.updateTexImage()
            s.getTransformMatrix(texM)
            texRot = detectTexRot(texM)
            val mono = s.timestamp - tsOffset
            // encoder dulu (prioritas), preview sesudahnya
            if (!paused && pauseStartMono != 0L) { pausedNs += mono - pauseStartMono; pauseStartMono = 0L }
            if (recording && paused) {
                if (pauseStartMono == 0L) pauseStartMono = mono
            } else if (recording && (targets[Kind.REC_P]!!.surf != EGL14.EGL_NO_SURFACE || targets[Kind.REC_L]!!.surf != EGL14.EGL_NO_SURFACE)) {
                if (firstTs < 0) { firstTs = mono; firstFrameMono = mono }
                val pts = mono - firstTs - pausedNs
                val d = recFrameDur
                // Grid waktu tetap: setiap frame masuk ke slot terdekat (k x 1/fps). Kamera yang lebih cepat dari target
                // (mis. 30 fps untuk target 24) dijarangkan; yang lebih lambat diisi duplikat. Hasilnya fps benar-benar konstan.
                val k = Math.round(pts.toDouble() / d)
                if (lastRecIdx < 0 || k > lastRecIdx) {
                    if (lastRecIdx >= 0) {
                        var j = lastRecIdx + 1
                        var n = 0
                        while (j < k && n < 3) {
                            renderRec(j * d + REC_OFF_NS)
                            j++; n++
                        }
                    }
                    renderRec(k * d + REC_OFF_NS)
                    lastRecIdx = k
                }
            }
            // Saat merekam resolusi tinggi, prioritaskan encoder: preview digambar lebih jarang
            // (setengah frame untuk >= 2K, dan jarang sekali pada ~1,5 detik pertama saat encoder pemanasan).
            frameNo++
            val heavy = recording && recPW.toLong() * recPH >= 3_000_000L
            val skipPrev = heavy && frameNo % 2 == 1
            if (!skipPrev) {
                renderTarget(Kind.PREV_P, -1L)
                renderTarget(Kind.PREV_L, -1L)
            }
            makeIdle()
            snapCb?.let { cb ->
                snapCb = null
                cb(doSnapshot())
            }
        } catch (e: Exception) {
            Log.w(TAG, "drawFrame", e)
        }
    }

    private val qw = IntArray(1)
    private val qh = IntArray(1)

    private fun renderTarget(kind: Kind, pts: Long) {
        val t = targets[kind]!!
        if (t.surf == EGL14.EGL_NO_SURFACE) return
        if (!EGL14.eglMakeCurrent(dpy, t.surf, t.surf, ctx)) return
        if (!t.intervalSet) {
            EGL14.eglSwapInterval(dpy, 0)
            t.intervalSet = true
        }
        EGL14.eglQuerySurface(dpy, t.surf, EGL14.EGL_WIDTH, qw, 0)
        EGL14.eglQuerySurface(dpy, t.surf, EGL14.EGL_HEIGHT, qh, 0)
        GLES20.glViewport(0, 0, qw[0], qh[0])
        drawQuad(affFor(kind))
        if (pts >= 0) EGLExt.eglPresentationTimeANDROID(dpy, t.surf, pts)
        EGL14.eglSwapBuffers(dpy, t.surf)
    }

    private fun doSnapshot(): Bitmap? {
        val w = if (recPW > 0) recPW else bufH
        val hh = if (recPH > 0) recPH else bufW
        val tex = IntArray(1)
        val fbo = IntArray(1)
        return try {
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, hh, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glGenFramebuffers(1, fbo, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex[0], 0)
            GLES20.glViewport(0, 0, w, hh)
            // dibalik vertikal agar hasil glReadPixels (bawah-ke-atas) langsung tegak
            drawQuad(cmp(baseAff(), flipVA))
            val buf = ByteBuffer.allocateDirect(w * hh * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, w, hh, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            val bmp = Bitmap.createBitmap(w, hh, Bitmap.Config.ARGB_8888)
            buf.rewind()
            bmp.copyPixelsFromBuffer(buf)
            bmp
        } catch (e: Throwable) {
            Log.w(TAG, "snapshot", e)
            null
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            if (fbo[0] != 0) GLES20.glDeleteFramebuffers(1, fbo, 0)
            if (tex[0] != 0) GLES20.glDeleteTextures(1, tex, 0)
        }
    }

    companion object {
        private const val TAG = "GlCore"
    }
}
