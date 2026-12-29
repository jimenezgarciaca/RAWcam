package com.jimenezgarciaca.rawcam.ui

import android.hardware.camera2.CameraMetadata
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.jimenezgarciaca.rawcam.camera.ModeOptions
import com.jimenezgarciaca.rawcam.camera.RawAnalyzer
import com.jimenezgarciaca.rawcam.camera.RawStats
import com.jimenezgarciaca.rawcam.camera.ShootMode
import com.jimenezgarciaca.rawcam.camera.ShotSettings
import com.jimenezgarciaca.rawcam.camera.chipsFor
import com.jimenezgarciaca.rawcam.camera.shutterLabel
import com.jimenezgarciaca.rawcam.review.ReviewFormat
import com.jimenezgarciaca.rawcam.review.asRawStats
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class CameraActions(
    val onShutter: () -> Unit,
    val onSettings: (ShotSettings) -> Unit,
    val onLens: (String) -> Unit,
    val onToggleFront: () -> Unit,
    val onTapFocus: (Float, Float) -> Unit,
    val onLockFocus: (Float, Float) -> Unit,
    val onResetFocus: () -> Unit,
    val onMode: (ShootMode) -> Unit,
    val onOptions: (ModeOptions) -> Unit,
    val onGrid: (Boolean) -> Unit,
    val onLevel: (Boolean) -> Unit,
    val onDiagnostics: () -> Unit,
    val onPeaking: (PeakingMode) -> Unit,
    val onClipping: (Boolean) -> Unit,
    val onSilent: (Boolean) -> Unit,
    val onAuthor: (String) -> Unit,
    val onSaveLocation: (Boolean) -> Unit,
    val onOpenLast: () -> Unit,
    val onOpenLastWith: () -> Unit,
    val onMagnify: () -> Unit,
    val onShutterHold: () -> Unit,
    val onShutterRelease: (shoot: Boolean) -> Unit,
    val onCropFrame: (String) -> Unit,
    val onSkipDark: () -> Unit,
    val onNightMode: (Boolean) -> Unit,
    val onRequestPermission: () -> Unit,
    val onReviewRepeat: () -> Unit,
    val onReviewOpen: () -> Unit,
    val onReviewDismiss: () -> Unit,
    val onReviewSeconds: (Int) -> Unit,
)

internal val Faint = Color(0x29FFFFFF)
internal val Dim = Color(0xFFBDBDBD)

@Composable
fun CameraScreen(state: CameraUiState, preview: PreviewView, actions: CameraActions) {
    LaunchedEffect(state.message) {
        if (state.message != null) {
            delay(3500)
            state.message = null
        }
    }
    val landscape = state.displayRotation == 90 || state.displayRotation == 270
    // El visor se mueve entre las dos disposiciones sin recrearse: si se
    // recreara, el GLSurfaceView se soltaría de la ventana y la cámara se
    // cerraría y volvería a abrir en cada giro.
    val viewfinder = remember {
        movableContentOf<Modifier> { m -> Viewfinder(state, preview, actions, m) }
    }
    // Modo nocturno: toda la interfaz pasa a rojo atenuado (el visor lo hace en su shader).
    val nightEffect = remember(state.nightMode) {
        if (state.nightMode) {
            android.graphics.RenderEffect.createColorFilterEffect(
                android.graphics.ColorMatrixColorFilter(
                    floatArrayOf(
                        0.21f, 0.5f, 0.07f, 0f, 0f,
                        0f, 0f, 0f, 0f, 0f,
                        0f, 0f, 0f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            ).asComposeRenderEffect()
        } else {
            null
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).graphicsLayer { renderEffect = nightEffect }) {
        if (landscape) {
            // Horizontal: visor a la izquierda, controles en medio, disparador en el borde.
            Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                viewfinder(Modifier.fillMaxHeight().aspectRatio(4f / 3f))
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(horizontal = 8.dp),
                ) {
                    CompactHistogram(state)
                    ControlArea(state, actions, landscape = true, modifier = Modifier.weight(1f).fillMaxWidth())
                }
                Column(
                    Modifier
                        .fillMaxHeight()
                        .width(84.dp)
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SettingsButton(state)
                    OptionsButton(state)
                    ShutterButton(state, actions)
                    // Con el móvil girado, debajo del disparador es "a su derecha".
                    LastPhoto(state, actions)
                    FrontButton(state, actions)
                }
            }
        } else {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                viewfinder(Modifier.fillMaxWidth().aspectRatio(3f / 4f))
                HistogramBar(state)
                ControlArea(state, actions, landscape = false, modifier = Modifier.weight(1f).fillMaxWidth())
                BottomRow(state, actions)
            }
        }
        if (state.showSettings) SettingsSheet(state, actions)
    }
}

