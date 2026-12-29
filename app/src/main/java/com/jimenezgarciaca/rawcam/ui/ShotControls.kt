package com.jimenezgarciaca.rawcam.ui

import android.hardware.camera2.CameraCharacteristics
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jimenezgarciaca.rawcam.camera.Frames
import com.jimenezgarciaca.rawcam.camera.Lens
import com.jimenezgarciaca.rawcam.camera.TIMER_VALUES
import com.jimenezgarciaca.rawcam.camera.evLabel
import com.jimenezgarciaca.rawcam.camera.focusLabel
import com.jimenezgarciaca.rawcam.camera.focusValues
import com.jimenezgarciaca.rawcam.camera.isMajorIso
import com.jimenezgarciaca.rawcam.camera.isMajorShutter
import com.jimenezgarciaca.rawcam.camera.isoDialValues
import com.jimenezgarciaca.rawcam.camera.shotSummary
import com.jimenezgarciaca.rawcam.camera.shutterLabel
import com.jimenezgarciaca.rawcam.camera.shutterValues
import com.jimenezgarciaca.rawcam.camera.timerLabel
import kotlin.math.abs
import kotlin.math.roundToInt

/** Fondo común de la pestaña elegida y de la rueda: se ve que la rueda cambia ese valor. */
private val WheelSurface: Color
    @Composable get() = MaterialTheme.colorScheme.secondaryContainer

/**
 * Los seis valores, la rueda del elegido y una frase con lo que va a pasar al
 * disparar. Durante la revisión tras disparar, sus botones.
 */
@Composable
internal fun ControlArea(state: CameraUiState, actions: CameraActions, landscape: Boolean, modifier: Modifier) {
    if (state.quickReview != null) {
        Box(modifier.padding(12.dp), contentAlignment = Alignment.Center) {
            ReviewButtons(actions, vertical = landscape, modifier = Modifier.fillMaxWidth())
        }
        return
    }
    if (landscape) {
        Column(modifier.padding(start = 10.dp, top = 10.dp, bottom = 6.dp)) {
            Row(Modifier.fillMaxWidth().weight(1f)) {
                Column(Modifier.weight(1.25f).fillMaxHeight()) {
                    for (p in Panel.entries) ValueTab(p, state, landscape = true, modifier = Modifier.fillMaxWidth().weight(1f))
                }
                Wheel(state, actions, landscape = true, modifier = Modifier.weight(1f).fillMaxHeight())
            }
            Summary(state, Modifier.fillMaxWidth().height(58.dp).padding(top = 6.dp), landscape = true)
        }
    } else {
        Column(modifier.padding(start = 8.dp, end = 8.dp, top = 9.dp)) {
            Row(Modifier.fillMaxWidth().height(66.dp)) {
                for (p in Panel.entries) ValueTab(p, state, landscape = false, modifier = Modifier.weight(1f).fillMaxHeight())
            }
            Wheel(state, actions, landscape = false, modifier = Modifier.fillMaxWidth().weight(1f))
            Summary(state, Modifier.fillMaxWidth().height(50.dp), landscape = false)
        }
    }
}

/** Valor de una pestaña, quién lo pone y si hay que mirarlo. */
private class TabValue(val text: String, val who: String?, val warn: Boolean = false)

private fun tabValue(p: Panel, state: CameraUiState): TabValue {
    val s = state.settings
    val limit = abs(state.plannedDeviationEv) >= 0.3
    return when (p) {
        // Con velocidad e ISO fijos no hay brillo que ajustar: cuánto se apartan de lo medido.
        Panel.EV -> if (s.exposureFullyManual) {
            TabValue(meterLabel(state.meterEv), "medidor", abs(state.meterEv ?: 0.0) >= 1.0)
        } else {
            TabValue(evLabel(s.evSteps, evStep(state.lens)), null)
        }
        Panel.SHUTTER -> TabValue(shownExposure(state)?.let { shutterLabel(it) } ?: "—", if (s.shutterAuto) "auto" else "fija", s.shutterAuto && limit)
        Panel.ISO -> {
            val iso = shownIso(state)
            val analog = state.lens?.maxAnalogIso
            // Por encima del máximo analógico es ganancia digital.
            TabValue(iso?.toString() ?: "—", if (s.isoAuto) "auto" else "fijo", (s.isoAuto && limit) || (iso != null && analog != null && iso > analog))
        }
        Panel.FOCUS -> TabValue(shownFocus(state)?.let { focusLabel(it) } ?: "—", if (s.focusAuto && !state.focusLocked) "auto" else "fijo")
        Panel.FRAMES -> TabValue(state.frames.label, null)
        Panel.TIMER -> TabValue(timerLabel(state.timer), null)
    }
}

