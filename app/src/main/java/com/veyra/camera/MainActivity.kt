package com.veyra.camera

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.veyra.camera.ui.CameraScreen
import com.veyra.camera.ui.VeyraTheme
import com.veyra.camera.ui.LocalCorner
import com.veyra.camera.ui.LocalGlass
import com.veyra.camera.ui.LocalGlassLevel
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val vm: CameraViewModel by viewModels()

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if ((keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (event.repeatCount == 0) { if (vm.onVolumeKey()) return true } else if (vm.ui.value.settings.volShutter) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // layar tidak boleh padam selagi kamera terbuka (rekaman di tripod berhenti kalau layar timeout)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        setContent {
            val ui by vm.ui.collectAsState()
            val dark = when (ui.settings.theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.DARK, ThemeMode.AMOLED -> true
                ThemeMode.LIGHT -> false
            }
            val view = LocalView.current
            SideEffect {
                val c = WindowCompat.getInsetsController(window, view)
                c.isAppearanceLightStatusBars = !dark
                c.isAppearanceLightNavigationBars = !dark
            }
            // Ukuran UI tetap sama di semua HP: abaikan DPI / "ukuran tampilan" / skala font sistem.
            // Lebar layar selalu dianggap 392dp, jadi proporsi teks dan tombol identik di setiap perangkat.
            // Pengguna bisa mengubah skala (Pengaturan > Tampilan > Ukuran UI): bawaan 1,0 = ukuran sebelumnya.
            val dm = LocalContext.current.resources.displayMetrics
            val uiScale = when (ui.settings.uiSize) { 1 -> 0.85f; 2 -> 1.15f; 3 -> 1.3f; else -> 1f }
            val fixed = Density(density = dm.widthPixels / 392f * uiScale, fontScale = 1f)
            CompositionLocalProvider(
                LocalDensity provides fixed,
                LocalGlass provides ui.settings.glass,
                LocalGlassLevel provides ui.settings.glassLevel / 100f,
                LocalCorner provides ui.settings.corner.dp
            ) {
                VeyraTheme(dark, ui.settings.theme == ThemeMode.AMOLED) { CameraScreen(vm) }
            }
        }
    }
}
