package com.jimenezgarciaca.rawcam.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jimenezgarciaca.rawcam.camera.Lens
import com.jimenezgarciaca.rawcam.camera.MeteringMode
import com.jimenezgarciaca.rawcam.camera.ModeOptions
import com.jimenezgarciaca.rawcam.camera.RawStats
import com.jimenezgarciaca.rawcam.camera.Readout
import com.jimenezgarciaca.rawcam.camera.ShootMode
import com.jimenezgarciaca.rawcam.camera.ShotOption
import com.jimenezgarciaca.rawcam.camera.ShotSettings
import com.jimenezgarciaca.rawcam.camera.TIMER_STILL
import com.jimenezgarciaca.rawcam.camera.forMode

enum class Panel { EV, SHUTTER, ISO, FOCUS }

enum class PeakingMode(val label: String) { OFF("No"), MANUAL("Foco manual"), ALWAYS("Siempre") }

class CameraUiState {
    var lenses by mutableStateOf<List<Lens>>(emptyList())
    var lensId by mutableStateOf<String?>(null)

    /** Último objetivo trasero elegido, para volver desde la frontal. */
    var lastBackLensId by mutableStateOf<String?>(null)

    /** Modo de disparo y ajustes de exposición del modo en uso. */
    var mode by mutableStateOf(ShootMode.AUTO)
    var settings by mutableStateOf(ShotSettings())

    /** Lo que recuerda cada modo. Los ajustes del modo en uso están en [settings]. */
    var modeSettings by mutableStateOf(ShootMode.entries.associateWith { ShotSettings() })
    var modeOptions by mutableStateOf(ShootMode.entries.associateWith { it.defaults })
    val options: ModeOptions get() = modeOptions.getValue(mode)

    /** Opciones de disparo abiertas, cuál se está cambiando y si ya se ha tocado alguna. */
    var showOptions by mutableStateOf(false)
    var option by mutableStateOf(ShotOption.PRIORITY)
    var optionTouched by mutableStateOf(false)
    var showGrid by mutableStateOf(true)
    var showLevel by mutableStateOf(true)
    var showSettings by mutableStateOf(false)
    var readout by mutableStateOf<Readout?>(null)
    var rollDegrees by mutableStateOf(0f)

    /** Falso con el móvil casi plano: el nivel no se dibuja. */
    var levelUsable by mutableStateOf(true)

    /** En Manual, el valor que mueve la rueda. */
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
        if (sp.contains("mode")) loadModes(state) else migrateModes(state)
        state.settings = state.modeSettings.getValue(state.mode)
    }

    private fun loadModes(state: CameraUiState) {
        state.mode = sp.getString("mode", null).toEnum(ShootMode.AUTO)
        state.modeSettings = ShootMode.entries.associateWith { m -> loadSettings("${m.name}.").forMode(m) }
        state.modeOptions = ShootMode.entries.associateWith { m ->
            val d = m.defaults
            ModeOptions(
                frames = sp.getInt("${m.name}.frames", d.frames),
                stepThirds = sp.getInt("${m.name}.stepThirds", d.stepThirds),
                timer = sp.getInt("${m.name}.timer", d.timer),
                dark = sp.getBoolean("${m.name}.dark", d.dark),
            )
        }
    }

    /**
     * Primera vez con modos (hasta la 0.5 no los había): se arranca en el que
     * corresponde a lo que estaba puesto, con sus valores.
     */
    private fun migrateModes(state: CameraUiState) {
        val old = loadSettings("")
        val bracket = sp.getInt("bracketCount", 0)
        val stack = sp.getInt("stackCount", 0)
        state.mode = when {
            !old.shutterAuto || !old.isoAuto || !old.focusAuto -> ShootMode.MANUAL
            bracket in listOf(3, 5, 7) -> ShootMode.HDR
            stack >= 4 -> ShootMode.DENOISE
            else -> ShootMode.AUTO
        }
        state.modeSettings = ShootMode.entries.associateWith { m ->
            val base = ShotSettings(autoIsoMax = old.autoIsoMax, minShutterNs = old.minShutterNs)
            (if (m == state.mode || m == ShootMode.MANUAL) old else base).forMode(m)
        }
        val timer = sp.getInt("timer", 0).let { if (it in listOf(2, 10, TIMER_STILL)) it else 0 }
        state.modeOptions = ShootMode.entries.associateWith { m ->
            val d = m.defaults
            if (m != state.mode) {
                d
            } else {
                d.copy(
                    frames = when (m) {
                        ShootMode.HDR -> bracket
                        ShootMode.DENOISE -> if (stack >= 8) 8 else 4
                        else -> d.frames
                    },
                    stepThirds = if (m == ShootMode.HDR) sp.getInt("bracketStepThirds", 3) else d.stepThirds,
                    timer = timer,
                    dark = ShotOption.DARK in m.options && sp.getBoolean("darkFrame", false),
                )
            }
        }
    }

    /** Ajustes de exposición guardados con el prefijo del modo; vacío, los de antes de los modos. */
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
            minIso = sp.getBoolean("${k}minIso", d.minIso),
            // Comunes a todos los modos.
            autoIsoMax = sp.getInt("autoIsoMax", d.autoIsoMax),
            minShutterNs = sp.getLong("minShutterNs", d.minShutterNs),
        )
    }

    fun save(state: CameraUiState) {
        val e = sp.edit()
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
            .putString("mode", state.mode.name)
        for (m in ShootMode.entries) {
            val s = if (m == state.mode) state.settings else state.modeSettings.getValue(m)
            val o = state.modeOptions.getValue(m)
            val k = "${m.name}."
            e.putString("${k}metering", s.meteringMode.name)
                .putBoolean("${k}minIso", s.minIso)
                .putBoolean("${k}shutterAuto", s.shutterAuto)
                .putLong("${k}exposureNs", s.exposureNs)
                .putBoolean("${k}isoAuto", s.isoAuto)
                .putInt("${k}iso", s.iso)
                .putInt("${k}evSteps", s.evSteps)
                .putBoolean("${k}focusAuto", s.focusAuto)
                .putFloat("${k}focusDiopters", s.focusDiopters)
                .putInt("${k}frames", o.frames)
                .putInt("${k}stepThirds", o.stepThirds)
                .putInt("${k}timer", o.timer)
                .putBoolean("${k}dark", o.dark)
        }
        e.apply()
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
