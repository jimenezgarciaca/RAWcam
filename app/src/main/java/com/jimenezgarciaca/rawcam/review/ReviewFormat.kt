package com.jimenezgarciaca.rawcam.review

import com.jimenezgarciaca.rawcam.camera.shutterLabel
import java.util.Locale

/** Textos de la revisión, con coma decimal como el resto de la app. */
object ReviewFormat {
    private fun decimal(v: Double, digits: Int = 1): String =
        String.format(Locale.ROOT, "%.${digits}f", v).replace('.', ',')

    fun shutter(d: PhotoDetails): String? = d.exposureTime?.let { shutterLabel((it * 1e9).toLong()) }

    fun iso(d: PhotoDetails): String? = d.iso?.let { "ISO $it" }

    /** Compensación de la toma o, en un horquillado, su desplazamiento. */
    fun ev(d: PhotoDetails): String? {
        d.bracketOffset?.let { return (if (it == "0") "0" else it.replace('-', '−')) + " EV" }
        val ev = d.evCompensation ?: return null
        if (kotlin.math.abs(ev) < 0.05) return "0 EV"
        return (if (ev > 0) "+" else "−") + decimal(kotlin.math.abs(ev)) + " EV"
    }

    fun lens(d: PhotoDetails): String? = d.lensMm

    fun focus(d: PhotoDetails): String? = d.focusMeters?.let {
        when {
            it.isInfinite() -> "∞"
            it >= 10 -> decimal(it, 0) + " m"
            else -> decimal(it, 2) + " m"
        }
    }

    /** "1/60 · ISO 250 · +0,3 EV · 24 mm": lo que se sepa. */
    fun basicLine(d: PhotoDetails): String =
        listOfNotNull(shutter(d), iso(d), ev(d), lens(d)).joinToString(" · ")

    /** "AAAA:MM:DD HH:MM:SS" → "DD/MM/AAAA HH:MM". */
    fun date(d: PhotoDetails): String? {
        val m = Regex("^(\\d{4}):(\\d{2}):(\\d{2}) (\\d{2}):(\\d{2})").find(d.dateTime ?: return null) ?: return d.dateTime
        val (y, mo, da, h, mi) = m.destructured
        return "$da/$mo/$y $h:$mi"
    }

    fun percent(fraction: Float): String = when {
        fraction <= 0f -> "0 %"
        fraction < 0.001f -> "<0,1 %"
        else -> decimal(fraction * 100.0) + " %"
    }

    fun headroom(stats: PhotoStats): String? = stats.headroomEv?.let { "+" + decimal(it.toDouble()) + " EV" }

    fun megabytes(bytes: Long): String = decimal(bytes / 1_000_000.0, 0) + " MB"
}