@Composable
private fun Viewfinder(state: CameraUiState, preview: PreviewView, actions: CameraActions, modifier: Modifier) {
    Box(modifier) {
        AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
        val magnified = state.magnify > 1
        if (state.cropFrame.isNotEmpty() && !magnified) CropFrameOverlay(state.cropFrame)
        if (state.showGrid) GridOverlay()
        if (state.showLevel && state.levelUsable && !magnified) LevelOverlay(state.rollDegrees)
        val stats = state.stats
        val lens = state.lens
        // Con la lupa, el aviso de quemado y el recuadro de enfoque no cuadrarían con la imagen ampliada.
        if (state.showClipping && stats != null && lens != null && !magnified) {
            ClipOverlay(stats, lens.sensorOrientation, lens.isFront, state.displayRotation)
        }
        if (!magnified) state.focusPoint?.let { (nu, nv) ->
            val (u, v) = naturalToDisplay(nu, nv, state.displayRotation)
            FocusBox(u, v, state.readout?.afState, state.focusLocked)
        }
        if (state.flash) Box(Modifier.fillMaxSize().background(Color(0x99000000)))
        // Capa transparente encima del visor para recibir los toques.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { actions.onResetFocus() },
                        onLongPress = { o ->
                            if (size.width > 0 && size.height > 0) {
                                actions.onLockFocus(o.x / size.width, o.y / size.height)
                            }
                        },
                        onTap = { o ->
                            if (size.width > 0 && size.height > 0) {
                                actions.onTapFocus(o.x / size.width, o.y / size.height)
                            }
                        },
                    )
                },
        )
        if (!state.hasPermission) {
            Button(onClick = actions.onRequestPermission, modifier = Modifier.align(Alignment.Center)) {
                Text("Conceder permiso de cámara")
            }
        }
        state.quickReview?.let { QuickReviewOverlay(it, actions) }
        if (state.countdown > 0) {
            Text(
                "${state.countdown}",
                color = Color.White,
                fontSize = 72.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        // Cómo se va a disparar, arriba a la izquierda. Debajo van los avisos.
        val chips = if (state.hasPermission && state.quickReview == null) {
            chipsFor(state.mode, state.settings, state.options)
        } else {
            emptyList()
        }
        val topOverlayPad = 8.dp + 36.dp * chips.chunked(CHIPS_PER_ROW).size
        if (chips.isNotEmpty()) ShotChips(chips, state, Modifier.align(Alignment.TopStart).padding(8.dp))
        if (magnified) {
            Text(
                "Lupa ×${state.magnify}" + if (state.magnifySensor) "" else " (visor)",
                color = Color(0xFF4CAF50),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(start = 8.dp, end = 8.dp, top = topOverlayPad)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x99000000))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        // Foto tapada pendiente: se pide tapar el objetivo; el siguiente disparo lo hace.
        state.darkPending?.let { dark ->
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xE6000000))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Foto con el objetivo tapado", color = Warn, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Tapa el objetivo y dispara. Misma exposición: ${shutterLabel(dark.exposureNs)}, ISO ${dark.iso}.",
                    color = Color.White,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
                Pill("Omitir", selected = false, onClick = actions.onSkipDark)
            }
        }
        // Objetivos y, debajo, modos: dentro del visor, abajo en el centro.
        if (state.hasPermission && state.quickReview == null) {
            Column(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LensSelector(state, actions)
                ModeStrip(state, actions)
            }
        }
        val overlay = state.busyMessage ?: state.message
        if (overlay != null) {
            Text(
                overlay,
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(start = 8.dp, end = 8.dp, top = topOverlayPad)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xAA000000))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun GridOverlay() {
    Canvas(Modifier.fillMaxSize()) {
        val c = Color(0x44FFFFFF)
        val stroke = 1.dp.toPx()
        for (i in 1..2) {
            val x = size.width * i / 3f
            val y = size.height * i / 3f
            drawLine(c, Offset(x, 0f), Offset(x, size.height), stroke)
            drawLine(c, Offset(0f, y), Offset(size.width, y), stroke)
        }
    }
}

