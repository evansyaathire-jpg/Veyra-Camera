package com.veyra.camera.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Surface
import android.view.TextureView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import com.veyra.camera.Lang
import com.veyra.camera.tr
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.GridOff
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TimerOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.veyra.camera.CameraViewModel
import com.veyra.camera.CaptureMode
import com.veyra.camera.GlCore
import com.veyra.camera.UiState
import kotlinx.coroutines.delay
import kotlin.math.abs


@Composable
fun CameraScreen(vm: CameraViewModel) {
    val ui by vm.ui.collectAsState()
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var showSettings by remember { mutableStateOf(false) }
    var proOpen by remember { mutableStateOf(false) }
    var showGallery by remember { mutableStateOf(false) }

    val perms = remember {
        buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        vm.onPermissions(r[Manifest.permission.CAMERA] == true, r[Manifest.permission.RECORD_AUDIO] == true)
    }
    val locLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        vm.setGeotag(r.values.any { it })
        if (r.values.none { it }) Toast.makeText(ctx, tr("Location permission denied", "Izin lokasi ditolak"), Toast.LENGTH_SHORT).show()
    }
    LaunchedEffect(Unit) {
        val g = perms.associateWith { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
        vm.onPermissions(g[Manifest.permission.CAMERA] == true, g[Manifest.permission.RECORD_AUDIO] == true)
        // minta izin hanya bila kamera belum diizinkan, atau mikrofon belum pernah ditanyakan
        val prefs = ctx.getSharedPreferences("veyra_ui", android.content.Context.MODE_PRIVATE)
        val camMissing = g[Manifest.permission.CAMERA] != true
        val asked = prefs.getBoolean("perm_asked", false)
        if (camMissing || (!asked && g.values.any { !it })) {
            prefs.edit().putBoolean("perm_asked", true).apply()
            launcher.launch(perms.toTypedArray())
        }
    }
    DisposableEffect(owner) {
        val ob = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                // izin bisa berubah lewat Setelan aplikasi
                val g = perms.associateWith { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
                vm.onPermissions(g[Manifest.permission.CAMERA] == true, g[Manifest.permission.RECORD_AUDIO] == true)
                vm.onResume()
            }
            else if (e == Lifecycle.Event.ON_PAUSE) vm.onPause()
        }
        owner.lifecycle.addObserver(ob)
        onDispose { owner.lifecycle.removeObserver(ob) }
    }
    LaunchedEffect(ui.message) {
        ui.message?.let {
            Toast.makeText(ctx, it, Toast.LENGTH_LONG).show()
            vm.consumeMessage()
        }
    }

    val flashA = remember { Animatable(0f) }
    LaunchedEffect(ui.flashTick) {
        if (ui.flashTick > 0) {
            flashA.snapTo(0.7f)
            flashA.animateTo(0f, tween(220))
        }
    }

    androidx.compose.runtime.key(ui.settings.lang) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (!ui.camGranted) {
            PermissionPrompt(
                onRequest = { launcher.launch(perms.toTypedArray()) },
                onSettings = {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                    )
                }
            )
        } else {
            val swipeTh = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.toPx() }
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                TopBar(vm, ui) { showSettings = true }
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val lPanel: @Composable () -> Unit = {
                        PreviewPanel(GlCore.Kind.PREV_L, vm, ui, true, Modifier.fillMaxWidth().aspectRatioCompat(16f / 9f))
                    }
                    val pPanel: @Composable ColumnScope.() -> Unit = {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            PreviewPanel(GlCore.Kind.PREV_P, vm, ui, false, Modifier.fillMaxHeight().aspectRatioCompat(9f / 16f))
                            ExposureSlider(vm, ui, Modifier.align(Alignment.CenterEnd).fillMaxHeight(0.9f))
                        }
                    }
                    when (ui.settings.output) {
                        1 -> { lPanel(); pPanel() }
                        2 -> pPanel()
                        3 -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            lPanel()
                            ExposureSlider(vm, ui, Modifier.align(Alignment.CenterEnd).fillMaxHeight(0.6f))
                        }
                        else -> { pPanel(); lPanel() }
                    }
                }
                // area bawah: geser ke atas untuk membuka pengaturan
                Column(
                    Modifier.fillMaxWidth().pointerInput(Unit) {
                        var total = 0f
                        var fired = false
                        detectVerticalDragGestures(
                            onDragStart = { total = 0f; fired = false },
                            onDragEnd = { total = 0f },
                            onDragCancel = { total = 0f }
                        ) { _, dy ->
                            total += dy
                            if (!fired && total < -swipeTh) { fired = true; showSettings = true }
                        }
                    }
                ) {
                    SwipeHint()
                    Box(Modifier.fillMaxWidth().height(44.dp), contentAlignment = Alignment.Center) {
                        if (ui.maxZoom > 1.05f) ZoomRow(vm, ui, Modifier)
                        if (ui.manualOk || ui.awbOk.isNotEmpty()) {
                            val active = ui.iso > 0 || ui.awb >= 0
                            Text(
                                "PRO",
                                Modifier.align(Alignment.CenterStart).padding(start = 8.dp)
                                    .panel(CircleShape, if (proOpen || active) Accent else Color.Black.copy(alpha = 0.45f))
                                    .clickable { proOpen = !proOpen }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                color = if (proOpen || active) OnAccent else Color.White,
                                fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false
                            )
                        }
                    }
                    BottomBar(vm, ui) { showGallery = true }
                }
            }
        }
        if (proOpen && (ui.manualOk || ui.awbOk.isNotEmpty())) {
            ProPanel(
                vm, ui,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                    .padding(bottom = 150.dp, start = 12.dp, end = 12.dp)
            )
        }
        if (ui.countdown > 0) {
            Text(
                ui.countdown.toString(),
                Modifier.align(Alignment.Center),
                color = Color.White, fontSize = 120.sp, fontWeight = FontWeight.Light
            )
        }
        if (flashA.value > 0f) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = flashA.value)))
        if (showGallery) GalleryViewer(vm) { showGallery = false }
        if (showSettings) SettingsSheet(
            ui, vm,
            onGeotag = { on ->
                val has = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (!on) vm.setGeotag(false)
                else if (has) vm.setGeotag(true)
                else locLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        ) { showSettings = false }
        ui.diag?.let { d ->
            AlertDialog(
                onDismissRequest = { vm.closeDiag() },
                confirmButton = { TextButton(onClick = { vm.closeDiag() }) { Text(tr("Close", "Tutup")) } },
                title = { Text(tr("Camera info", "Info kamera")) },
                text = {
                    Text(
                        d, Modifier.verticalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace, fontSize = 11.sp
                    )
                }
            )
        }
    }
    }
}

