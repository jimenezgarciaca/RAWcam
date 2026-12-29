package com.jimenezgarciaca.rawcam.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jimenezgarciaca.rawcam.camera.MeteringMode
import kotlin.math.abs

/** Fila de ajustes: título, opciones (desplazables si no caben) y, si se acaba de tocar, qué hace. */
@Composable
private fun ChoiceRow(title: String, help: String?, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = Color.White, fontSize = 15.sp)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) { content() }
        Help(help)
    }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, help: String?, onChange: (Boolean) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
            Switch(checked = checked, onCheckedChange = onChange)
        }
        Help(help)
    }
}

@Composable
private fun Help(text: String?) {
    if (text != null) Text(text, color = Accent, fontSize = 12.sp, lineHeight = 16.sp)
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
}

/** Ajustes que no cambian de una foto a otra. Lo del próximo disparo está en la rueda. */
@Composable
internal fun SettingsSheet(state: CameraUiState, actions: CameraActions) {
    val s = state.settings
    val analog = state.lens?.maxAnalogIso
    // Solo se explica el ajuste que se acaba de tocar.
    var touched by remember { mutableStateOf("") }
    fun help(key: String, text: String): String? = if (touched == key) text else null
    // "Atrás" cierra los ajustes y vuelve al visor en lugar de salir de la app.
    BackHandler { state.showSettings = false }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .pointerInput(Unit) { detectTapGestures { state.showSettings = false } },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .pointerInput(Unit) { detectTapGestures { } }
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 32.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Ajustes", color = MaterialTheme.colorScheme.onSurface, fontSize = 22.sp, modifier = Modifier.weight(1f))
                Text(
                    "Cerrar",
                    color = Accent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(role = Role.Button) { state.showSettings = false }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }

            SectionTitle("Cuando la app elige velocidad e ISO")
            ChoiceRow("Dónde mide la luz", help("metering", s.meteringMode.help)) {
                for (m in MeteringMode.entries) {
                    Pill(m.label, selected = s.meteringMode == m) {
                        touched = "metering"
                        actions.onSettings(state.settings.copy(meteringMode = m))
                    }
                }
            }
            ChoiceRow("ISO máximo en automático", help("iso", "La app no pasa de aquí. Por encima de ${analog ?: 666} no se gana detalle: es como aclarar la foto en darktable.")) {
                val options = listOf(0 to (analog?.toString() ?: "Normal"), 1600 to "1600", 3200 to "3200", -1 to "Sin límite")
                for ((v, label) in options) {
                    Pill(label, selected = s.autoIsoMax == v) {
                        touched = "iso"
                        actions.onSettings(state.settings.copy(autoIsoMax = v))
                    }
                }
            }
            ChoiceRow("Velocidad más lenta antes de subir el ISO", help("speed", "Si las fotos salen movidas, elige una más rápida.")) {
                for (d in listOf(30, 60, 125, 250)) {
                    val ns = 1_000_000_000L / d
                    Pill("1/$d", selected = abs(s.minShutterNs - ns) < ns / 20) {
                        touched = "speed"
                        actions.onSettings(state.settings.copy(minShutterNs = ns))
                    }
                }
            }

            SectionTitle("Al disparar")
            ChoiceRow("Diferencia de luz entre las fotos del HDR", help("step", "Solo se usa con Fotos en HDR. Cuanta más diferencia, más contraste abarca.")) {
                for ((thirds, label) in listOf(2 to "0,7 EV", 3 to "1 EV", 6 to "2 EV")) {
                    Pill(label, selected = state.hdrStepThirds == thirds) {
                        touched = "step"
                        actions.onHdrStep(thirds)
                    }
                }
            }
            SwitchRow(
                "Pedir después una foto con el objetivo tapado",
                state.darkFrame,
                help("dark", "Sirve para quitar en el ordenador los puntos brillantes de las fotos largas."),
            ) { touched = "dark"; actions.onDarkFrame(it) }
            ChoiceRow("Ver la foto al disparar", help("review", "La foto ocupa el visor ese tiempo, con lo quemado parpadeando en rojo.")) {
                for (v in REVIEW_OPTIONS) {
                    val label = when (v) {
                        0 -> "No"
                        REVIEW_UNTIL_TAP -> "Hasta tocar"
                        else -> "$v s"
                    }
                    Pill(label, selected = state.reviewSeconds == v) {
                        touched = "review"
                        actions.onReviewSeconds(v)
                    }
                }
            }
            SwitchRow("Sin sonido al disparar", state.silent, null, actions.onSilent)

            SectionTitle("Datos de la foto")
            SwitchRow(
                "Guardar el lugar de la foto",
                state.saveLocation,
                help("place", "Va dentro de la foto: quien la reciba sabrá dónde se hizo."),
            ) { touched = "place"; actions.onSaveLocation(it) }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Autor, guardado dentro de cada foto", color = Color.White, fontSize = 15.sp)
                OutlinedTextField(
                    value = state.author,
                    onValueChange = actions.onAuthor,
                    singleLine = true,
                    placeholder = { Text("Sin autor", color = Dim) },
                    textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            SectionTitle("En el visor")
            ChoiceRow("Guía de recorte", help("crop", "Solo dibuja el marco: la foto se guarda entera.")) {
                for (f in listOf("", "3:2", "1:1", "16:9")) {
                    Pill(if (f.isEmpty()) "No" else f, selected = state.cropFrame == f) {
                        touched = "crop"
                        actions.onCropFrame(f)
                    }
                }
            }
            SwitchRow("Rejilla", state.showGrid, null, actions.onGrid)
            SwitchRow("Nivel de horizonte", state.showLevel, null, actions.onLevel)
            SwitchRow(
                "Parpadeo rojo en lo quemado",
                state.showClipping,
                help("clip", "Marca lo que se perderá en la foto por exceso de luz."),
            ) { touched = "clip"; actions.onClipping(it) }
            ChoiceRow("Borde verde en lo enfocado", help("peaking", "Marca lo nítido. Con Foco manual, solo cuando enfocas tú.")) {
                for (m in PeakingMode.entries) {
                    Pill(m.label, selected = state.peakingMode == m) {
                        touched = "peaking"
                        actions.onPeaking(m)
                    }
                }
            }
            SwitchRow(
                "Pantalla roja para la noche",
                state.nightMode,
                help("night", "Pantalla roja y con poco brillo, para no deslumbrarte. No cambia la foto."),
            ) { touched = "night"; actions.onNightMode(it) }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Informe técnico de la cámara", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Pill("Abrir", selected = false) {
                    state.showSettings = false
                    actions.onDiagnostics()
                }
            }
        }
    }
}
