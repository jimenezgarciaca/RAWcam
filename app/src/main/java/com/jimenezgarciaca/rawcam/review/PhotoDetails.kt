package com.jimenezgarciaca.rawcam.review

/** Datos de una foto para la vista INFO, sacados del DNG y de su XMP. */
data class PhotoDetails(
    val exposureTime: Double?,
    val iso: Int?,
    val focalLength: Double?,
    /** "AAAA:MM:DD HH:MM:SS", como en EXIF. */
    val dateTime: String?,
    val hasGps: Boolean,
    val evCompensation: Double?,
    val metering: String?,
    /** Metros; infinito con el foco a infinito. */
    val focusMeters: Double?,
    /** Desplazamiento de la toma en un horquillado ("−1 EV"), si lo es. */
    val bracketOffset: String?,
    /** Focal equivalente en mm, de la etiqueta "RAWcam|objetivo|24 mm". */
    val lensMm: String?,
    val tags: List<String>,
)

object PhotoDetailsParser {
    private val attr = { name: String -> Regex("rawcam:$name=\"([^\"]*)\"") }
    private val liRegex = Regex("<rdf:li>([^<]*)</rdf:li>")
    private val hierarchical = Regex("<lr:hierarchicalSubject>(.*?)</lr:hierarchicalSubject>", RegexOption.DOT_MATCHES_ALL)

    private fun unescape(s: String) =
        s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")

    fun parse(info: DngInfo): PhotoDetails {
        val xmp = info.xmp.orEmpty()
        fun value(name: String) = attr(name).find(xmp)?.groupValues?.get(1)?.let(::unescape)
        val tags = hierarchical.find(xmp)?.groupValues?.get(1)?.let { block ->
            liRegex.findAll(block).map { unescape(it.groupValues[1]) }.toList()
        }.orEmpty()
        val focus = value("FocusDistance")?.let { if (it == "inf") Double.POSITIVE_INFINITY else it.toDoubleOrNull() }
        return PhotoDetails(
            exposureTime = info.exposureTime,
            iso = info.iso,
            focalLength = info.focalLength,
            dateTime = info.dateTime,
            hasGps = info.hasGps,
            evCompensation = value("ExposureCompensation")?.toDoubleOrNull(),
            metering = value("Metering"),
            focusMeters = focus,
            bracketOffset = tags.firstOrNull { it.startsWith("RAWcam|horquillado|EV ") }?.substringAfterLast("EV ")?.removeSuffix("EV"),
            lensMm = tags.firstOrNull { it.startsWith("RAWcam|objetivo|") }?.substringAfterLast('|'),
            tags = tags,
        )
    }
}
