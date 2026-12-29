package com.jimenezgarciaca.rawcam.camera

import java.util.Locale
import kotlin.math.abs

/** Espera especial: disparar cuando el móvil esté quieto. */
const val TIMER_STILL = -1

/** Esperas de la rueda, en segundos, más [TIMER_STILL]. */
val TIMER_VALUES = listOf(0, 2, 10, TIMER_STILL)

fun timerLabel(t: Int): String = when (t) {
    0 -> "No"
    TIMER_STILL -> "Quieto"
    else -> "$t s"
}

/** Posiciones de la rueda de fotos: cuántas hace cada disparo y si cambia la luz entre ellas. */
enum class Frames(val kind: SeriesKind, val count: Int, val label: String) {
    ONE(SeriesKind.SINGLE, 1, "1"),
    HDR3(SeriesKind.BRACKET, 3, "HDR 3"),
    HDR5(SeriesKind.BRACKET, 5, "HDR 5"),
    HDR7(SeriesKind.BRACKET, 7, "HDR 7"),
    SAME4(SeriesKind.STACK, 4, "4 iguales"),
    SAME8(SeriesKind.STACK, 8, "8 iguales"),
    ;

    companion object {
        /** La posición que corresponde a los ajustes de la 0.5, que guardaba dos números. */
        fun fromCounts(bracket: Int, stack: Int): Frames = when {
            bracket >= 3 -> entries.firstOrNull { it.kind == SeriesKind.BRACKET && it.count == bracket } ?: HDR3
            stack >= 8 -> SAME8
            stack >= 2 -> SAME4
            else -> ONE
        }
    }
}

/** Qué va a pasar al disparar: [text] y, si la foto no va a salir como se pide, [warning]. */
data class ShotSummary(val text: String, val warning: String?)

/**
 * [deviationEv] es lo que se aparta lo automático de lo medido cuando llega a
 * su límite; [meterEv], lo que se apartan una velocidad y un ISO fijos.
 */
fun shotSummary(s: ShotSettings, frames: Frames, deviationEv: Double, meterEv: Double?): ShotSummary {
    val what = when (frames.kind) {
        SeriesKind.BRACKET -> "${frames.count} fotos con distinta luz, para HDR."
        SeriesKind.STACK -> "${frames.count} fotos iguales, para quitar ruido."
        else -> "1 foto."
    }
    val who = when {
        s.exposureFullyManual -> "Tú pones la velocidad y el ISO."
        !s.shutterAuto -> "Tú pones la velocidad; la app, el ISO."
        !s.isoAuto -> "Tú pones el ISO; la app, la velocidad."
        else -> "La app pone la velocidad y el ISO."
    }
    // Con todo fijo, apartarse un poco de lo medido suele ser a propósito.
    val ev = if (s.exposureFullyManual) meterEv ?: 0.0 else deviationEv
    val limit = if (s.exposureFullyManual) 1.0 else 0.3
    val warning = when {
        ev >= limit -> "Saldrá clara (${signedEv(ev)} EV)."
        ev <= -limit -> "Saldrá oscura (${signedEv(ev)} EV)."
        else -> null
    }
    // El aviso tiene preferencia: con los dos, la frase no cabría.
    val metering = if (warning != null || s.exposureFullyManual || s.meteringMode == MeteringMode.AVERAGE) "" else " ${s.meteringMode.summary}"
    return ShotSummary("$what $who$metering", warning)
}

private fun signedEv(ev: Double): String =
    (if (ev > 0) "+" else "−") + String.format(Locale.ROOT, "%.1f", abs(ev)).replace('.', ',')

/** Posiciones de la rueda de enfoque, en décimas de dioptría: pasos iguales de desenfoque. */
fun focusValues(minFocusDiopters: Float): List<Float> {
    if (minFocusDiopters <= 0f) return listOf(0f)
    val steps = (minFocusDiopters * 10 + 1e-3f).toInt()
    val values = (0..steps).map { it / 10f }
    return if (minFocusDiopters - values.last() > 0.01f) values + minFocusDiopters else values
}
