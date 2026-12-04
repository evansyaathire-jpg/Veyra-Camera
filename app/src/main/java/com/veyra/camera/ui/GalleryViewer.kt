package com.veyra.camera.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.veyra.camera.CameraViewModel
import com.veyra.camera.Gallery
import com.veyra.camera.MediaItem
import com.veyra.camera.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Sudut membulat foto/video di pratinjau. */
private val MediaShape = RoundedCornerShape(20.dp)

/** Pratinjau hasil foto/video Veyra di dalam aplikasi (geser kiri/kanan untuk berpindah). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun GalleryViewer(vm: CameraViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val bg = if (light) Color.White else Color.Black
    val fg = if (light) Color.Black else Color.White
    val glass = LocalGlass.current
    var items by remember { mutableStateOf<List<MediaItem>?>(null) }
    var showInfo by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { items = vm.loadGallery() }
    BackHandler { onClose() }

    val list = items
    val pager = rememberPagerState { list?.size ?: 0 }
    val cur = list?.getOrNull(pager.currentPage.coerceIn(0, ((list?.size ?: 1) - 1).coerceAtLeast(0)))

    Box(Modifier.fillMaxSize().background(bg).clickable(enabled = false) {}) {
        // liquid glass: latar buram berwarna dari media yang sedang tampil, agar bilah kaca punya sesuatu untuk "dibaurkan"
        if (glass) AmbientBackdrop(cur, bg)
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // bilah atas
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.align(Alignment.CenterStart).size(42.dp)
                        .toolBg(CircleShape, glass, light, fg).clickable { onClose() },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Rounded.Close, null, tint = fg, modifier = Modifier.size(22.dp)) }
                if (list != null && list.isNotEmpty()) Text(
                    "${pager.currentPage + 1} / ${list.size}",
                    modifier = if (glass) Modifier.toolBg(CircleShape, true, light, fg).padding(horizontal = 14.dp, vertical = 6.dp) else Modifier,
                    color = fg.copy(alpha = 0.8f), fontSize = 14.sp, fontWeight = FontWeight.Medium
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (list == null) {
                    // memuat
                } else if (list.isEmpty()) {
                    Text(
                        tr("No photos or videos yet", "Belum ada foto atau video"),
                        color = fg.copy(alpha = 0.6f), fontSize = 15.sp
                    )
                } else {
                    HorizontalPager(
                        pager, Modifier.fillMaxSize(), pageSpacing = 12.dp,
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) { page ->
                        val m = list[page]
                        // setiap halaman memakai rasio asli media (tanpa crop); sudut membulat mengikuti tepi media
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (m.video) VideoPage(m, current = pager.currentPage == page)
                            else ImagePage(m)
                        }
                    }
                }
            }
            if (cur != null) {
                Text(
                    cur.name, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp),
                    color = fg.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, textAlign = TextAlign.Center
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)
                        .toolBg(RoundedCornerShape(24.dp), glass, light, fg, idleAlpha = 0.07f).padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    GalAction(Icons.Rounded.Share, tr("Share", "Bagikan"), fg) {
                        try {
                            val send = Intent(Intent.ACTION_SEND)
                                .setType(if (cur.video) "video/*" else "image/*")
                                .putExtra(Intent.EXTRA_STREAM, cur.uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        } catch (_: Exception) {
                        }
                    }
                    GalAction(Icons.Rounded.Info, tr("Info", "Info"), fg) { showInfo = true }
                    GalAction(Icons.Rounded.OpenInNew, tr("Open in...", "Buka di..."), fg) {
                        try {
                            val view = Intent(Intent.ACTION_VIEW)
                                .setDataAndType(cur.uri, if (cur.video) "video/*" else "image/*")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            // pemilih aplikasi, supaya pengguna bebas memilih "buka di" aplikasi mana
                            ctx.startActivity(Intent.createChooser(view, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {
                        }
                    }
                    GalAction(Icons.Rounded.Delete, tr("Delete", "Hapus"), RecRed) { confirmDelete = true }
                }
                if (showInfo) {
                    val info by produceState<Gallery.Info?>(null, cur.uri) {
                        value = withContext(Dispatchers.IO) { Gallery.info(ctx, cur) }
                    }
                    AlertDialog(
                        onDismissRequest = { showInfo = false },
                        confirmButton = { TextButton(onClick = { showInfo = false }) { Text(tr("Close", "Tutup")) } },
                        title = { Text(tr("Details", "Detail")) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                InfoLine(tr("Name", "Nama"), cur.name)
                                InfoLine(tr("Type", "Jenis"), if (cur.video) tr("Video", "Video") else tr("Photo", "Foto"))
                                info?.let { i ->
                                    if (i.w > 0 && i.h > 0) InfoLine(
                                        tr("Resolution", "Resolusi"),
                                        "${i.w} × ${i.h}" + if (i.w.toLong() * i.h >= 100_000) " (%.1f MP)".format(i.w.toLong() * i.h / 1_000_000.0) else ""
                                    )
                                    InfoLine(tr("Size", "Ukuran"), fmtSize(i.size))
                                    if (cur.video && i.durMs > 0) InfoLine(tr("Duration", "Durasi"), fmtDur(i.durMs))
                                    if (i.dateSec > 0) InfoLine(
                                        tr("Date", "Tanggal"),
                                        java.text.DateFormat.getDateTimeInstance().format(java.util.Date(i.dateSec * 1000))
                                    )
                                }
                                cur.path?.let { InfoLine(tr("Location", "Lokasi"), it) }
                            }
                        }
                    )
                }
                if (confirmDelete) AlertDialog(
                    onDismissRequest = { confirmDelete = false },
                    title = { Text(tr("Delete this file?", "Hapus file ini?")) },
                    text = { Text(cur.name) },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmDelete = false
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { Gallery.delete(ctx, cur) }
                                if (ok) {
                                    items = items?.filter { it.uri != cur.uri }
                                    vm.refreshGallery()
                                } else {
                                    Toast.makeText(ctx, tr("Could not delete", "Gagal menghapus"), Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) { Text(tr("Delete", "Hapus"), color = RecRed) }
                    },
                    dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("Cancel", "Batal"), color = MaterialTheme.colorScheme.onSurface) } }
                )
            }
        }
    }
}

/** Latar bilah alat: kaca buram bila liquid glass aktif, selain itu lapisan tipis seperti semula. */
@Composable
private fun Modifier.toolBg(shape: Shape, glass: Boolean, light: Boolean, fg: Color, idleAlpha: Float = 0.08f): Modifier =
    if (glass) this.frosted(shape, light) else this.clip(shape).background(fg.copy(alpha = idleAlpha))

