package com.jimenezgarciaca.rawcam.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jimenezgarciaca.rawcam.camera.Lens
import com.jimenezgarciaca.rawcam.camera.Readout
import com.jimenezgarciaca.rawcam.camera.ShotSettings

enum class Panel { EV, SHUTTER, ISO, FOCUS }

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

    /** Destello breve del visor al disparar. */
    var flash by mutableStateOf(false)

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
        val d = ShotSettings()
        state.settings = ShotSettings(
            shutterAuto = sp.getBoolean("shutterAuto", d.shutterAuto),
            exposureNs = sp.getLong("exposureNs", d.exposureNs),
            isoAuto = sp.getBoolean("isoAuto", d.isoAuto),
            iso = sp.getInt("iso", d.iso),
            evSteps = sp.getInt("evSteps", d.evSteps),
            focusAuto = sp.getBoolean("focusAuto", d.focusAuto),
            focusDiopters = sp.getFloat("focusDiopters", d.focusDiopters),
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
