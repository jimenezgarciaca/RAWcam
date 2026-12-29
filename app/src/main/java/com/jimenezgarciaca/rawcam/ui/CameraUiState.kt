package com.jimenezgarciaca.rawcam.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jimenezgarciaca.rawcam.camera.Frames
import com.jimenezgarciaca.rawcam.camera.Lens
import com.jimenezgarciaca.rawcam.camera.MeteringMode
import com.jimenezgarciaca.rawcam.camera.RawStats
import com.jimenezgarciaca.rawcam.camera.Readout
import com.jimenezgarciaca.rawcam.camera.ShotSettings
import com.jimenezgarciaca.rawcam.camera.TIMER_VALUES

/** Lo que se puede cambiar con la rueda, en el orden en que aparece. */
enum class Panel(val label: String) {
    EV("Brillo"), SHUTTER("Velocidad"), ISO("ISO"), FOCUS("Foco"), FRAMES("Fotos"), TIMER("Espera")
}

enum class PeakingMode(val label: String) { OFF("No"), MANUAL("Foco manual"), ALWAYS("Siempre") }

class CameraUiState {
    var lenses by mutableStateOf<List<Lens>>(emptyList())
    var lensId by mutableStateOf<String?>(null)

    /** Último objetivo trasero elegido, para volver desde la frontal. */
    var lastBackLensId by mutableStateOf<String?>(null)

    var settings by mutableStateOf(ShotSettings())

    /** Fotos por disparo y espera antes de disparar. */
    var frames by mutableStateOf(Frames.ONE)
    var timer by mutableStateOf(0)

    /** Diferencia de luz entre las fotos del HDR, en tercios de EV (2, 3 o 6). */
    var hdrStepThirds by mutableStateOf(6)

    /** Pedir después una foto con el objetivo tapado. */
    var darkFrame by mutableStateOf(false)

    /** Histograma sobre la imagen; quitado, queda un icono para volver a ponerlo. */
    var showHistogram by mutableStateOf(true)
    var showGrid by mutableStateOf(true)
    var showLevel by mutableStateOf(true)
    var showSettings by mutableStateOf(false)
    var readout by mutableStateOf<Readout?>(null)
    var rollDegrees by mutableStateOf(0f)

    /** Falso con el móvil casi plano: el nivel no se dibuja. */
    var levelUsable by mutableStateOf(true)

    /** El valor que cambia la rueda. */
    var panel by mutableStateOf(Panel.SHUTTER)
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

    /** Foto con el objetivo tapado pendiente: se hará con el próximo disparo, con el objetivo tapado. */
    var darkPending by mutableStateOf<DarkPending?>(null)

    /** Modo nocturno: interfaz y visor en rojo atenuado. */
    var nightMode by mutableStateOf(false)

    /** Exposímetro en manual: EV de diferencia con lo medido; nulo si no está todo en manual. */
    var meterEv by mutableStateOf<Double?>(null)

    /** Disparador mantenido: enfoque y exposición bloqueados hasta soltar. */
    var halfPressed by mutableStateOf(false)

    /** Revisión tras disparar: 0 no, segundos, o [REVIEW_UNTIL_TAP]. */
    var reviewSeconds by mutableStateOf(REVIEW_DEFAULT)

    /** Revisión rápida en curso sobre el visor. */
    var quickReview by mutableStateOf<QuickReview?>(null)

    var lastThumb by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    var lastUri by mutableStateOf<android.net.Uri?>(null)

