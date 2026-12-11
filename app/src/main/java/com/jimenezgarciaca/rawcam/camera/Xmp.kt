package com.jimenezgarciaca.rawcam.camera

import android.system.Os
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar

/** Metadatos que acompañan a cada foto, para darktable. */
data class PhotoMeta(
    /** Etiquetas jerárquicas, con "|" entre niveles (p. ej. "RAWcam|objetivo|24 mm"). */
    val tags: List<String>,
    val author: String?,
    /** Datos de la toma que el DNG no guarda y la revisión enseña. */
    val shot: ShotXmp? = null,
)

/** Datos de la toma en el espacio de nombres propio de RAWcam. */
data class ShotXmp(
    /** Compensación de exposición en EV; nula con exposición manual. */
    val evCompensation: Double?,
    /** Modo de medición; nulo con exposición manual. */
    val metering: String?,
    /** Distancia de enfoque en metros; infinita con el foco a infinito; nula si no se sabe. */
    val focusMeters: Double?,
)

/** Espacio de nombres XMP de RAWcam. */
const val RAWCAM_XMP_NS = "https://github.com/jimenezgarciaca/rawcam/ns/1.0/"

private fun xmpNumber(v: Double): String = String.format(java.util.Locale.ROOT, "%.2f", v)

private fun xmlEscape(s: String): String = buildString {
    for (c in s) {
        when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            else -> append(c)
        }
    }
}

/**
 * Paquete XMP con etiquetas (dc:subject y lr:hierarchicalSubject, que es la
 * que darktable prefiere), autor y copyright.
 */
fun buildXmp(meta: PhotoMeta): ByteArray {
    val flat = meta.tags.flatMap { it.split('|') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    // El autor lo escribe el usuario: sin caracteres de control (XML no los admite) y con un tope de longitud.
    val author = meta.author
        ?.filter { it == '\t' || it >= ' ' }
        ?.trim()
        ?.take(MAX_AUTHOR_LENGTH)
        ?.takeIf { it.isNotEmpty() }
    val year = Calendar.getInstance().get(Calendar.YEAR)
    val sb = StringBuilder()
    sb.append("<?xpacket begin=\"﻿\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n")
    sb.append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">\n")
    sb.append(" <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n")
    sb.append("  <rdf:Description rdf:about=\"\"\n")
    sb.append("    xmlns:dc=\"http://purl.org/dc/elements/1.1/\"\n")
    sb.append("    xmlns:lr=\"http://ns.adobe.com/lightroom/1.0/\"\n")
    sb.append("    xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\"\n")
    sb.append("    xmlns:rawcam=\"").append(RAWCAM_XMP_NS).append("\"\n")
    meta.shot?.let { shot ->
        shot.evCompensation?.let { sb.append("    rawcam:ExposureCompensation=\"").append(xmpNumber(it)).append("\"\n") }
        shot.metering?.let { sb.append("    rawcam:Metering=\"").append(xmlEscape(it)).append("\"\n") }
        shot.focusMeters?.let {
            val text = if (it.isInfinite()) "inf" else xmpNumber(it)
            sb.append("    rawcam:FocusDistance=\"").append(text).append("\"\n")
        }
    }
    sb.append("    xmp:CreatorTool=\"RAWcam\">\n")
    if (flat.isNotEmpty()) {
        sb.append("   <dc:subject><rdf:Bag>\n")
        for (t in flat) sb.append("    <rdf:li>").append(xmlEscape(t)).append("</rdf:li>\n")
        sb.append("   </rdf:Bag></dc:subject>\n")
    }
    if (meta.tags.isNotEmpty()) {
        sb.append("   <lr:hierarchicalSubject><rdf:Bag>\n")
        for (t in meta.tags) sb.append("    <rdf:li>").append(xmlEscape(t)).append("</rdf:li>\n")
        sb.append("   </rdf:Bag></lr:hierarchicalSubject>\n")
    }
    if (author != null) {
        sb.append("   <dc:creator><rdf:Seq><rdf:li>").append(xmlEscape(author)).append("</rdf:li></rdf:Seq></dc:creator>\n")
        sb.append("   <dc:rights><rdf:Alt><rdf:li xml:lang=\"x-default\">© ")
            .append(year).append(' ').append(xmlEscape(author)).append("</rdf:li></rdf:Alt></dc:rights>\n")
    }
    sb.append("  </rdf:Description>\n")
    sb.append(" </rdf:RDF>\n")
    sb.append("</x:xmpmeta>\n")
    sb.append("<?xpacket end=\"w\"?>")
    return sb.toString().toByteArray(Charsets.UTF_8)
}

