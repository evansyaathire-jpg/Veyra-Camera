package com.veyra.camera

import android.app.Application
import com.veyra.camera.ui.setAccentColor
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.location.Location
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

data class UiState(
    val settings: AppSettings = AppSettings(),
    val resOptions: List<SizeOpt> = emptyList(),
    val fpsOptions: List<Int> = listOf(30),
    val photoOpts: List<PhotoOpt> = emptyList(),
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    val zoom: Float = 1f,
    val hasFlash: Boolean = false,
    val flash: Int = 0,          // 0 mati, 1 nyala, 2 otomatis
    val last: MediaItem? = null,
    val canManualFocus: Boolean = false,
    val afLock: Boolean = false,
    val manualFocus: Float? = null,
    val evMin: Int = 0,
    val evMax: Int = 0,
    val evStep: Float = 0f,
    val ev: Int = 0,
    val hasRaw: Boolean = false,
    val nrOk: List<Int> = emptyList(),
    val edgeOk: List<Int> = emptyList(),
    val oisOk: Boolean = false,
    val eisOk: Boolean = false,
    val manualOk: Boolean = false,
    val isoMin: Int = 100,
    val isoMax: Int = 100,
    val expMinNs: Long = 0L,
    val expMaxNs: Long = 0L,
    val awbOk: List<Int> = emptyList(),
    val iso: Int = 0,
    val expNs: Long = 0L,
    val awb: Int = -1,
    val recording: Boolean = false,
    val paused: Boolean = false,
    val hevcOk: Boolean = false,
    val recSeconds: Int = 0,
    val countdown: Int = 0,
    val busy: Boolean = false,
    val pending: Int = 0,
    val camGranted: Boolean = false,
    val message: String? = null,
    val diag: String? = null,
    val flashTick: Int = 0
)

class CameraViewModel(private val app: Application) : AndroidViewModel(app), CameraController.Listener {

