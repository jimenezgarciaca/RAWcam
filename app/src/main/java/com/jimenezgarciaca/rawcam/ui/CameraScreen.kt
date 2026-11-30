package com.jimenezgarciaca.rawcam.ui

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.jimenezgarciaca.rawcam.camera.OutputFormat
import com.jimenezgarciaca.rawcam.camera.ShotSettings
import com.jimenezgarciaca.rawcam.camera.awbLabel
import com.jimenezgarciaca.rawcam.camera.evLabel
import com.jimenezgarciaca.rawcam.camera.focusLabel
import com.jimenezgarciaca.rawcam.camera.isoValues
import com.jimenezgarciaca.rawcam.camera.shutterLabel
import com.jimenezgarciaca.rawcam.camera.shutterValues
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class CameraActions(
    val onShutter: () -> Unit,
    val onSettings: (ShotSettings) -> Unit,
    val onLens: (String) -> Unit,
    val onFormat: (OutputFormat) -> Unit,
    val onTimer: (Int) -> Unit,
    val onGrid: (Boolean) -> Unit,
    val onLevel: (Boolean) -> Unit,
    val onDiagnostics: () -> Unit,
    val onRequestPermission: () -> Unit,
)

private val Amber = Color(0xFFFFB300)
private val Faint = Color(0x33FFFFFF)

