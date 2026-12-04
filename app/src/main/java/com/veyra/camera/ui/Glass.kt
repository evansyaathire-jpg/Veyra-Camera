package com.veyra.camera.ui

import android.content.Context
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

/** True bila mode "Liquid glass" aktif. */
val LocalGlass = compositionLocalOf { false }

/** Intensitas liquid glass 0..1. */
val LocalGlassLevel = compositionLocalOf { 0.5f }

/** Radius sudut panel preview (dp). */
val LocalCorner = compositionLocalOf { 16.dp }

/**
 * Latar panel/tombol. Normal: warna solid. Liquid glass: kaca bening (gradasi putih tembus pandang,
 * tepi tipis bercahaya) di atas bayangan gelap tipis agar teks tetap terbaca.
 */
@Composable
fun Modifier.panel(shape: Shape, solid: Color): Modifier =
    if (LocalGlass.current) {
        val l = LocalGlassLevel.current.coerceIn(0f, 1f)
        this.clip(shape)
            .background(Color.Black.copy(alpha = 0.08f + 0.28f * l))
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f + 0.30f * l), Color.White.copy(alpha = 0.03f + 0.10f * l))))
            .border(0.8.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.12f))), shape)
    } else {
        this.clip(shape).background(solid)
    }

/**
 * Panel kaca buram untuk bilah alat (mis. pratinjau galeri): tint tipis + kilau gradasi + tepi bercahaya.
 * [light] = tema terang (tint putih) atau gelap (tint hitam) agar teks tetap terbaca di atas latar buram.
 */
@Composable
fun Modifier.frosted(shape: Shape, light: Boolean): Modifier {
    val l = LocalGlassLevel.current.coerceIn(0f, 1f)
    val tint = if (light) Color.White else Color.Black
    return this.clip(shape)
        .background(tint.copy(alpha = 0.10f + 0.22f * l))
        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f + 0.18f * l), Color.White.copy(alpha = 0.04f + 0.06f * l))))
        .border(0.8.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.60f), Color.White.copy(alpha = 0.12f))), shape)
}

/**
 * Buram latar di belakang jendela sheet (Android 12+ bila perangkat mengizinkan).
 * Bila tidak didukung, sheet tetap tampil tembus pandang seperti kaca.
 */
@Composable
fun BlurBehindWindow(enabled: Boolean, level: Float = 0.5f) {
    val view = LocalView.current
    val ctx = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(enabled, (level * 20).toInt()) {
        if (!enabled || Build.VERSION.SDK_INT < 31) return@LaunchedEffect
        try {
            val root = view.rootView
            val lp = root.layoutParams as? WindowManager.LayoutParams ?: return@LaunchedEffect
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            lp.blurBehindRadius = (8 + 92 * level.coerceIn(0f, 1f)).toInt()
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.updateViewLayout(root, lp)
        } catch (_: Exception) {
        }
    }
}