private fun Modifier.aspectRatioCompat(r: Float): Modifier = this.then(Modifier.aspectRatio(r))

@Composable
private fun PermissionPrompt(onRequest: () -> Unit, onSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            tr("Veyra needs camera permission (and microphone for video audio).", "Veyra membutuhkan izin kamera (dan mikrofon untuk audio video)."),
            color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center
        )
        Box(Modifier.height(16.dp))
        Button(onClick = onRequest) { Text(tr("Allow", "Izinkan")) }
        Box(Modifier.height(8.dp))
        Button(onClick = onSettings) { Text(tr("Open app settings", "Buka pengaturan aplikasi")) }
    }
}

// ---------------- Preview ----------------

@Composable
private fun TexturePreview(kind: GlCore.Kind, vm: CameraViewModel, modifier: Modifier, onView: (TextureView) -> Unit = {}) {
    AndroidView(modifier = modifier, factory = { c ->
        TextureView(c).apply {
            onView(this)
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                private var surface: Surface? = null
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    surface = Surface(st)
                    vm.setPreviewSurface(kind, surface)
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    vm.setPreviewSurface(kind, null)
                    surface?.release()
                    surface = null
                    return true
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
        }
    })
}

@Composable
private fun PreviewPanel(kind: GlCore.Kind, vm: CameraViewModel, ui: UiState, landscape: Boolean, modifier: Modifier) {
    var focusPos by remember { mutableStateOf<Offset?>(null) }
    var focusTick by remember { mutableIntStateOf(0) }
    var lockedHere by remember { mutableStateOf(false) }
    var panelH by remember { mutableIntStateOf(0) }
    var tv by remember { mutableStateOf<TextureView?>(null) }
    val ring = remember { Animatable(0f) }
    LaunchedEffect(focusTick) {
        if (focusTick > 0) {
            ring.snapTo(1f)
            delay(2500)
            ring.animateTo(0f, tween(300))
        }
    }
    LaunchedEffect(ui.afLock) { if (!ui.afLock) lockedHere = false }
    Box(modifier.clip(RoundedCornerShape(LocalCorner.current)).background(Color.Black).onSizeChanged { panelH = it.height }) {
        TexturePreview(kind, vm, Modifier.fillMaxSize()) { if (!landscape) tv = it }
        if (!landscape) {
            AssistOverlay(tv, ui)
            if (ui.settings.level) LevelLine(Modifier.fillMaxSize())
        }
        Canvas(Modifier.fillMaxSize()) {
            val lw = 1.dp.toPx()
            if (ui.settings.grid) {
                val c = Color.White.copy(alpha = 0.35f)
                val w = size.width
                val hh = size.height
                fun v(f: Float) = drawLine(c, Offset(w * f, 0f), Offset(w * f, hh), lw)
                fun hl(f: Float) = drawLine(c, Offset(0f, hh * f), Offset(w, hh * f), lw)
                when (ui.settings.guide) {
                    1 -> {
                        v(0.5f); hl(0.5f)
                        drawRect(c, Offset(w * 0.4f, hh * 0.5f - w * 0.1f), androidx.compose.ui.geometry.Size(w * 0.2f, w * 0.2f), style = Stroke(lw))
                    }
                    2 -> {
                        // spiral emas: bagi bidang menjadi persegi berurutan, busur seperempat lingkaran di tiap persegi
                        var l = 0f; var t = 0f; var r = w; var b = hh
                        var d = if (w >= hh) 0 else 1   // 0 kiri, 1 atas, 2 kanan, 3 bawah
                        val faint = c.copy(alpha = 0.2f)
                        for (i in 0 until 9) {
                            val sq = minOf(r - l, b - t)
                            if (sq < 6f) break
                            val cx: Float; val cy: Float; val st: Float
                            when (d) {
                                0 -> { cx = l + sq; cy = t + sq; st = 180f; drawLine(faint, Offset(l + sq, t), Offset(l + sq, t + sq), lw); l += sq }
                                1 -> { cx = l; cy = t + sq; st = 270f; drawLine(faint, Offset(l, t + sq), Offset(l + sq, t + sq), lw); t += sq }
                                2 -> { cx = r - sq; cy = t; st = 0f; drawLine(faint, Offset(r - sq, t), Offset(r - sq, t + sq), lw); r -= sq }
                                else -> { cx = r; cy = b - sq; st = 90f; drawLine(faint, Offset(r - sq, b - sq), Offset(r, b - sq), lw); b -= sq }
                            }
                            drawArc(
                                c.copy(alpha = 0.75f), st, 90f, false,
                                Offset(cx - sq, cy - sq), androidx.compose.ui.geometry.Size(sq * 2, sq * 2),
                                style = Stroke(1.5.dp.toPx())
                            )
                            d = (d + 1) % 4
                        }
                    }
                    3 -> {
                        drawLine(c, Offset(0f, 0f), Offset(w, hh), lw)
                        drawLine(c, Offset(w, 0f), Offset(0f, hh), lw)
                        v(0.5f); hl(0.5f)
                    }
                    else -> { v(1f / 3f); v(2f / 3f); hl(1f / 3f); hl(2f / 3f) }
                }
            }
        }
        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { off ->
                        if (vm.ui.value.afLock) vm.focusAuto()
                        lockedHere = false
                        focusPos = off
                        focusTick++
                        vm.tapFocus(off.x / size.width, off.y / size.height, landscape)
                    }
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, z, _ -> if (z != 1f) vm.zoomBy(z) }
                }
        )
        val fp = focusPos
        val a = if (lockedHere) 1f else ring.value
        if (fp != null && a > 0f) {
            val col = if (lockedHere) Accent else Color.White
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(
                    col.copy(alpha = a), 34.dp.toPx() * (0.8f + 0.2f * a), fp,
                    style = Stroke(2.dp.toPx())
                )
            }
            Box(
                Modifier
                    .offset {
                        val below = fp.y + 80.dp.toPx() < panelH
                        IntOffset(
                            (fp.x - 14.dp.toPx()).roundToInt(),
                            (if (below) fp.y + 40.dp.toPx() else fp.y - 68.dp.toPx()).roundToInt()
                        )
                    }
                    .size(28.dp).alpha(a).clip(CircleShape)
                    .clickable {
                        if (lockedHere) { vm.focusAuto(); lockedHere = false }
                        else { vm.focusLock(); lockedHere = true }
                    },
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Rounded.Lock, null, tint = col, modifier = Modifier.size(20.dp)) }
        }
        Tag(if (landscape) "16:9" else "9:16", Modifier.align(Alignment.TopStart).padding(10.dp))
        if (!landscape && ui.settings.infoPreview) {
            var liveIso by remember { mutableIntStateOf(0) }
            var liveExp by remember { mutableStateOf(0L) }
            LaunchedEffect(Unit) {
                while (true) {
                    liveIso = vm.liveIso(); liveExp = vm.liveExposureNs()
                    delay(500)
                }
            }
            val st = ui.settings
            val line1 = if (st.mode == CaptureMode.VIDEO) "${if (st.resHeight >= 2160) "4K" else if (st.resHeight == 1440) "2K" else st.resHeight.toString() + "p"} · ${st.fps}fps" else tr("PHOTO", "FOTO")
            val line2 = "ISO " + (if (liveIso > 0) liveIso else "-") + " · " + (if (liveExp > 0) fmtShutter(liveExp) else "-")
            Tag(line1 + "\n" + line2, Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 38.dp))
        }
    }
}

