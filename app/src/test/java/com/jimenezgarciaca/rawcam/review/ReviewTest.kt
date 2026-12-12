package com.jimenezgarciaca.rawcam.review

import com.jimenezgarciaca.rawcam.camera.PhotoMeta
import com.jimenezgarciaca.rawcam.camera.ShotXmp
import com.jimenezgarciaca.rawcam.camera.buildXmp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** DNG sintético mínimo, como el que escribe DngCreator (RAW en el IFD0, sin comprimir). */
private class DngBuilder(val width: Int, val height: Int, val samples: IntArray) {
    var orientation = 1
    var xmp: ByteArray? = null
    var opcodes: ByteArray? = null
    var neutral = doubleArrayOf(0.5, 1.0, 0.8)

    private class Entry(val tag: Int, val type: Int, val count: Int, val data: ByteArray)

    private fun le(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
    private fun shorts(vararg v: Int) = le(v.size * 2).apply { v.forEach { putShort(it.toShort()) } }.array()
    private fun longs(vararg v: Int) = le(v.size * 4).apply { v.forEach { putInt(it) } }.array()
    private fun rationals(vararg v: Double) = le(v.size * 8).apply {
        v.forEach { putInt((it * 10000).toInt()); putInt(10000) }
    }.array()

    fun build(): ByteArray {
        val pixelData = le(samples.size * 2).apply { samples.forEach { putShort(it.toShort()) } }.array()
        val entries = mutableListOf(
            Entry(254, 4, 1, longs(0)),
            Entry(256, 4, 1, longs(width)),
            Entry(257, 4, 1, longs(height)),
            Entry(258, 3, 1, shorts(16)),
            Entry(259, 3, 1, shorts(1)),
            Entry(262, 3, 1, shorts(32803)),
            Entry(273, 4, 1, longs(0)), // se corrige al colocar los datos
            Entry(274, 3, 1, shorts(orientation)),
            Entry(277, 3, 1, shorts(1)),
            Entry(278, 4, 1, longs(height)),
            Entry(279, 4, 1, longs(pixelData.size)),
            Entry(33421, 3, 2, shorts(2, 2)),
            Entry(33422, 1, 4, byteArrayOf(0, 1, 1, 2)),
            Entry(50713, 3, 2, shorts(2, 2)),
            Entry(50714, 4, 4, longs(64, 64, 64, 64)),
            Entry(50717, 4, 1, longs(1023)),
            Entry(50728, 5, 3, rationals(*neutral)),
        )
        xmp?.let { entries += Entry(700, 1, it.size, it) }
        opcodes?.let { entries += Entry(51009, 7, it.size, it) }
        entries.sortBy { it.tag }

        // Cabecera, IFD0, valores largos y por último los píxeles.
        val ifdSize = 2 + entries.size * 12 + 4
        var extra = 8 + ifdSize
        val extraData = ByteArrayOutputStream()
        val offsets = entries.map { e ->
            if (e.data.size <= 4) -1 else {
                val at = extra
                extraData.write(e.data)
                extra += e.data.size
                if (extra % 2 != 0) { extraData.write(0); extra++ }
                at
            }
        }
        val pixelOffset = extra
        val out = le(pixelOffset + pixelData.size)
        out.put('I'.code.toByte()).put('I'.code.toByte()).putShort(42).putInt(8)
        out.putShort(entries.size.toShort())
        entries.forEachIndexed { i, e ->
            out.putShort(e.tag.toShort()).putShort(e.type.toShort()).putInt(e.count)
            when {
                e.tag == 273 -> out.putInt(pixelOffset)
                offsets[i] >= 0 -> out.putInt(offsets[i])
                else -> { out.put(e.data); repeat(4 - e.data.size) { out.put(0) } }
            }
        }
        out.putInt(0)
        out.put(extraData.toByteArray())
        out.put(pixelData)
        return out.array()
    }
}

/** OpcodeList2 con un GainMap por posición del bloque 2x2 y ganancia [gain] en todo el mapa. */
private fun gainMapOpcodes(width: Int, height: Int, gain: Float): ByteArray {
    val points = 2
    val paramsSize = 76 + points * points * 4
    val b = ByteBuffer.allocate(4 + 4 * (16 + paramsSize)).order(ByteOrder.BIG_ENDIAN)
    b.putInt(4)
    for (i in 0 until 4) {
        b.putInt(9).putInt(0x01030000).putInt(0).putInt(paramsSize)
        b.putInt(i shr 1).putInt(i and 1).putInt(height).putInt(width)
        b.putInt(0).putInt(1).putInt(2).putInt(2)
        b.putInt(points).putInt(points)
        b.putDouble(1.0).putDouble(1.0).putDouble(0.0).putDouble(0.0)
        b.putInt(1)
        repeat(points * points) { b.putFloat(gain) }
    }
    return b.array()
}

class ReviewTest {