private fun shownExposure(state: CameraUiState): Long? =
    if (!state.settings.shutterAuto) state.settings.exposureNs else state.planned?.first ?: state.readout?.exposureNs

private fun shownIso(state: CameraUiState): Int? =
    if (!state.settings.isoAuto) state.settings.iso else state.planned?.second ?: state.readout?.iso

private fun shownFocus(state: CameraUiState): Float? =
    if (state.settings.focusAuto) state.readout?.focusDiopters else state.settings.focusDiopters

@Composable
private fun ValueTab(p: Panel, state: CameraUiState, landscape: Boolean, modifier: Modifier) {
    val on = state.panel == p
    val v = tabValue(p, state)
    val shape = if (landscape) RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp) else RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
    val tab = modifier
        .clip(shape)
        .background(if (on) WheelSurface else Color.Transparent)
        .clickable(role = Role.Tab) { state.panel = p }
        .semantics(mergeDescendants = true) { selected = on }

    @Composable
    fun name() = Text(
        p.label,
        color = if (on) Accent else Dim,
        fontSize = 12.sp,
        lineHeight = 15.sp,
        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
        maxLines = 1,
        softWrap = false,
    )

    @Composable
    fun value() {
        Text(
            v.text,
            color = if (v.warn) Warn else Color.White,
            fontSize = if (v.text.length > 6) 13.sp else 16.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
        if (v.who != null) Text(v.who, color = Dim, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1, softWrap = false)
    }
    if (landscape) {
        Row(tab.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            name()
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) { value() }
        }
    } else {
        Column(tab, verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            name()
            value()
        }
    }
}

/** Qué va a pasar al disparar. */
@Composable
private fun Summary(state: CameraUiState, modifier: Modifier, landscape: Boolean) {
    val summary = shotSummary(state.settings, state.frames, state.plannedDeviationEv, state.meterEv)
    Box(modifier, contentAlignment = if (landscape) Alignment.TopStart else Alignment.Center) {
        Text(
            buildAnnotatedString {
                append(summary.text)
                summary.warning?.let { w -> withStyle(SpanStyle(color = Warn)) { append(" $w") } }
            },
            color = Color(0xFFEDE7F3),
            fontSize = 13.sp,
            lineHeight = 17.sp,
            textAlign = if (landscape) TextAlign.Start else TextAlign.Center,
            maxLines = if (landscape) 3 else 2,
        )
    }
}

private fun evStep(lens: Lens?): Double =
    lens?.chars?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toDouble() ?: (1.0 / 6)