    private val store = SettingsStore(app)
    private fun granted(p: String) = androidx.core.content.ContextCompat.checkSelfPermission(app, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
    private val initial = store.load()
    // Pilihan resolusi/fps milik pengguna. Kamera yang tidak mendukungnya hanya menurunkan nilai yang DIPAKAI,
    // bukan nilai yang disimpan (mis. pindah ke kamera depan tanpa 4K tidak menurunkan setelan selamanya).
    private var prefRes = initial.resHeight
    private var prefFps = initial.fps
    private fun saveS(s: AppSettings) = store.save(s.copy(resHeight = prefRes, fps = prefFps))
    private val _ui = MutableStateFlow(
        UiState(
            settings = initial.also { Lang.indo = it.lang == "id"; setAccentColor(it.accent) },
            hevcOk = hevcEncoderSupported(),
            camGranted = granted(android.Manifest.permission.CAMERA)   // izin sudah ada: jangan tampilkan layar izin sama sekali
        )
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    private val gl = GlCore()
    private val cam = CameraController(app, gl).also { it.listener = this }
    private val worker = Executors.newSingleThreadExecutor()

    @Volatile private var recorder: DualRecorder? = null
    @Volatile private var recMode = 0
    @Volatile private var curFront = false
    @Volatile private var busyJob: Job? = null
    @Volatile private var snapInFlight = false
    @Volatile private var starting = false
    @Volatile private var stopPending = false
    private var curSize: SizeOpt? = null
    private var curFps = 30
    private var micGranted = granted(android.Manifest.permission.RECORD_AUDIO)
    private var resumed = false
    @Volatile private var shotStamp = ""
    private var timerJob: Job? = null
    private var pauseStart = 0L
    private var pausedAccum = 0L
    private var countJob: Job? = null

    init {
        gl.mirrorFront = initial.mirrorFront
        gl.onInitError = { m ->
            toast(tr("Graphics failed to start ($m); preview may stay blank", "Grafis gagal dimulai ($m); preview mungkin tetap kosong"))
        }
    }

    // ---------- lifecycle ----------
    fun onPermissions(camOk: Boolean, micOk: Boolean) {
        micGranted = micOk
        val was = _ui.value.camGranted
        _ui.update { it.copy(camGranted = camOk) }
        // buka kamera hanya saat izin BARU diberikan; kasus lain sudah ditangani onResume (hindari buka ganda)
        if (camOk && !was && resumed) openCamera()
    }

    fun onResume() {
        resumed = true
        refreshGallery()
        if (_ui.value.camGranted) openCamera()
    }

    fun onPause() {
        resumed = false
        cancelCountdown()
        if (_ui.value.recording || starting) stopRecording()
        _ui.update { it.copy(flash = 0) }
        cam.close()
    }

    override fun onCleared() {
        recorder?.stop { }
        try { sound.release() } catch (_: Exception) {}
        cam.release()
        gl.release()
        worker.shutdown()
    }

    private fun openCamera() {
        val s = _ui.value.settings
        cam.lowLightFps = s.lowLight
        cam.nrMode = s.nr
        cam.edgeMode = s.edge
        cam.stabMode = s.stab
        cam.open(s.front, prefRes, prefFps, s.mode == CaptureMode.PHOTO, s.photoKey, s.raw)
    }

    fun setPreviewSurface(kind: GlCore.Kind, s: Surface?) = gl.setPreview(kind, s)

    // ---------- CameraController.Listener ----------
    override fun onInfo(
        ci: CamInfo, size: SizeOpt, fps: Int, sizes: List<SizeOpt>, fpsOpts: List<Int>,
        photoOpts: List<PhotoOpt>, photoSel: PhotoOpt?
    ) {
        curSize = size
        curFps = fps
        curFront = ci.front
        _ui.update {
            val ns = it.settings.copy(resHeight = size.h, fps = fps, photoKey = photoSel?.key ?: it.settings.photoKey)
            it.copy(
                settings = ns, resOptions = sizes, fpsOptions = fpsOpts, photoOpts = photoOpts,
                minZoom = ci.zoomMin, maxZoom = ci.zoomMax,
                zoom = ci.zoomMin.coerceAtLeast(1f).coerceAtMost(ci.zoomMax),
                hasFlash = ci.hasFlash, flash = 0, canManualFocus = ci.canManualFocus,
                afLock = false, manualFocus = null,
                evMin = ci.evRange.lower, evMax = ci.evRange.upper, evStep = ci.evStep, ev = 0,
                hasRaw = ci.rawSize != null,
                nrOk = listOf(1, 2, 3).filter { k -> ci.nrModes.contains(k - 1) },
                edgeOk = listOf(1, 2, 3).filter { k -> ci.edgeModes.contains(k - 1) },
                oisOk = ci.oisOk, eisOk = ci.eisOk, manualOk = ci.manualSensor,
                isoMin = ci.isoRange?.lower ?: 100, isoMax = ci.isoRange?.upper ?: 100,
                expMinNs = ci.expRange?.lower ?: 0L, expMaxNs = ci.expRange?.upper ?: 0L,
                awbOk = listOf(
                    CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT, CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT,
                    CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT, CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
                ).filter { m -> ci.awbModes.contains(m) },
                iso = 0, expNs = 0L, awb = -1
            )
        }
    }

    override fun onPhoto(data: PhotoData, rotation: Int, meta: CaptureMeta) {
        val st = _ui.value
        val png = st.settings.png && !(st.settings.raw && st.hasRaw)
        val name = shotStamp.ifEmpty { MediaSaver.stamp() }
        val mirror = curFront && st.settings.mirrorFront
        enqueue(png, meta, name) {
            PhotoProcessor.toPixels(data, rotation).let { if (mirror) PhotoProcessor.mirror(it) else it }
        }
    }

    override fun onRaw(img: Image, chars: CameraCharacteristics, res: TotalCaptureResult, orientation: Int) {
        val name = shotStamp.ifEmpty { MediaSaver.stamp() }
        val loc: Location? = if (_ui.value.settings.geotag) Geo.last(app) else null
        val exifO = when (orientation) { 90 -> 6; 180 -> 3; 270 -> 8; else -> 1 }
        _ui.update { it.copy(pending = it.pending + 1) }
        worker.execute {
            var ok = false
            try {
                ok = MediaSaver.saveDng(app, name) { os ->
                    val dng = DngCreator(chars, res)
                    try {
                        dng.setOrientation(exifO)
                        if (loc != null) dng.setLocation(loc)
                        dng.writeImage(os, img)
                    } finally {
                        dng.close()
                    }
                }
            } catch (e: Throwable) {
                Log.w("CameraViewModel", "simpan dng", e)
            } finally {
                try { img.close() } catch (_: Exception) {}
            }
            _ui.update { it.copy(pending = (it.pending - 1).coerceAtLeast(0)) }
            if (!ok) toast(tr("RAW (DNG) failed to save", "RAW (DNG) gagal disimpan"))
        }
    }

    override fun onCameraLost(msg: String) {
        // kamera putus saat merekam: simpan yang sudah terekam, jangan biarkan frame beku
        if (_ui.value.recording || starting) stopRecording()
        toast(msg)
        busyJob?.cancel()
        _ui.update { it.copy(busy = false) }
    }

    override fun onError(msg: String) {
        toast(msg)
        busyJob?.cancel()
        _ui.update { it.copy(busy = false) }
    }

    private fun toast(m: String) = _ui.update { it.copy(message = m) }
    fun consumeMessage() = _ui.update { it.copy(message = null) }

    // ---------- pengaturan ----------
    private fun setSettings(block: (AppSettings) -> AppSettings) {
        // lambda update bisa dijalankan ulang (CAS): simpan ke disk sekali, di luarnya
        val ns = _ui.updateAndGet { it.copy(settings = block(it.settings)) }.settings
        saveS(ns)
    }

    fun setTheme(t: ThemeMode) = setSettings { it.copy(theme = t) }
    fun toggleGrid() = setSettings { it.copy(grid = !it.grid) }
    fun cycleTimer() = setSettings { it.copy(timer = when (it.timer) { 0 -> 3; 3 -> 5; 5 -> 10; else -> 0 }) }
    fun setPng(b: Boolean) {
        val wasRaw = _ui.value.settings.raw
        setSettings { it.copy(png = b, raw = false) }
        if (wasRaw && resumed && _ui.value.settings.mode == CaptureMode.PHOTO) openCamera()
    }

    fun setRaw() {
        if (_ui.value.settings.raw) return
        setSettings { it.copy(raw = true) }
        if (resumed && _ui.value.settings.mode == CaptureMode.PHOTO) openCamera()
    }

    fun setLang(id: Boolean) {
        Lang.indo = id
        setSettings { it.copy(lang = if (id) "id" else "en") }
    }

    fun setEv(i: Int) {
        val s = _ui.value
        val v = i.coerceIn(s.evMin, s.evMax)
        if (v == s.ev) return
        _ui.update { it.copy(ev = v) }
        cam.setEv(v)
    }
    fun setNr(i: Int) { setSettings { it.copy(nr = i) }; cam.nrMode = i; cam.refresh() }
    fun setEdge(i: Int) { setSettings { it.copy(edge = i) }; cam.edgeMode = i; cam.refresh() }

    // ---------- kustomisasi tampilan ----------
    fun setAccent(argb: Int) { setAccentColor(argb); setSettings { it.copy(accent = argb) } }
    fun setOutput(i: Int) { if (!_ui.value.recording) setSettings { it.copy(output = i) } }
    fun setGuide(i: Int) = setSettings { it.copy(guide = i) }
    fun setUiSize(i: Int) = setSettings { it.copy(uiSize = i.coerceIn(0, 3)) }
    fun setCorner(dp: Int) = setSettings { it.copy(corner = dp.coerceIn(0, 32)) }
    fun setGlassLevel(p: Int) = setSettings { it.copy(glassLevel = p.coerceIn(0, 100)) }
    fun setShutterSound(b: Boolean) = setSettings { it.copy(shutterSound = b) }
    fun setRecSound(b: Boolean) = setSettings { it.copy(recSound = b) }
    fun setInfoPreview(b: Boolean) = setSettings { it.copy(infoPreview = b) }

    private fun applyWhole(ns: AppSettings) {
        prefRes = ns.resHeight
        prefFps = ns.fps
        gl.mirrorFront = ns.mirrorFront
        Lang.indo = ns.lang == "id"
        setAccentColor(ns.accent)
        store.save(ns)
        _ui.update { it.copy(settings = ns) }
        if (resumed) openCamera()
    }

    /** Kembalikan semua pengaturan ke bawaan (bahasa tetap). */
    fun resetSettings() {
        if (_ui.value.recording) return
        applyWhole(AppSettings(lang = _ui.value.settings.lang))
        toast(tr("Settings reset to default", "Pengaturan dikembalikan ke bawaan"))
    }

    fun exportSettings(uri: android.net.Uri) {
        val text = store.toJson(_ui.value.settings)
        viewModelScope.launch(Dispatchers.IO) {
            val ok = try {
                app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } != null
            } catch (e: Exception) { false }
            toast(if (ok) tr("Settings exported", "Pengaturan diekspor") else tr("Failed to export settings", "Gagal mengekspor pengaturan"))
        }
    }

    fun importSettings(uri: android.net.Uri) {
        if (_ui.value.recording) return
        viewModelScope.launch(Dispatchers.IO) {
            val text = try {
                app.contentResolver.openInputStream(uri)?.use { String(it.readBytes(), Charsets.UTF_8) }
            } catch (e: Exception) { null }
            val ns = text?.let { store.fromJson(it) }
            if (ns == null) { toast(tr("Not a valid Veyra settings file", "Bukan file pengaturan Veyra yang valid")); return@launch }
            applyWhole(ns)
            toast(tr("Settings imported", "Pengaturan diimpor"))
        }
    }

    private val sound by lazy { android.media.MediaActionSound() }
    private fun beep(kind: Int) { try { sound.play(kind) } catch (_: Exception) {} }

    fun setStab(i: Int) {
        if (_ui.value.recording) return
        setSettings { it.copy(stab = i) }; cam.stabMode = i; cam.refresh()
    }
    fun setBitrate(i: Int) { if (!_ui.value.recording) setSettings { it.copy(bitrate = i) } }

    // ---------- manual ISO / shutter / WB ----------
    fun liveIso(): Int = cam.liveIso()
    fun liveExposureNs(): Long = cam.liveExposureNs()

    /** Nilai 0 = pertahankan nilai yang sedang dipakai (otomatis → ambil dari kamera). */
    fun setManual(iso: Int, expNs: Long) {
        val s = _ui.value
        if (!s.manualOk) return
        val i = (if (iso > 0) iso else if (s.iso > 0) s.iso else cam.liveIso().takeIf { it > 0 } ?: s.isoMin).coerceIn(s.isoMin, s.isoMax)
        val e = (if (expNs > 0) expNs else if (s.expNs > 0) s.expNs else cam.liveExposureNs().takeIf { it > 0 } ?: 16_666_666L)
            .coerceIn(s.expMinNs, s.expMaxNs)
        _ui.update { it.copy(iso = i, expNs = e) }
        cam.setManual(i, e)
    }

    fun setManualAuto() {
        _ui.update { it.copy(iso = 0, expNs = 0L) }
        cam.setManual(0, 0L)
    }

    fun setWb(mode: Int) {
        _ui.update { it.copy(awb = mode) }
        cam.setWb(mode)
    }

    fun setHevc(b: Boolean) { if (!_ui.value.recording) setSettings { it.copy(hevc = b) } }
    fun setVolShutter(b: Boolean) = setSettings { it.copy(volShutter = b) }
    fun setLevel(b: Boolean) = setSettings { it.copy(level = b) }
    fun setHistogram(b: Boolean) = setSettings { it.copy(histogram = b) }
    fun setZebra(b: Boolean) = setSettings { it.copy(zebra = b) }
    fun setPeaking(b: Boolean) = setSettings { it.copy(peaking = b) }

    /** Tombol volume sebagai shutter. true bila ditangani. */
    fun onVolumeKey(): Boolean {
        val s = _ui.value
        if (!s.settings.volShutter || !s.camGranted || s.diag != null) return false
        shutter()
        return true
    }

    fun togglePause() {
        val s = _ui.value
        val r = recorder ?: return
        if (!s.recording || s.busy) return
        val p = !s.paused
        r.setPaused(p)
        if (p) pauseStart = SystemClock.elapsedRealtime()
        else pausedAccum += SystemClock.elapsedRealtime() - pauseStart
        _ui.update { it.copy(paused = p) }
    }

    fun setMic(b: Boolean) = setSettings { it.copy(mic = b) }

    /** Cermin kamera depan. Tidak diubah saat merekam agar video tidak terbalik di tengah jalan. */
    fun setMirrorFront(b: Boolean) {
        if (_ui.value.recording) return
        gl.mirrorFront = b
        setSettings { it.copy(mirrorFront = b) }
    }
    fun setGlass(b: Boolean) = setSettings { it.copy(glass = b) }
    fun setLowLight(b: Boolean) {
        if (_ui.value.recording) return
        setSettings { it.copy(lowLight = b) }
        if (resumed) openCamera()
    }
    fun setAudioMeter(b: Boolean) = setSettings { it.copy(audioMeter = b) }
    fun setGeotag(b: Boolean) = setSettings { it.copy(geotag = b) }

    fun setMode(m: CaptureMode) {
        if (_ui.value.recording || m == _ui.value.settings.mode) return
        setSettings { it.copy(mode = m) }
        if (resumed) openCamera()
    }

    fun switchCamera() {
        if (_ui.value.recording) return
        setSettings { it.copy(front = !it.front) }
        if (resumed) openCamera()
    }

    fun setRes(h: Int) {
        if (_ui.value.recording) return
        prefRes = h
        setSettings { it.copy(resHeight = h) }
        if (resumed) openCamera()
    }

    fun setFps(f: Int) {
        if (_ui.value.recording) return
        prefFps = f
        setSettings { it.copy(fps = f) }
        if (resumed) openCamera()
    }

    fun setPhotoKey(k: String) {
        setSettings { it.copy(photoKey = k) }
        if (resumed && _ui.value.settings.mode == CaptureMode.PHOTO) openCamera()
    }

    fun showDiag() {
        _ui.update { it.copy(diag = cam.describe() + "\n" + gl.debugInfo()) }
    }

    fun closeDiag() = _ui.update { it.copy(diag = null) }

    // ---------- kontrol kamera ----------
    /** Flash: mati -> nyala -> otomatis -> mati. */
    fun cycleFlash() {
        val s = _ui.value
        if (!s.hasFlash) return
        val n = (s.flash + 1) % 3
        _ui.update { it.copy(flash = n) }
        cam.setFlash(n)
    }

    fun zoomBy(f: Float) = setZoom(_ui.value.zoom * f)

    fun setZoom(z: Float) {
        val s = _ui.value
        val nz = z.coerceIn(s.minZoom, s.maxZoom)
        _ui.update { it.copy(zoom = nz) }
        cam.setZoom(nz)
    }

    fun focusAuto() {
        _ui.update { it.copy(afLock = false, manualFocus = null) }
        cam.setManualFocus(null)
        cam.setAfLock(false)
    }

    fun focusLock() {
        _ui.update { it.copy(afLock = true, manualFocus = null) }
        cam.setAfLock(true)
    }

    fun focusManual(v: Float) {
        if (!_ui.value.canManualFocus) return
        _ui.update { it.copy(manualFocus = v, afLock = false) }
        cam.setManualFocus(v)
    }

    /** px,py ternormalisasi di panel; landscape=true bila di panel 16:9. */
    fun tapFocus(px: Float, py: Float, landscape: Boolean) {
        if (_ui.value.manualFocus != null) return
        // preview dicerminkan: sumbu x sentuhan dibalik agar fokus jatuh di titik yang disentuh
        val x = if (curFront && _ui.value.settings.mirrorFront) 1f - px else px
        var y = py
        if (landscape) y = 0.5f + (py - 0.5f) * (81f / 256f)
        cam.tapFocus(x, y)
    }

    // ---------- shutter ----------
    fun shutter() {
        val s = _ui.value
        if (s.recording) { stopRecording(); return }
        if (s.countdown > 0) { cancelCountdown(); return }
        if (s.busy) return
        if (s.settings.mode == CaptureMode.PHOTO && s.pending >= 2) {
            toast(tr("Still saving the previous photo…", "Masih menyimpan foto sebelumnya…")); return
        }
        val t = s.settings.timer
        if (t > 0) {
            countJob = viewModelScope.launch {
                for (i in t downTo 1) {
                    _ui.update { it.copy(countdown = i) }
                    delay(1000)
                }
                _ui.update { it.copy(countdown = 0) }
                doCapture()
            }
        } else doCapture()
    }

    private fun cancelCountdown() {
        countJob?.cancel()
        _ui.update { it.copy(countdown = 0) }
    }

    private fun doCapture() {
        if (_ui.value.settings.mode == CaptureMode.PHOTO) takePhoto() else startRecording()
    }

    private fun flash() {
        // saat merekam, bunyi klik akan ikut terekam mikrofon: dilewati
        if (_ui.value.settings.shutterSound && !_ui.value.recording) beep(android.media.MediaActionSound.SHUTTER_CLICK)
        _ui.update { it.copy(flashTick = it.flashTick + 1) }
    }

    private fun takePhoto() {
        _ui.update { it.copy(busy = true) }
        // jaga-jaga: bila frame foto tak pernah datang, shutter tidak boleh mati permanen
        busyJob?.cancel()
        busyJob = viewModelScope.launch {
            delay(12_000)
            if (_ui.value.busy && !_ui.value.recording && !starting) {
                _ui.update { it.copy(busy = false) }
                toast(tr("The photo did not finish, please try again", "Foto tidak kunjung selesai, coba lagi"))
            }
        }
        shotStamp = MediaSaver.stamp()
        flash()
        if (cam.hasPhotoReader) cam.capture() else snapshotPhoto()
    }

    /** Foto dari frame video yang sedang berjalan (saat merekam / cadangan). */
    fun snapshotPhoto() {
        if (snapInFlight || _ui.value.pending >= 2) {
            // satu foto-bingkai pada satu waktu dan antrean simpan dibatasi (setiap foto 4K ≈ 33 MB di memori)
            if (!snapInFlight) toast(tr("Still saving the previous photo…", "Masih menyimpan foto sebelumnya…"))
            busyJob?.cancel()
            _ui.update { it.copy(busy = false) }
            return
        }
        snapInFlight = true
        val png = _ui.value.settings.png
        flash()
        gl.snapshot { bmp ->
            snapInFlight = false
            if (bmp == null) {
                toast(tr("Failed to take photo", "Gagal mengambil foto"))
                busyJob?.cancel()
                _ui.update { it.copy(busy = false) }
            } else enqueue(png, null, MediaSaver.stamp()) { PhotoProcessor.toPixels(bmp) }
        }
    }

    /** Proses dan simpan di latar belakang; shutter langsung bisa dipakai lagi. */
    private fun enqueue(png: Boolean, meta: CaptureMeta?, name: String, produce: () -> Pixels) {
        val loc: Location? = if (_ui.value.settings.geotag) Geo.last(app) else null
        busyJob?.cancel()
        _ui.update { it.copy(pending = it.pending + 1, busy = false) }
        worker.execute {
            var ok = false
            try {
                ok = PhotoProcessor.save(app, produce(), png, meta, loc, name, _ui.value.settings.outMode)
            } catch (e: Throwable) {
                Log.w("CameraViewModel", "simpan foto", e)
            }
            _ui.update { it.copy(pending = (it.pending - 1).coerceAtLeast(0)) }
            toast(if (ok) outText(true) else tr("Failed to save photo", "Foto gagal disimpan"))
            if (ok) refreshGallery()
        }
    }

    private fun outText(photo: Boolean, mode: Int = _ui.value.settings.outMode): String {
        val m = mode
        val kind = if (photo) tr("Photo", "Foto") else "Video"
        val folder = if (photo) "Pictures/Veyra" else "Movies/Veyra"
        return when (m) {
            1 -> tr("$kind 9:16 saved to $folder", "$kind 9:16 tersimpan di $folder")
            2 -> tr("$kind 16:9 saved to $folder", "$kind 16:9 tersimpan di $folder")
            else -> tr("$kind 9:16 & 16:9 saved to $folder", "$kind 9:16 & 16:9 tersimpan di $folder")
        }
    }

    // ---------- galeri ----------
    /** Perbarui gambar kecil galeri (item terbaru). */
    fun refreshGallery() {
        viewModelScope.launch(Dispatchers.IO) {
            val first = Gallery.query(app, 1).firstOrNull()
            _ui.update { it.copy(last = first) }
        }
    }

    suspend fun loadGallery(): List<MediaItem> = kotlinx.coroutines.withContext(Dispatchers.IO) { Gallery.query(app) }

    // ---------- rekam ----------
    private fun startRecording() {
        val size = curSize ?: return
        val s = _ui.value.settings
        val bpp = when (s.bitrate) { 1 -> 0.18; 2 -> 0.26; else -> 0.12 }
        val useHevc = s.hevc && _ui.value.hevcOk
        val wantAudio = micGranted && s.mic
        // ruang minimum mengikuti laju tulis: mulai butuh cukup untuk ±45 dtk, dan ada batas bawah tetap
        val bps = DualRecorder.estimateBytesPerSec(size.h, size.w, curFps, bpp, useHevc, s.outMode, wantAudio)
        val needStart = maxOf(MIN_FREE_START, bps * 45)
        if (MediaSaver.freeBytes() < needStart) {
            val mb = needStart / (1024 * 1024)
            toast(tr("Not enough free storage to record (need about $mb MB)", "Ruang penyimpanan tidak cukup untuk merekam (butuh sekitar $mb MB)"))
            return
        }
        _ui.update { it.copy(busy = true) }
        starting = true; stopPending = false
        viewModelScope.launch(Dispatchers.Default) {
            if (s.recSound) {
                // bunyi mulai diputar dan selesai SEBELUM mikrofon dibuka, supaya tidak ikut terekam
                beep(android.media.MediaActionSound.START_VIDEO_RECORDING)
                delay(650)
            }
            val loc = if (s.geotag) Geo.last(app) else null
            // Urutan percobaan: sesuai pengaturan; bila dua encoder sekaligus gagal, coba satu file 9:16 saja
            val modes = if (s.outMode == 0) listOf(0, 1) else listOf(s.outMode)
            var r: DualRecorder? = null
            var usedMode = s.outMode
            var lastErr: Throwable? = null
            for (m in modes) {
                val cand = DualRecorder(app, gl, size.h, size.w, curFps, wantAudio, loc, bpp, useHevc, m) { _level.value = it }
                try {
                    cand.start()
                    r = cand
                    usedMode = m
                    break
                } catch (e: Throwable) {
                    Log.w("CameraViewModel", "start rekam (mode $m)", e)
                    lastErr = e
                }
            }
            if (r == null) {
                toast(tr("Failed to start recording: ${lastErr?.message}", "Gagal mulai merekam: ${lastErr?.message}"))
                starting = false; stopPending = false
                _ui.update { it.copy(busy = false) }
                return@launch
            }
            recMode = usedMode
            recorder = r
            starting = false
            if (usedMode != s.outMode) {
                toast(tr("This phone cannot encode both files at once; recording 9:16 only", "HP ini tidak sanggup menyandikan dua file sekaligus; merekam 9:16 saja"))
            } else if (s.mic && !wantAudio) {
                toast(tr("Microphone permission denied: recording without sound", "Izin mikrofon ditolak: merekam tanpa suara"))
            } else if (s.mic && !r.audioActive) {
                toast(tr("Microphone unavailable: recording without sound", "Mikrofon tidak tersedia: merekam tanpa suara"))
            }
            if (stopPending) {
                // kamera ditutup / dihentikan selagi recorder baru mulai
                stopPending = false
                stopRecording()
                return@launch
            }
            pauseStart = 0L; pausedAccum = 0L
            _ui.update { it.copy(recording = true, paused = false, busy = false, recSeconds = 0) }
            val t0 = SystemClock.elapsedRealtime()
            // berhenti otomatis bila sisa ruang tinggal ±15 dtk rekaman (tetap ada batas bawah)
            val stopFree = maxOf(
                MIN_FREE_STOP,
                DualRecorder.estimateBytesPerSec(size.h, size.w, curFps, bpp, useHevc, usedMode, wantAudio && r.audioActive) * 15
            )
            val pm = app.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
            timerJob = launch {
                var tick = 0
                var hotWarned = false
                while (true) {
                    delay(250)
                    if (_ui.value.paused) continue
                    _ui.update { it.copy(recSeconds = ((SystemClock.elapsedRealtime() - t0 - pausedAccum) / 1000).toInt()) }
                    if (++tick % 4 != 0) continue
                    // ruang habis di tengah jalan membuat seluruh file gagal difinalisasi: berhenti lebih awal, simpan yang ada
                    if (MediaSaver.freeBytes() < stopFree) {
                        toast(tr("Storage almost full: recording stopped and saved", "Penyimpanan hampir penuh: rekaman dihentikan dan disimpan"))
                        stopRecording()
                        break
                    }
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        val st = pm.currentThermalStatus
                        if (st >= android.os.PowerManager.THERMAL_STATUS_CRITICAL) {
                            toast(tr("Phone is overheating: recording stopped and saved", "HP terlalu panas: rekaman dihentikan dan disimpan"))
                            stopRecording()
                            break
                        } else if (st >= android.os.PowerManager.THERMAL_STATUS_SEVERE && !hotWarned) {
                            hotWarned = true
                            toast(tr("Phone is getting very hot; consider a lower resolution or fps", "HP sangat panas; pertimbangkan resolusi atau fps lebih rendah"))
                        }
                    }
                }
            }
        }
    }

    private fun stopRecording() {
        val r = recorder
        if (r == null) {
            if (starting) stopPending = true
            return
        }
        recorder = null
        val mode = recMode
        timerJob?.cancel()
        _ui.update { it.copy(recording = false, paused = false, busy = true) }
        _level.value = 0f
        r.stop { ok ->
            _ui.update { it.copy(busy = false) }
            if (_ui.value.settings.recSound) beep(android.media.MediaActionSound.STOP_VIDEO_RECORDING)
            toast(if (ok) outText(false, mode) else tr("Failed to save video", "Gagal menyimpan video"))
            if (ok) refreshGallery()
        }
    }

    companion object {
        private const val MIN_FREE_START = 300L * 1024 * 1024   // batas bawah ruang untuk mulai merekam
        private const val MIN_FREE_STOP = 100L * 1024 * 1024    // batas bawah: di bawah ini rekaman dihentikan otomatis
    }
}
