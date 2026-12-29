package com.jimenezgarciaca.rawcam.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jimenezgarciaca.rawcam.camera.Lens
import com.jimenezgarciaca.rawcam.camera.MeteringMode
import com.jimenezgarciaca.rawcam.camera.RawStats
import com.jimenezgarciaca.rawcam.camera.Readout
import com.jimenezgarciaca.rawcam.camera.ShotSettings

enum class Panel { EV, SHUTTER, ISO, FOCUS }

enum class PeakingMode(val label: String) { OFF("No"), MANUAL("Foco manual"), ALWAYS("Siempre") }

class CameraUiState {
    var lenses by mutableStateOf<List<Lens>>(emptyList())
    var lensId by mutableStateOf<String?>(null)

    /** Último objetivo trasero elegido, para volver desde la frontal. */
    var lastBackLensId by mutableStateOf<String?>(null)
    var settings by mutableStateOf(ShotSettings())
    var timerSeconds by mutableStateOf(0)
    var showGrid by mutableStateOf(true)
    var showLevel by mutableStateOf(true)
    var showSettings by mutableStateOf(false)
    var readout by mutableStateOf<Readout?>(null)
    var rollDegrees by mutableStateOf(0f)

    /** Falso con el móvil casi plano: el nivel no se dibuja. */
    var levelUsable by mutableStateOf(true)
    var panel by mutableStateOf<Panel?>(null)
    var countdown by mutableStateOf(0)
    var busyMessage by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var hasPermission by mutableStateOf(false)

    /**
     * Punto de enfoque en coordenadas 0-1 del visor. Nulo con enfoque manual o
     * en cámaras sin zona de enfoque.
     */
    var focusPoint by mutableStateOf<Pair<Float, Float>?>(null)

    /** Enfoque fijado en el punto (mantener pulsado). */
    var focusLocked by mutableStateOf(false)

    /** Giro de la pantalla en grados (0, 90, 180, 270). */
    var displayRotation by mutableStateOf(0)

    /** Destello breve del visor al disparar. */
    var flash by mutableStateOf(false)

    /** Último análisis del RAW del preview. */
    var stats by mutableStateOf<RawStats?>(null)
    var peakingMode by mutableStateOf(PeakingMode.MANUAL)
    var showClipping by mutableStateOf(true)

    /** Sin sonido de obturador. */
    var silent by mutableStateOf(false)

    /** Horquillado: 0 (desactivado), 3, 5 o 7 tomas. */
    var bracketCount by mutableStateOf(0)

    /** Paso del horquillado en tercios de EV (2, 3 o 6). */
    var bracketStepThirds by mutableStateOf(3)

    /** Autor para los metadatos (XMP); vacío si no se quiere. */
    var author by mutableStateOf("")

    /** Guardar la ubicación en el DNG. */
    var saveLocation by mutableStateOf(false)

    /** Lupa del visor: 1 (sin ampliar), 5 o 10, y su centro en coordenadas del visor tal como se ve. */
    var magnify by mutableStateOf(1)
    var magnifyCenter by mutableStateOf(0.5f to 0.5f)

    /** La lupa recorta en el sensor (detalle real) o solo amplía la imagen del visor. */
    var magnifySensor by mutableStateOf(false)

    /** Marco de recorte sobre el visor: "" (ninguno), "3:2", "1:1" o "16:9". */
    var cropFrame by mutableStateOf("")

    /** Ráfaga de tomas iguales para apilar: 0 (desactivada), 4 u 8. */
    var stackCount by mutableStateOf(0)

    /** Pedir un dark frame tras cada disparo. */
    var darkFrame by mutableStateOf(false)

    /** Dark frame pendiente: se hará con el próximo disparo, con el objetivo tapado. */
    var darkPending by mutableStateOf<DarkPending?>(null)

    /** Modo nocturno: interfaz y visor en rojo atenuado. */
    var nightMode by mutableStateOf(false)

    /** Exposímetro en manual: EV de diferencia con lo medido; nulo si no está todo en manual. */
    var meterEv by mutableStateOf<Double?>(null)

    /** Disparador mantenido: enfoque y exposición bloqueados hasta soltar. */
    var halfPressed by mutableStateOf(false)

    /** Miniatura y dirección de la última foto (en una serie, la toma base). */
    /** Revisión tras disparar: 0 no, segundos, o [REVIEW_UNTIL_TAP]. */
    var reviewSeconds by mutableStateOf(REVIEW_DEFAULT)

    /** Revisión rápida en curso sobre el visor. */
    var quickReview by mutableStateOf<QuickReview?>(null)

    var lastThumb by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    var lastUri by mutableStateOf<android.net.Uri?>(null)

    /** Exposición e ISO del próximo disparo cuando la exposición no es totalmente automática. */
    var planned by mutableStateOf<Pair<Long, Int>?>(null)

    /** Desviación en EV cuando el parámetro automático llega a su límite. */
    var plannedDeviationEv by mutableStateOf(0.0)

    val lens: Lens? get() = lenses.firstOrNull { it.id == lensId }
}

