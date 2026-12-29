package com.jimenezgarciaca.rawcam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShootModeTest {

    @Test
    fun `cada opcion de cada modo arranca con una sola eleccion marcada`() {
        for (mode in ShootMode.entries) {
            val s = ShotSettings().forMode(mode)
            for (option in mode.options) {
                val choices = choicesFor(mode, option, s, mode.defaults)
                assertEquals("$mode $option", 1, choices.count { it.selected })
            }
        }
    }

    @Test
    fun `elegir una opcion la deja marcada y no toca las demas`() {
        for (mode in ShootMode.entries) {
            val s = ShotSettings().forMode(mode)
            for (option in mode.options) {
                for (c in choicesFor(mode, option, s, mode.defaults)) {
                    val after = choicesFor(mode, option, c.settings, c.options)
                    assertEquals("$mode $option", listOf(c.label), after.filter { it.selected }.map { it.label })
                    for (other in mode.options - option) {
                        assertEquals(
                            "$mode $option $other",
                            choicesFor(mode, other, s, mode.defaults).first { it.selected }.label,
                            choicesFor(mode, other, c.settings, c.options).first { it.selected }.label,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `las etiquetas solo avisan de lo que no es normal`() {
        assertEquals(emptyList<String>(), chipsFor(ShootMode.AUTO, ShotSettings(), ModeOptions()).map { it.second })
        val chips = chipsFor(
            ShootMode.HDR,
            ShotSettings(minIso = true, meteringMode = MeteringMode.HIGHLIGHTS),
            ModeOptions(frames = 5, timer = TIMER_STILL),
        )
        assertEquals(listOf("5 fotos", "ISO mínimo", "Sin quemar", "Móvil quieto"), chips.map { it.second })
    }

    @Test
    fun `fuera de Manual todo va en automatico`() {
        val manual = ShotSettings(shutterAuto = false, isoAuto = false, focusAuto = false, minIso = true)
        val auto = manual.forMode(ShootMode.HDR)
        assertTrue(auto.shutterAuto && auto.isoAuto && auto.focusAuto && auto.minIso)
        val kept = manual.forMode(ShootMode.MANUAL)
        assertFalse(kept.shutterAuto || kept.isoAuto || kept.focusAuto || kept.minIso)
    }

    private fun program(seconds: Double, iso: Double, minIso: Boolean) = autoExposure(
        product = seconds * 1e9 * iso,
        isoMin = 50.0,
        analog = 700.0,
        isoCap = 1600.0,
        handheldNs = 1e9 / 60,
        slowestNs = 1e9 / 15,
        longestNs = 10e9,
        minIso = minIso,
    )

    @Test
    fun `con velocidad rapida sube antes el ISO que el tiempo`() {
        val (ns, iso) = program(1.0 / 60, 400.0, minIso = false)
        assertEquals(1e9 / 60, ns, 1.0)
        assertEquals(400.0, iso, 0.01)
    }

    @Test
    fun `con ISO minimo alarga el tiempo y solo sube el ISO en el limite`() {
        val (ns, iso) = program(1.0 / 60, 400.0, minIso = true)
        assertEquals(50.0, iso, 0.01)
        assertEquals(8e9 / 60, ns, 1.0)
        val (longNs, longIso) = program(10.0, 100.0, minIso = true)
        assertEquals(10e9, longNs, 1.0)
        assertEquals(100.0, longIso, 0.01)
    }
}
