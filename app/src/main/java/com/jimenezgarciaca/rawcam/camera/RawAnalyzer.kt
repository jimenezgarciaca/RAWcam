package com.jimenezgarciaca.rawcam.camera

import android.hardware.camera2.CameraCharacteristics as CC
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata as CM
import android.media.Image
import java.nio.ByteOrder
import kotlin.math.log2

/** Estadísticas de un frame RAW del preview. */
class RawStats(
    /**
     * Histograma único, de sombras (izquierda) a saturación (derecha). Cada
     * bloque 2x2 cuenta por su canal más alto, que es el primero en saturar.
     */
    val histogram: IntArray,
    /** Fracción de bloques 2x2 con algún canal saturado. */
    val clippedFraction: Float,
    /** Fracción de muestras pegadas al nivel de negro. */
    val shadowFraction: Float,
    /** EV que faltan para que el 0,1 % más brillante llegue a saturar; nulo si ya satura. */
    val headroomEv: Float?,
    /** Media del canal verde respecto al rango útil (0-1), para medir la exposición. */
    val meanFraction: Float,
    /** Rejilla de zonas saturadas en coordenadas del sensor, por filas. */
    val clipMask: BooleanArray,
    val maskWidth: Int,
    val maskHeight: Int,
    val timestamp: Long,
    /** Media del verde por zonas (rejilla [lumWidth]×[lumHeight] en coordenadas del sensor); -1 sin muestras. */
    val lumGrid: FloatArray,
    val lumWidth: Int,
    val lumHeight: Int,
) {
    /**
     * Media ponderada al centro: peso gaussiano (desviación de 0,2 del lado),
     * que cae a la mitad a un cuarto del borde y casi a cero en las esquinas.
     */
    fun centerWeightedMean(): Float? {
        var sum = 0.0
        var weights = 0.0
        for (cy in 0 until lumHeight) {
            for (cx in 0 until lumWidth) {
                val value = lumGrid[cy * lumWidth + cx]
                if (value < 0f) continue
                val dx = (cx + 0.5) / lumWidth - 0.5
                val dy = (cy + 0.5) / lumHeight - 0.5
                val w = kotlin.math.exp(-(dx * dx + dy * dy) / (2 * 0.2 * 0.2))
                sum += value * w
                weights += w
            }
        }
        return if (weights > 0) (sum / weights).toFloat() else null
    }

    /** Media del verde en un círculo de radio [radius] (fracción del ancho) alrededor de (sx, sy) del sensor. */
    fun meanAround(sx: Float, sy: Float, radius: Float): Float? {
        var sum = 0f
        var n = 0
        for (cy in 0 until lumHeight) {
            for (cx in 0 until lumWidth) {
                val value = lumGrid[cy * lumWidth + cx]
                if (value < 0f) continue
                val dx = (cx + 0.5f) / lumWidth - sx
                val dy = ((cy + 0.5f) / lumHeight - sy) * lumHeight / lumWidth
                if (dx * dx + dy * dy <= radius * radius) {
                    sum += value
                    n++
                }
            }
        }
        return if (n > 0) sum / n else null
    }
}

/**
 * Analiza frames RAW_SENSOR muestreando bloques 2x2 del patrón Bayer.
 * Trabaja sobre los valores del sensor, sin corrección de sombreado: lo que
 * marca como saturado es lo que está saturado en el DNG.
 */
class RawAnalyzer(chars: CameraCharacteristics, private val width: Int, private val height: Int) {

    companion object {
        const val BINS = 48
        /** EV que abarca el histograma: por debajo, en un RAW de 10 bits solo hay ruido. */
        const val EV_SPAN = 8f
        const val MASK_W = 96
        const val MASK_H = 72
        const val LUM_W = 24
        const val LUM_H = 18
        private const val GRID_W = 192
        private const val GRID_H = 144
        private const val CLIP_MARGIN = 2
    }

    private val white: Int = chars.get(CC.SENSOR_INFO_WHITE_LEVEL) ?: 1023

    /** Nivel de negro de cada posición del bloque 2x2: índice = dx + 2·dy. */
    private val black: IntArray = IntArray(4) { i ->
        chars.get(CC.SENSOR_BLACK_LEVEL_PATTERN)?.getOffsetForIndex(i % 2, i / 2) ?: 64
    }