/** Latar buram berwarna dari media yang sedang tampil (hanya dipakai saat liquid glass aktif). */
@Composable
private fun AmbientBackdrop(item: MediaItem?, scrim: Color) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, item?.uri) {
        if (item == null) {
            value = null
        } else {
            value = withContext(Dispatchers.IO) {
                try {
                    Gallery.thumb(ctx, item, 128)?.let { b ->
                        // perkecil sekali: saat diperbesar lagi hasilnya sudah halus (buram), juga di Android < 12
                        val k = 32f / maxOf(b.width, b.height)
                        Bitmap.createScaledBitmap(b, maxOf(1, (b.width * k).toInt()), maxOf(1, (b.height * k).toInt()), true)
                    }
                } catch (_: Throwable) {
                    null
                }
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().blur(40.dp), contentScale = ContentScale.Crop) }
        Box(Modifier.fillMaxSize().background(scrim.copy(alpha = 0.5f)))
    }
}

@Composable
private fun GalAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
        Text(label, color = tint, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun fmtSize(b: Long): String = when {
    b >= 1_048_576L * 1024 -> "%.2f GB".format(b / (1_048_576.0 * 1024))
    b >= 1_048_576L -> "%.1f MB".format(b / 1_048_576.0)
    else -> "%d KB".format(b / 1024)
}

private fun fmtDur(ms: Long): String {
    val t = ms / 1000
    return "%d:%02d".format(t / 60, t % 60)
}

@Composable
private fun ImagePage(item: MediaItem) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, item.uri) {
        value = withContext(Dispatchers.IO) { Gallery.decode(ctx, item.uri, 2048) }
    }
    val b = bmp
    if (b != null && b.width > 0 && b.height > 0) {
        // kotak mengikuti rasio asli foto, lalu dipotong membulat -> sudut ada di tepi foto, bukan di tepi layar
        Image(
            b.asImageBitmap(), null,
            Modifier.aspectRatio(b.width.toFloat() / b.height).clip(MediaShape),
            contentScale = ContentScale.Fit
        )
    } else Box(Modifier.fillMaxSize())
}