@Composable
private fun ExposureSlider(vm: CameraViewModel, ui: UiState, modifier: Modifier) {
    val range = ui.evMax - ui.evMin
    if (range <= 0) return
    val frac = (ui.ev - ui.evMin).toFloat() / range
    val track = MaterialTheme.colorScheme.onBackground   // putih di tema gelap, hitam di tema terang
    Column(modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            if (ui.ev == 0) "" else String.format(java.util.Locale.US, "%+.1f", ui.ev * ui.evStep),
            Modifier.height(16.dp), color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Medium
        )
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .pointerInput(ui.evMin, ui.evMax) {
                    val pad = 12.dp.toPx()
                    fun set(y: Float) {
                        val f = 1f - ((y - pad) / (size.height - 2 * pad)).coerceIn(0f, 1f)
                        vm.setEv(ui.evMin + (f * range).roundToInt())
                    }
                    detectTapGestures { set(it.y) }
                }
                .pointerInput(ui.evMin, ui.evMax) {
                    val pad = 12.dp.toPx()
                    fun set(y: Float) {
                        val f = 1f - ((y - pad) / (size.height - 2 * pad)).coerceIn(0f, 1f)
                        vm.setEv(ui.evMin + (f * range).roundToInt())
                    }
                    detectVerticalDragGestures(onDragStart = { set(it.y) }) { c, _ -> c.consume(); set(c.position.y) }
                }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val cx = size.width / 2
                val pad = 12.dp.toPx()
                val bot = size.height - pad
                val ty = bot - frac * (bot - pad)
                val w = 3.dp.toPx()
                drawLine(track, Offset(cx, pad), Offset(cx, ty), w, StrokeCap.Round)
                drawLine(Accent, Offset(cx, ty), Offset(cx, bot), w, StrokeCap.Round)
                drawCircle(Accent, 9.dp.toPx(), Offset(cx, ty))
            }
        }
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(com.veyra.camera.R.drawable.ic_exposure),
            contentDescription = "Exposure",
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Accent),   // ikut warna aksen
            modifier = Modifier.padding(top = 6.dp).size(20.dp).clip(CircleShape).clickable { vm.setEv(0) }
        )
    }
}

