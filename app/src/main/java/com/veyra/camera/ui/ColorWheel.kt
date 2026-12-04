package com.veyra.camera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Roda warna (hue + saturasi). [argb] adalah warna saat ini. */
@Composable
fun AccentPicker(argb: Int, onChange: (Int) -> Unit) {
    val init = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(argb, it) } }
    var h by remember { mutableFloatStateOf(init[0]) }
    var s by remember { mutableFloatStateOf(init[1]) }
    var sent by remember { mutableIntStateOf(argb) }

    fun emit() {
        val c = Color.hsv(h.coerceIn(0f, 359.99f), s.coerceIn(0f, 1f), 1f).toArgb()
        sent = c
        onChange(c)
    }

    // perubahan dari luar (reset / impor)
    LaunchedEffect(argb) {
        if (argb != sent) {
            val f = FloatArray(3)
            android.graphics.Color.colorToHSV(argb, f)
            h = f[0]; s = f[1]
            sent = argb
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier.size(176.dp)
                .pointerInput(Unit) {
                    detectTapGestures { o -> pick(o, size.width / 2f, size.height / 2f) { nh, ns -> h = nh; s = ns; emit() } }
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { o -> pick(o, size.width / 2f, size.height / 2f) { nh, ns -> h = nh; s = ns; emit() } }
                    ) { change, _ ->
                        change.consume()
                        pick(change.position, size.width / 2f, size.height / 2f) { nh, ns -> h = nh; s = ns; emit() }
                    }
                }
        ) {
            val r = size.minDimension / 2f
            val c = center
            val hues = (0..6).map { Color.hsv((it * 60f).coerceAtMost(359.9f), 1f, 1f) }
            drawCircle(Brush.sweepGradient(hues, c), r, c)
            drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), c, r), r, c)
            val ang = Math.toRadians(h.toDouble())
            val mp = Offset(c.x + (cos(ang) * s * r).toFloat(), c.y + (sin(ang) * s * r).toFloat())
            drawCircle(Color.hsv(h.coerceIn(0f, 359.99f), s, 1f), 11.dp.toPx(), mp)
            drawCircle(Color.White, 11.dp.toPx(), mp, style = Stroke(2.5.dp.toPx()))
        }
    }
}

private fun pick(o: Offset, cx: Float, cy: Float, set: (Float, Float) -> Unit) {
    val dx = o.x - cx
    val dy = o.y - cy
    val r = min(cx, cy)
    val dist = sqrt(dx * dx + dy * dy)
    val hue = ((Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 360.0) % 360.0).toFloat()
    set(hue, (dist / r).coerceIn(0f, 1f))
}
