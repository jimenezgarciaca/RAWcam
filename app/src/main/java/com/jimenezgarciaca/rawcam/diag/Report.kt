package com.jimenezgarciaca.rawcam.diag

import android.util.Size
import java.util.Locale

/** Bloque del informe: un título y una lista de líneas. */
data class Section(val title: String, val lines: List<String>)

/** Informe completo en Markdown, listo para compartir. */
fun renderMarkdown(header: List<String>, sections: List<Section>): String = buildString {
    appendLine("# RAWcam — informe de diagnóstico")
    appendLine()
    header.forEach { appendLine(it); appendLine() }
    for (s in sections) {
        appendLine("## ${s.title}")
        appendLine()
        s.lines.forEach { appendLine("- $it"); appendLine() }
    }
}

/** Tiempo de exposición en nanosegundos, en notación fotográfica. */
fun formatExposure(ns: Long): String {
    val seconds = ns / 1e9
    return if (seconds >= 0.3) {
        String.format(Locale.ROOT, "%.2f s", seconds)
    } else {
        "1/${Math.round(1.0 / seconds)} s"
    }
}

fun formatMs(ns: Long): String = String.format(Locale.ROOT, "%.1f ms", ns / 1e6)

fun formatSize(size: Size): String =
    "${size.width}x${size.height} (${String.format(Locale.ROOT, "%.1f", size.width * size.height / 1e6)} MP)"

fun Size.area(): Long = width.toLong() * height.toLong()