@Composable
private fun Tag(text: String, modifier: Modifier) {
    Text(
        text, modifier.panel(RoundedCornerShape(8.dp), Color.Black.copy(alpha = 0.45f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium
    )
}

@Composable
private fun ZoomRow(vm: CameraViewModel, ui: UiState, modifier: Modifier) {
    val presets = listOf(0.5f, 1f, 2f, 5f).filter { it >= ui.minZoom - 0.01f && it <= ui.maxZoom + 0.01f }
    val onPreset = presets.any { abs(ui.zoom - it) < 0.05f }
    Row(
        modifier.panel(CircleShape, Color.Black.copy(alpha = 0.45f)).padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        presets.forEach { z ->
            val sel = abs(ui.zoom - z) < 0.05f
            Text(
                (if (z < 1f) tr("0.5", "0,5") else z.toInt().toString()) + "x",
                Modifier.clip(CircleShape).clickable { vm.setZoom(z) }.padding(horizontal = 9.dp, vertical = 4.dp),
                color = if (sel) Accent else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium
            )
        }
        if (!onPreset) Text(
            String.format("%.1fx", ui.zoom).let { if (Lang.indo) it.replace('.', ',') else it },
            Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium
        )
    }
}

// ---------------- Top bar ----------------

@Composable
private fun TopBar(vm: CameraViewModel, ui: UiState, onSettings: () -> Unit) {
    val on = MaterialTheme.colorScheme.onBackground
    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(
                when (ui.flash) { 1 -> Icons.Rounded.FlashOn; 2 -> Icons.Rounded.FlashAuto; else -> Icons.Rounded.FlashOff },
                if (ui.flash > 0) Accent else on, ui.hasFlash
            ) { vm.cycleFlash() }
            IconBtn(
                if (ui.settings.grid) Icons.Rounded.GridOn else Icons.Rounded.GridOff,
                if (ui.settings.grid) Accent else on
            ) { vm.toggleGrid() }
            val t = ui.settings.timer
            Box(Modifier.size(44.dp).clip(CircleShape).clickable { vm.cycleTimer() }, contentAlignment = Alignment.Center) {
                val two = t >= 10
                Icon(
                    if (t > 0) Icons.Rounded.Timer else Icons.Rounded.TimerOff, null,
                    tint = if (t > 0) Accent else on,
                    // angka 2 digit (10) digeser ke luar ikon agar tidak menimpa
                    modifier = Modifier.size(24.dp).offset(x = if (two) (-4).dp else 0.dp)
                )
                if (t > 0) Text(
                    "$t", Modifier.align(Alignment.BottomEnd).padding(end = if (two) 1.dp else 5.dp, bottom = 5.dp),
                    color = Accent, fontSize = if (two) 9.sp else 10.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, softWrap = false
                )
            }
        }
        // area tengah di antara ikon kiri dan pengaturan: posisi tetap, tidak menimpa ikon
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CenterInfo(vm, ui) }
        IconBtn(Icons.Rounded.Settings, on) { onSettings() }
    }
}

