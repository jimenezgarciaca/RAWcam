package com.jimenezgarciaca.rawcam.review

import java.nio.ByteBuffer
import kotlin.math.log2
import kotlin.math.pow

/** Estadísticas de una foto, sobre los valores del sensor (sin corrección de sombreado). */
class PhotoStats(
    /** Histograma por canal (0 R, 1 G, 2 B), en EV por debajo de la saturación, de sombras a saturación. */
    val channels: Array<IntArray>,
    /** Histograma único como el del visor: cada bloque 2x2 cuenta por su canal más alto. */
    val combined: IntArray,
    /** Fracción de muestras saturadas de cada canal. */
    val clippedByChannel: FloatArray,
    /** Fracción de bloques 2x2 con algún canal saturado (lo que parpadea). */
    val clippedFraction: Float,
    /** Fracción de muestras pegadas al nivel de negro. */
    val shadowFraction: Float,
    /** EV que faltan para que el 0,1 % más brillante sature; nulo si ya satura. */
    val headroomEv: Float?,
)

/**
 * Imagen revelada a media resolución (un píxel por bloque 2x2), ya girada
 * según la orientación del DNG, y máscara de quemado del mismo tamaño.
 */
class RenderedPhoto(
    val width: Int,
    val height: Int,
    /** ARGB_8888, por filas. */
    val pixels: IntArray,
    /** 255 donde el bloque tiene algún canal saturado; 0 en el resto. */
    val clipMask: ByteArray,
    val stats: PhotoStats,
)

/**
 * Revelado rápido para revisar encuadre, enfoque y ruido: mapa de ganancia,
 * balance de la toma, matriz de avance a sRGB y una curva fija. No pretende
 * coincidir con darktable; el histograma y el quemado sí son los del RAW.
 */
object RawRender {
    const val BINS = 48
    const val EV_SPAN = 8f
    private const val CLIP_MARGIN = 2

    /** Ganancia de exposición para la pantalla: la media que busca el AE (0,10) queda en un gris medio. */
    private const val DISPLAY_GAIN = 2.3f

    /** Valor lineal que la curva lleva al blanco (cubre la ganancia del viñeteo en las esquinas). */
    private const val CURVE_WHITE = 8f
    private const val LUT_SIZE = 4096

    /** XYZ (D50) → sRGB lineal, con adaptación de Bradford. */
    private val XYZ_D50_TO_SRGB = floatArrayOf(
        3.1338561f, -1.6168667f, -0.4906146f,
        -0.9787684f, 1.9161415f, 0.0334540f,
        0.0719453f, -0.2289914f, 1.4052427f,
    )

    /** Curva: Reinhard extendido hasta [CURVE_WHITE] y después la gamma de sRGB, en 8 bits. */
    private val curve: IntArray by lazy {
        IntArray(LUT_SIZE) { i ->
            val x = i.toFloat() / (LUT_SIZE - 1) * CURVE_WHITE
            val t = (x * (1 + x / (CURVE_WHITE * CURVE_WHITE)) / (1 + x)).coerceIn(0f, 1f)
            val s = if (t <= 0.0031308f) 12.92f * t else 1.055f * t.pow(1 / 2.4f) - 0.055f
            (s * 255f + 0.5f).toInt().coerceIn(0, 255)
        }
    }

    private fun mul(a: FloatArray, b: FloatArray): FloatArray = FloatArray(9) { i ->
        val r = i / 3
        val c = i % 3
        a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
    }

