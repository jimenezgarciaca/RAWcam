package com.jimenezgarciaca.rawcam.ui

import android.hardware.camera2.CameraCharacteristics
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jimenezgarciaca.rawcam.camera.Lens
import com.jimenezgarciaca.rawcam.camera.ShootMode
import com.jimenezgarciaca.rawcam.camera.ShotOption
import com.jimenezgarciaca.rawcam.camera.choicesFor
import com.jimenezgarciaca.rawcam.camera.evLabel
import com.jimenezgarciaca.rawcam.camera.focusLabel
import com.jimenezgarciaca.rawcam.camera.isMajorIso
import com.jimenezgarciaca.rawcam.camera.isMajorShutter
import com.jimenezgarciaca.rawcam.camera.isoDialValues
import com.jimenezgarciaca.rawcam.camera.shutterLabel
import com.jimenezgarciaca.rawcam.camera.shutterValues
import java.util.Locale
import kotlin.math.abs

/** Etiquetas por fila sobre el visor: las que caben con el móvil en vertical. */
internal const val CHIPS_PER_ROW = 3

private val TileShape = RoundedCornerShape(12.dp)
private val TileColor = Color(0x1AFFFFFF)

/**
 * Zona bajo el histograma (a su lado, con el móvil girado): las opciones de
 * disparo si están abiertas; si no, los valores en Manual o el brillo en los
 * demás modos. Nunca tapa la imagen.
 */
@Composable
internal fun ControlArea(state: CameraUiState, actions: CameraActions, landscape: Boolean, modifier: Modifier) {
    Box(modifier.padding(horizontal = if (landscape) 0.dp else 8.dp, vertical = 4.dp)) {
        when {
            state.quickReview != null -> ReviewButtons(actions, vertical = landscape, modifier = Modifier.fillMaxWidth())
            state.showOptions -> ShotOptions(state, actions, landscape)
            state.mode == ShootMode.MANUAL -> ManualValues(state, actions, landscape)
            else -> Brightness(state, actions, landscape)
        }
    }
}