@Composable
private fun CenterInfo(vm: CameraViewModel, ui: UiState) {
    val on = MaterialTheme.colorScheme.onBackground
    if (ui.recording) {
        val blink = remember { Animatable(1f) }
        LaunchedEffect(Unit) {
            while (true) { blink.animateTo(0.25f, tween(600)); blink.animateTo(1f, tween(600)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).alpha(blink.value).clip(CircleShape).background(RecRed))
            Text(
                String.format("%02d:%02d", ui.recSeconds / 60, ui.recSeconds % 60),
                Modifier.padding(start = 6.dp), color = on, fontSize = 15.sp, fontWeight = FontWeight.Medium
            )
            if (ui.settings.audioMeter && ui.settings.mic) {
                Box(Modifier.width(8.dp))
                AudioMeter(vm)
            }
        }
    } else if (ui.pending > 0) {
        Text(tr("Saving photo…", "Menyimpan foto…"), color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    } else {
        val s = ui.settings
        val label = if (s.mode == CaptureMode.PHOTO) tr("PHOTO", "FOTO") else {
            val r = ui.resOptions.firstOrNull { it.h == s.resHeight }?.label ?: "${s.resHeight}p"
            "$r · ${s.fps}fps"
        }
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun AudioMeter(vm: CameraViewModel) {
    val lv by vm.level.collectAsState()
    val a by animateFloatAsState(lv, tween(80), label = "meter")
    val track = MaterialTheme.colorScheme.surfaceVariant
    Canvas(Modifier.width(56.dp).height(6.dp)) {
        drawRoundRect(track, size = size, cornerRadius = CornerRadius(3.dp.toPx()))
        drawRoundRect(
            Brush.horizontalGradient(
                listOf(Color(0xFF34C759), Color(0xFF34C759), Accent, RecRed), startX = 0f, endX = size.width
            ),
            size = Size(size.width * a, size.height), cornerRadius = CornerRadius(3.dp.toPx())
        )
    }
}

@Composable
private fun IconBtn(icon: ImageVector, tint: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = if (enabled) tint else tint.copy(alpha = 0.3f), modifier = Modifier.size(24.dp))
    }
}

// ---------------- Fokus ----------------

@Composable
internal fun SmallChip(text: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg = if (selected) Modifier.clip(CircleShape).background(Accent) else Modifier.panel(CircleShape, cs.surfaceVariant)
    Text(
        text,
        bg
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        color = if (selected) OnAccent else cs.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium
    )
}

// ---------------- Bawah ----------------

@Composable
private fun BottomBar(vm: CameraViewModel, ui: UiState, onGallery: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(104.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (ui.recording) RoundBtn(Icons.Rounded.PhotoCamera) { vm.snapshotPhoto() }
            else ModePill(ui.settings.mode) { vm.setMode(it) }
        }
        Shutter(ui.recording, ui.busy) { vm.shutter() }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                GalleryButton(vm, ui, onGallery)
                if (!ui.recording) RoundBtn(Icons.Rounded.Cameraswitch) { vm.switchCamera() }
                else RoundBtn(if (ui.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause) { vm.togglePause() }
            }
        }
    }
}

