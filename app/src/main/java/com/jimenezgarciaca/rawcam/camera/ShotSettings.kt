package com.jimenezgarciaca.rawcam.camera

import android.util.Range
import java.util.Locale
import kotlin.math.roundToLong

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
    val meteringMode: MeteringMode = MeteringMode.AVERAGE,
    /** ISO máximo que usa lo automático: 0 es el máximo analógico; -1, sin límite. */
    val autoIsoMax: Int = 0,
    /** Velocidad más lenta antes de subir el ISO en automático. */
    val minShutterNs: Long = 16_666_666L,
    /** Exposición bloqueada (AE-L): la medición deja de actualizarse. */
    val aeLocked: Boolean = false,
) {
    val exposureFullyAuto: Boolean get() = shutterAuto && isoAuto
    val exposureFullyManual: Boolean get() = !shutterAuto && !isoAuto
}

/** Cómo se mide la exposición automática sobre el RAW. */
enum class MeteringMode(val label: String, val help: String) {
    /** Media de toda la imagen. */
    AVERAGE(
        "Media",
        "Promedia toda la imagen. Va bien con luz pareja; con mucho cielo o un fondo claro, el sujeto sale oscuro.",
    ),

    /** Media con más peso en el centro. */
    CENTER(
        "Centro",
        "Promedia la imagen dando más peso al centro y poco a los bordes. Para retratos y sujetos centrados.",
    ),

    /** Zona pequeña alrededor del punto de enfoque (el centro si no se ha elegido). */
    SPOT(
        "Puntual",
        "Mide solo una zona pequeña alrededor del punto de enfoque: tócalo en el visor para moverlo. Para contraluces o un sujeto con un fondo muy distinto.",
    ),

    /** Lleva las luces cerca de la saturación: un ETTR continuo. */
    HIGHLIGHTS(
        "Luces",
        "Expone para que lo más brillante quede a 0,5 EV de quemarse: aprovecha al máximo el RAW. Con luces fuertes en la escena, el resto sale oscuro y se levanta en darktable.",
    ),
}

/** Última exposición medida por el AE. */
data class Metering(val exposureNs: Long, val iso: Int)

/** Valores aplicados por la cámara según el último resultado del preview. */
data class Readout(
    val exposureNs: Long?,
    val iso: Int?,
    val focusDiopters: Float?,
    val frameDurationNs: Long?,
    val afState: Int?,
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

private val SHUTTER_MAJOR_DENOMINATORS = setOf(8000, 4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8, 4, 2)
private val SHUTTER_MAJOR_SECONDS = setOf(1.0, 2.0, 4.0, 8.0, 16.0)

/** Pasos completos de velocidad, los que llevan número en la rueda. */
fun isMajorShutter(ns: Long): Boolean {
    val s = ns / 1e9
    return if (s < 0.9) Math.round(1.0 / s).toInt() in SHUTTER_MAJOR_DENOMINATORS
    else SHUTTER_MAJOR_SECONDS.any { kotlin.math.abs(it - s) < 0.05 }
}

/** ISO de la rueda: tercios de paso, más el mínimo y el máximo analógico del sensor. */
fun isoDialValues(range: Range<Int>?, maxAnalog: Int?): List<Int> =
    (isoValues(range) + listOfNotNull(maxAnalog)).filter { range == null || it in range.lower..range.upper }
        .distinct().sorted()

/** ISO con número en la rueda: el mínimo, pasos completos, el máximo analógico y pasos digitales. */
fun isMajorIso(iso: Int, range: Range<Int>?, maxAnalog: Int?): Boolean =
    iso == range?.lower || iso == maxAnalog || iso in setOf(50, 100, 200, 400, 1600, 3200, 6400)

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