/** Una casilla por opción con su valor y, debajo, las elecciones de la casilla tocada y su explicación. */
@Composable
private fun ShotOptions(state: CameraUiState, actions: CameraActions, landscape: Boolean) {
    BackHandler { state.showOptions = false }
    val options = state.mode.options
    val current = if (state.option in options) state.option else options.first()
    val choices = choicesFor(state.mode, current, state.settings, state.options)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Grid(options, perRow = if (landscape) 2 else options.size, height = 46) { o, m ->
            val value = choicesFor(state.mode, o, state.settings, state.options).firstOrNull { it.selected }?.short ?: "—"
            ValueTile(o.label, value, selected = o == current, modifier = m) {
                state.option = o
                state.optionTouched = true
            }
        }
        Grid(choices, perRow = if (landscape) 2 else choices.size, height = 42) { c, m ->
            Box(
                m
                    .clip(TileShape)
                    .background(if (c.selected) Accent else TileColor)
                    .clickable(role = Role.RadioButton) {
                        state.optionTouched = true
                        if (c.settings != state.settings) actions.onSettings(c.settings)
                        if (c.options != state.options) actions.onOptions(c.options)
                    }
                    .semantics { selected = c.selected },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    c.label,
                    color = if (c.selected) OnAccent else Color.White,
                    fontSize = 13.sp,
                    fontWeight = if (c.selected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        // Una sola frase, siempre en el mismo sitio: la del modo hasta que se toca algo.
        val chosen = choices.firstOrNull { it.selected }
        Text(
            if (!state.optionTouched || chosen == null) {
                buildAnnotatedString { append(state.mode.help) }
            } else {
                helpText(if (current == ShotOption.DARK) current.label else chosen.label, chosen.help)
            },
            color = Accent,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            maxLines = if (landscape) 4 else 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        )
    }
}

private fun helpText(name: String, help: String) = buildAnnotatedString {
    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("$name: ") }
    append(help)
}

/** Reparte los elementos en filas iguales; en la última, los que haya ocupan todo el ancho. */
@Composable
private fun <T> Grid(items: List<T>, perRow: Int, height: Int, cell: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        for (row in items.chunked(perRow)) {
            Row(Modifier.fillMaxWidth().height(height.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (item in row) cell(item, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun ValueTile(
    label: String,
    value: String,
    selected: Boolean,
    modifier: Modifier,
    valueColor: Color = Color.White,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(TileShape)
            .background(if (selected) AccentContainer else TileColor)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { this.selected = selected },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = if (selected) OnAccentContainer else Dim, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, softWrap = false)
        Text(
            value,
            color = if (selected && valueColor == Color.White) OnAccentContainer else valueColor,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Automático, HDR y Menos ruido: lo que ha elegido la app y la rueda del brillo. */
@Composable
private fun Brightness(state: CameraUiState, actions: CameraActions, landscape: Boolean) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceEvenly,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val exposure = state.planned?.first ?: state.readout?.exposureNs
        val iso = state.planned?.second ?: state.readout?.iso
        val focus = state.readout?.focusDiopters
        val warning = deviationText(state.plannedDeviationEv)
        Text(
            listOfNotNull(
                exposure?.let { shutterLabel(it) },
                iso?.let { "ISO $it" },
                focus?.let { "foco ${focusLabel(it)}" + if (state.focusLocked) " fijo" else "" },
            ).joinToString(" · "),
            color = Color.White,
            fontSize = 14.sp,
            maxLines = 1,
        )
        if (warning != null) Text(warning, color = Warn, fontSize = 12.sp, maxLines = 1)
        Wheel(Panel.EV, state, actions, landscape)
    }
}

/** La exposición automática ha llegado a su límite: la foto no saldrá como se pide. */
private fun deviationText(ev: Double): String? = when {
    ev >= 0.3 -> "Saldrá clara: sobran ${decimal(ev)} EV"
    ev <= -0.3 -> "Saldrá oscura: faltan ${decimal(-ev)} EV"
    else -> null
}

private fun decimal(v: Double) = String.format(Locale.ROOT, "%.1f", v).replace('.', ',')

/** Manual: los cuatro valores y la rueda del que se está cambiando. */
@Composable
private fun ManualValues(state: CameraUiState, actions: CameraActions, landscape: Boolean) {
    val s = state.settings
    val lens = state.lens
    val exposure = if (!s.shutterAuto) s.exposureNs else state.planned?.first ?: state.readout?.exposureNs
    val iso = if (!s.isoAuto) s.iso else state.planned?.second ?: state.readout?.iso
    val maxAnalog = lens?.maxAnalogIso
    val focus = if (s.focusAuto) state.readout?.focusDiopters else s.focusDiopters
    val meter = state.meterEv
    // El valor automático en ámbar si ha llegado a su límite; el ISO, también si es ganancia digital.
    val limit = abs(state.plannedDeviationEv) >= 0.3
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Grid(Panel.entries, perRow = if (landscape) 2 else 4, height = 46) { p, m ->
            val (label, value, warn) = when (p) {
                Panel.SHUTTER -> Triple(
                    if (s.shutterAuto) "Velocidad auto" else "Velocidad",
                    exposure?.let { shutterLabel(it) } ?: "—",
                    s.shutterAuto && limit,
                )
                Panel.ISO -> Triple(
                    if (s.isoAuto) "ISO auto" else "ISO",
                    iso?.toString() ?: "—",
                    (s.isoAuto && limit) || (iso != null && maxAnalog != null && iso > maxAnalog),
                )
                Panel.FOCUS -> Triple(
                    if (s.focusAuto && !state.focusLocked) "Foco auto" else "Foco",
                    focus?.let { focusLabel(it) } ?: "—",
                    false,
                )
                // Con todo fijo no hay brillo que ajustar: cuánto se aparta de lo que mide la app.
                Panel.EV -> if (s.exposureFullyManual) {
                    Triple("Medidor", meterLabel(meter), meter != null && abs(meter) >= 1.0)
                } else {
                    Triple("Brillo", evLabel(s.evSteps, evStep(lens)), false)
                }
            }
            ValueTile(label, value, state.panel == p, m, if (warn) Warn else Color.White) { state.panel = p }
        }
        Wheel(state.panel, state, actions, landscape)
        val warning = if (s.exposureFullyManual) null else deviationText(state.plannedDeviationEv)
        if (warning != null) Text(warning, color = Warn, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 6.dp))
    }
}

private fun evStep(lens: Lens?): Double =
    lens?.chars?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toDouble() ?: (1.0 / 6)

/** Botón de volver al valor automático y rueda: en línea, o el botón encima con el móvil girado. */
@Composable
private fun WheelFrame(landscape: Boolean, button: @Composable () -> Unit, wheel: @Composable (Modifier) -> Unit) {
    if (landscape) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            button()
            wheel(Modifier.fillMaxWidth().height(50.dp))
        }
    } else {
        Row(Modifier.fillMaxWidth().height(50.dp), verticalAlignment = Alignment.CenterVertically) {
            button()
            Spacer(Modifier.width(8.dp))
            wheel(Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun Wheel(panel: Panel, state: CameraUiState, actions: CameraActions, landscape: Boolean) {
    val lens = state.lens ?: return
    val s = state.settings
    when (panel) {
        Panel.SHUTTER -> {
            val values = shutterValues(lens.exposureRange)
            val shown = if (s.shutterAuto) state.planned?.first ?: state.readout?.exposureNs else s.exposureNs
            WheelFrame(
                landscape,
                button = { Pill("Auto", selected = s.shutterAuto, color = Accent) { actions.onSettings(s.copy(shutterAuto = true)) } },
            ) { m ->
                Dial(
                    values = values,
                    current = nearestIndex(values.map { it.toDouble() }, shown?.toDouble()),
                    auto = s.shutterAuto,
                    label = { shutterLabel(it) },
                    isMajor = { isMajorShutter(it) },
                    onChange = { i -> actions.onSettings(state.settings.copy(shutterAuto = false, exposureNs = values[i])) },
                    modifier = m,
                )
            }
        }

        Panel.ISO -> {
            val maxAnalog = lens.maxAnalogIso
            val values = isoDialValues(lens.isoRange, maxAnalog)
            val shown = if (s.isoAuto) state.planned?.second ?: state.readout?.iso else s.iso
            WheelFrame(
                landscape,
                button = { Pill("Auto", selected = s.isoAuto, color = Accent) { actions.onSettings(s.copy(isoAuto = true)) } },
            ) { m ->
                Dial(
                    values = values,
                    current = nearestIndex(values.map { it.toDouble() }, shown?.toDouble()),
                    auto = s.isoAuto,
                    label = { it.toString() },
                    isMajor = { isMajorIso(it, lens.isoRange, maxAnalog) },
                    onChange = { i -> actions.onSettings(state.settings.copy(isoAuto = false, iso = values[i])) },
                    modifier = m,
                    // Por encima del máximo analógico, en ámbar: es ganancia digital.
                    colorFor = { if (maxAnalog != null && it > maxAnalog) Warn else Color.White },
                )
            }
        }

        Panel.FOCUS -> {
            val minFocus = lens.minFocusDiopters
            WheelFrame(
                landscape,
                button = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Pill("Auto", selected = s.focusAuto && !state.focusLocked, color = Accent) {
                            actions.onSettings(s.copy(focusAuto = true))
                            actions.onResetFocus()
                        }
                        if (!s.focusAuto) Pill(magnifyLabel(state.magnify), selected = state.magnify > 1, onClick = actions.onMagnify)
                    }
                },
            ) { m ->
                if (minFocus <= 0f) {
                    Box(m, contentAlignment = Alignment.Center) {
                        Text("Esta cámara tiene el foco fijo", color = Dim, fontSize = 13.sp)
                    }
                } else {
                    val current = if (s.focusAuto) (state.readout?.focusDiopters ?: 0f) else s.focusDiopters
                    Row(m, verticalAlignment = Alignment.CenterVertically) {
                        Text("∞", color = Dim, fontSize = 13.sp)
                        Slider(
                            value = current.coerceIn(0f, minFocus),
                            onValueChange = { v -> actions.onSettings(s.copy(focusAuto = false, focusDiopters = v)) },
                            valueRange = 0f..minFocus,
                            modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                        )
                        Text(focusLabel(minFocus), color = Dim, fontSize = 13.sp)
                    }
                }
            }
        }

        Panel.EV -> {
            val range = lens.chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            val step = evStep(lens)
            if (s.exposureFullyManual) {
                MeterBar(state.meterEv, Modifier.fillMaxWidth().height(28.dp))
            } else if (range == null || range.lower == range.upper) {
                Text("Esta cámara no permite ajustar el brillo", color = Dim, fontSize = 13.sp, textAlign = TextAlign.Center)
            } else {
                // Pasos de 1/3 EV cuando el paso nativo es 1/6.
                val unit = if (step < 0.3) 2 else 1
                val values = (range.lower..range.upper).filter { it % unit == 0 }
                WheelFrame(
                    landscape,
                    // El nombre es también el botón que lo devuelve a 0.
                    button = { Pill("Brillo", selected = false, color = Accent) { actions.onSettings(s.copy(evSteps = 0)) } },
                ) { m ->
                    Dial(
                        values = values,
                        current = values.indexOf(s.evSteps).coerceAtLeast(0),
                        auto = false,
                        label = { evLabel(it, step) },
                        isMajor = { abs(it * step - Math.round(it * step)) < 1e-6 },
                        onChange = { i -> actions.onSettings(state.settings.copy(evSteps = values[i])) },
                        modifier = m,
                    )
                }
            }
        }
    }
}

/** Modos de disparo: se eligen tocando o deslizando por la tira. */
@Composable
internal fun ModeStrip(state: CameraUiState, actions: CameraActions) {
    val mode by rememberUpdatedState(state.mode)
    val enabled = !state.busy()
    val onMode by rememberUpdatedState(actions.onMode)
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x8C000000))
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val step = 56.dp.toPx()
                var moved = 0f
                detectHorizontalDragGestures(onDragStart = { moved = 0f }) { change, amount ->
                    change.consume()
                    moved += amount
                    if (abs(moved) >= step) {
                        // Hacia la izquierda, el modo siguiente, como en la cámara del móvil.
                        val next = mode.ordinal + if (moved < 0) 1 else -1
                        ShootMode.entries.getOrNull(next)?.let { onMode(it) }
                        moved = 0f
                    }
                }
            },
    ) {
        for (m in ShootMode.entries) {
            val on = m == state.mode
            Box(
                Modifier
                    .height(44.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (on) Accent else Color.Transparent)
                    .clickable(enabled = enabled, role = Role.Tab) { actions.onMode(m) }
                    .semantics { selected = on }
                    .padding(horizontal = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    m.label,
                    color = if (on) OnAccent else Color.White,
                    fontSize = 14.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** Lo que está activo en el próximo disparo; tocar una etiqueta abre su opción. */
@Composable
internal fun ShotChips(chips: List<Pair<ShotOption, String>>, state: CameraUiState, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in chips.chunked(CHIPS_PER_ROW)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((option, text) in row) {
                    Row(
                        Modifier
                            .height(30.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xA6000000))
                            .clickable(role = Role.Button) {
                                state.option = option
                                state.optionTouched = true
                                state.showOptions = true
                            }
                            .padding(start = 7.dp, end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        GlyphIcon(chipGlyph(option), Accent, 17.dp)
                        Text(text, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

private fun chipGlyph(option: ShotOption): Glyph = when (option) {
    ShotOption.FRAMES, ShotOption.STEP -> Glyph.FRAMES
    ShotOption.PRIORITY -> Glyph.PRIORITY
    ShotOption.METERING -> Glyph.METER
    ShotOption.TIMER -> Glyph.TIMER
    ShotOption.DARK -> Glyph.COVERED
}

/** Botón con su nombre debajo. */
@Composable
internal fun Labeled(label: String, active: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.width(64.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        content()
        Text(label, color = if (active) Accent else Dim, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun RoundButton(glyph: Glyph, label: String, description: String, active: Boolean = false, onClick: () -> Unit) {
    Labeled(label, active) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (active) AccentContainer else Faint)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(glyph, if (active) OnAccentContainer else Color.White)
        }
    }
}

@Composable
internal fun FrontButton(state: CameraUiState, actions: CameraActions) {
    val front = state.lens?.isFront == true
    RoundButton(Glyph.FLIP, if (front) "Trasera" else "Frontal", "Cambiar a la cámara " + if (front) "trasera" else "frontal") {
        if (!state.busy()) actions.onToggleFront()
    }
}

@Composable
internal fun SettingsButton(state: CameraUiState) {
    RoundButton(Glyph.SETTINGS, "Ajustes", "Ajustes de la app") { state.showSettings = true }
}

@Composable
internal fun OptionsButton(state: CameraUiState) {
    RoundButton(Glyph.SHOT, "Disparo", "Opciones de disparo", active = state.showOptions) {
        if (!state.showOptions) {
            state.option = state.mode.options.first()
            state.optionTouched = false
        }
        state.showOptions = !state.showOptions
    }
}

@Composable
internal fun BottomRow(state: CameraUiState, actions: CameraActions) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(86.dp)
            .padding(horizontal = 12.dp),
    ) {
        Box(Modifier.align(Alignment.CenterStart)) { FrontButton(state, actions) }
        Box(Modifier.align(Alignment.Center).offset(x = (-88).dp)) { OptionsButton(state) }
        Box(Modifier.align(Alignment.Center)) { ShutterButton(state, actions) }
        // La última foto, a la derecha del disparador.
        Box(Modifier.align(Alignment.Center).offset(x = 88.dp)) { LastPhoto(state, actions) }
        Box(Modifier.align(Alignment.CenterEnd)) { SettingsButton(state) }
    }
}