/** Gambar kecil hasil terakhir; ketuk untuk melihat hasil tanpa membuka galeri. */
@Composable
private fun GalleryButton(vm: CameraViewModel, ui: UiState, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val last = ui.last
    val thumb by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, last?.uri) {
        value = last?.let { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.veyra.camera.Gallery.thumb(ctx, it, 160) } }
    }
    Box(
        Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceVariant)
            .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val b = thumb
        if (b != null) androidx.compose.foundation.Image(
            b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop
        ) else Icon(Icons.Rounded.PhotoLibrary, null, tint = cs.onSurface, modifier = Modifier.size(22.dp))
    }
}

/** Penanda "geser ke atas untuk pengaturan": panah dan garis tipis semi transparan. */
@Composable
private fun SwipeHint() {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "swipe")
    val dy by t.animateFloat(
        0f, 3f,
        androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(900), androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "dy"
    )
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val cx = size.width / 2
        val col = Color.White.copy(alpha = 0.32f)
        val sw = 2.2.dp.toPx()
        val y = 7.dp.toPx() - dy.dp.toPx()
        val hw = 9.dp.toPx()
        drawLine(col, Offset(cx - hw, y + 4.dp.toPx()), Offset(cx, y), sw, StrokeCap.Round)
        drawLine(col, Offset(cx + hw, y + 4.dp.toPx()), Offset(cx, y), sw, StrokeCap.Round)
    }
}

@Composable
private fun RoundBtn(icon: ImageVector, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.size(46.dp).panel(CircleShape, cs.surfaceVariant).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(icon, null, tint = cs.onSurface, modifier = Modifier.size(24.dp)) }
}

@Composable
private fun ModePill(mode: CaptureMode, onPick: (CaptureMode) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.panel(CircleShape, cs.surfaceVariant).padding(3.dp)) {
        listOf(CaptureMode.PHOTO to tr("PHOTO", "FOTO"), CaptureMode.VIDEO to "VIDEO").forEach { (m, label) ->
            val sel = m == mode
            Text(
                label,
                Modifier.clip(CircleShape).background(if (sel) Accent else Color.Transparent)
                    .clickable { onPick(m) }.padding(horizontal = 9.dp, vertical = 7.dp),
                color = if (sel) OnAccent else cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, softWrap = false
            )
        }
    }
}

/** Tombol putih polos; saat merekam berubah menjadi kotak membulat kecil. */
@Composable
private fun Shutter(recording: Boolean, busy: Boolean, onClick: () -> Unit) {
    val inner by animateDpAsState(if (recording) 32.dp else 64.dp, tween(180), label = "inner")
    val corner by animateDpAsState(if (recording) 8.dp else 32.dp, tween(180), label = "corner")
    val ring = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.35f)
    Box(
        Modifier.size(80.dp).alpha(if (busy && !recording) 0.5f else 1f)
            .border(3.dp, ring, CircleShape).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val shape = RoundedCornerShape(corner)
        Box(Modifier.size(inner).shadow(3.dp, shape).clip(shape).background(Color.White))
    }
}


