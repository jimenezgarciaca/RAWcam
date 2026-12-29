package com.jimenezgarciaca.rawcam.review

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Mapa de ganancia (opcode GainMap de la OpcodeList2) para una posición del
 * patrón Bayer. Es la corrección de viñeteo y color que DngCreator incluye
 * con el mapa de sombreado de lente.
 */
class GainMap(
    val top: Int,
    val left: Int,
    val bottom: Int,
    val right: Int,
    val rowPitch: Int,
    val colPitch: Int,
    val pointsV: Int,
    val pointsH: Int,
    val spacingV: Double,
    val spacingH: Double,
    val originV: Double,
    val originH: Double,
    /** Ganancias por filas: pointsV × pointsH (solo el primer plano). */
    val gains: FloatArray,
) {
    /** Ganancia en el píxel (x, y) del sensor, interpolada. */
    fun gainAt(x: Int, y: Int): Float {
        val (iv, fv) = gridPos((y - top + 0.5) / (bottom - top), originV, spacingV, pointsV)
        val (ih, fh) = gridPos((x - left + 0.5) / (right - left), originH, spacingH, pointsH)
        return interpolate(iv, fv, ih, fh)
    }

    /** Fila del mapa interpolada para la fila [y] del sensor: un valor por columna del mapa. */
    fun rowAt(y: Int): FloatArray {
        val (iv, fv) = gridPos((y - top + 0.5) / (bottom - top), originV, spacingV, pointsV)
        val iv2 = (iv + 1).coerceAtMost(pointsV - 1)
        return FloatArray(pointsH) { h ->
            gains[iv * pointsH + h] * (1 - fv) + gains[iv2 * pointsH + h] * fv
        }
    }

    /** Posición horizontal en el mapa del píxel [x] del sensor: índice y fracción. */
    fun columnPos(x: Int): Pair<Int, Float> =
        gridPos((x - left + 0.5) / (right - left), originH, spacingH, pointsH)

    private fun interpolate(iv: Int, fv: Float, ih: Int, fh: Float): Float {
        val iv2 = (iv + 1).coerceAtMost(pointsV - 1)
        val ih2 = (ih + 1).coerceAtMost(pointsH - 1)
        val a = gains[iv * pointsH + ih] * (1 - fh) + gains[iv * pointsH + ih2] * fh
        val b = gains[iv2 * pointsH + ih] * (1 - fh) + gains[iv2 * pointsH + ih2] * fh
        return a * (1 - fv) + b * fv
    }

    companion object {
        private fun gridPos(rel: Double, origin: Double, spacing: Double, points: Int): Pair<Int, Float> {
            if (points <= 1 || spacing <= 0.0) return 0 to 0f
            val g = ((rel - origin) / spacing).coerceIn(0.0, (points - 1).toDouble())
            val i = g.toInt().coerceAtMost(points - 2)
            return i to (g - i).toFloat()
        }

        private const val OPCODE_GAIN_MAP = 9

        /** Lee los GainMap de una OpcodeList (siempre en big-endian, según la especificación DNG). */
        fun parseOpcodes(data: ByteArray): List<GainMap> {
            val b = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
            if (data.size < 4) return emptyList()
            val count = b.getInt(0)
            if (count < 0 || count > 64) return emptyList()
            var pos = 4
            val maps = mutableListOf<GainMap>()
            repeat(count) {
                if (pos + 16 > data.size) return maps
                val id = b.getInt(pos)
                val size = b.getInt(pos + 12)
                val params = pos + 16
                if (size < 0 || params.toLong() + size > data.size) return maps
                if (id == OPCODE_GAIN_MAP && size >= 76) {
                    parseGainMap(b, params, size)?.let { maps += it }
                }
                pos = params + size
            }
            return maps
        }

        private fun parseGainMap(b: ByteBuffer, p: Int, size: Int): GainMap? {
            val top = b.getInt(p)
            val left = b.getInt(p + 4)
            val bottom = b.getInt(p + 8)
            val right = b.getInt(p + 12)
            val rowPitch = b.getInt(p + 24)
            val colPitch = b.getInt(p + 28)
            val pointsV = b.getInt(p + 32)
            val pointsH = b.getInt(p + 36)
            val spacingV = b.getDouble(p + 40)
            val spacingH = b.getDouble(p + 48)
            val originV = b.getDouble(p + 56)
            val originH = b.getDouble(p + 64)
            val mapPlanes = b.getInt(p + 72)
            if (bottom <= top || right <= left || pointsV < 1 || pointsH < 1 || mapPlanes < 1) return null
            if (pointsV > 1024 || pointsH > 1024) return null
            val n = pointsV * pointsH
            if (76 + n.toLong() * mapPlanes * 4 > size) return null
            // Con varios planos, los valores van intercalados por punto: se toma el primero.
            val gains = FloatArray(n) { i -> b.getFloat(p + 76 + i * mapPlanes * 4) }
            return GainMap(
                top, left, bottom, right, rowPitch.coerceAtLeast(1), colPitch.coerceAtLeast(1),
                pointsV, pointsH, spacingV, spacingH, originV, originH, gains,
            )
        }
    }
}

