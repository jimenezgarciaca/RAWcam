package com.jimenezgarciaca.rawcam.diag

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraCharacteristics as CC
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata as CM
import android.hardware.camera2.params.StreamConfigurationMap
import android.util.Size
import java.util.Locale

/**
 * Cámara sobre la que se ejecutan las pruebas. Si [physicalId] no es nulo,
 * se abre la cámara lógica [logicalId] y los streams se dirigen al sensor físico.
 */
data class CameraTarget(
    val logicalId: String,
    val physicalId: String?,
    val facing: Int?,
) {
    val characteristicsId: String get() = physicalId ?: logicalId

    val label: String
        get() {
            val side = when (facing) {
                CM.LENS_FACING_BACK -> "trasera"
                CM.LENS_FACING_FRONT -> "frontal"
                CM.LENS_FACING_EXTERNAL -> "externa"
                else -> "?"
            }
            return if (physicalId == null) "Cámara $logicalId ($side)"
            else "Física $physicalId de la lógica $logicalId ($side)"
        }
}

fun listTargets(manager: CameraManager): List<CameraTarget> {
    val result = mutableListOf<CameraTarget>()
    for (id in manager.cameraIdList) {
        val chars = manager.getCameraCharacteristics(id)
        val facing = chars.get(CC.LENS_FACING)
        result += CameraTarget(id, null, facing)
        val caps = chars.get(CC.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        if (CM.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in caps) {
            for (phys in chars.physicalCameraIds.sorted()) {
                val pf = runCatching { manager.getCameraCharacteristics(phys).get(CC.LENS_FACING) }
                    .getOrNull() ?: facing
                result += CameraTarget(id, phys, pf)
            }
        }
    }
    return result
}

fun hardwareLevelName(level: Int?): String = when (level) {
    CM.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
    CM.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
    CM.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
    CM.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
    CM.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
    null -> "no informado"
    else -> "desconocido ($level)"
}

private fun capabilityName(cap: Int): String = when (cap) {
    CM.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE -> "BACKWARD_COMPATIBLE"
    CM.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR -> "MANUAL_SENSOR"
    CM.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING -> "MANUAL_POST_PROCESSING"
    CM.REQUEST_AVAILABLE_CAPABILITIES_RAW -> "RAW"
    CM.REQUEST_AVAILABLE_CAPABILITIES_PRIVATE_REPROCESSING -> "PRIVATE_REPROCESSING"
    CM.REQUEST_AVAILABLE_CAPABILITIES_READ_SENSOR_SETTINGS -> "READ_SENSOR_SETTINGS"
    CM.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE -> "BURST_CAPTURE"
    CM.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING -> "YUV_REPROCESSING"
    CM.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT -> "DEPTH_OUTPUT"
    CM.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO -> "CONSTRAINED_HIGH_SPEED_VIDEO"
    CM.REQUEST_AVAILABLE_CAPABILITIES_MOTION_TRACKING -> "MOTION_TRACKING"
    CM.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA -> "LOGICAL_MULTI_CAMERA"
    CM.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME -> "MONOCHROME"
    CM.REQUEST_AVAILABLE_CAPABILITIES_SECURE_IMAGE_DATA -> "SECURE_IMAGE_DATA"
    CM.REQUEST_AVAILABLE_CAPABILITIES_SYSTEM_CAMERA -> "SYSTEM_CAMERA"
    CM.REQUEST_AVAILABLE_CAPABILITIES_OFFLINE_PROCESSING -> "OFFLINE_PROCESSING"
    CM.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR -> "ULTRA_HIGH_RESOLUTION_SENSOR"
    CM.REQUEST_AVAILABLE_CAPABILITIES_REMOSAIC_REPROCESSING -> "REMOSAIC_REPROCESSING"
    CM.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT -> "DYNAMIC_RANGE_TEN_BIT"
    CM.REQUEST_AVAILABLE_CAPABILITIES_STREAM_USE_CASE -> "STREAM_USE_CASE"
    else -> "otra ($cap)"
}

private fun tonemapModeName(mode: Int): String = when (mode) {
    CM.TONEMAP_MODE_CONTRAST_CURVE -> "CONTRAST_CURVE"
    CM.TONEMAP_MODE_FAST -> "FAST"
    CM.TONEMAP_MODE_HIGH_QUALITY -> "HIGH_QUALITY"
    CM.TONEMAP_MODE_GAMMA_VALUE -> "GAMMA_VALUE"
    CM.TONEMAP_MODE_PRESET_CURVE -> "PRESET_CURVE"
    else -> "otro ($mode)"
}

private fun cfaName(cfa: Int?): String = when (cfa) {
    CM.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> "RGGB"
    CM.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> "GRBG"
    CM.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> "GBRG"
    CM.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> "BGGR"
    CM.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGB -> "RGB"
    CM.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_MONO -> "MONO"
    CM.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_NIR -> "NIR"
    null -> "no informado"
    else -> "desconocido ($cfa)"
}

private fun focusCalibrationName(v: Int?): String = when (v) {
    CM.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED -> "UNCALIBRATED"
    CM.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_APPROXIMATE -> "APPROXIMATE"
    CM.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_CALIBRATED -> "CALIBRATED"
    null -> "no informado"
    else -> "desconocido ($v)"
}

fun formatName(format: Int): String = when (format) {
    ImageFormat.RAW_SENSOR -> "RAW_SENSOR"
    ImageFormat.RAW10 -> "RAW10"
    ImageFormat.RAW12 -> "RAW12"
    ImageFormat.RAW_PRIVATE -> "RAW_PRIVATE"
    ImageFormat.YUV_420_888 -> "YUV_420_888"
    ImageFormat.JPEG -> "JPEG"
    ImageFormat.PRIVATE -> "PRIVATE"
    ImageFormat.DEPTH16 -> "DEPTH16"
    ImageFormat.Y8 -> "Y8"
    ImageFormat.HEIC -> "HEIC"
    else -> "0x${Integer.toHexString(format)}"
}

fun largestSize(map: StreamConfigurationMap?, format: Int): Size? =
    map?.getOutputSizes(format)?.maxByOrNull { it.area() }

/** Tamaño más cercano (en área) al pedido entre los disponibles para el formato. */
fun closestSize(map: StreamConfigurationMap?, format: Int, wanted: Size): Size? =
    map?.getOutputSizes(format)?.minByOrNull { kotlin.math.abs(it.area() - wanted.area()) }

private fun formatSizesWithTiming(map: StreamConfigurationMap, format: Int): List<String> {
    val sizes = map.getOutputSizes(format) ?: return listOf("${formatName(format)}: no disponible")
    return sizes.sortedByDescending { it.area() }.map { size ->
        val minFrame = map.getOutputMinFrameDuration(format, size)
        val stall = map.getOutputStallDuration(format, size)
        val fps = if (minFrame > 0) String.format(Locale.ROOT, "%.1f", 1e9 / minFrame) else "?"
        "${formatName(format)} ${formatSize(size)}: frame mínimo ${formatMs(minFrame)} (máx. $fps fps), bloqueo ${formatMs(stall)}"
    }
}

/** Informe de características de una cámara, sin abrirla. */
fun describeCamera(manager: CameraManager, target: CameraTarget): Section {
    val c: CameraCharacteristics = manager.getCameraCharacteristics(target.characteristicsId)
    val lines = mutableListOf<String>()

    lines += "Nivel de hardware: ${hardwareLevelName(c.get(CC.INFO_SUPPORTED_HARDWARE_LEVEL))}"
    if (target.physicalId != null) {
        val logical = manager.getCameraCharacteristics(target.logicalId)
        lines += "Nivel de hardware de la cámara lógica: ${hardwareLevelName(logical.get(CC.INFO_SUPPORTED_HARDWARE_LEVEL))}"
    }
    val caps = c.get(CC.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
    lines += "Capacidades: ${caps.joinToString(", ") { capabilityName(it) }}"
    if (target.physicalId == null && c.physicalCameraIds.isNotEmpty()) {
        lines += "Cámaras físicas: ${c.physicalCameraIds.sorted().joinToString(", ")}"
    }

    // Sensor
    lines += "Orientación del sensor: ${c.get(CC.SENSOR_ORIENTATION) ?: "?"}°"
    c.get(CC.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let {
        lines += "Rango de exposición: ${formatExposure(it.lower)} a ${formatExposure(it.upper)} (${it.lower} a ${it.upper} ns)"
    } ?: run { lines += "Rango de exposición: no informado" }
    c.get(CC.SENSOR_INFO_MAX_FRAME_DURATION)?.let { lines += "Duración máxima de frame: ${formatExposure(it)}" }
    c.get(CC.SENSOR_INFO_SENSITIVITY_RANGE)?.let { lines += "Rango ISO: ${it.lower} a ${it.upper}" }
    c.get(CC.SENSOR_MAX_ANALOG_SENSITIVITY)?.let { lines += "ISO analógico máximo: $it" }
    lines += "Patrón CFA: ${cfaName(c.get(CC.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT))}"
    c.get(CC.SENSOR_INFO_WHITE_LEVEL)?.let { lines += "Nivel de blanco (saturación RAW): $it" }
    c.get(CC.SENSOR_BLACK_LEVEL_PATTERN)?.let { p ->
        val values = listOf(p.getOffsetForIndex(0, 0), p.getOffsetForIndex(1, 0), p.getOffsetForIndex(0, 1), p.getOffsetForIndex(1, 1))
        lines += "Nivel de negro por canal CFA: ${values.joinToString(", ")}"
    }
    c.get(CC.SENSOR_INFO_PIXEL_ARRAY_SIZE)?.let { lines += "Matriz de píxeles: ${formatSize(it)}" }
    c.get(CC.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { lines += "Área activa: ${it.width()}x${it.height()}" }
    c.get(CC.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION)?.let {
        lines += "Matriz de píxeles en máxima resolución: ${formatSize(it)}"
    }
    c.get(CC.SENSOR_INFO_PHYSICAL_SIZE)?.let {
        lines += String.format(Locale.ROOT, "Tamaño físico del sensor: %.2f x %.2f mm", it.width, it.height)
    }
    lines += "Matrices de color para DNG: " + listOf(
        "COLOR_TRANSFORM1" to (c.get(CC.SENSOR_COLOR_TRANSFORM1) != null),
        "FORWARD_MATRIX1" to (c.get(CC.SENSOR_FORWARD_MATRIX1) != null),
        "CALIBRATION_TRANSFORM1" to (c.get(CC.SENSOR_CALIBRATION_TRANSFORM1) != null),
        "REFERENCE_ILLUMINANT1" to (c.get(CC.SENSOR_REFERENCE_ILLUMINANT1) != null),
    ).joinToString(", ") { "${it.first} ${if (it.second) "sí" else "no"}" }

    // Óptica y enfoque
    c.get(CC.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.let { lines += "Focales (mm): ${it.joinToString(", ")}" }
    c.get(CC.LENS_INFO_AVAILABLE_APERTURES)?.let { lines += "Aperturas: ${it.joinToString(", ") { a -> "f/$a" }}" }
    c.get(CC.LENS_INFO_MINIMUM_FOCUS_DISTANCE)?.let {
        val cm = if (it > 0f) String.format(Locale.ROOT, " (≈ %.1f cm)", 100f / it) else " (foco fijo)"
        lines += "Distancia mínima de enfoque: $it dioptrías$cm"
    }
    c.get(CC.LENS_INFO_HYPERFOCAL_DISTANCE)?.let { lines += "Hiperfocal: $it dioptrías" }
    lines += "Calibración del enfoque: ${focusCalibrationName(c.get(CC.LENS_INFO_FOCUS_DISTANCE_CALIBRATION))}"
    lines += "Datos de distorsión de lente: ${if (c.get(CC.LENS_DISTORTION) != null) "sí" else "no"}"
    lines += "Modos de corrección de distorsión: ${c.get(CC.DISTORTION_CORRECTION_AVAILABLE_MODES)?.joinToString(", ") ?: "no informado"}"
    lines += "Modos de estabilización: vídeo ${c.get(CC.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.joinToString(", ") ?: "?"}, óptica ${c.get(CC.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.joinToString(", ") ?: "?"}"

    // Controles
    c.get(CC.CONTROL_AE_COMPENSATION_RANGE)?.let { range ->
        val step = c.get(CC.CONTROL_AE_COMPENSATION_STEP)
        lines += "Compensación de exposición: ${range.lower} a ${range.upper} pasos de $step EV"
    }
    c.get(CC.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.let { lines += "Rangos de fps del AE: ${it.joinToString(", ")}" }
    lines += "Zonas de enfoque / medición / balance: " +
        "${c.get(CC.CONTROL_MAX_REGIONS_AF) ?: "?"} / ${c.get(CC.CONTROL_MAX_REGIONS_AE) ?: "?"} / ${c.get(CC.CONTROL_MAX_REGIONS_AWB) ?: "?"}"
    c.get(CC.TONEMAP_AVAILABLE_TONE_MAP_MODES)?.let {
        lines += "Modos de curva de tono: ${it.joinToString(", ") { m -> tonemapModeName(m) }}"
    } ?: run { lines += "Modos de curva de tono: no informado" }
    c.get(CC.TONEMAP_MAX_CURVE_POINTS)?.let { lines += "Puntos máximos de la curva de tono: $it" }
    c.get(CC.STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES)?.let {
        lines += "Mapa de sombreado de lente disponible: ${if (CM.STATISTICS_LENS_SHADING_MAP_MODE_ON in it) "sí" else "no"}"
    }

    // Pipeline
    c.get(CC.REQUEST_PIPELINE_MAX_DEPTH)?.let { lines += "Profundidad máxima del pipeline: $it" }
    c.get(CC.SYNC_MAX_LATENCY)?.let { lines += "Latencia de sincronización: $it (0 = control por frame)" }
    c.get(CC.REQUEST_MAX_NUM_OUTPUT_RAW)?.let { lines += "Streams RAW simultáneos: $it" }
    c.get(CC.REQUEST_MAX_NUM_OUTPUT_PROC)?.let { lines += "Streams procesados simultáneos: $it" }
    c.get(CC.REQUEST_MAX_NUM_OUTPUT_PROC_STALLING)?.let { lines += "Streams con bloqueo simultáneos (JPEG): $it" }

    // Tamaños y tiempos
    val map = c.get(CC.SCALER_STREAM_CONFIGURATION_MAP)
    if (map != null) {
        lines += "Formatos de salida: ${map.outputFormats.joinToString(", ") { formatName(it) }}"
        for (format in listOf(ImageFormat.RAW_SENSOR, ImageFormat.RAW10, ImageFormat.RAW12)) {
            if (format in map.outputFormats) lines += formatSizesWithTiming(map, format)
        }
        largestSize(map, ImageFormat.JPEG)?.let { size ->
            lines += "JPEG máximo ${formatSize(size)}: frame mínimo ${formatMs(map.getOutputMinFrameDuration(ImageFormat.JPEG, size))}"
        }
        largestSize(map, ImageFormat.YUV_420_888)?.let { size ->
            lines += "YUV máximo ${formatSize(size)}: frame mínimo ${formatMs(map.getOutputMinFrameDuration(ImageFormat.YUV_420_888, size))}"
        }
    } else {
        lines += "Sin mapa de configuración de streams"
    }
    c.get(CC.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)?.let { maxMap ->
        val raws = maxMap.getOutputSizes(ImageFormat.RAW_SENSOR)
        lines += "RAW en modo de máxima resolución: " +
            (raws?.sortedByDescending { it.area() }?.joinToString(", ") { formatSize(it) } ?: "no disponible")
    }

    // Combinaciones de streams garantizadas que incluyen RAW
    val combos = c.get(CC.SCALER_MANDATORY_STREAM_COMBINATIONS)
    if (combos != null) {
        val withRaw = combos.filter { combo ->
            combo.streamsInformation.any { it.format == ImageFormat.RAW_SENSOR }
        }
        lines += "Combinaciones garantizadas: ${combos.size}, con RAW: ${withRaw.size}"
        for (combo in withRaw) {
            val streams = combo.streamsInformation.joinToString(" + ") { info ->
                val max = info.availableSizes.maxByOrNull { it.area() }
                "${formatName(info.format)}${if (max != null) " ≤${max.width}x${max.height}" else ""}"
            }
            lines += "Garantizada: $streams — ${combo.description}"
        }
    }

    return Section(target.label, lines)
}