// ---------------- Mode Pro: ISO / shutter / white balance ----------------

private fun fmtShutter(ns: Long): String =
    if (ns >= 400_000_000L) String.format(java.util.Locale.US, "%.1fs", ns / 1e9)
    else "1/" + (1e9 / ns).roundToInt()

private fun awbName(m: Int): String = when (m) {
    android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT -> tr("Incandescent", "Lampu pijar")
    android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT -> tr("Fluorescent", "Neon")
    android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT -> tr("Daylight", "Siang")
    android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT -> tr("Cloudy", "Mendung")
    else -> "Auto"
}

@Composable
private fun ProPanel(vm: CameraViewModel, ui: UiState, modifier: Modifier) {
    var tab by remember { mutableStateOf(if (ui.manualOk) 0 else 2) }
    val shape = RoundedCornerShape(LocalCorner.current + 2.dp)
    Column(
        modifier.fillMaxWidth().panel(shape, Color.Black.copy(alpha = 0.62f)).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (ui.manualOk) {
                SmallChip("ISO " + (if (ui.iso > 0) ui.iso.toString() else "Auto"), tab == 0) { tab = 0 }
                SmallChip("S " + (if (ui.expNs > 0) fmtShutter(ui.expNs) else "Auto"), tab == 1) { tab = 1 }
            }
            if (ui.awbOk.isNotEmpty()) SmallChip("WB " + awbName(ui.awb), tab == 2) { tab = 2 }
            if (ui.iso > 0 || ui.awb >= 0) {
                SmallChip("Auto", false) { vm.setManualAuto(); vm.setWb(-1) }
            }
        }
        when {
            tab == 0 && ui.manualOk -> {
                val lo = ui.isoMin.coerceAtLeast(1).toDouble()
                val hi = ui.isoMax.toDouble().coerceAtLeast(lo + 1)
                val cur = (if (ui.iso > 0) ui.iso else vm.liveIso().takeIf { it > 0 } ?: ui.isoMin).toDouble().coerceIn(lo, hi)
                val pos = (Math.log(cur / lo) / Math.log(hi / lo)).toFloat()
                Slider(value = pos, onValueChange = { p ->
                    vm.setManual((lo * Math.pow(hi / lo, p.toDouble())).roundToInt(), 0L)
                })
            }
            tab == 1 && ui.manualOk -> {
                val lo = ui.expMinNs.coerceAtLeast(125_000L).toDouble()
                val cap = if (ui.settings.mode == CaptureMode.VIDEO) 1e9 / ui.settings.fps.coerceAtLeast(1) else 250_000_000.0
                val hi = minOf(ui.expMaxNs.toDouble(), cap).coerceAtLeast(lo * 2)
                val cur = (if (ui.expNs > 0) ui.expNs else vm.liveExposureNs().takeIf { it > 0 } ?: 16_666_666L).toDouble().coerceIn(lo, hi)
                val pos = (Math.log(cur / lo) / Math.log(hi / lo)).toFloat()
                Slider(value = pos, onValueChange = { p ->
                    vm.setManual(0, (lo * Math.pow(hi / lo, p.toDouble())).toLong())
                })
            }
            else -> {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallChip("Auto", ui.awb < 0) { vm.setWb(-1) }
                    ui.awbOk.forEach { m -> SmallChip(awbName(m), ui.awb == m) { vm.setWb(m) } }
                }
            }
        }
        if (tab != 2 && ui.manualOk) {
            Text(
                tr(
                    "Manual exposure turns off the brightness slider and AE lock. Tap Auto to go back.",
                    "Exposure manual menonaktifkan slider kecerahan dan kunci AE. Tekan Auto untuk kembali."
                ),
                color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp, lineHeight = 13.sp
            )
        }
    }
}


// ---------------- Alat bantu: level, histogram, zebra, peaking ----------------

private const val AW = 180
private const val AH = 320

