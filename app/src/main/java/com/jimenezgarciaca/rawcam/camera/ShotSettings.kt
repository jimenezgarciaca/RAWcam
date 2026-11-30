package com.jimenezgarciaca.rawcam.camera

import android.hardware.camera2.CameraMetadata as CM
import android.util.Range
import java.util.Locale
import kotlin.math.roundToLong

enum class OutputFormat(val label: String, val raw: Boolean, val jpeg: Boolean) {
    DNG("DNG", true, false),
    DNG_JPEG("DNG+JPEG", true, true),
    JPEG("JPEG", false, true),
}

/**
 * Ajustes de disparo. Cada parámetro puede estar en automático por separado.
 * Con exposición parcialmente manual, el valor automático se calcula a partir
 * de la última medición del AE (ver [Metering]).
 */
data class ShotSettings(
    val shutterAuto: Boolean = true,
    val exposureNs: Long = 8_000_000L,
    val isoAuto: Boolean = true,
    val iso: Int = 100,
    val evSteps: Int = 0,
    val focusAuto: Boolean = true,
    val focusDiopters: Float = 0f,
    val awbMode: Int = CM.CONTROL_AWB_MODE_AUTO,
) {
    val exposureFullyAuto: Boolean get() = shutterAuto && isoAuto
    val exposureFullyManual: Boolean get() = !shutterAuto && !isoAuto
}

/** Última exposición medida por el AE. */
data class Metering(val exposureNs: Long, val iso: Int)

/** Valores aplicados por la cámara según el último resultado del preview. */
data class Readout(
    val exposureNs: Long?,
    val iso: Int?,
    val focusDiopters: Float?,
    val frameDurationNs: Long?,
)

private val SHUTTER_SECONDS: List<Double> = listOf(
    8000, 6400, 5000, 4000, 3200, 2500, 2000, 1600, 1250, 1000, 800, 640, 500, 400, 320, 250,
    200, 160, 125, 100, 80, 60, 50, 40, 30, 25, 20, 15, 13, 10, 8, 6, 5, 4, 3,
).map { 1.0 / it } + listOf(0.4, 0.5, 0.6, 0.8, 1.0, 1.3, 1.6, 2.0, 2.5, 3.2, 4.0, 5.0, 6.0, 8.0, 10.0, 13.0, 15.0, 16.0)

private val ISO_STOPS = listOf(
    25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250,
    1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000,
)

fun shutterValues(range: Range<Long>?): List<Long> =
    SHUTTER_SECONDS.map { (it * 1e9).roundToLong() }
        .filter { range == null || (it >= range.lower && it <= range.upper) }

fun isoValues(range: Range<Int>?): List<Int> {
    if (range == null) return ISO_STOPS
    val inside = ISO_STOPS.filter { it >= range.lower && it <= range.upper }
    return (listOf(range.lower) + inside).distinct()
}

fun shutterLabel(ns: Long): String {
    val s = ns / 1e9
    return if (s >= 0.3) {
        val text = if (s >= 10 || s == Math.floor(s)) String.format(Locale.ROOT, "%.0f", s)
        else String.format(Locale.ROOT, "%.1f", s)
        text.replace('.', ',') + " s"
    } else {
        "1/${Math.round(1.0 / s)}"
    }
}

fun focusLabel(diopters: Float): String =
    if (diopters <= 0.01f) "∞"
    else {
        val m = 1f / diopters
        if (m < 1f) "${Math.round(m * 100)} cm"
        else String.format(Locale.ROOT, "%.1f m", m).replace('.', ',')
    }

fun evLabel(steps: Int, stepEv: Double): String {
    val ev = steps * stepEv
    if (kotlin.math.abs(ev) < 1e-6) return "0"
    return (if (ev > 0) "+" else "") + String.format(Locale.ROOT, "%.1f", ev).replace('.', ',')
}

fun awbLabel(mode: Int): String = when (mode) {
    CM.CONTROL_AWB_MODE_AUTO -> "auto"
    CM.CONTROL_AWB_MODE_INCANDESCENT -> "incandescente"
    CM.CONTROL_AWB_MODE_FLUORESCENT -> "fluorescente"
    CM.CONTROL_AWB_MODE_WARM_FLUORESCENT -> "fluor. cálido"
    CM.CONTROL_AWB_MODE_DAYLIGHT -> "luz de día"
    CM.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT -> "nublado"
    CM.CONTROL_AWB_MODE_TWILIGHT -> "crepúsculo"
    CM.CONTROL_AWB_MODE_SHADE -> "sombra"
    CM.CONTROL_AWB_MODE_OFF -> "fijo"
    else -> "modo $mode"
}