@Composable
fun CameraScreen(state: CameraUiState, preview: PreviewView, actions: CameraActions) {
    LaunchedEffect(state.message) {
        if (state.message != null) {
            delay(3500)
            state.message = null
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .systemBarsPadding(),
    ) {
        ReadoutBar(state)
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f),
        ) {
            AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
            if (state.showGrid) GridOverlay()
            if (state.showLevel) LevelOverlay(state.rollDegrees)
            if (!state.hasPermission) {
                Button(onClick = actions.onRequestPermission, modifier = Modifier.align(Alignment.Center)) {
                    Text("Conceder permiso de cámara")
                }
            }
            if (state.countdown > 0) {
                Text(
                    "${state.countdown}",
                    color = Color.White,
                    fontSize = 72.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            val overlay = state.busyMessage ?: state.message
            if (overlay != null) {
                Text(
                    overlay,
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xAA000000))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
        ParameterChips(state)
        state.panel?.let { PanelContent(it, state, actions) }
        Spacer(Modifier.weight(1f))
        BottomBar(state, actions)
    }
}

@Composable
private fun Pill(text: String, selected: Boolean, color: Color = Color.White, onClick: () -> Unit) {
    Text(
        text,
        color = if (selected) Color.Black else color,
        fontSize = 13.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color.White else Faint)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

@Composable
private fun ReadoutBar(state: CameraUiState) {
    val s = state.settings
    val lens = state.lens
    val planned = state.planned
    val exposure = planned?.first ?: state.readout?.exposureNs
    val iso = planned?.second ?: state.readout?.iso
    val maxAnalog = lens?.maxAnalogIso
    val digital = iso != null && maxAnalog != null && iso > maxAnalog
    val mode = when {
        s.exposureFullyAuto -> "AUTO"
        s.exposureFullyManual -> "M"
        !s.shutterAuto -> "S"
        else -> "ISO"
    }
    val focus = state.readout?.focusDiopters?.let { focusLabel(it) } ?: "—"
    val aperture = lens?.aperture?.let { "ƒ" + it.toString().replace('.', ',') } ?: ""
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(mode, color = Amber, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(exposure?.let { shutterLabel(it) } ?: "—", color = Color.White, fontSize = 13.sp)
        Text(
            "ISO ${iso ?: "—"}" + if (digital) " (digital)" else "",
            color = if (digital) Amber else Color.White,
            fontSize = 13.sp,
        )
        Text(aperture, color = Color.White, fontSize = 13.sp)
        Text(focus, color = Color.White, fontSize = 13.sp)
        Text(state.format.label, color = Color.White, fontSize = 13.sp)
    }
}

@Composable
private fun GridOverlay() {
    Canvas(Modifier.fillMaxSize()) {
        val c = Color(0x55FFFFFF)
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
        val half = size.width * 0.18f
        val angle = Math.toRadians(rollDegrees.toDouble())
        val dx = (cos(angle) * half).toFloat()
        val dy = (sin(angle) * half).toFloat()
        val c = Offset(size.width / 2f, size.height / 2f)
        drawLine(color, Offset(c.x - dx, c.y - dy), Offset(c.x + dx, c.y + dy), 2.dp.toPx())
    }
}

@Composable
private fun ParameterChips(state: CameraUiState) {
    val s = state.settings
    val stepEv = state.lens?.chars?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toDouble() ?: (1.0 / 6)
    val chips = listOf(
        Panel.SHUTTER to "S " + (if (s.shutterAuto) "auto" else shutterLabel(s.exposureNs)),
        Panel.ISO to "ISO " + (if (s.isoAuto) "auto" else s.iso.toString()),
        Panel.EV to "EV " + evLabel(s.evSteps, stepEv),
        Panel.FOCUS to "Foco " + (if (s.focusAuto) "auto" else focusLabel(s.focusDiopters)),
        Panel.WB to "WB " + awbLabel(s.awbMode),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for ((panel, label) in chips) {
            Pill(label, selected = state.panel == panel) {
                state.panel = if (state.panel == panel) null else panel
            }
        }
    }
}

@Composable
private fun PanelContent(panel: Panel, state: CameraUiState, actions: CameraActions) {
    val lens = state.lens ?: return
    val s = state.settings
    val rowModifier = Modifier
        .fillMaxWidth()
        .height(48.dp)
        .padding(horizontal = 8.dp)
    when (panel) {
        Panel.SHUTTER -> {
            val values = shutterValues(lens.exposureRange)
            val selectedIndex = values.indexOf(s.exposureNs).coerceAtLeast(0)
            Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
                Pill("Auto", selected = s.shutterAuto) { actions.onSettings(s.copy(shutterAuto = true)) }
                Spacer(Modifier.size(8.dp))
                LazyRow(
                    state = rememberLazyListState(initialFirstVisibleItemIndex = (selectedIndex - 2).coerceAtLeast(0)),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(values) { v ->
                        Pill(shutterLabel(v), selected = !s.shutterAuto && v == s.exposureNs) {
                            actions.onSettings(s.copy(shutterAuto = false, exposureNs = v))
                        }
                    }
                }
            }
        }

        Panel.ISO -> {
            val values = isoValues(lens.isoRange)
            val maxAnalog = lens.maxAnalogIso
            val selectedIndex = values.indexOf(s.iso).coerceAtLeast(0)
            Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
                Pill("Auto", selected = s.isoAuto) { actions.onSettings(s.copy(isoAuto = true)) }
                Spacer(Modifier.size(8.dp))
                LazyRow(
                    state = rememberLazyListState(initialFirstVisibleItemIndex = (selectedIndex - 2).coerceAtLeast(0)),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(values) { v ->
                        val digital = maxAnalog != null && v > maxAnalog
                        Pill(
                            v.toString(),
                            selected = !s.isoAuto && v == s.iso,
                            color = if (digital) Amber else Color.White,
                        ) {
                            actions.onSettings(s.copy(isoAuto = false, iso = v))
                        }
                    }
                }
            }
        }

        Panel.EV -> {
            val range = lens.chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            val stepEv = lens.chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toDouble() ?: (1.0 / 6)
            if (range == null || range.lower == range.upper) {
                Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
                    Text("Sin compensación de exposición", color = Color.White, fontSize = 13.sp)
                }
            } else {
                // Pasos de 1/3 EV cuando el paso nativo es 1/6.
                val unit = if (stepEv < 0.3) 2 else 1
                val positions = (range.upper - range.lower) / unit
                Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
                    Text(evLabel(s.evSteps, stepEv), color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                    Slider(
                        value = s.evSteps.toFloat(),
                        onValueChange = { v ->
                            val snapped = (v / unit).roundToInt() * unit
                            if (snapped != s.evSteps) actions.onSettings(s.copy(evSteps = snapped))
                        },
                        valueRange = range.lower.toFloat()..range.upper.toFloat(),
                        steps = (positions - 1).coerceAtLeast(0),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.size(8.dp))
                    Pill("0", selected = false) { actions.onSettings(s.copy(evSteps = 0)) }
                }
            }
        }

        Panel.FOCUS -> {
            val minFocus = lens.minFocusDiopters
            Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
                Pill("Auto", selected = s.focusAuto) { actions.onSettings(s.copy(focusAuto = true)) }
                Spacer(Modifier.size(8.dp))
                if (minFocus <= 0f) {
                    Text("Foco fijo", color = Color.White, fontSize = 13.sp)
                } else {
                    val current = if (s.focusAuto) (state.readout?.focusDiopters ?: 0f) else s.focusDiopters
                    Text(focusLabel(current), color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                    Slider(
                        value = current.coerceIn(0f, minFocus),
                        onValueChange = { v -> actions.onSettings(s.copy(focusAuto = false, focusDiopters = v)) },
                        valueRange = 0f..minFocus,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Panel.WB -> {
            val modes = lens.awbModes.filter { it != CameraMetadata.CONTROL_AWB_MODE_OFF }
            LazyRow(
                rowModifier,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(modes) { m ->
                    Pill(awbLabel(m), selected = s.awbMode == m) { actions.onSettings(s.copy(awbMode = m)) }
                }
            }
        }
    }
}

@Composable
private fun BottomBar(state: CameraUiState, actions: CameraActions) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (lens in state.lenses) {
                Pill(lens.label, selected = lens.id == state.lensId) { actions.onLens(lens.id) }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(state.format.label, selected = false) {
                    val all = OutputFormat.entries
                    actions.onFormat(all[(all.indexOf(state.format) + 1) % all.size])
                }
                Pill(if (state.timerSeconds == 0) "Temp. no" else "Temp. ${state.timerSeconds} s", selected = false) {
                    actions.onTimer(
                        when (state.timerSeconds) {
                            0 -> 2
                            2 -> 10
                            else -> 0
                        },
                    )
                }
            }
            val busy = state.busyMessage != null || state.countdown > 0
            Box(
                Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(if (busy) Color.Gray else Color.White)
                    .clickable(enabled = !busy && state.hasPermission, onClick = actions.onShutter),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Rejilla", selected = state.showGrid) { actions.onGrid(!state.showGrid) }
                    Pill("Nivel", selected = state.showLevel) { actions.onLevel(!state.showLevel) }
                }
                Pill("Diagnóstico", selected = false, onClick = actions.onDiagnostics)
            }
        }
    }
}