    /** Exposición e ISO del próximo disparo; nulo hasta que hay medición propia. */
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
        state.showGrid = sp.getBoolean("grid", true)
        state.showLevel = sp.getBoolean("level", true)
        state.showClipping = sp.getBoolean("clipping", true)
        state.silent = sp.getBoolean("silent", false)
        state.author = sp.getString("author", "") ?: ""
        state.saveLocation = sp.getBoolean("saveLocation", false)
        state.cropFrame = sp.getString("cropFrame", "") ?: ""
        state.nightMode = sp.getBoolean("nightMode", false)
        state.reviewSeconds = sp.getInt("reviewSeconds", REVIEW_DEFAULT).let { if (it in REVIEW_OPTIONS) it else REVIEW_DEFAULT }
        state.peakingMode = runCatching { PeakingMode.valueOf(sp.getString("peaking", null) ?: "MANUAL") }
            .getOrDefault(PeakingMode.MANUAL)
        state.showHistogram = sp.getBoolean("histogram", true)
        // La 0.6 guardaba los ajustes por modo: se recuperan los del que estaba puesto.
        val mode = sp.getString("mode", null)
        val k = if (mode != null) "$mode." else ""
        state.settings = loadSettings(k)
        state.frames = when (mode) {
            null -> sp.getString("frames", null)?.toEnum(Frames.ONE)
                ?: Frames.fromCounts(sp.getInt("bracketCount", 0), sp.getInt("stackCount", 0))
            "HDR" -> Frames.fromCounts(sp.getInt("HDR.frames", 3), 0)
            "DENOISE" -> Frames.fromCounts(0, sp.getInt("DENOISE.frames", 8))
            else -> Frames.ONE
        }
        state.timer = sp.getInt("${k}timer", 0).let { if (it in TIMER_VALUES) it else 0 }
        state.hdrStepThirds = sp.getInt(if (mode != null) "HDR.stepThirds" else "bracketStepThirds", 6)
        state.darkFrame = sp.getBoolean(if (mode != null) "${k}dark" else "darkFrame", false)
    }

    /** Ajustes de exposición; [k] es el prefijo del modo con el que los guardaba la 0.6. */
    private fun loadSettings(k: String): ShotSettings {
        val d = ShotSettings()
        return ShotSettings(
            shutterAuto = sp.getBoolean("${k}shutterAuto", d.shutterAuto),
            exposureNs = sp.getLong("${k}exposureNs", d.exposureNs),
            isoAuto = sp.getBoolean("${k}isoAuto", d.isoAuto),
            iso = sp.getInt("${k}iso", d.iso),
            evSteps = sp.getInt("${k}evSteps", d.evSteps),
            focusAuto = sp.getBoolean("${k}focusAuto", d.focusAuto),
            focusDiopters = sp.getFloat("${k}focusDiopters", d.focusDiopters),
            meteringMode = sp.getString("${k}metering", null).toEnum(MeteringMode.AVERAGE),
            autoIsoMax = sp.getInt("autoIsoMax", d.autoIsoMax),
            minShutterNs = sp.getLong("minShutterNs", d.minShutterNs),
        )
    }

    fun save(state: CameraUiState) {
        sp.edit()
            .putString("lens", state.lensId)
            .putString("lastBackLens", state.lastBackLensId)
            .putBoolean("grid", state.showGrid)
            .putBoolean("level", state.showLevel)
            .putBoolean("clipping", state.showClipping)
            .putBoolean("silent", state.silent)
            .putString("author", state.author)
            .putBoolean("saveLocation", state.saveLocation)
            .putString("cropFrame", state.cropFrame)
            .putBoolean("nightMode", state.nightMode)
            .putInt("reviewSeconds", state.reviewSeconds)
            .putInt("autoIsoMax", state.settings.autoIsoMax)
            .putLong("minShutterNs", state.settings.minShutterNs)
            .putString("peaking", state.peakingMode.name)
            .putBoolean("histogram", state.showHistogram)
            .putString("frames", state.frames.name)
            .putInt("timer", state.timer)
            .putInt("bracketStepThirds", state.hdrStepThirds)
            .putBoolean("darkFrame", state.darkFrame)
            .putString("metering", state.settings.meteringMode.name)
            .putBoolean("shutterAuto", state.settings.shutterAuto)
            .putLong("exposureNs", state.settings.exposureNs)
            .putBoolean("isoAuto", state.settings.isoAuto)
            .putInt("iso", state.settings.iso)
            .putInt("evSteps", state.settings.evSteps)
            .putBoolean("focusAuto", state.settings.focusAuto)
            .putFloat("focusDiopters", state.settings.focusDiopters)
            .remove("mode")
            .apply()
    }
}

private inline fun <reified T : Enum<T>> String?.toEnum(default: T): T =
    enumValues<T>().firstOrNull { it.name == this } ?: default

/** Foto con el objetivo tapado por hacer: exposición e ISO de la foto, dónde guardarlo y con qué objetivo. */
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