@Composable
private fun LevelOverlay(rollDegrees: Float) {
    Canvas(Modifier.fillMaxSize()) {
        val level = abs(rollDegrees) < 1f
        val color = if (level) Color(0xFF4CAF50) else Color(0x99FFFFFF)
        val half = size.width * 0.12f
        val angle = Math.toRadians(rollDegrees.toDouble())
        val dx = (cos(angle) * half).toFloat()
        val dy = (sin(angle) * half).toFloat()
        val c = Offset(size.width / 2f, size.height / 2f)
        drawLine(color, Offset(c.x - dx, c.y - dy), Offset(c.x + dx, c.y + dy), 2.dp.toPx())
    }
}

/**
 * Zonas saturadas en el RAW, parpadeando sobre el visor. La rejilla está en
 * coordenadas del sensor y se pasa al visor con el mismo giro que el enfoque.
 */
@Composable
private fun ClipOverlay(stats: RawStats, sensorOrientation: Int, front: Boolean, displayRotation: Int) {
    if (stats.clippedFraction <= 0f) return
    // Las celdas se calculan una vez por análisis (3 por segundo), no en cada fotograma del parpadeo.
    val cells = remember(stats, sensorOrientation, front, displayRotation) {
        clipCells(stats, sensorOrientation, front, displayRotation)
    }
    val transition = rememberInfiniteTransition(label = "quemado")
    val alpha = transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.7f,
        animationSpec = infiniteRepeatable(tween(450), RepeatMode.Reverse),
        label = "alfa",
    )
    // El parpadeo solo cambia la opacidad de la capa: no recompone ni vuelve a dibujar las celdas.
    Canvas(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }) {
        val color = Color(0xFFFF1744)
        val w = cells.cellU * size.width + 1f
        val h = cells.cellV * size.height + 1f
        var i = 0
        while (i < cells.centers.size) {
            val u = cells.centers[i]
            val v = cells.centers[i + 1]
            drawRect(
                color,
                topLeft = Offset((u - cells.cellU / 2) * size.width, (v - cells.cellV / 2) * size.height),
                size = Size(w, h),
            )
            i += 2
        }
    }
}

/** Centros (u, v alternos, en coordenadas del visor) de las celdas quemadas y su tamaño. */
private class ClipCells(val centers: FloatArray, val cellU: Float, val cellV: Float)

private fun clipCells(stats: RawStats, sensorOrientation: Int, front: Boolean, displayRotation: Int): ClipCells {
    val gw = stats.maskWidth
    val gh = stats.maskHeight
    // La rejilla se transpone una vez por el giro del sensor y otra por el de la pantalla.
    val transposed = (sensorOrientation == 90 || sensorOrientation == 270) !=
        (displayRotation == 90 || displayRotation == 270)
    val cellU = if (transposed) 1f / gh else 1f / gw
    val cellV = if (transposed) 1f / gw else 1f / gh
    val out = ArrayList<Float>()
    for (cy in 0 until gh) {
        for (cx in 0 until gw) {
            if (!stats.clipMask[cy * gw + cx]) continue
            val sx = (cx + 0.5f) / gw
            val sy = (cy + 0.5f) / gh
            // Inverso de la conversión visor → sensor de CameraController.regionFor.
            val (x, nv) = when (sensorOrientation) {
                90 -> (1f - sy) to sx
                180 -> (1f - sx) to (1f - sy)
                270 -> sy to (1f - sx)
                else -> sx to sy
            }
            val nu = if (front) 1f - x else x
            val (u, v) = naturalToDisplay(nu, nv, displayRotation)
            out += u
            out += v
        }
    }
    return ClipCells(out.toFloatArray(), cellU, cellV)
}

private fun percentText(fraction: Float): String {
    val pct = fraction * 100f
    val text = if (pct < 10f) String.format(Locale.ROOT, "%.1f", pct) else String.format(Locale.ROOT, "%.0f", pct)
    return text.replace('.', ',') + " %"
}

/** Media móvil de 3 bins: en las sombras de un RAW de 10 bits hay pocos niveles y salen picos. */
private fun smooth(values: IntArray): FloatArray = FloatArray(values.size) { i ->
    val a = values[(i - 1).coerceAtLeast(0)]
    val b = values[i]
    val c = values[(i + 1).coerceAtMost(values.size - 1)]
    (a + 2 * b + c) / 4f
}

