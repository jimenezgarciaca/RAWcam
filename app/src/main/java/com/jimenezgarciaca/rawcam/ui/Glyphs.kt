package com.jimenezgarciaca.rawcam.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Iconos de trazo dibujados a mano, sobre una rejilla de 24 como los de
 * Material Symbols, para no añadir la librería de iconos.
 */
enum class Glyph { SETTINGS, HISTOGRAM, BACK, DELETE, INFO, CHECK, ZOOM }

/** Color dinámico de Material You para lo seleccionado; los avisos van en colores fijos. */
val Accent: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
val OnAccent: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onPrimary
val AccentContainer: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primaryContainer
val OnAccentContainer: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onPrimaryContainer

/** Ámbar de aviso (ISO digital, exposición fuera de rango): no cambia con el fondo de pantalla. */
val Warn = Color(0xFFFFB300)

/** Rojo de quemado y de borrar. */
val Danger = Color(0xFFE5484D)
val DangerText = Color(0xFFFF8A8E)

@Composable
fun GlyphIcon(glyph: Glyph, color: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) { drawGlyph(glyph, color) }
}

fun DrawScope.drawGlyph(glyph: Glyph, color: Color) {
    val u = size.minDimension / 24f
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
    val stroke = Stroke(width = 1.9f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun line(vararg pts: Pair<Float, Float>) {
        val path = Path()
        pts.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x * u, y * u) else path.lineTo(x * u, y * u) }
        drawPath(path, color, style = stroke)
    }
    fun arc(cx: Float, cy: Float, r: Float, start: Float, sweep: Float) {
        val path = Path()
        path.arcTo(Rect(p(cx - r, cy - r), p(cx + r, cy + r)), start, sweep, forceMoveTo = true)
        drawPath(path, color, style = stroke)
    }
    when (glyph) {
        Glyph.SETTINGS -> {
            drawCircle(color, 3.2f * u, p(12f, 12f), style = stroke)
            for (k in 0 until 8) {
                val a = Math.toRadians(k * 45.0)
                val dx = Math.cos(a).toFloat()
                val dy = Math.sin(a).toFloat()
                line(12f + dx * 6.2f to 12f + dy * 6.2f, 12f + dx * 9f to 12f + dy * 9f)
            }
        }
        Glyph.HISTOGRAM -> {
            line(3f to 20f, 3f to 15f, 7f to 12f, 11f to 14f, 15f to 6f, 18f to 11f, 21f to 14f, 21f to 20f, 3f to 20f)
        }
        Glyph.BACK -> {
            line(20f to 12f, 5f to 12f)
            line(11f to 6f, 5f to 12f, 11f to 18f)
        }
        Glyph.DELETE -> {
            line(4f to 7f, 20f to 7f)
            line(9f to 7f, 9f to 4f, 15f to 4f, 15f to 7f)
            line(6f to 7f, 7f to 20f, 17f to 20f, 18f to 7f)
        }
        Glyph.INFO -> {
            drawCircle(color, 9f * u, p(12f, 12f), style = stroke)
            line(12f to 11f, 12f to 17f)
            drawCircle(color, 1.1f * u, p(12f, 7.6f))
        }
        Glyph.CHECK -> line(5f to 12.5f, 9.5f to 17f, 19f to 7.5f)
        Glyph.ZOOM -> {
            drawCircle(color, 7f * u, p(11f, 11f), style = stroke)
            line(20f to 20f, 16f to 16f)
            line(11f to 8f, 11f to 14f)
            line(8f to 11f, 14f to 11f)
        }
    }
}
