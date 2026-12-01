package com.jimenezgarciaca.rawcam.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraCharacteristics as CC
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata as CM
import android.util.Range
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Objetivo seleccionable. Si [physicalId] no es nulo se abre la cámara lógica
 * [logicalId] y todos los streams se dirigen a ese sensor físico, para que el
 * RAW salga siempre del mismo sensor.
 */
data class Lens(
    val id: String,
    val label: String,
    val logicalId: String,
    val physicalId: String?,
    val chars: CameraCharacteristics,
    /** Características de la cámara lógica: las zonas de enfoque y medición usan su área activa. */
    val logicalChars: CameraCharacteristics,
    /** Focal equivalente en 35 mm, redondeada; nula si la cámara no la da. */
    val focalMm: Int? = null,
) {
    val isFront: Boolean get() = chars.get(CC.LENS_FACING) == CM.LENS_FACING_FRONT
    val sensorOrientation: Int get() = chars.get(CC.SENSOR_ORIENTATION) ?: 90
    val exposureRange: Range<Long>? get() = chars.get(CC.SENSOR_INFO_EXPOSURE_TIME_RANGE)
    val isoRange: Range<Int>? get() = chars.get(CC.SENSOR_INFO_SENSITIVITY_RANGE)
    val maxAnalogIso: Int? get() = chars.get(CC.SENSOR_MAX_ANALOG_SENSITIVITY)
    val minFocusDiopters: Float get() = chars.get(CC.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
    val aperture: Float? get() = chars.get(CC.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull()
    val afModes: IntArray get() = chars.get(CC.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
    val hasLensShadingMap: Boolean
        get() = CM.STATISTICS_LENS_SHADING_MAP_MODE_ON in
            (chars.get(CC.STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES) ?: IntArray(0))
}

/** Focal equivalente en 35 mm, a partir de la focal real y la diagonal del sensor. */
private fun equivalentFocal(chars: CameraCharacteristics): Double? {
    val focal = chars.get(CC.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
    val size = chars.get(CC.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
    val diagonal = hypot(size.width.toDouble(), size.height.toDouble())
    return if (diagonal > 0) focal * 43.27 / diagonal else null
}

private fun sensorArea(chars: CameraCharacteristics): Float =
    chars.get(CC.SENSOR_INFO_PHYSICAL_SIZE)?.let { it.width * it.height } ?: 0f

private fun hasRaw(chars: CameraCharacteristics): Boolean =
    CM.REQUEST_AVAILABLE_CAPABILITIES_RAW in (chars.get(CC.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0))

private fun ratioLabel(ratio: Double): String =
    if (ratio < 0.95) String.format(Locale.ROOT, "%.1fx", Math.floor(ratio * 10) / 10).replace('.', ',')
    else "${ratio.roundToInt()}x"

/**
 * Objetivos traseros (uno por sensor físico con RAW, etiquetados respecto al
 * principal) y la cámara frontal lógica.
 */
fun discoverLenses(manager: CameraManager): List<Lens> {
    val result = mutableListOf<Lens>()
    val ids = manager.cameraIdList.toList()
    val chars = ids.associateWith { manager.getCameraCharacteristics(it) }

    val backId = ids.firstOrNull { chars[it]?.get(CC.LENS_FACING) == CM.LENS_FACING_BACK }
    if (backId != null) {
        val backChars = chars.getValue(backId)
        val candidates: List<Pair<String?, CameraCharacteristics>> =
            backChars.physicalCameraIds.sorted()
                .map { it to manager.getCameraCharacteristics(it) }
                .filter { hasRaw(it.second) }
                .ifEmpty { listOf(null to backChars) }
        val main = candidates.maxByOrNull { sensorArea(it.second) }
        val mainFocal = main?.let { equivalentFocal(it.second) }
        val labelled = candidates.map { (physical, c) ->
            val eq = equivalentFocal(c)
            val ratio = if (eq != null && mainFocal != null) eq / mainFocal else 1.0
            Triple(physical, c, ratio)
        }.sortedBy { it.third }
        for ((physical, c, ratio) in labelled) {
            result += Lens(
                id = "back-${physical ?: backId}",
                label = ratioLabel(ratio),
                logicalId = backId,
                physicalId = physical,
                chars = c,
                logicalChars = backChars,
                focalMm = equivalentFocal(c)?.let { kotlin.math.round(it).toInt() },
            )
        }
    }

    val frontId = ids.firstOrNull { chars[it]?.get(CC.LENS_FACING) == CM.LENS_FACING_FRONT }
    if (frontId != null) {
        val frontChars = chars.getValue(frontId)
        result += Lens("front-$frontId", "Frontal", frontId, null, frontChars, frontChars)
    }
    return result
}