/**
 * Histograma del RAW. Eje horizontal: EV por debajo de la saturación (0 a la
 * derecha, una línea por paso). Una sola curva: cada bloque cuenta por su
 * canal más alto, el primero en saturar. A la
 * izquierda, porcentaje en negro; a la derecha, margen hasta saturar o
 * porcentaje quemado.
 */
@Composable
private fun HistogramBar(state: CameraUiState) {
    val stats = shownStats(state)
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.width(56.dp)) { ShadowText(stats) }
        HistogramCanvas(stats, Modifier.weight(1f).fillMaxHeight())
        Box(Modifier.width(72.dp), contentAlignment = Alignment.CenterEnd) { ClipText(stats) }
    }
}

@Composable
private fun HistogramCanvas(stats: RawStats?, modifier: Modifier) {
    Canvas(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFF121416)),
    ) {
        val st = stats ?: return@Canvas
        val bins = st.histogram.size
        val span = RawAnalyzer.EV_SPAN.toInt()
        // Una línea por EV; más marcadas cada 2 EV.
        for (ev in 1 until span) {
            val x = size.width * (1f - ev / RawAnalyzer.EV_SPAN)
            val c = if (ev % 2 == 0) Color(0x44FFFFFF) else Color(0x1FFFFFFF)
            drawLine(c, Offset(x, 0f), Offset(x, size.height), 1f)
        }
        val curve = smooth(st.histogram)
        var peak = 1f
        for (c in curve) if (c > peak) peak = c
        fun y(count: Float) = size.height * (1f - kotlin.math.sqrt(count / peak))
        fun x(bin: Int) = size.width * (bin + 0.5f) / bins
        val fill = Path().apply {
            moveTo(x(0), size.height)
            for (b in 0 until bins) lineTo(x(b), y(curve[b]))
            lineTo(x(bins - 1), size.height)
            close()
        }
        drawPath(fill, Color(0xAADDDDDD))
        if (st.clippedFraction > 0f) {
            drawLine(Color(0xFFFF1744), Offset(size.width - 1.dp.toPx(), 0f), Offset(size.width - 1.dp.toPx(), size.height), 3.dp.toPx())
        }
    }
}