/** Ajustes que se conservan entre sesiones. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("rawcam", Context.MODE_PRIVATE)

    fun load(state: CameraUiState) {
        state.lensId = sp.getString("lens", null)
        state.lastBackLensId = sp.getString("lastBackLens", null)
        state.timerSeconds = sp.getInt("timer", 0)
        state.showGrid = sp.getBoolean("grid", true)
        state.showLevel = sp.getBoolean("level", true)
        state.showClipping = sp.getBoolean("clipping", true)
        state.silent = sp.getBoolean("silent", false)
        state.bracketCount = sp.getInt("bracketCount", 0)
        state.bracketStepThirds = sp.getInt("bracketStepThirds", 3)
        state.author = sp.getString("author", "") ?: ""
        state.saveLocation = sp.getBoolean("saveLocation", false)
        state.cropFrame = sp.getString("cropFrame", "") ?: ""
        // La ráfaga de 16 se retiró: 8 tomas bastan para apilar.
        state.stackCount = sp.getInt("stackCount", 0).coerceAtMost(8)
        state.darkFrame = sp.getBoolean("darkFrame", false)
        state.nightMode = sp.getBoolean("nightMode", false)
        state.reviewSeconds = sp.getInt("reviewSeconds", REVIEW_DEFAULT).let { if (it in REVIEW_OPTIONS) it else REVIEW_DEFAULT }
        state.peakingMode = runCatching { PeakingMode.valueOf(sp.getString("peaking", null) ?: "MANUAL") }
            .getOrDefault(PeakingMode.MANUAL)
        val d = ShotSettings()
        state.settings = ShotSettings(
            shutterAuto = sp.getBoolean("shutterAuto", d.shutterAuto),
            exposureNs = sp.getLong("exposureNs", d.exposureNs),
            isoAuto = sp.getBoolean("isoAuto", d.isoAuto),
            iso = sp.getInt("iso", d.iso),
            evSteps = sp.getInt("evSteps", d.evSteps),
            focusAuto = sp.getBoolean("focusAuto", d.focusAuto),
            focusDiopters = sp.getFloat("focusDiopters", d.focusDiopters),
            meteringMode = runCatching { MeteringMode.valueOf(sp.getString("metering", null) ?: "AVERAGE") }
                .getOrDefault(MeteringMode.AVERAGE),
            autoIsoMax = sp.getInt("autoIsoMax", d.autoIsoMax),
            minShutterNs = sp.getLong("minShutterNs", d.minShutterNs),
        )
    }

    fun save(state: CameraUiState) {
        val s = state.settings
        sp.edit()
            .putString("lens", state.lensId)
            .putString("lastBackLens", state.lastBackLensId)
            .putInt("timer", state.timerSeconds)
            .putBoolean("grid", state.showGrid)
            .putBoolean("level", state.showLevel)
            .putBoolean("clipping", state.showClipping)
            .putBoolean("silent", state.silent)
            .putInt("bracketCount", state.bracketCount)
            .putInt("bracketStepThirds", state.bracketStepThirds)
            .putString("author", state.author)
            .putBoolean("saveLocation", state.saveLocation)
            .putString("cropFrame", state.cropFrame)
            .putInt("stackCount", state.stackCount)
            .putBoolean("darkFrame", state.darkFrame)
            .putBoolean("nightMode", state.nightMode)
            .putInt("reviewSeconds", state.reviewSeconds)
            .putString("metering", s.meteringMode.name)
            .putInt("autoIsoMax", s.autoIsoMax)
            .putLong("minShutterNs", s.minShutterNs)
            .putString("peaking", state.peakingMode.name)
            .putBoolean("shutterAuto", s.shutterAuto)
            .putLong("exposureNs", s.exposureNs)
            .putBoolean("isoAuto", s.isoAuto)
            .putInt("iso", s.iso)
            .putInt("evSteps", s.evSteps)
            .putBoolean("focusAuto", s.focusAuto)
            .putFloat("focusDiopters", s.focusDiopters)
            .apply()
    }
}

/** Dark frame por hacer: exposición e ISO de la foto, dónde guardarlo y con qué objetivo. */
data class DarkPending(
    val exposureNs: Long,
    val iso: Int,
    val folder: String?,
    val baseName: String,
    val lensId: String?,
)

/** Revisión tras disparar hasta que se toque la pantalla. */
const val REVIEW_UNTIL_TAP = -1

/** Duraciones de la revisión tras disparar, en segundos (0: desactivada). */
val REVIEW_OPTIONS = listOf(0, 2, 4, 8, REVIEW_UNTIL_TAP)
const val REVIEW_DEFAULT = 4

/**
 * Revisión rápida de la última toma o serie: la imagen del visor al
 * disparar hasta que el DNG está revelado, y después la foto con sus datos.
 */
class QuickReview(
    val uris: List<android.net.Uri>,
    val snapshot: androidx.compose.ui.graphics.ImageBitmap?,
    val isSeries: Boolean,
    /** Duración en segundos, o [REVIEW_UNTIL_TAP]. */
    val seconds: Int,
) {
    var photo by mutableStateOf<com.jimenezgarciaca.rawcam.review.LoadedPhoto?>(null)
    var failed by mutableStateOf(false)
}