/** Lo que la revisión necesita de un DNG: el RAW sin comprimir y sus metadatos. */
class DngInfo(
    val width: Int,
    val height: Int,
    /** Orden de bytes de las muestras (el del TIFF). */
    val order: ByteOrder,
    /** Inicio de cada tira y filas por tira (muestras de 16 bits sin comprimir). */
    val stripOffsets: LongArray,
    val rowsPerStrip: Int,
    /** Canal (0 R, 1 G, 2 B) de cada posición del bloque 2x2: índice = dx + 2·dy. */
    val cfa: IntArray,
    /** Nivel de negro de cada posición del bloque 2x2. */
    val black: FloatArray,
    val white: Int,
    /** Neutro de la toma (cámara), normalizado al verde; nulo si falta. */
    val asShotNeutral: FloatArray?,
    /** Matriz de avance (cámara balanceada → XYZ D50), por filas; nula si falta. */
    val forwardMatrix: FloatArray?,
    /** GainMap por posición del bloque 2x2 (índice = dx + 2·dy); nulo en la que no tenga. */
    val gainMaps: Array<GainMap?>,
    /** Orientación EXIF (1 normal, 6 girar 90°, 3 girar 180°, 8 girar 270°). */
    val orientation: Int,
    val exposureTime: Double?,
    val iso: Int?,
    val focalLength: Double?,
    val dateTime: String?,
    val hasGps: Boolean,
    val xmp: String?,
) {
    val rowBytes: Int get() = width * 2

    fun rowOffset(y: Int): Long {
        val strip = y / rowsPerStrip
        return stripOffsets[strip] + (y - strip * rowsPerStrip).toLong() * rowBytes
    }

    companion object {
        private const val TAG_NEW_SUBFILE_TYPE = 254
        private const val TAG_WIDTH = 256
        private const val TAG_HEIGHT = 257
        private const val TAG_BITS = 258
        private const val TAG_COMPRESSION = 259
        private const val TAG_PHOTOMETRIC = 262
        private const val TAG_STRIP_OFFSETS = 273
        private const val TAG_ORIENTATION = 274
        private const val TAG_SAMPLES = 277
        private const val TAG_ROWS_PER_STRIP = 278
        private const val TAG_STRIP_BYTES = 279
        private const val TAG_DATETIME = 306
        private const val TAG_SUB_IFDS = 330
        private const val TAG_XMP = 700
        private const val TAG_CFA_REPEAT = 33421
        private const val TAG_CFA_PATTERN = 33422
        private const val TAG_EXPOSURE_TIME = 33434
        private const val TAG_EXIF_IFD = 34665
        private const val TAG_GPS_IFD = 34853
        private const val TAG_ISO = 34855
        private const val TAG_DATETIME_ORIGINAL = 36867
        private const val TAG_FOCAL_LENGTH = 37386
        private const val TAG_BLACK_REPEAT = 50713
        private const val TAG_BLACK = 50714
        private const val TAG_WHITE = 50717
        private const val TAG_AS_SHOT_NEUTRAL = 50728
        private const val TAG_CAL_ILLUMINANT1 = 50778
        private const val TAG_CAL_ILLUMINANT2 = 50779
        private const val TAG_FORWARD1 = 50964
        private const val TAG_FORWARD2 = 50965
        private const val TAG_OPCODES2 = 51009
        private const val PHOTOMETRIC_CFA = 32803
        private const val ILLUMINANT_D65 = 21
        private const val MAX_PIXELS = 64_000_000L
        private const val MAX_XMP = 256 * 1024

        fun parse(src: ByteSource): DngInfo {
            val tiff = TiffReader(src)
            val ifd0 = tiff.readIfd(tiff.firstIfd)
            // El RAW va en el IFD0 (como lo escribe DngCreator sin miniatura) o en un SubIFD.
            val raw = if (isRaw(ifd0)) ifd0 else {
                ifd0[TAG_SUB_IFDS]?.ints()?.take(8)?.map { tiff.readIfd(it.toLong() and 0xFFFFFFFFL) }
                    ?.firstOrNull { isRaw(it) } ?: throw DngException("el DNG no tiene imagen RAW")
            }
            val width = raw.int(TAG_WIDTH) ?: throw DngException("falta el ancho")
            val height = raw.int(TAG_HEIGHT) ?: throw DngException("falta el alto")
            if (width < 2 || height < 2 || width.toLong() * height > MAX_PIXELS) throw DngException("tamaño no admitido")
            if ((raw.int(TAG_COMPRESSION) ?: 1) != 1) throw DngException("DNG comprimido: no admitido")
            if ((raw.int(TAG_BITS) ?: 0) != 16) throw DngException("solo DNG de 16 bits por muestra")
            if ((raw.int(TAG_SAMPLES) ?: 1) != 1) throw DngException("no es un RAW de un plano")
            val repeat = raw[TAG_CFA_REPEAT]?.ints()
            if (repeat != null && (repeat.size < 2 || repeat[0] != 2 || repeat[1] != 2)) throw DngException("patrón CFA no admitido")
            val pattern = raw[TAG_CFA_PATTERN]?.ints() ?: throw DngException("falta el patrón CFA")
            if (pattern.size != 4 || pattern.any { it !in 0..2 }) throw DngException("patrón CFA no admitido")

            val offsets = raw[TAG_STRIP_OFFSETS]?.ints() ?: throw DngException("faltan las tiras")
            val counts = raw[TAG_STRIP_BYTES]?.ints() ?: throw DngException("faltan las tiras")
            val rowsPerStrip = (raw.int(TAG_ROWS_PER_STRIP) ?: height).coerceIn(1, height)
            val strips = (height + rowsPerStrip - 1) / rowsPerStrip
            if (offsets.size < strips || counts.size < strips) throw DngException("tiras incompletas")
            val rowBytes = width.toLong() * 2
            val stripOffsets = LongArray(strips) { i ->
                val off = offsets[i].toLong() and 0xFFFFFFFFL
                val rows = minOf(rowsPerStrip, height - i * rowsPerStrip)
                val need = rows * rowBytes
                if ((counts[i].toLong() and 0xFFFFFFFFL) < need || off + need > src.size) throw DngException("tira fuera del fichero")
                off
            }

            val black = blackLevels(raw)
            val white = raw.int(TAG_WHITE) ?: ifd0.int(TAG_WHITE) ?: throw DngException("falta el nivel de blanco")
            // Las tablas del revelado tienen una casilla por valor: con 16 bits no puede haber más.
            if (white > 0xFFFF) throw DngException("nivel de blanco no admitido")
            if (white <= black.max()) throw DngException("niveles de negro y blanco incoherentes")

            val neutral = ifd0[TAG_AS_SHOT_NEUTRAL]?.doubles()?.takeIf { it.size == 3 && it.all { v -> v > 0 } }
                ?.let { n -> FloatArray(3) { (n[it] / n[1]).toFloat() } }

            val forward = chooseForward(ifd0)
            val gains = arrayOfNulls<GainMap>(4)
            (raw[TAG_OPCODES2] ?: ifd0[TAG_OPCODES2])?.let { e ->
                for (m in GainMap.parseOpcodes(e.bytes())) {
                    if (m.rowPitch == 2 && m.colPitch == 2) {
                        val i = (m.left and 1) + 2 * (m.top and 1)
                        if (gains[i] == null) gains[i] = m
                    } else if (m.rowPitch == 1 && m.colPitch == 1) {
                        for (i in 0 until 4) if (gains[i] == null) gains[i] = m
                    }
                }
            }

            val exif = ifd0[TAG_EXIF_IFD]?.ints()?.firstOrNull()?.let {
                runCatching { tiff.readIfd(it.toLong() and 0xFFFFFFFFL) }.getOrNull()
            }
            val xmp = ifd0[TAG_XMP]?.takeIf { it.count <= MAX_XMP }?.bytes()?.toString(Charsets.UTF_8)

            return DngInfo(
                width = width,
                height = height,
                order = tiff.order,
                stripOffsets = stripOffsets,
                rowsPerStrip = rowsPerStrip,
                cfa = pattern,
                black = black,
                white = white,
                asShotNeutral = neutral,
                forwardMatrix = forward,
                gainMaps = gains,
                orientation = ifd0.int(TAG_ORIENTATION) ?: 1,
                exposureTime = exif?.double(TAG_EXPOSURE_TIME) ?: ifd0.double(TAG_EXPOSURE_TIME),
                iso = exif?.int(TAG_ISO) ?: ifd0.int(TAG_ISO),
                focalLength = exif?.double(TAG_FOCAL_LENGTH) ?: ifd0.double(TAG_FOCAL_LENGTH),
                dateTime = exif?.get(TAG_DATETIME_ORIGINAL)?.string() ?: ifd0[TAG_DATETIME]?.string(),
                hasGps = ifd0[TAG_GPS_IFD] != null,
                xmp = xmp,
            )
        }

        private fun isRaw(ifd: TiffIfd): Boolean =
            (ifd.int(TAG_NEW_SUBFILE_TYPE) ?: 0) == 0 && ifd.int(TAG_PHOTOMETRIC) == PHOTOMETRIC_CFA

        private fun blackLevels(raw: TiffIfd): FloatArray {
            val values = raw[TAG_BLACK]?.doubles() ?: return FloatArray(4)
            val dim = raw[TAG_BLACK_REPEAT]?.ints()
            return when {
                values.size >= 4 && dim != null && dim.size >= 2 && dim[0] == 2 && dim[1] == 2 ->
                    FloatArray(4) { values[it].toFloat() }
                values.isNotEmpty() -> FloatArray(4) { values[0].toFloat() }
                else -> FloatArray(4)
            }
        }

        /** Matriz de avance del iluminante D65 si la hay; si no, la primera. */
        private fun chooseForward(ifd0: TiffIfd): FloatArray? {
            val f1 = ifd0[TAG_FORWARD1]?.doubles()?.takeIf { it.size == 9 }
            val f2 = ifd0[TAG_FORWARD2]?.doubles()?.takeIf { it.size == 9 }
            val pick = when {
                f2 != null && ifd0.int(TAG_CAL_ILLUMINANT2) == ILLUMINANT_D65 -> f2
                f1 != null && ifd0.int(TAG_CAL_ILLUMINANT1) == ILLUMINANT_D65 -> f1
                else -> f2 ?: f1
            }
            return pick?.let { m -> FloatArray(9) { m[it].toFloat() } }
        }
    }
}