@Composable
private fun ShadowText(stats: RawStats?) {
    Column {
        Text(stats?.let { percentText(it.shadowFraction) } ?: "—", color = Color.White, fontSize = 13.sp, maxLines = 1)
        Text("en negro", color = Dim, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun ClipText(stats: RawStats?) {
    val clipped = stats != null && stats.clippedFraction > 0.0005f
    val headroom = stats?.headroomEv
    Column(horizontalAlignment = Alignment.End) {
        Text(
            when {
                stats == null -> "—"
                clipped -> percentText(stats.clippedFraction)
                headroom != null -> "+" + String.format(Locale.ROOT, "%.1f", headroom).replace('.', ',') + " EV"
                else -> "—"
            },
            color = if (clipped) Color(0xFFFF5252) else Color.White,
            fontSize = 13.sp,
            maxLines = 1,
        )
        Text(if (clipped) "quemado" else "hasta quemar", color = if (clipped) Color(0xFFFF5252) else Dim, fontSize = 11.sp, maxLines = 1)
    }
}

/** Histograma para horizontal: el gráfico a todo el ancho y, debajo, lo que queda en negro y lo quemado. */
@Composable
private fun CompactHistogram(state: CameraUiState) {
    val stats = shownStats(state)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        HistogramCanvas(stats, Modifier.fillMaxWidth().height(32.dp))
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ShadowText(stats)
            ClipText(stats)
        }
    }
}

@Composable
private fun FocusBox(u: Float, v: Float, afState: Int?, locked: Boolean) {
    val color = when (afState) {
        CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED,
        CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED,
        -> Color(0xFF4CAF50)
        CameraMetadata.CONTROL_AF_STATE_PASSIVE_UNFOCUSED,
        CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED,
        -> Warn
        else -> Color.White
    }
    Canvas(Modifier.fillMaxSize()) {
        val side = 64.dp.toPx()
        val cx = u * size.width
        val cy = v * size.height
        val left = cx - side / 2
        val top = cy - side / 2
        val stroke = (if (locked) 3.dp else 1.5.dp).toPx()
        // Esquinas en vez de cuadro completo, para tapar menos la imagen.
        val arm = side * 0.28f
        val corners = listOf(
            Offset(left, top) to Offset(1f, 1f),
            Offset(left + side, top) to Offset(-1f, 1f),
            Offset(left, top + side) to Offset(1f, -1f),
            Offset(left + side, top + side) to Offset(-1f, -1f),
        )
        for ((p, d) in corners) {
            drawLine(color, p, Offset(p.x + d.x * arm, p.y), stroke)
            drawLine(color, p, Offset(p.x, p.y + d.y * arm), stroke)
        }
        if (locked) {
            drawRect(
                color,
                topLeft = Offset(cx - 3.dp.toPx(), cy - 3.dp.toPx()),
                size = Size(6.dp.toPx(), 6.dp.toPx()),
            )
        }
    }
}

/**
 * Exposímetro de réflex: escala de −3 a +3 EV con marcas cada tercio y
 * números en los pasos completos; una barra ámbar desde el 0 hasta la
 * medida y una flecha en el extremo si se sale de la escala.
 */
@Composable
internal fun MeterBar(ev: Double?, modifier: Modifier) {
    val textMeasurer = rememberTextMeasurer()
    Canvas(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0x80000000)),
    ) {
        val pad = 14.dp.toPx()
        val left = pad
        val right = size.width - pad
        val perEv = (right - left) / 6f
        val mid = (left + right) / 2f
        val baseY = size.height - 4.dp.toPx()
        // Marcas: cada tercio, más largas en los pasos completos.
        for (k in -9..9) {
            val x = mid + k / 3f * perEv
            val full = k % 3 == 0
            val h = if (full) 6.dp.toPx() else 3.dp.toPx()
            drawLine(Color(0xCCFFFFFF), Offset(x, baseY - h), Offset(x, baseY), 1.dp.toPx())
        }
        // Números en los pasos completos.
        for (k in -3..3) {
            val label = when {
                k == 0 -> "0"
                k == -3 -> "−3"
                k == 3 -> "+3"
                else -> kotlin.math.abs(k).toString()
            }
            val t = textMeasurer.measure(label, TextStyle(color = Color(0xCCFFFFFF), fontSize = 9.sp))
            drawText(t, topLeft = Offset(mid + k * perEv - t.size.width / 2f, 1.dp.toPx()))
        }
        if (ev == null) return@Canvas
        val clamped = ev.coerceIn(-3.0, 3.0).toFloat()
        val x = mid + clamped * perEv
        val barTop = baseY - 2.5.dp.toPx()
        // Barra desde el 0 hasta la medida.
        drawRect(
            Warn,
            topLeft = Offset(minOf(mid, x), barTop),
            size = Size(kotlin.math.abs(x - mid).coerceAtLeast(2.dp.toPx()), 2.5.dp.toPx()),
        )
        // Fuera de escala: flecha en el extremo.
        if (ev > 3.0 || ev < -3.0) {
            val dir = if (ev > 0) 1f else -1f
            val tipX = if (ev > 0) size.width - 3.dp.toPx() else 3.dp.toPx()
            val baseX = tipX - dir * 7.dp.toPx()
            val cy = baseY - 3.dp.toPx()
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(tipX, cy)
                lineTo(baseX, cy - 4.dp.toPx())
                lineTo(baseX, cy + 4.dp.toPx())
                close()
            }
            drawPath(path, Warn)
        }
    }
}

/** Texto del exposímetro: "0", "+0,7", "−1,3"; fuera de escala, "> +3" o "< −3". */
internal fun meterLabel(ev: Double?): String = when {
    ev == null -> "—"
    ev > 3.0 -> "> +3"
    ev < -3.0 -> "< −3"
    kotlin.math.abs(ev) < 0.15 -> "0"
    else -> (if (ev > 0) "+" else "−") + String.format(Locale.ROOT, "%.1f", kotlin.math.abs(ev)).replace('.', ',')
}

