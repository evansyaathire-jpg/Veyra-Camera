package com.veyra.camera.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

private val accentState = mutableStateOf(Color(0xFFFFD60A))

/** Warna aksen yang bisa diganti pengguna. Dibaca di komposisi sehingga UI otomatis ikut berubah. */
val Accent: Color get() = accentState.value

/** Warna teks/ikon di atas latar [Accent] (hitam atau putih, mana yang terbaca). */
val OnAccent: Color get() = if (accentState.value.luminance() > 0.5f) Color.Black else Color.White

fun setAccentColor(argb: Int) {
    accentState.value = Color(argb)
}

val RecRed = Color(0xFFFF3B30)

@Composable
fun VeyraTheme(dark: Boolean, amoled: Boolean = false, content: @Composable () -> Unit) {
    // tema gelap: abu sangat gelap yang sedikit bernuansa warna aksen; AMOLED tetap hitam murni
    fun t(base: Long, k: Float): Color = if (amoled) Color.Black else lerp(Color(base), Accent, k)
    val scheme = if (dark) darkColorScheme(
        primary = Accent,
        onPrimary = OnAccent,
        background = t(0xFF0C0C0E, 0.05f),
        onBackground = Color(0xFFF2F2F3),
        surface = t(0xFF19191C, 0.07f),
        surfaceTint = Color.Transparent,
        surfaceDim = t(0xFF0C0C0E, 0.05f),
        surfaceBright = if (amoled) Color(0xFF121212) else t(0xFF2A2A2E, 0.09f),
        surfaceContainerLowest = t(0xFF0C0C0E, 0.05f),
        surfaceContainerLow = t(0xFF141416, 0.06f),
        surfaceContainer = t(0xFF19191C, 0.07f),
        surfaceContainerHigh = t(0xFF1F1F23, 0.08f),
        surfaceContainerHighest = t(0xFF26262A, 0.09f),
        onSurface = Color(0xFFF2F2F3),
        surfaceVariant = if (amoled) Color(0xFF141414) else t(0xFF2A2A2E, 0.09f),
        onSurfaceVariant = Color(0xFFB8B8BD)
    ) else lightColorScheme(
        primary = Color(0xFF111113),
        onPrimary = Color.White,
        background = Color(0xFFF4F4F6),
        onBackground = Color(0xFF111113),
        surface = Color.White,
        onSurface = Color(0xFF111113),
        surfaceVariant = Color(0xFFE5E5E9),
        onSurfaceVariant = Color(0xFF55555B)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