    fun render(info: DngInfo, src: ByteSource): RenderedPhoto {
        val bw = info.width / 2
        val bh = info.height / 2
        val white = info.white
        val rotate = info.orientation
        val outW = if (rotate == 6 || rotate == 8) bh else bw
        val outH = if (rotate == 6 || rotate == 8) bw else bh
        val pixels = IntArray(outW * outH)
        val mask = ByteArray(outW * outH)

        // Por posición del bloque: valor normalizado (0-1) y casilla del histograma de cada valor del sensor.
        val norm = Array(4) { i ->
            val b = info.black[i]
            val range = white - b
            FloatArray(white + 1) { v -> ((v - b) / range).coerceAtLeast(0f) }
        }
        val binOf = Array(4) { i ->
            IntArray(white + 1) { v ->
                val f = norm[i][v]
                val ev = if (f <= 0f) EV_SPAN else log2(1f / f)
                ((1f - ev / EV_SPAN) * BINS).toInt().coerceIn(0, BINS - 1)
            }
        }
        val clipAt = white - CLIP_MARGIN

        // Matriz cámara (balanceada) → sRGB lineal.
        val matrix = info.forwardMatrix?.let { mul(XYZ_D50_TO_SRGB, it) }
            ?: floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        val neutral = info.asShotNeutral ?: floatArrayOf(1f, 1f, 1f)
        val wb = FloatArray(3) { DISPLAY_GAIN / neutral[it] }
        val curve = curve
        val lutScale = (LUT_SIZE - 1) / CURVE_WHITE

        // Posición horizontal en cada mapa de ganancia, calculada una vez por columna de bloques.
        val maps = info.gainMaps
        val colIdx = Array(4) { i -> maps[i]?.let { m -> IntArray(bw) { bx -> m.columnPos(2 * bx + (i and 1)).first } } }
        val colFrac = Array(4) { i -> maps[i]?.let { m -> FloatArray(bw) { bx -> m.columnPos(2 * bx + (i and 1)).second } } }

        val channelHist = Array(3) { IntArray(BINS) }
        val combined = IntArray(BINS)
        val clippedCount = LongArray(3)
        val channelCount = LongArray(3)
        var clippedBlocks = 0L
        var shadowSamples = 0L
        // Máximos por bloque, cuantizados, para el percentil 99,9.
        val maxHist = IntArray(1024)

        val rowBuf = Array(2) { ByteBuffer.allocate(info.rowBytes).order(info.order) }
        val rows = Array(2) { ShortArray(info.width) }
        val gainRow = arrayOfNulls<FloatArray>(4)
        val v = IntArray(4)
        val g = FloatArray(4)

        for (by in 0 until bh) {
            for (dy in 0 until 2) {
                val bytes = src.read(info.rowOffset(2 * by + dy), info.rowBytes)
                rowBuf[dy].clear()
                rowBuf[dy].put(bytes)
                rowBuf[dy].flip()
                rowBuf[dy].asShortBuffer().get(rows[dy])
            }
            for (i in 0 until 4) gainRow[i] = maps[i]?.rowAt(2 * by + (i shr 1))
            for (bx in 0 until bw) {
                var clipped = false
                var blockMax = 0f
                for (i in 0 until 4) {
                    val raw = rows[i shr 1][2 * bx + (i and 1)].toInt() and 0xFFFF
                    val s = if (raw > white) white else raw
                    v[i] = s
                    val c = info.cfa[i]
                    channelHist[c][binOf[i][s]]++
                    channelCount[c]++
                    if (s >= clipAt) {
                        clipped = true
                        clippedCount[c]++
                    }
                    val f = norm[i][s]
                    if (f > blockMax) blockMax = f
                    if (s - info.black[i] <= 2f) shadowSamples++
                    val row = gainRow[i]
                    g[i] = if (row == null) 1f else {
                        val ci = colIdx[i]!![bx]
                        val cf = colFrac[i]!![bx]
                        val ci2 = if (ci + 1 < row.size) ci + 1 else ci
                        row[ci] * (1 - cf) + row[ci2] * cf
                    }
                }
                combined[((1f - (if (blockMax <= 0f) EV_SPAN else log2(1f / blockMax)) / EV_SPAN) * BINS)
                    .toInt().coerceIn(0, BINS - 1)]++
                maxHist[(blockMax * 1023).toInt().coerceIn(0, 1023)]++

                var r = 0f
                var gr = 0f
                var b = 0f
                var greens = 0
                for (i in 0 until 4) {
                    val value = norm[i][v[i]] * g[i]
                    when (info.cfa[i]) {
                        0 -> r += value
                        1 -> { gr += value; greens++ }
                        else -> b += value
                    }
                }
                if (greens > 1) gr /= greens
                r *= wb[0]
                gr *= wb[1]
                b *= wb[2]
                val sr = matrix[0] * r + matrix[1] * gr + matrix[2] * b
                val sg = matrix[3] * r + matrix[4] * gr + matrix[5] * b
                val sb = matrix[6] * r + matrix[7] * gr + matrix[8] * b
                val pr = curve[(sr * lutScale).toInt().coerceIn(0, LUT_SIZE - 1)]
                val pg = curve[(sg * lutScale).toInt().coerceIn(0, LUT_SIZE - 1)]
                val pb = curve[(sb * lutScale).toInt().coerceIn(0, LUT_SIZE - 1)]

                val out = when (rotate) {
                    6 -> bx * outW + (bh - 1 - by)
                    3 -> (bh - 1 - by) * outW + (bw - 1 - bx)
                    8 -> (bw - 1 - bx) * outW + by
                    else -> by * outW + bx
                }
                pixels[out] = (0xFF shl 24) or (pr shl 16) or (pg shl 8) or pb
                if (clipped) {
                    mask[out] = 0xFF.toByte()
                    clippedBlocks++
                }
            }
        }

        val blocks = bw.toLong() * bh
        val samples = blocks * 4
        val clippedFraction = if (blocks > 0) clippedBlocks.toFloat() / blocks else 0f
        // Percentil 99,9 de los máximos por bloque.
        var p999 = 0f
        val target = (blocks * 0.999).toLong()
        var acc = 0L
        for (q in 0 until 1024) {
            acc += maxHist[q]
            if (acc > target) {
                p999 = (q + 0.5f) / 1023f
                break
            }
        }
        val headroom = if (clippedFraction > 0.0005f || p999 <= 0f) null else log2(1f / p999.coerceAtMost(1f))

        val stats = PhotoStats(
            channels = channelHist,
            combined = combined,
            clippedByChannel = FloatArray(3) { c -> if (channelCount[c] > 0) clippedCount[c].toFloat() / channelCount[c] else 0f },
            clippedFraction = clippedFraction,
            shadowFraction = if (samples > 0) shadowSamples.toFloat() / samples else 0f,
            headroomEv = headroom,
        )
        return RenderedPhoto(outW, outH, pixels, mask, stats)
    }
}