/** La rueda del valor elegido y, si procede, el botón que lo devuelve a lo normal. */
@Composable
private fun Wheel(state: CameraUiState, actions: CameraActions, landscape: Boolean, modifier: Modifier) {
    // Sin redondeo donde se une con la primera o la última pestaña.
    val first = state.panel == Panel.entries.first()
    val last = state.panel == Panel.entries.last()
    val shape = RoundedCornerShape(
        topStart = if (first) 0.dp else 14.dp,
        topEnd = if (last && !landscape) 0.dp else 14.dp,
        bottomStart = if (last && landscape) 0.dp else 14.dp,
        bottomEnd = 14.dp,
    )
    val surface = modifier.clip(shape).background(WheelSurface)
    val lens = state.lens
    if (lens == null) {
        Box(surface)
        return
    }
    val s = state.settings

    @Composable
    fun <T> wheel(
        values: List<T>,
        current: Int,
        label: (T) -> String,
        isMajor: (T) -> Boolean,
        step: Dp,
        home: String? = null,
        atHome: Boolean = false,
        onHome: () -> Unit = {},
        words: Boolean = false,
        colorFor: (T) -> Color = { Color.White },
        onChange: (T) -> Unit,
    ) {
        WheelFrame(
            surface,
            landscape,
            button = if (home != null) { { m -> HomeButton(home, atHome, m, onHome) } } else null,
        ) { m ->
            // Cada valor tiene su propia rueda: al cambiar de pestaña no se arrastra la posición.
            key(state.panel) {
                Dial(
                    name = state.panel.label,
                    values = values,
                    current = current,
                    label = label,
                    isMajor = isMajor,
                    onChange = { i -> onChange(values[i]) },
                    vertical = landscape,
                    step = step,
                    words = words,
                    colorFor = colorFor,
                    modifier = m,
                )
            }
        }
    }

    when (state.panel) {
        Panel.EV -> {
            val range = lens.chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            val stepEv = evStep(lens)
            when {
                s.exposureFullyManual -> Note("Pon la velocidad o el ISO en Auto para ajustarlo", surface) {
                    if (!landscape) MeterBar(state.meterEv, Modifier.fillMaxWidth().height(28.dp))
                }
                range == null || range.lower == range.upper -> Note("Esta cámara no permite ajustar el brillo", surface)
                else -> {
                    // Pasos de 1/3 EV cuando el paso nativo es 1/6.
                    val unit = if (stepEv < 0.3) 2 else 1
                    val values = (range.lower..range.upper).filter { it % unit == 0 }
                    wheel(
                        values, values.indexOf(s.evSteps).coerceAtLeast(0), { evLabel(it, stepEv) },
                        { abs(it * stepEv - Math.round(it * stepEv)) < 1e-6 }, step = 16.dp,
                        home = "0", atHome = s.evSteps == 0, onHome = { actions.onSettings(s.copy(evSteps = 0)) },
                    ) { actions.onSettings(state.settings.copy(evSteps = it)) }
                }
            }
        }

        Panel.SHUTTER -> {
            val values = shutterValues(lens.exposureRange).sortedDescending()
            wheel(
                values, nearestIndex(values.map { it.toDouble() }, shownExposure(state)?.toDouble()), { shutterLabel(it) },
                { isMajorShutter(it) }, step = 16.dp,
                home = "Auto", atHome = s.shutterAuto, onHome = { actions.onSettings(s.copy(shutterAuto = true)) },
            ) { actions.onSettings(state.settings.copy(shutterAuto = false, exposureNs = it)) }
        }

        Panel.ISO -> {
            val analog = lens.maxAnalogIso
            val values = isoDialValues(lens.isoRange, analog)
            wheel(
                values, nearestIndex(values.map { it.toDouble() }, shownIso(state)?.toDouble()), { it.toString() },
                { isMajorIso(it, lens.isoRange, analog) }, step = 18.dp,
                home = "Auto", atHome = s.isoAuto, onHome = { actions.onSettings(s.copy(isoAuto = true)) },
                // Por encima del máximo analógico, en ámbar: es ganancia digital.
                colorFor = { if (analog != null && it > analog) Warn else Color.White },
            ) { actions.onSettings(state.settings.copy(isoAuto = false, iso = it)) }
        }

        Panel.FOCUS -> {
            val values = focusValues(lens.minFocusDiopters)
            if (values.size < 2) {
                Note("Esta cámara tiene el foco fijo", surface)
            } else {
                val current = (shownFocus(state) ?: 0f).coerceIn(0f, lens.minFocusDiopters)
                wheel(
                    values, values.indices.minBy { abs(values[it] - current) }, { focusLabel(it) },
                    { (it * 10).roundToInt() % 5 == 0 }, step = 10.dp,
                    home = "Auto", atHome = s.focusAuto && !state.focusLocked,
                    onHome = {
                        actions.onSettings(s.copy(focusAuto = true))
                        actions.onResetFocus()
                    },
                ) { actions.onSettings(state.settings.copy(focusAuto = false, focusDiopters = it)) }
            }
        }

        Panel.FRAMES -> wheel(
            Frames.entries.toList(), state.frames.ordinal, { it.label }, { true }, step = 78.dp, words = true,
        ) { actions.onFrames(it) }

        Panel.TIMER -> wheel(
            TIMER_VALUES, TIMER_VALUES.indexOf(state.timer).coerceAtLeast(0), { timerLabel(it) }, { true }, step = 70.dp, words = true,
        ) { actions.onTimer(it) }
    }
}