    /** 4x4: el bloque de arriba a la izquierda está quemado; el resto, a media escala. */
    private fun samples(): IntArray = IntArray(16) { i ->
        val x = i % 4
        val y = i / 4
        if (x < 2 && y < 2) 1023 else 64 + 100
    }

    @Test
    fun parsesTheDngFields() {
        val b = DngBuilder(4, 4, samples()).apply { orientation = 6; xmp = "<x/>".toByteArray() }
        val info = DngInfo.parse(ArraySource(b.build()))
        assertEquals(4, info.width)
        assertEquals(4, info.height)
        assertEquals(1023, info.white)
        assertEquals(64f, info.black[3], 0f)
        assertEquals(listOf(0, 1, 1, 2), info.cfa.toList())
        assertEquals(6, info.orientation)
        assertEquals("<x/>", info.xmp)
        assertEquals(0.5f, info.asShotNeutral!![0], 1e-3f)
        assertEquals(0.8f, info.asShotNeutral!![2], 1e-3f)
    }

    @Test
    fun rejectsSomethingThatIsNotATiff() {
        val result = runCatching { DngInfo.parse(ArraySource(ByteArray(64))) }
        assertTrue(result.exceptionOrNull() is DngException)
    }

    @Test
    fun statsCountClippingPerChannel() {
        val bytes = DngBuilder(4, 4, samples()).build()
        val info = DngInfo.parse(ArraySource(bytes))
        val photo = RawRender.render(info, ArraySource(bytes))
        assertEquals(2, photo.width)
        assertEquals(2, photo.height)
        assertEquals(0.25f, photo.stats.clippedFraction, 1e-6f)
        for (c in 0 until 3) assertEquals(0.25f, photo.stats.clippedByChannel[c], 1e-6f)
        assertNull(photo.stats.headroomEv)
        assertEquals(0xFF.toByte(), photo.clipMask[0])
        assertEquals(0.toByte(), photo.clipMask[3])
        // Cada canal suma todas sus muestras.
        assertEquals(4, photo.stats.channels[0].sum())
        assertEquals(8, photo.stats.channels[1].sum())
        assertEquals(4, photo.stats.channels[2].sum())
    }

    @Test
    fun headroomWhenNothingClips() {
        val bytes = DngBuilder(4, 4, IntArray(16) { 64 + 240 }).build()
        val info = DngInfo.parse(ArraySource(bytes))
        val stats = RawRender.render(info, ArraySource(bytes)).stats
        assertEquals(0f, stats.clippedFraction, 0f)
        // 240 de 959 de rango: unos 2 EV hasta la saturación.
        assertEquals(2.0f, stats.headroomEv!!, 0.05f)
    }

    @Test
    fun rotatesAccordingToOrientation() {
        // 4x2 sensor: dos bloques en horizontal, el de la izquierda quemado.
        val s = IntArray(8) { i -> if (i % 4 < 2) 1023 else 200 }
        val bytes = DngBuilder(4, 2, s).apply { orientation = 6 }.build()
        val info = DngInfo.parse(ArraySource(bytes))
        val photo = RawRender.render(info, ArraySource(bytes))
        assertEquals(1, photo.width)
        assertEquals(2, photo.height)
        // Girada 90° a la derecha, el bloque de la izquierda queda arriba.
        assertEquals(0xFF.toByte(), photo.clipMask[0])
        assertEquals(0.toByte(), photo.clipMask[1])
    }

    @Test
    fun gainMapBrightensTheImage() {
        val plain = DngBuilder(4, 4, IntArray(16) { 200 }).build()
        val gained = DngBuilder(4, 4, IntArray(16) { 200 }).apply { opcodes = gainMapOpcodes(4, 4, 2f) }.build()
        val infoGained = DngInfo.parse(ArraySource(gained))
        assertTrue(infoGained.gainMaps.all { it != null })
        assertEquals(2f, infoGained.gainMaps[0]!!.gainAt(1, 1), 1e-4f)
        val a = RawRender.render(DngInfo.parse(ArraySource(plain)), ArraySource(plain)).pixels[0] shr 8 and 0xFF
        val b = RawRender.render(infoGained, ArraySource(gained)).pixels[0] shr 8 and 0xFF
        assertTrue("con ganancia $b debe ser más claro que $a", b > a)
    }