    /** Canal (0 R, 1 G, 2 B) de cada posición del bloque 2x2. */
    private val channel: IntArray = when (chars.get(CC.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)) {
        CM.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> intArrayOf(0, 1, 1, 2)
        CM.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> intArrayOf(1, 0, 2, 1)
        CM.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> intArrayOf(1, 2, 0, 1)
        CM.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> intArrayOf(2, 1, 1, 0)
        else -> intArrayOf(1, 1, 1, 1)
    }

    private val stepX = ((width / GRID_W) and 1.inv()).coerceAtLeast(2)
    private val stepY = ((height / GRID_H) and 1.inv()).coerceAtLeast(2)

    // La rejilla de muestreo no cubre exactamente todo el sensor: se centra
    // (con desplazamiento par, para no romper el patrón Bayer).
    private val offsetX = (((width - GRID_W * stepX) / 2) and 1.inv()).coerceAtLeast(0)
    private val offsetY = (((height - GRID_H * stepY) / 2) and 1.inv()).coerceAtLeast(0)
    private val maxima = IntArray(GRID_W * GRID_H)

    fun analyze(image: Image): RawStats {
        val plane = image.planes[0]
        val buffer = plane.buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val rowStride = plane.rowStride / 2
        val histogram = IntArray(BINS)
        val mask = BooleanArray(MASK_W * MASK_H)
        var clippedBlocks = 0
        var shadowSamples = 0
        var samples = 0
        var greenSum = 0.0
        var greenCount = 0
        var blocks = 0
        val lumSum = FloatArray(LUM_W * LUM_H)
        val lumCount = IntArray(LUM_W * LUM_H)

        for (gy in 0 until GRID_H) {
            val y = offsetY + gy * stepY
            if (y + 1 >= height) break
            for (gx in 0 until GRID_W) {
                val x = offsetX + gx * stepX
                if (x + 1 >= width) break
                var blockMax = 0f
                var blockClipped = false
                for (i in 0 until 4) {
                    val dx = i and 1
                    val dy = i shr 1
                    val v = buffer.get((y + dy) * rowStride + x + dx).toInt() and 0xFFFF
                    val b = black[i]
                    val range = (white - b).toFloat()
                    val s = (v - b).toFloat()
                    if (v >= white - CLIP_MARGIN) blockClipped = true
                    val fraction = s / range
                    if (fraction > blockMax) blockMax = fraction
                    val c = channel[i]
                    if (c == 1) {
                        val g = fraction.coerceAtLeast(0f)
                        greenSum += g
                        greenCount++
                        val li = ((y * LUM_H / height).coerceIn(0, LUM_H - 1)) * LUM_W +
                            (x * LUM_W / width).coerceIn(0, LUM_W - 1)
                        lumSum[li] += g
                        lumCount[li]++
                    }
                    if (s <= 2f) shadowSamples++
                    samples++
                }
                val blockEv = if (blockMax <= 0f) EV_SPAN else log2(1f / blockMax)
                histogram[((1f - blockEv / EV_SPAN) * BINS).toInt().coerceIn(0, BINS - 1)]++
                if (blockClipped) {
                    clippedBlocks++
                    // Índice de la máscara según la posición real en el sensor, no en la rejilla.
                    val mx = ((x + 1) * MASK_W / width).coerceIn(0, MASK_W - 1)
                    val my = ((y + 1) * MASK_H / height).coerceIn(0, MASK_H - 1)
                    mask[my * MASK_W + mx] = true
                }
                maxima[blocks++] = (blockMax.coerceIn(0f, 1f) * 65535).toInt()
            }
        }

        val clippedFraction = if (blocks > 0) clippedBlocks.toFloat() / blocks else 0f
        java.util.Arrays.sort(maxima, 0, blocks)
        val p999 = if (blocks > 0) maxima[((blocks - 1) * 0.999).toInt()] / 65535f else 0f
        val headroom = if (clippedFraction > 0.0005f || p999 <= 0f) null else log2(1f / p999)
        return RawStats(
            histogram = histogram,
            clippedFraction = clippedFraction,
            shadowFraction = if (samples > 0) shadowSamples.toFloat() / samples else 0f,
            headroomEv = headroom,
            meanFraction = if (greenCount > 0) (greenSum / greenCount).toFloat() else 0f,
            clipMask = mask,
            maskWidth = MASK_W,
            maskHeight = MASK_H,
            timestamp = image.timestamp,
            lumGrid = FloatArray(LUM_W * LUM_H) { i -> if (lumCount[i] > 0) lumSum[i] / lumCount[i] else -1f },
            lumWidth = LUM_W,
            lumHeight = LUM_H,
        )
    }
}