/** En lugar de la rueda, por qué ese valor no se puede cambiar. */
@Composable
private fun Note(text: String, modifier: Modifier, above: @Composable ColumnScope.() -> Unit = {}) {
    Column(
        modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        above()
        Text(text, color = Color.White, fontSize = 13.sp, lineHeight = 17.sp, textAlign = TextAlign.Center)
    }
}

/** El botón, a la izquierda de la rueda; con el móvil girado, encima. */
@Composable
private fun WheelFrame(
    modifier: Modifier,
    landscape: Boolean,
    button: (@Composable (Modifier) -> Unit)?,
    wheel: @Composable (Modifier) -> Unit,
) {
    if (landscape) {
        Column(modifier) {
            button?.invoke(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp).height(40.dp))
            wheel(Modifier.fillMaxWidth().weight(1f))
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            button?.invoke(Modifier.padding(start = 10.dp).height(46.dp).widthIn(min = 58.dp))
            wheel(Modifier.weight(1f).fillMaxHeight().padding(start = if (button != null) 8.dp else 0.dp))
        }
    }
}

/** Vuelve al valor normal: relleno cuando ya está en él. */
@Composable
private fun HomeButton(text: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val accent = Accent
    Box(
        modifier
            .clip(shape)
            .background(if (active) accent else Color.Transparent)
            .border(1.5.dp, if (active) Color.Transparent else accent.copy(alpha = 0.55f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { selected = active }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (active) OnAccent else accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

/**
 * Rueda de valores, como el dial de una cámara: avanza un valor cada [step] de
 * arrastre, con un toque háptico, y también se puede tocar el valor al que ir.
 * En grande, el valor puesto; los demás solo llevan número en los pasos
 * completos. Si lo pone la app, la rueda lo sigue.
 *
 * La regla sigue al dedo. Los valores crecen hacia la derecha o, en [vertical],
 * hacia arriba. Con [words] los valores son palabras y no hay marcas.
 */
@Composable
private fun <T> Dial(
    name: String,
    values: List<T>,
    current: Int,
    label: (T) -> String,
    isMajor: (T) -> Boolean,
    onChange: (Int) -> Unit,
    vertical: Boolean,
    step: Dp,
    words: Boolean,
    colorFor: (T) -> Color,
    modifier: Modifier,
) {
    if (values.isEmpty()) return
    val haptic = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer(cacheSize = 64)
    // En vertical las palabras caben más juntas que en horizontal.
    val stepPx = with(LocalDensity.current) { (if (vertical && words) 44.dp else step).toPx() }
    val onChangeState by rememberUpdatedState(onChange)
    var index by remember(values) { mutableStateOf(current.coerceIn(0, values.lastIndex)) }
    var dragging by remember { mutableStateOf(false) }
    var offset by remember { mutableStateOf(0f) }
    // Si el valor cambia desde fuera (automático), la rueda lo sigue cuando no se está arrastrando.
    LaunchedEffect(current, values) {
        if (!dragging) index = current.coerceIn(0, values.lastIndex)
    }
    fun moveTo(target: Int) {
        val i = target.coerceIn(0, values.lastIndex)
        if (i == index) return
        index = i
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onChangeState(i)
    }
    // Hacia los valores altos: a la izquierda en horizontal, hacia abajo en vertical.
    val forward = if (vertical) 1 else -1
    fun drag(amount: Float) {
        offset += amount
        val steps = (offset / stepPx).roundToInt()
        if (steps == 0) return
        val target = index + steps * forward
        moveTo(target)
        offset = if (target in values.indices) offset - steps * stepPx else 0f
    }
    fun end() {
        dragging = false
        offset = 0f
    }
    val accent = Accent
    Canvas(
        modifier
            .clipToBounds()
            .pointerInput(values, vertical) {
                if (vertical) {
                    detectVerticalDragGestures({ dragging = true }, { end() }, { end() }) { change, amount ->
                        change.consume()
                        drag(amount)
                    }
                } else {
                    detectHorizontalDragGestures({ dragging = true }, { end() }, { end() }) { change, amount ->
                        change.consume()
                        drag(amount)
                    }
                }
            }
            .pointerInput(values, vertical) {
                detectTapGestures { p ->
                    val d = if (vertical) p.y - size.height / 2f else p.x - size.width / 2f
                    moveTo(index - (d / stepPx).roundToInt() * forward)
                }
            }
            .semantics {
                contentDescription = name
                stateDescription = label(values[index])
                progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..values.lastIndex.toFloat(), (values.size - 2).coerceAtLeast(0))
                setProgress { moveTo(it.roundToInt()); true }
            },
    ) {
        val length = if (vertical) size.height else size.width
        val cross = if (vertical) size.width else size.height
        val center = length / 2f
        fun at(along: Float, across: Float) = if (vertical) Offset(across, along) else Offset(along, across)
        val stroke = 1.5.dp.toPx()
        // Junto al valor puesto no se escribe ningún otro número: se pisarían.
        val clear = (if (vertical) 24.dp else 44.dp).toPx()
        for (i in values.indices) {
            val pos = center - (i - index) * forward * stepPx + offset
            if (pos < -60f || pos > length + 60f) continue
            val on = i == index
            val value = values[i]
            val major = isMajor(value)
            val base = colorFor(value)
            val fade = if (on) 1f else (1f - abs(pos - center) / center * 0.7f).coerceIn(0.25f, 1f)
            if (!words && !on) {
                val tick = (if (major) 14.dp else 7.dp).toPx()
                drawLine(base.copy(alpha = fade * if (major) 0.9f else 0.55f), at(pos, cross - tick), at(pos, cross), stroke)
            }
            if (on || (major && (words || abs(pos - center) > clear))) {
                val text = textMeasurer.measure(
                    label(value),
                    TextStyle(
                        color = if (on) accent else base.copy(alpha = fade),
                        fontSize = if (!on) 13.sp else if (words) 15.sp else 18.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    ),
                    softWrap = false,
                )
                val across = if (words) cross / 2f else if (vertical) cross / 2f - 6.dp.toPx() else cross / 2f - 11.dp.toPx()
                val c = at(pos, across)
                drawText(text, topLeft = Offset(c.x - text.size.width / 2f, c.y - text.size.height / 2f))
            }
        }
        if (!words) {
            drawLine(accent, at(center, cross - 24.dp.toPx()), at(center, cross), 3.dp.toPx())
        } else if (vertical) {
            for (d in listOf(-19.dp.toPx(), 19.dp.toPx())) drawLine(accent, at(center + d, 8.dp.toPx()), at(center + d, cross - 8.dp.toPx()), 2.dp.toPx())
        } else {
            drawLine(accent, at(center - 28.dp.toPx(), cross - 7.dp.toPx()), at(center + 28.dp.toPx(), cross - 7.dp.toPx()), 3.dp.toPx())
        }
    }
}

/** Botón con su nombre debajo. */
@Composable
internal fun Labeled(label: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.width(64.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        content()
        Text(label, color = Dim, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun SettingsButton(state: CameraUiState) {
    Labeled("Ajustes") {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Faint)
                .clickable(role = Role.Button) { state.showSettings = true }
                .semantics { contentDescription = "Ajustes de la app" },
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(Glyph.SETTINGS, Color.White) }
    }
}

/** Ver fotos, disparador y Ajustes. */
@Composable
internal fun BottomRow(state: CameraUiState, actions: CameraActions) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(86.dp)
            .padding(horizontal = 34.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        LastPhoto(state, actions)
        ShutterButton(state, actions)
        SettingsButton(state)
    }
}
