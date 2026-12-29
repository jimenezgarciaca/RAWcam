package com.jimenezgarciaca.rawcam.review

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Lectura con acceso aleatorio de un fichero (o de un array en las pruebas). */
interface ByteSource {
    val size: Long

    /** Lee exactamente [length] bytes desde [offset]; falla si el fichero es más corto. */
    fun read(offset: Long, length: Int): ByteArray
}

class ArraySource(private val data: ByteArray) : ByteSource {
    override val size: Long get() = data.size.toLong()

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length < 0 || offset + length > data.size) throw DngException("lectura fuera del fichero")
        return data.copyOfRange(offset.toInt(), offset.toInt() + length)
    }
}

class DngException(message: String) : Exception(message)

/** Una entrada de un IFD de TIFF, con sus valores leídos. */
class TiffEntry(val tag: Int, val type: Int, val count: Int, private val raw: ByteArray, private val order: ByteOrder) {
    private fun buf() = ByteBuffer.wrap(raw).order(order)

    /** Valores enteros (BYTE, SHORT, LONG y sus variantes con signo). */
    fun ints(): IntArray {
        val b = buf()
        return IntArray(count) { i ->
            when (type) {
                TYPE_BYTE, TYPE_UNDEFINED -> raw[i].toInt() and 0xFF
                TYPE_SBYTE -> raw[i].toInt()
                TYPE_SHORT -> b.getShort(i * 2).toInt() and 0xFFFF
                TYPE_SSHORT -> b.getShort(i * 2).toInt()
                TYPE_LONG, TYPE_IFD -> b.getInt(i * 4) // hasta 2^31: basta para un DNG de móvil
                TYPE_SLONG -> b.getInt(i * 4)
                else -> throw DngException("etiqueta $tag no es entera")
            }
        }
    }

    /** Valores numéricos de cualquier tipo, como double. */
    fun doubles(): DoubleArray {
        val b = buf()
        return DoubleArray(count) { i ->
            when (type) {
                TYPE_RATIONAL -> {
                    val n = b.getInt(i * 8).toLong() and 0xFFFFFFFFL
                    val d = b.getInt(i * 8 + 4).toLong() and 0xFFFFFFFFL
                    if (d == 0L) 0.0 else n.toDouble() / d
                }
                TYPE_SRATIONAL -> {
                    val n = b.getInt(i * 8)
                    val d = b.getInt(i * 8 + 4)
                    if (d == 0) 0.0 else n.toDouble() / d
                }
                TYPE_FLOAT -> b.getFloat(i * 4).toDouble()
                TYPE_DOUBLE -> b.getDouble(i * 8)
                else -> ints()[i].toDouble()
            }
        }
    }

    fun string(): String {
        val end = raw.indexOf(0).let { if (it < 0) raw.size else it }
        return String(raw, 0, end, Charsets.UTF_8).trim()
    }

    fun bytes(): ByteArray = raw.copyOf()

    companion object {
        const val TYPE_BYTE = 1
        const val TYPE_ASCII = 2
        const val TYPE_SHORT = 3
        const val TYPE_LONG = 4
        const val TYPE_RATIONAL = 5
        const val TYPE_SBYTE = 6
        const val TYPE_UNDEFINED = 7
        const val TYPE_SSHORT = 8
        const val TYPE_SLONG = 9
        const val TYPE_SRATIONAL = 10
        const val TYPE_FLOAT = 11
        const val TYPE_DOUBLE = 12
        const val TYPE_IFD = 13

        fun typeSize(type: Int): Int = when (type) {
            TYPE_BYTE, TYPE_ASCII, TYPE_SBYTE, TYPE_UNDEFINED -> 1
            TYPE_SHORT, TYPE_SSHORT -> 2
            TYPE_LONG, TYPE_SLONG, TYPE_FLOAT, TYPE_IFD -> 4
            TYPE_RATIONAL, TYPE_SRATIONAL, TYPE_DOUBLE -> 8
            else -> 0
        }
    }
}

/** IFD leído: sus entradas por etiqueta y el desplazamiento del siguiente. */
class TiffIfd(val entries: Map<Int, TiffEntry>, val next: Long) {
    operator fun get(tag: Int): TiffEntry? = entries[tag]
    fun int(tag: Int): Int? = entries[tag]?.ints()?.firstOrNull()
    fun double(tag: Int): Double? = entries[tag]?.doubles()?.firstOrNull()
}

/**
 * Lector mínimo de TIFF clásico, con límites para no fiarse de los tamaños
 * que declara el fichero.
 */
class TiffReader(private val src: ByteSource) {
    val order: ByteOrder
    val firstIfd: Long

    init {
        if (src.size < 8) throw DngException("fichero demasiado corto")
        val h = src.read(0, 8)
        order = when {
            h[0] == 'I'.code.toByte() && h[1] == 'I'.code.toByte() -> ByteOrder.LITTLE_ENDIAN
            h[0] == 'M'.code.toByte() && h[1] == 'M'.code.toByte() -> ByteOrder.BIG_ENDIAN
            else -> throw DngException("no es un TIFF")
        }
        val b = ByteBuffer.wrap(h).order(order)
        if (b.getShort(2).toInt() != 42) throw DngException("no es un TIFF clásico")
        firstIfd = b.getInt(4).toLong() and 0xFFFFFFFFL
    }

    fun readIfd(offset: Long): TiffIfd {
        if (offset < 8 || offset + 2 > src.size) throw DngException("IFD fuera del fichero")
        val count = ByteBuffer.wrap(src.read(offset, 2)).order(order).short.toInt() and 0xFFFF
        if (count == 0 || count > MAX_ENTRIES) throw DngException("IFD con $count entradas")
        val body = src.read(offset + 2, count * 12 + 4)
        val b = ByteBuffer.wrap(body).order(order)
        val entries = HashMap<Int, TiffEntry>(count * 2)
        for (i in 0 until count) {
            val tag = b.getShort(i * 12).toInt() and 0xFFFF
            val type = b.getShort(i * 12 + 2).toInt() and 0xFFFF
            val n = b.getInt(i * 12 + 4)
            val unit = TiffEntry.typeSize(type)
            if (unit == 0 || n < 0 || n.toLong() * unit > MAX_VALUE_BYTES) continue
            val total = n * unit
            val raw = if (total <= 4) {
                body.copyOfRange(i * 12 + 8, i * 12 + 8 + total)
            } else {
                val at = b.getInt(i * 12 + 8).toLong() and 0xFFFFFFFFL
                if (at + total > src.size) continue
                src.read(at, total)
            }
            entries[tag] = TiffEntry(tag, type, n, raw, order)
        }
        val next = b.getInt(count * 12).toLong() and 0xFFFFFFFFL
        return TiffIfd(entries, next)
    }

    companion object {
        private const val MAX_ENTRIES = 1000
        /** Tope por valor: el mayor que se lee es la lista de opcodes (unos 13 kB en el Pixel 8). */
        private const val MAX_VALUE_BYTES = 1L shl 20
    }
}
