package com.veyra.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlin.math.roundToInt
import com.veyra.camera.DEFAULT_ACCENT
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.veyra.camera.CameraViewModel
import com.veyra.camera.CaptureMode
import com.veyra.camera.Lang
import com.veyra.camera.tr
import com.veyra.camera.ThemeMode
import com.veyra.camera.UiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(ui: UiState, vm: CameraViewModel, onGeotag: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val s = ui.settings
    val cs = MaterialTheme.colorScheme
    val s0 = ui.settings
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        tonalElevation = 0.dp,
        containerColor = if (LocalGlass.current) cs.surface.copy(alpha = 0.55f) else cs.surface
    ) {
        BlurBehindWindow(LocalGlass.current, s0.glassLevel / 100f)
        Column(
            Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(tr("Settings", "Pengaturan"), color = cs.onSurface, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            // isi berat disusun setelah frame pertama agar sheet langsung meluncur mulus
            var ready by remember { mutableStateOf(false) }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                androidx.compose.runtime.withFrameNanos { }
                ready = true
            }
            if (!ready) { Box(Modifier.fillMaxWidth().height(600.dp)); return@Column }
            val na = tr("(unavailable)", "(tidak tersedia)")
            val hintC = cs.onSurfaceVariant

            // ===== 1. HASIL =====
            Header(tr("Capture", "Pengambilan"), first = true)
            Section(tr("Output", "Hasil simpan")) {
                SmallChip(tr("Both · 9:16 on top", "Keduanya · 9:16 di atas"), s.output == 0, !ui.recording) { vm.setOutput(0) }
                SmallChip(tr("Both · 16:9 on top", "Keduanya · 16:9 di atas"), s.output == 1, !ui.recording) { vm.setOutput(1) }
                SmallChip(tr("9:16 only", "Hanya 9:16"), s.output == 2, !ui.recording) { vm.setOutput(2) }
                SmallChip(tr("16:9 only", "Hanya 16:9"), s.output == 3, !ui.recording) { vm.setOutput(3) }
            }
            Switcher(
                tr("Mirror front camera", "Cerminkan kamera depan"), s.mirrorFront,
                tr(
                    "Flips the front camera left-right in the preview and in saved photos and videos, like a selfie mirror. Only affects the front camera; RAW (DNG) files stay unmirrored.",
                    "Membalik kamera depan kiri-kanan di preview serta foto dan video yang disimpan, seperti cermin selfie. Hanya untuk kamera depan; file RAW (DNG) tetap tidak dicerminkan."
                ),
                enabled = !ui.recording
            ) { vm.setMirrorFront(it) }
            if (s.mode == CaptureMode.VIDEO) {
                Section(tr("Video resolution (9:16)", "Resolusi video (9:16)")) {
                    ui.resOptions.forEach { r ->
                        SmallChip(if (r.ok) r.label else r.label + " " + na, s.resHeight == r.h, !ui.recording && r.ok) { vm.setRes(r.h) }
                    }
                }
                Section(tr("Frame rate", "Frame rate")) {
                    listOf(24, 30, 60, 120).forEach { f ->
                        val ok = f in ui.fpsOptions
                        SmallChip(if (ok) "$f fps" else "$f fps $na", s.fps == f, !ui.recording && ok) { vm.setFps(f) }
                    }
                }
                if (s.resHeight >= 2160 && s.fps >= 60) {
                    Hint(tr(
                        "4K 60 fps is very heavy: two videos are encoded at once, the phone may get hot.",
                        "4K 60 fps sangat berat: dua video di-encode bersamaan, HP bisa panas."
                    ))
                }
                Section(tr("Video codec", "Codec video")) {
                    SmallChip("H.264", !s.hevc, !ui.recording) { vm.setHevc(false) }
                    SmallChip(if (ui.hevcOk) "HEVC (H.265)" else "HEVC (H.265) $na", s.hevc, ui.hevcOk && !ui.recording) { vm.setHevc(true) }
                }
                Hint(tr(
                    "HEVC makes files about 30–40% smaller at the same quality, but some older apps and devices cannot play it.",
                    "HEVC membuat file sekitar 30–40% lebih kecil di kualitas yang sama, tapi beberapa aplikasi/perangkat lama tidak bisa memutarnya."
                ))
                Section(tr("Video quality (bitrate)", "Kualitas video (bitrate)")) {
                    SmallChip(tr("Standard", "Standar"), s.bitrate == 0, !ui.recording) { vm.setBitrate(0) }
                    SmallChip(tr("High", "Tinggi"), s.bitrate == 1, !ui.recording) { vm.setBitrate(1) }
                    SmallChip("Max", s.bitrate == 2, !ui.recording) { vm.setBitrate(2) }
                }
                Hint(tr(
                    "Higher bitrate = sharper video but bigger files (High ≈ 1.5×, Max ≈ 2×). Takes effect on the next recording.",
                    "Bitrate lebih tinggi = video lebih tajam tapi file lebih besar (Tinggi ≈ 1,5×, Max ≈ 2×). Berlaku di rekaman berikutnya."
                ))
                Section(tr("Stabilization", "Stabilisasi")) {
                    SmallChip(tr("Off", "Mati"), s.stab == 0, !ui.recording) { vm.setStab(0) }
                    SmallChip(tr("Standard (OIS)", "Standar (OIS)") + if (ui.oisOk) "" else " $na", s.stab == 1, ui.oisOk && !ui.recording) { vm.setStab(1) }
                    SmallChip(tr("Enhanced (EIS)", "Ditingkatkan (EIS)") + if (ui.eisOk) "" else " $na", s.stab == 2, ui.eisOk && !ui.recording) { vm.setStab(2) }
                }
                Hint(tr(
                    "Enhanced slightly crops the view and may add a little delay. Not used at 120 fps.",
                    "Enhanced sedikit memotong pandangan dan bisa menambah delay. Tidak dipakai di 120 fps."
                ))
                Switcher(
                    tr("Low-light boost", "Peningkat cahaya redup"), s.lowLight,
                    tr(
                        "Brighter video in dim light, but the camera may lower its real frame rate (the file stays at the chosen fps).",
                        "Video lebih terang di tempat remang, tapi fps asli kamera bisa turun (file tetap di fps pilihan)."
                    )
                ) { vm.setLowLight(it) }
                Switcher(tr("Record sound (microphone)", "Rekam suara (mikrofon)"), s.mic) { vm.setMic(it) }
            } else {
                Section(tr("Photo resolution (9:16)", "Resolusi foto (9:16)")) {
                    ui.photoOpts.forEach { o -> SmallChip(o.label, s.photoKey == o.key) { vm.setPhotoKey(o.key) } }
                    if (ui.photoOpts.isEmpty()) Hint(tr("Loading resolution list…", "Memuat daftar resolusi…"))
                }
                Section(tr("Photo format", "Format foto")) {
                    SmallChip("PNG", s.png && !s.raw) { vm.setPng(true) }
                    SmallChip("JPEG", !s.png && !s.raw) { vm.setPng(false) }
                    SmallChip(if (ui.hasRaw) "RAW (DNG)" else "RAW $na", s.raw, ui.hasRaw) { vm.setRaw() }
                }
                if (s.raw) Hint(tr(
                    "RAW saves one full-sensor DNG plus the JPEG file(s) of your chosen output.",
                    "RAW menyimpan satu file DNG sensor penuh plus file JPEG sesuai hasil simpan yang dipilih."
                ))
            }

            // ===== 2. KUALITAS GAMBAR =====
            Header(tr("Image quality", "Kualitas gambar"))
            Section(tr("Noise reduction", "Pengurangan noise")) {
                listOf(0 to tr("Default", "Bawaan"), 1 to tr("Off", "Mati"), 2 to tr("Fast", "Cepat"), 3 to tr("High", "Tinggi")).forEach { (k, name) ->
                    val ok = k == 0 || k in ui.nrOk
                    SmallChip(if (ok) name else "$name $na", s.nr == k, ok) { vm.setNr(k) }
                }
            }
            Hint(tr(
                "Higher = cleaner dark scenes but softer fine detail and more processing. Fast is best for video.",
                "Lebih tinggi = gambar gelap lebih bersih tapi detail halus lebih lembut dan proses lebih berat. Fast paling cocok untuk video."
            ))
            Section(tr("Edge enhancement (sharpening)", "Edge enhancement (ketajaman)")) {
                listOf(0 to tr("Default", "Bawaan"), 1 to tr("Off", "Mati"), 2 to tr("Fast", "Cepat"), 3 to tr("High", "Tinggi")).forEach { (k, name) ->
                    val ok = k == 0 || k in ui.edgeOk
                    SmallChip(if (ok) name else "$name $na", s.edge == k, ok) { vm.setEdge(k) }
                }
            }
            Hint(tr(
                "Sharper edges and fine detail. Too high can look over-processed (halos). Works well together with noise reduction.",
                "Tepi dan detail halus lebih tajam. Terlalu tinggi bisa terlihat berlebihan (halo). Cocok dipadukan dengan noise reduction."
            ))

            // ===== 3. ALAT BANTU =====
            Header(tr("Shooting aids", "Alat bantu"))
            Switcher(
                tr("Level", "Level"), s.level,
                tr("A line that shows if the phone is tilted.", "Garis yang menunjukkan apakah HP miring.")
            ) { vm.setLevel(it) }
            Switcher(
                tr("Histogram", "Histogram"), s.histogram,
                tr("Brightness graph of the live image.", "Grafik kecerahan dari gambar langsung.")
            ) { vm.setHistogram(it) }
            Switcher(
                "Zebra", s.zebra,
                tr("Red stripes on overexposed areas.", "Garis merah pada area yang terlalu terang.")
            ) { vm.setZebra(it) }
            Switcher(
                tr("Focus peaking", "Focus peaking"), s.peaking,
                tr("Green outline on sharp edges, to check focus.", "Garis hijau pada tepi yang tajam, untuk cek fokus.")
            ) { vm.setPeaking(it) }
            Hint(tr(
                "Aids appear only on the preview, never in your files, and add a little battery use.",
                "Alat bantu hanya tampil di preview, tidak masuk file, dan sedikit menambah pemakaian baterai."
            ))
            Section(tr("Guide lines (when grid is on)", "Garis bantu (saat grid aktif)")) {
                SmallChip(tr("Thirds", "Sepertiga"), s.guide == 0) { vm.setGuide(0) }
                SmallChip(tr("Center", "Tengah"), s.guide == 1) { vm.setGuide(1) }
                SmallChip(tr("Golden ratio", "Rasio emas"), s.guide == 2) { vm.setGuide(2) }
                SmallChip(tr("Diagonal", "Diagonal"), s.guide == 3) { vm.setGuide(3) }
            }
            Hint(tr("Turn the grid on with the grid icon at the top.", "Aktifkan grid lewat ikon grid di bagian atas."))
            Switcher(
                tr("Info on preview", "Info di preview"), s.infoPreview,
                tr("Shows resolution, fps, ISO and shutter speed on the 9:16 preview.", "Menampilkan resolusi, fps, ISO dan shutter di preview 9:16.")
            ) { vm.setInfoPreview(it) }

            // ===== 4. KONTROL & SUARA =====
            Header(tr("Controls & sound", "Kontrol & suara"))
            Switcher(tr("Volume keys as shutter", "Tombol volume sebagai shutter"), s.volShutter) { vm.setVolShutter(it) }
            Switcher(tr("Save location (GPS) in photos & videos", "Simpan lokasi (GPS) di foto & video"), s.geotag) { onGeotag(it) }
            Switcher(tr("Shutter sound", "Suara shutter"), s.shutterSound) { vm.setShutterSound(it) }
            Switcher(
                tr("Start/stop recording sound", "Suara mulai/berhenti rekam"), s.recSound,
                tr("Played before recording starts and after it stops, so it is not in the video.", "Diputar sebelum rekaman mulai dan setelah berhenti, jadi tidak ikut terekam.")
            ) { vm.setRecSound(it) }

            // ===== 5. TAMPILAN =====
            Header(tr("Appearance", "Tampilan"))
            Section(tr("Theme", "Tema")) {
                SmallChip(tr("System", "Sistem"), s.theme == ThemeMode.SYSTEM) { vm.setTheme(ThemeMode.SYSTEM) }
                SmallChip(tr("Dark", "Gelap"), s.theme == ThemeMode.DARK) { vm.setTheme(ThemeMode.DARK) }
                SmallChip("AMOLED", s.theme == ThemeMode.AMOLED) { vm.setTheme(ThemeMode.AMOLED) }
                SmallChip(tr("Light", "Terang"), s.theme == ThemeMode.LIGHT) { vm.setTheme(ThemeMode.LIGHT) }
            }
            Section(tr("UI size", "Ukuran UI")) {
                SmallChip(tr("Default", "Bawaan"), s.uiSize == 0) { vm.setUiSize(0) }
                SmallChip(tr("Small", "Kecil"), s.uiSize == 1) { vm.setUiSize(1) }
                SmallChip(tr("Medium", "Sedang"), s.uiSize == 2) { vm.setUiSize(2) }
                SmallChip(tr("Large", "Besar"), s.uiSize == 3) { vm.setUiSize(3) }
            }
            Hint(tr(
                "Scales buttons, text and panels. Default is the standard size; use Medium or Large on tablets.",
                "Mengubah ukuran tombol, teks, dan panel. Bawaan adalah ukuran standar; pakai Sedang atau Besar di tablet."
            ))
            Text(tr("Accent color", "Warna aksen"), color = hintC, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            AccentPicker(s.accent) { vm.setAccent(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                SmallChip(tr("Default color", "Warna bawaan"), s.accent == DEFAULT_ACCENT) { vm.setAccent(DEFAULT_ACCENT) }
            }
            Text(
                tr("Panel corner radius: ${s.corner} dp", "Sudut panel preview: ${s.corner} dp"),
                color = hintC, fontSize = 12.sp, fontWeight = FontWeight.Medium
            )
            Slider(value = s.corner.toFloat(), onValueChange = { vm.setCorner(it.roundToInt()) }, valueRange = 0f..32f)
            Switcher(
                tr("Liquid glass", "Liquid glass"), s.glass,
                tr(
                    "Frosted, translucent look for menus and buttons. Background blur needs Android 12 or newer.",
                    "Tampilan kaca buram tembus pandang untuk menu dan tombol. Blur latar butuh Android 12 ke atas."
                )
            ) { vm.setGlass(it) }
            if (s.glass) {
                Text(
                    tr("Glass intensity: ${s.glassLevel}%", "Intensitas glass: ${s.glassLevel}%"),
                    color = hintC, fontSize = 12.sp, fontWeight = FontWeight.Medium
                )
                Slider(value = s.glassLevel.toFloat(), onValueChange = { vm.setGlassLevel(it.roundToInt()) }, valueRange = 0f..100f)
            }
            Section(tr("Language", "Bahasa")) {
                SmallChip("English", !Lang.indo) { vm.setLang(false) }
                SmallChip("Indonesia", Lang.indo) { vm.setLang(true) }
            }

            // ===== 6. PALING BAWAH =====
            Header(tr("Backup & info", "Cadangan & info"))
            val exportL = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
                if (uri != null) vm.exportSettings(uri)
            }
            val importL = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) vm.importSettings(uri)
            }
            var confirmReset by remember { mutableStateOf(false) }
            Section(tr("Settings file", "File pengaturan")) {
                SmallChip(tr("Export settings", "Ekspor pengaturan"), false) { exportL.launch("veyra-settings.json") }
                SmallChip(tr("Import settings", "Impor pengaturan"), false) { importL.launch(arrayOf("application/json", "text/plain", "*/*")) }
            }
            Section(tr("Other", "Lainnya")) {
                SmallChip(tr("Reset to default", "Atur ulang ke bawaan"), false, !ui.recording) { confirmReset = true }
                SmallChip(tr("Camera info", "Info kamera"), false) { vm.showDiag() }
            }
            if (confirmReset) {
                AlertDialog(
                    onDismissRequest = { confirmReset = false },
                    title = { Text(tr("Reset all settings?", "Atur ulang semua pengaturan?")) },
                    text = { Text(tr("Everything returns to default except the language.", "Semua kembali ke bawaan kecuali bahasa.")) },
                    confirmButton = { TextButton(onClick = { confirmReset = false; vm.resetSettings() }) { Text(tr("Reset", "Atur ulang")) } },
                    dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(tr("Cancel", "Batal")) } }
                )
            }
            Text(
                "Evan Syaathir .R. Absen 17",
                Modifier.fillMaxWidth().padding(top = 8.dp),
                color = cs.onSurface.copy(alpha = 0.35f), fontSize = 11.sp, textAlign = TextAlign.Center
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun Switcher(label: String, value: Boolean, hint: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
            if (hint != null) {
                Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, lineHeight = 14.sp)
            }
        }
        Switch(checked = value, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun Header(text: String, first: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(top = if (first) 0.dp else 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)))
        Text(text, color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
}
