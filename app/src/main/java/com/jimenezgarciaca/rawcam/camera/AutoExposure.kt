package com.jimenezgarciaca.rawcam.camera

/**
 * Programa de la exposición automática: reparte [product] (tiempo en ns × ISO)
 * entre velocidad e ISO.
 *
 * Con prioridad a la velocidad: ISO mínimo hasta [handheldNs]; después ISO
 * hasta el analógico; después velocidad hasta [slowestNs]; después ISO digital
 * hasta el techo; por último, velocidades más lentas.
 *
 * Con [minIso]: siempre el ISO mínimo y el tiempo que haga falta; el ISO solo
 * sube cuando se llega a [longestNs], el máximo de la cámara.
 */
internal fun autoExposure(
    product: Double,
    isoMin: Double,
    analog: Double,
    isoCap: Double,
    handheldNs: Double,
    slowestNs: Double,
    longestNs: Double,
    minIso: Boolean,
): Pair<Double, Double> {
    if (minIso) {
        val exposure = (product / isoMin).coerceAtMost(longestNs)
        return exposure to (product / exposure).coerceIn(isoMin, isoCap)
    }
    var exposure = (product / isoMin).coerceAtMost(handheldNs)
    var iso = product / exposure
    val firstCap = minOf(analog, isoCap)
    if (iso > firstCap) {
        exposure = (product / firstCap).coerceIn(handheldNs, maxOf(handheldNs, slowestNs))
        iso = product / exposure
    }
    if (iso > isoCap) {
        exposure = product / isoCap
        iso = isoCap
    }
    return exposure to iso
}