/** Chip de filtro de Material 3: seleccionado, relleno tonal con una marca; sin seleccionar, contorno. */
@Composable
internal fun Pill(text: String, selected: Boolean, color: Color = Color.White, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val fg = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else color
    Row(
        Modifier
            .heightIn(min = 36.dp)
            .clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .border(1.dp, if (selected) Color.Transparent else Color(0x4DFFFFFF), shape)
            .clickable(onClick = onClick)
            .padding(start = if (selected) 8.dp else 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (selected) GlyphIcon(Glyph.CHECK, fg, 16.dp)
        Text(text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}

/**
 * Rueda de valores, como el dial de una cámara: avanza un valor (tercio de
 * paso) cada [stepDp] de arrastre, con un toque háptico. Solo los pasos
 * completos llevan número. Si el parámetro está en automático, la rueda
 * arranca en el valor que se está aplicando.
 * Los valores altos quedan a la derecha y se arrastra hacia la izquierda para
 * subir: la regla sigue al dedo.
 */
@Composable
internal fun <T> Dial(
    values: List<T>,
    current: Int,
    auto: Boolean,
    label: (T) -> String,
    isMajor: (T) -> Boolean,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    colorFor: (T) -> Color = { Color.White },
) {
    if (values.isEmpty()) return
    val haptic = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    val stepPx = with(LocalDensity.current) { 14.dp.toPx() }
    val onChangeState = rememberUpdatedState(onChange)
    var index by remember(values) { mutableStateOf(current.coerceIn(0, values.lastIndex)) }
    var dragging by remember { mutableStateOf(false) }
    var offset by remember { mutableStateOf(0f) }
    // Si el valor cambia desde fuera (automático), la rueda lo sigue cuando no se está arrastrando.
    LaunchedEffect(current, values) {
        if (!dragging) index = current.coerceIn(0, values.lastIndex)
    }
    // amount > 0 desplaza la regla hacia valores más bajos.
    fun drag(amount: Float) {
        offset += amount
        var moved = false
        while (offset <= -stepPx && index < values.lastIndex) {
            offset += stepPx
            index++
            moved = true
        }
        while (offset >= stepPx && index > 0) {
            offset -= stepPx
            index--
            moved = true
        }
        if ((index == 0 && offset > 0f) || (index == values.lastIndex && offset < 0f)) offset = 0f
        if (moved) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onChangeState.value(index)
        }
    }
    fun end() {
        dragging = false
        offset = 0f
    }
    val accent = Accent
    Canvas(
        modifier.pointerInput(values) {
            detectHorizontalDragGestures(
                onDragStart = { dragging = true },
                onDragEnd = { end() },
                onDragCancel = { end() },
            ) { change, amount ->
                change.consume()
                drag(amount)
            }
        },
    ) {
        val stroke = 1.5.dp.toPx()
        val marker = if (auto) Dim else accent
        val cx = size.width / 2f
        for (i in values.indices) {
            val x = cx + (i - index) * stepPx + offset
            if (x < -40f || x > size.width + 40f) continue
            val value = values[i]
            val major = isMajor(value)
            val base = colorFor(value)
            val fade = (1f - kotlin.math.abs(x - cx) / (size.width / 2f)).coerceIn(0.15f, 1f)
            val tickColor = base.copy(alpha = fade * if (major) 0.9f else 0.5f)
            val tick = if (major) size.height * 0.32f else size.height * 0.18f
            drawLine(tickColor, Offset(x, size.height - tick), Offset(x, size.height), stroke)
            if (major) {
                val text = textMeasurer.measure(
                    label(value),
                    TextStyle(color = base.copy(alpha = fade), fontSize = 12.sp),
                )
                drawText(text, topLeft = Offset(x - text.size.width / 2f, 2.dp.toPx()))
            }
        }
        drawLine(marker, Offset(cx, size.height * 0.45f), Offset(cx, size.height), 2.5.dp.toPx())
    }
}

/** Índice del valor más cercano (en escala logarítmica) a [target]. */
internal fun nearestIndex(values: List<Double>, target: Double?): Int {
    if (target == null || target <= 0.0 || values.isEmpty()) return 0
    var best = 0
    var bestDistance = Double.MAX_VALUE
    for ((i, v) in values.withIndex()) {
        val d = kotlin.math.abs(kotlin.math.ln(v / target))
        if (d < bestDistance) {
            bestDistance = d
            best = i
        }
    }
    return best
}

internal fun CameraUiState.busy(): Boolean = busyMessage != null || countdown > 0

@Composable
private fun LensSelector(state: CameraUiState, actions: CameraActions) {
    val backLenses = state.lenses.filter { !it.isFront }
    if (backLenses.size < 2 || state.lens?.isFront == true) return
    val busy = state.busy()
    // Botón segmentado de Material 3: el objetivo elegido, con el color dinámico.
    val outline = Color(0x59FFFFFF)
    val accent = Accent
    val onAccent = OnAccent
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x73000000))
            .border(1.dp, outline, RoundedCornerShape(50)),
    ) {
        backLenses.forEachIndexed { i, lens ->
            val selected = lens.id == state.lensId
            if (i > 0) Box(Modifier.width(1.dp).height(44.dp).background(outline))
            Row(
                Modifier
                    .height(44.dp)
                    .widthIn(min = 44.dp)
                    .background(if (selected) accent else Color.Transparent)
                    .clickable(enabled = !busy) { actions.onLens(lens.id) }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    // Focal equivalente, como en una réflex: 13, 24 y 49 mm.
                    lens.focalMm?.let { "$it mm" } ?: lens.label,
                    maxLines = 1,
                    softWrap = false,
                    color = if (selected) onAccent else Color.White,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

/**
 * Disparador. Un toque dispara. Mantenerlo pulsado hace de medio recorrido:
 * bloquea enfoque y exposición, y al soltar dispara (si el dedo sale del
 * botón, se cancela sin disparar).
 */
@Composable
internal fun ShutterButton(state: CameraUiState, actions: CameraActions) {
    val busy = state.busy()
    val enabled = !busy && state.hasPermission
    val onShutter = rememberUpdatedState(actions.onShutter)
    val onHold = rememberUpdatedState(actions.onShutterHold)
    val onRelease = rememberUpdatedState(actions.onShutterRelease)
    val fill = if (busy) Color.Gray else Color.White
    Box(
        Modifier
            .size(80.dp)
            .clip(CircleShape)
            .border(4.dp, if (state.halfPressed) Accent else fill, CircleShape)
            .padding(9.dp)
            .clip(CircleShape)
            .background(fill)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown()
                    var up: PointerInputChange? = null
                    val quick = withTimeoutOrNull(350L) {
                        up = waitForUpOrCancellation()
                        true
                    }
                    if (quick == true) {
                        if (up != null) onShutter.value()
                        return@awaitEachGesture
                    }
                    onHold.value()
                    val released = waitForUpOrCancellation()
                    onRelease.value(released != null)
                }
            }
            .semantics { contentDescription = "Disparar (mantener: bloquea enfoque y exposición)" },
        contentAlignment = Alignment.Center,
    ) {
        // En una serie, cuántas fotos va a hacer.
        if (state.options.frames > 1) {
            Text("${state.options.frames}", color = Color(0xFF1D1B20), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** Marco de recorte: oscurece lo que queda fuera de la proporción elegida. */
@Composable
private fun CropFrameOverlay(frame: String) {
    val parts = frame.split(':').mapNotNull { it.toFloatOrNull() }
    if (parts.size != 2 || parts[0] <= 0f || parts[1] <= 0f) return
    val long = maxOf(parts[0], parts[1])
    val short = minOf(parts[0], parts[1])
    Canvas(Modifier.fillMaxSize()) {
        val vw = size.width
        val vh = size.height
        // La proporción va en el sentido del visor: apaisada en horizontal, vertical en vertical.
        val r = if (vw >= vh) long / short else short / long
        val (fw, fh) = if (r < vw / vh) (vh * r) to vh else vw to (vw / r)
        val left = (vw - fw) / 2f
        val top = (vh - fh) / 2f
        val shade = Color(0x8C000000)
        if (left > 0f) {
            drawRect(shade, Offset(0f, 0f), Size(left, vh))
            drawRect(shade, Offset(left + fw, 0f), Size(vw - left - fw, vh))
        }
        if (top > 0f) {
            drawRect(shade, Offset(0f, 0f), Size(vw, top))
            drawRect(shade, Offset(0f, top + fh), Size(vw, vh - top - fh))
        }
        drawRect(Color(0xB3FFFFFF), Offset(left, top), Size(fw, fh), style = Stroke(1.dp.toPx()))
    }
}

/** Miniatura de la última foto; al tocarla se abre la revisión. Vacía hasta la primera foto. */
@Composable
internal fun LastPhoto(state: CameraUiState, actions: CameraActions) {
    val thumb = state.lastThumb
    Labeled("Ver fotos") { Box(
        Modifier
            .size(50.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Faint)
            .border(2.dp, if (thumb != null) Accent else Color(0x55FFFFFF), RoundedCornerShape(16.dp))
            // Toque: la revisión de RAWcam. Mantener: abrir la última foto con otra app.
            .combinedClickable(
                onClick = actions.onOpenLast,
                onLongClick = { if (state.lastUri != null) actions.onOpenLastWith() },
            )
            .semantics { contentDescription = "Revisar las fotos; mantener para abrir la última con otra app" },
    ) {
        if (thumb != null) {
            Image(
                bitmap = thumb,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    } }
}

internal fun magnifyLabel(zoom: Int): String = if (zoom > 1) "Lupa ×$zoom" else "Lupa"

/** Durante la revisión rápida, el histograma es el de la foto (vacío mientras se revela). */
private fun shownStats(state: CameraUiState): RawStats? {
    val review = state.quickReview ?: return state.stats
    return review.photo?.stats?.asRawStats()
}

/**
 * Revisión tras disparar: la foto ocupa el visor con el quemado
 * parpadeando. Tocarla la quita; la cámara sigue abierta.
 */
@Composable
private fun QuickReviewOverlay(review: QuickReview, actions: CameraActions) {
    BackHandler { actions.onReviewDismiss() }
    val photo = review.photo
    val blink by rememberInfiniteTransition(label = "parpadeo").animateFloat(
        initialValue = 0.85f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(450), RepeatMode.Reverse),
        label = "quemado",
    )
    // La barra avanza desde que la foto está lista: la revisión dura lo elegido con la foto ya a la vista.
    val progress = remember(review) { androidx.compose.animation.core.Animatable(0f) }
    val ready = photo != null || review.failed
    LaunchedEffect(review, ready) {
        if (ready && review.seconds > 0) {
            progress.animateTo(1f, tween(review.seconds * 1000, easing = androidx.compose.animation.core.LinearEasing))
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(review) { detectTapGestures { actions.onReviewDismiss() } }
            .semantics { contentDescription = "Revisión de la foto; toca para volver al visor" },
    ) {
        val image = photo?.image ?: review.snapshot
        if (image != null) {
            Image(image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
        photo?.clipMask?.let { mask ->
            Image(
                mask,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Danger),
                alpha = blink,
                modifier = Modifier.fillMaxSize(),
            )
        }
        val chip = when {
            photo != null -> ReviewFormat.basicLine(photo.details).ifEmpty { null }
            review.failed -> "No se pudo leer el DNG"
            else -> "Preparando…"
        }
        chip?.let {
            Text(
                it,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x8C000000))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        if (review.isSeries) {
            Text(
                "Primera foto de la serie",
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x8C000000))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        if (review.seconds > 0) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x33FFFFFF))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress.value).background(Accent))
            }
        }
    }
}

/** Borrar y repetir (la foto o la serie) y ver las fotos. */
@Composable
internal fun ReviewButtons(actions: CameraActions, vertical: Boolean, modifier: Modifier) {
    @Composable
    fun button(text: String, danger: Boolean, description: String, onClick: () -> Unit, m: Modifier) {
        Box(
            m
                .clip(RoundedCornerShape(12.dp))
                .background(if (danger) Color.Transparent else AccentContainer)
                .border(1.dp, if (danger) Color(0x4DFFFFFF) else Color.Transparent, RoundedCornerShape(12.dp))
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text,
                color = if (danger) DangerText else OnAccentContainer,
                fontSize = 14.sp,
                fontWeight = if (danger) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
        }
    }
    if (vertical) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            button("Borrar y repetir", true, "Borrar esta foto y volver al visor", actions.onReviewRepeat, Modifier.fillMaxWidth().height(52.dp))
            button("Ver fotos", false, "Revisar las fotos", actions.onReviewOpen, Modifier.fillMaxWidth().height(52.dp))
            Text("Con el disparador o el volumen pasas a la siguiente foto.", color = Dim, fontSize = 12.sp, lineHeight = 16.sp)
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                button("Borrar y repetir", true, "Borrar esta foto y volver al visor", actions.onReviewRepeat, Modifier.weight(1f).fillMaxHeight())
                button("Ver fotos", false, "Revisar las fotos", actions.onReviewOpen, Modifier.weight(1f).fillMaxHeight())
            }
            Text(
                "Con el disparador o el volumen pasas a la siguiente foto.",
                color = Dim,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