@Composable
private fun LevelLine(modifier: Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var angle by remember { mutableStateOf(0f) }
    var visible by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val sm = ctx.getSystemService(android.content.Context.SENSOR_SERVICE) as? android.hardware.SensorManager
        val sensor = sm?.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)
        val l = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                val ax = e.values[0]; val ay = e.values[1]; val az = e.values[2]
                visible = abs(az) < 7.5f && ay > 0f
                val a = Math.toDegrees(Math.atan2(ax.toDouble(), ay.toDouble())).toFloat()
                angle += (a - angle) * 0.25f
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        }
        if (sm != null && sensor != null) sm.registerListener(l, sensor, android.hardware.SensorManager.SENSOR_DELAY_UI)
        onDispose { sm?.unregisterListener(l) }
    }
    if (!visible) return
    val level = abs(angle) < 1.2f
    Canvas(modifier) {
        val cx = size.width / 2
        val cy = size.height / 2
        val col = if (level) Accent else Color.White.copy(alpha = 0.85f)
        val half = 56.dp.toPx()
        // penanda tetap (horizontal sempurna)
        drawLine(Color.White.copy(alpha = 0.35f), Offset(cx - 80.dp.toPx(), cy), Offset(cx - 64.dp.toPx(), cy), 2.dp.toPx())
        drawLine(Color.White.copy(alpha = 0.35f), Offset(cx + 64.dp.toPx(), cy), Offset(cx + 80.dp.toPx(), cy), 2.dp.toPx())
        // garis horizon yang miring mengikuti HP
        withTransform({ rotate(angle, Offset(cx, cy)) }) {
            drawLine(col, Offset(cx - half, cy), Offset(cx + half, cy), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
private fun AssistOverlay(tv: TextureView?, ui: UiState) {
    val s = ui.settings
    val on = tv != null && (s.histogram || s.zebra || s.peaking)
    var hist by remember { mutableStateOf(IntArray(32)) }
    var mask by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(tv, on, s.histogram, s.zebra, s.peaking, ui.recording) {
        if (!on || tv == null) { mask = null; return@LaunchedEffect }
        val bmp = android.graphics.Bitmap.createBitmap(AW, AH, android.graphics.Bitmap.Config.ARGB_8888)
        val px = IntArray(AW * AH)
        val luma = IntArray(AW * AH)
        val out = IntArray(AW * AH)
        while (true) {
            delay(if (ui.recording) 800L else 350L)
            if (!tv.isAvailable) continue
            // hanya getBitmap yang harus di main thread; hitungan piksel dikerjakan di thread Default
            val got = try { tv.getBitmap(bmp) } catch (e: Exception) { null } ?: continue
            val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                got.getPixels(px, 0, AW, 0, 0, AW, AH)
                val h = IntArray(32)
                java.util.Arrays.fill(out, 0)
                for (i in px.indices) {
                    val p = px[i]
                    val y = (((p shr 16) and 255) * 77 + ((p shr 8) and 255) * 150 + (p and 255) * 29) shr 8
                    luma[i] = y
                    h[y shr 3]++
                }
                var m: androidx.compose.ui.graphics.ImageBitmap? = null
                if (s.zebra || s.peaking) {
                    for (yy in 1 until AH - 1) {
                        for (xx in 1 until AW - 1) {
                            val i = yy * AW + xx
                            if (s.zebra && luma[i] >= 240 && ((xx + yy) / 3) % 2 == 0) { out[i] = 0xB0FF3B30.toInt(); continue }
                            if (s.peaking) {
                                val g = abs(luma[i + 1] - luma[i - 1]) + abs(luma[i + AW] - luma[i - AW])
                                if (g >= 70) out[i] = 0xE000FF66.toInt()
                            }
                        }
                    }
                    m = android.graphics.Bitmap.createBitmap(out.copyOf(), AW, AH, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
                }
                Pair(h, m)
            }
            mask = res.second
            hist = res.first
        }
    }
    if (!on) return
    mask?.let {
        androidx.compose.foundation.Image(
            it, null, Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
            filterQuality = androidx.compose.ui.graphics.FilterQuality.None
        )
    }
    if (s.histogram) {
        Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.BottomStart) {
            Canvas(
                Modifier.size(width = 96.dp, height = 44.dp)
                    .clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.4f))
            ) {
                val mx = (hist.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
                val bw = size.width / hist.size
                for (i in hist.indices) {
                    val hh = (hist[i] / mx) * (size.height - 4.dp.toPx())
                    drawRect(Color.White.copy(alpha = 0.85f), Offset(i * bw, size.height - hh), androidx.compose.ui.geometry.Size(bw * 0.8f, hh))
                }
            }
        }
    }
}