private const val MAX_AUTHOR_LENGTH = 120
private const val TAG_XMP = 700
private const val TYPE_BYTE = 1

private fun readFully(fd: FileDescriptor, buf: ByteArray, offset: Long) {
    var done = 0
    while (done < buf.size) {
        val n = Os.pread(fd, buf, done, buf.size - done, offset + done)
        if (n <= 0) throw IllegalStateException("DNG truncado al leer en $offset")
        done += n
    }
}

private fun writeFully(fd: FileDescriptor, buf: ByteArray, offset: Long) {
    var done = 0
    while (done < buf.size) {
        val n = Os.pwrite(fd, buf, done, buf.size - done, offset + done)
        if (n <= 0) throw IllegalStateException("no se pudo escribir en el DNG en $offset")
        done += n
    }
}

/**
 * Añade un paquete XMP (etiqueta TIFF 700) al IFD0 de un DNG ya escrito.
 * DngCreator no permite añadirlo, así que se copia el IFD0 al final del
 * fichero con la nueva entrada y se apunta la cabecera a la copia. Las
 * demás entradas usan desplazamientos absolutos y siguen siendo válidas.
 */
fun appendXmpToTiff(fd: FileDescriptor, xmp: ByteArray) {
    val header = ByteArray(8)
    readFully(fd, header, 0)
    val order = when {
        header[0] == 'I'.code.toByte() && header[1] == 'I'.code.toByte() -> ByteOrder.LITTLE_ENDIAN
        header[0] == 'M'.code.toByte() && header[1] == 'M'.code.toByte() -> ByteOrder.BIG_ENDIAN
        else -> throw IllegalStateException("no es un TIFF")
    }
    val hb = ByteBuffer.wrap(header).order(order)
    if (hb.getShort(2).toInt() != 42) throw IllegalStateException("no es un TIFF clásico")
    val ifd0 = hb.getInt(4).toLong() and 0xFFFFFFFFL

    val countBuf = ByteArray(2)
    readFully(fd, countBuf, ifd0)
    val count = ByteBuffer.wrap(countBuf).order(order).short.toInt() and 0xFFFF
    val body = ByteArray(count * 12 + 4)
    readFully(fd, body, ifd0 + 2)
    val bb = ByteBuffer.wrap(body).order(order)
    val entries = (0 until count).map { i -> body.copyOfRange(i * 12, i * 12 + 12) }
        .filter { e -> (ByteBuffer.wrap(e).order(order).short.toInt() and 0xFFFF) != TAG_XMP }
        .toMutableList()
    val next = bb.getInt(count * 12)

    var pos = Os.fstat(fd).st_size
    if (pos % 2 != 0L) {
        writeFully(fd, byteArrayOf(0), pos)
        pos++
    }
    val xmpOffset = pos
    writeFully(fd, xmp, pos)
    pos += xmp.size
    if (pos % 2 != 0L) {
        writeFully(fd, byteArrayOf(0), pos)
        pos++
    }

    val entry = ByteBuffer.allocate(12).order(order)
        .putShort(TAG_XMP.toShort())
        .putShort(TYPE_BYTE.toShort())
        .putInt(xmp.size)
        .putInt(xmpOffset.toInt())
        .array()
    entries += entry
    entries.sortBy { e -> ByteBuffer.wrap(e).order(order).short.toInt() and 0xFFFF }

    val ifd = ByteBuffer.allocate(2 + entries.size * 12 + 4).order(order)
    ifd.putShort(entries.size.toShort())
    for (e in entries) ifd.put(e)
    ifd.putInt(next)
    val newIfd = pos
    writeFully(fd, ifd.array(), newIfd)

    val newHeader = ByteBuffer.allocate(4).order(order).putInt(newIfd.toInt()).array()
    writeFully(fd, newHeader, 4)
}