    @Test
    fun readsShotDataFromTheXmp() {
        val xmp = buildXmp(
            PhotoMeta(
                tags = listOf("RAWcam", "RAWcam|objetivo|24 mm", "RAWcam|horquillado|EV -1EV"),
                author = null,
                shot = ShotXmp(evCompensation = 0.333, metering = "Media", focusMeters = Double.POSITIVE_INFINITY),
            ),
        )
        val bytes = DngBuilder(4, 4, samples()).apply { this.xmp = xmp }.build()
        val details = PhotoDetailsParser.parse(DngInfo.parse(ArraySource(bytes)))
        assertEquals(0.33, details.evCompensation!!, 1e-9)
        assertEquals("Media", details.metering)
        assertEquals(Double.POSITIVE_INFINITY, details.focusMeters!!, 0.0)
        assertEquals("24 mm", details.lensMm)
        assertEquals("-1", details.bracketOffset)
    }

    @Test
    fun cropAtFullResolutionKeepsTheColourOfTheHalfSizeImage() {
        val bytes = DngBuilder(8, 6, IntArray(48) { 300 }).apply { orientation = 6 }.build()
        val info = DngInfo.parse(ArraySource(bytes))
        val half = RawRender.render(info, ArraySource(bytes))
        // Girada: la foto se ve de 6x8; un recorte de 4x2 de la vista sale de 4x2.
        val crop = RawRender.renderCrop(info, ArraySource(bytes), 0.5f, 0.5f, 4, 2)
        assertEquals(4, crop.width)
        assertEquals(2, crop.height)
        assertTrue(crop.pixels.all { it == half.pixels[0] })
    }

    @Test
    fun labelsShotsInASeries() {
        val f = { name: String -> PhotoFile(1, name, "Pictures/RAWcam/Serie_x/", 0, 0) }
        assertEquals("−0,7", shotLabel(f("RAWcam_20261212_101500_3_-0,7EV.dng"), EntryKind.BRACKET))
        assertEquals("+2", shotLabel(f("RAWcam_20261212_101500_5_+2EV.dng"), EntryKind.BRACKET))
        assertEquals("3", shotLabel(f("RAWcam_20261212_101500_3.dng"), EntryKind.STACK))
        assertEquals("dark", shotLabel(f("RAWcam_20261212_101500_dark.dng"), EntryKind.STACK))
    }

    @Test
    fun groupsSeriesAndDarkFrames() {
        val root = "Pictures/RAWcam"
        val files = listOf(
            PhotoFile(1, "RAWcam_20261212_100000_123.dng", "$root/", 100, 1),
            PhotoFile(2, "RAWcam_20261212_100000_123_dark.dng", "$root/", 101, 1),
            PhotoFile(3, "RAWcam_20261212_101500_2_-1EV.dng", "$root/Serie_20261212_101500/", 200, 1),
            PhotoFile(4, "RAWcam_20261212_101500_1_0EV.dng", "$root/Serie_20261212_101500/", 200, 1),
            PhotoFile(5, "RAWcam_20261212_101500_10_+2EV.dng", "$root/Serie_20261212_101500/", 200, 1),
            PhotoFile(6, "RAWcam_20261212_101500_dark.dng", "$root/Serie_20261212_101500/", 201, 1),
            PhotoFile(7, "RAWcam_20261212_090000_000.dng", "$root/", 50, 1),
        )
        val entries = groupPhotos(files, root)
        assertEquals(3, entries.size)
        val serie = entries[0]
        assertEquals(EntryKind.BRACKET, serie.kind)
        assertEquals(listOf(4L, 3L, 5L), serie.photos.map { it.id })
        assertEquals(6L, serie.dark?.id)
        assertEquals(1L, entries[1].photos.single().id)
        assertEquals(2L, entries[1].dark?.id)
        assertNull(entries[2].dark)
        assertNotNull(shotIndex("RAWcam_20261212_101500_3_+0,7EV.dng"))
    }
}