/**
 * Pemutar video minimalis (MediaPlayer + TextureView). Kontrolnya bagian dari komposisi, jadi ikut bergeser
 * bersama halaman dan langsung hilang saat halaman bukan lagi yang aktif (tidak ada jendela kontrol yang tertinggal).
 */
@Composable
private fun VideoPage(item: MediaItem, current: Boolean) {
    val ctx = LocalContext.current
    val posterState = produceState<Pair<Boolean, Bitmap?>>(false to null, item.uri) {
        value = true to withContext(Dispatchers.IO) { Gallery.thumb(ctx, item, 1024) }
    }
    val posterDone = posterState.value.first
    val poster = posterState.value.second

    var surface by remember { mutableStateOf<Surface?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var videoRatio by remember { mutableStateOf<Float?>(null) }
    var rendered by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var dur by remember { mutableStateOf(0) }
    var pos by remember { mutableStateOf(0) }
    var scrubbing by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(false) }
    var interact by remember { mutableStateOf(0) }

    // pemain hanya hidup selama halaman ini yang aktif; begitu digeser, langsung dilepas
    DisposableEffect(current, surface) {
        val s = surface
        var mp: MediaPlayer? = null
        var dead = false
        if (current && s != null) {
            val m = MediaPlayer()
            mp = m
            try {
                m.setDataSource(ctx, item.uri)
                m.setSurface(s)
                m.isLooping = true
                m.setOnVideoSizeChangedListener { _, w, h -> if (!dead && w > 0 && h > 0) videoRatio = w.toFloat() / h }
                m.setOnInfoListener { _, what, _ ->
                    if (!dead && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) rendered = true
                    false
                }
                m.setOnPreparedListener { p ->
                    if (!dead) {
                        dur = maxOf(0, p.duration)
                        pos = 0
                        ended = false
                        p.start()
                        playing = true
                        player = p
                    }
                }
                m.setOnCompletionListener {
                    if (!dead) {
                        playing = false
                        ended = true
                        pos = dur
                        showControls = true
                    }
                }
                m.setOnErrorListener { _, _, _ -> true }
                m.prepareAsync()
            } catch (_: Exception) {
            }
        }
        onDispose {
            dead = true
            player = null
            playing = false
            rendered = false
            try { mp?.release() } catch (_: Exception) {}
        }
    }

    // kontrol muncul saat halaman menjadi aktif, dan hilang seketika saat tidak aktif
    LaunchedEffect(current) { showControls = current }
    // sembunyikan otomatis saat memutar
    LaunchedEffect(showControls, playing, scrubbing, interact) {
        if (showControls && playing && !scrubbing) {
            delay(2500)
            showControls = false
        }
    }
    // perbarui posisi
    LaunchedEffect(player, playing, scrubbing) {
        val p = player ?: return@LaunchedEffect
        while (playing && !scrubbing) {
            pos = try { p.currentPosition } catch (_: Exception) { pos }
            delay(250)
        }
    }

    val toggle: () -> Unit = {
        val p = player
        if (p != null) {
            try {
                if (ended) {
                    p.seekTo(0)
                    p.start()
                    ended = false
                    playing = true
                    pos = 0
                } else if (p.isPlaying) {
                    p.pause()
                    playing = false
                } else {
                    p.start()
                    playing = true
                }
            } catch (_: Exception) {
            }
        }
        interact++
    }
    val seek: (Float, Boolean) -> Unit = { f, done ->
        val p = player
        if (p != null && dur > 0) {
            val ms = (f * dur).toInt().coerceIn(0, dur)
            pos = ms
            try {
                p.seekTo(ms.toLong(), if (done) MediaPlayer.SEEK_CLOSEST else MediaPlayer.SEEK_CLOSEST_SYNC)
                if (done && ended) {
                    ended = false
                    p.start()
                    playing = true
                }
            } catch (_: Exception) {
            }
        }
    }

    val ratio = videoRatio ?: poster?.let { it.width.toFloat() / it.height } ?: if (posterDone) 16f / 9f else null
    if (ratio == null || ratio <= 0f) {
        Box(Modifier.fillMaxSize())
        return
    }

    Box(Modifier.aspectRatio(ratio).clip(MediaShape).background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                TextureView(c).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                            surface = Surface(st)
                        }

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}

                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            val s = surface
                            surface = null
                            try { s?.release() } catch (_: Exception) {}
                            return true
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    }
                }
            }
        )
        // gambar sampul menutupi kotak hitam sampai frame pertama tampil
        if (!rendered && poster != null) {
            Image(poster.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        // ketuk video: tampil/sembunyikan kontrol
        Box(
            Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                showControls = !showControls
                interact++
            }
        )
        val a by animateFloatAsState(if (showControls && current) 1f else 0f, tween(180), label = "ctl")
        if (a > 0.01f) {
            Box(Modifier.fillMaxSize().alpha(a)) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(84.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))))
                )
                Box(
                    Modifier.align(Alignment.Center).size(58.dp).clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.38f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                        .clickable(onClick = toggle),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        when {
                            ended -> Icons.Rounded.Replay
                            playing -> Icons.Rounded.Pause
                            else -> Icons.Rounded.PlayArrow
                        },
                        null, tint = Color.White, modifier = Modifier.size(30.dp)
                    )
                }
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(fmtDur(pos.toLong()), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    SeekBar(
                        progress = if (dur > 0) pos.toFloat() / dur else 0f,
                        onScrubStart = { scrubbing = true; interact++ },
                        onScrub = { f -> seek(f, false) },
                        onScrubEnd = { f -> seek(f, true); scrubbing = false; interact++ },
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
                    )
                    Text(fmtDur(dur.toLong()), color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** Bilah geser tipis: ketuk untuk loncat, seret untuk menggulung. */
@Composable
private fun SeekBar(
    progress: Float,
    onScrubStart: () -> Unit,
    onScrub: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var width by remember { mutableStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    val start by rememberUpdatedState(onScrubStart)
    val move by rememberUpdatedState(onScrub)
    val end by rememberUpdatedState(onScrubEnd)
    val trackH by animateDpAsState(if (dragging) 5.dp else 3.dp, tween(120), label = "trackH")
    val thumbSize by animateDpAsState(if (dragging) 14.dp else 9.dp, tween(120), label = "thumb")
    val p = progress.coerceIn(0f, 1f)
    Box(
        modifier.height(28.dp)
            .onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures { o -> end((o.x / width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                var last = 0f
                detectHorizontalDragGestures(
                    onDragStart = { o ->
                        dragging = true
                        start()
                        last = (o.x / width).coerceIn(0f, 1f)
                        move(last)
                    },
                    onDragEnd = { dragging = false; end(last) },
                    onDragCancel = { dragging = false; end(last) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        last = (change.position.x / width).coerceIn(0f, 1f)
                        move(last)
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(Modifier.fillMaxWidth().height(trackH).clip(CircleShape).background(Color.White.copy(alpha = 0.28f)))
        Box(Modifier.fillMaxWidth(p).height(trackH).clip(CircleShape).background(Color.White))
        Box(
            Modifier.offset { IntOffset((p * width - thumbSize.toPx() / 2f).roundToInt(), 0) }
                .size(thumbSize).clip(CircleShape).background(Color.White)
        )
    }
}
