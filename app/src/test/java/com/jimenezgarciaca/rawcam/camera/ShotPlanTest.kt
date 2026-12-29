package com.jimenezgarciaca.rawcam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShotPlanTest {

    @Test
    fun `la frase dice cuantas fotos y quien pone cada valor`() {
        val auto = ShotSettings()
        assertEquals("1 foto. La app pone la velocidad y el ISO.", shotSummary(auto, Frames.ONE, 0.0, null).text)
        assertEquals(
            "3 fotos con distinta luz, para HDR. Tú pones el ISO; la app, la velocidad.",
            shotSummary(auto.copy(isoAuto = false), Frames.HDR3, 0.0, null).text,
        )
        assertEquals(
            "8 fotos iguales, para quitar ruido. Tú pones la velocidad; la app, el ISO. Mide sin quemar.",
            shotSummary(auto.copy(shutterAuto = false, meteringMode = MeteringMode.HIGHLIGHTS), Frames.SAME8, 0.0, null).text,
        )
    }

    @Test
    fun `avisa si la foto no va a salir como se pide`() {
        val iso = ShotSettings(isoAuto = false)
        assertNull(shotSummary(iso, Frames.ONE, 0.2, null).warning)
        assertEquals("Saldrá clara (+1,5 EV).", shotSummary(iso, Frames.ONE, 1.5, null).warning)
        val manual = ShotSettings(isoAuto = false, shutterAuto = false)
        assertNull(shotSummary(manual, Frames.ONE, 0.0, -0.7).warning)
        assertEquals("Saldrá oscura (−2,0 EV).", shotSummary(manual, Frames.ONE, 0.0, -2.0).warning)
    }

    @Test
    fun `los ajustes de la version anterior pasan a la rueda de fotos`() {
        assertEquals(Frames.ONE, Frames.fromCounts(0, 0))
        assertEquals(Frames.HDR7, Frames.fromCounts(7, 0))
        assertEquals(Frames.SAME4, Frames.fromCounts(0, 4))
        assertEquals(Frames.SAME8, Frames.fromCounts(0, 16))
    }

    @Test
    fun `la rueda de enfoque va de infinito a la distancia minima`() {
        val values = focusValues(9.52f)
        assertEquals(0f, values.first(), 0f)
        assertEquals(9.52f, values.last(), 0f)
        assertTrue(values.zipWithNext().all { (a, b) -> b > a })
        assertEquals(1, focusValues(0f).size)
    }
}
