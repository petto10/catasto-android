package it.catastoitalia.report

import it.catastoitalia.cadastre.Coordinate
import java.time.Instant

internal enum class PhotoLocationSource(val label: String) {
    EXIF("Posizione di scatto · GPS EXIF"),
    PRE_CAMERA_GNSS("Posizione approssimativa · GNSS prima dello scatto"),
}

internal data class PhotoLocation(
    val coordinate: Coordinate,
    val source: PhotoLocationSource,
    val accuracyMeters: Double?,
    val observedAt: Instant?,
)

internal data class NumberedReportPhoto(val number: Int, val image: ReportImage) {
    val title: String get() = "Foto $number"
    private val exif: PhotoLocation? get() =
        image.captureCoordinate?.let { PhotoLocation(it, PhotoLocationSource.EXIF, image.captureAccuracyMeters, null) }
    private val preCapture: PhotoLocation? get() =
        image.preCaptureGps?.let { PhotoLocation(it.coordinate, PhotoLocationSource.PRE_CAMERA_GNSS, it.accuracyMeters, it.capturedAt) }
    val location: PhotoLocation? get() = exif ?: preCapture

    fun metadata(sections: ReportSections): List<String> = buildList {
        add(image.capturedAt?.let { "Scatto ${reportDate(it)}" } ?: "Data e ora dello scatto non disponibili")
        if (sections.gps && sections.coordinates) {
            val observations = listOfNotNull(exif, preCapture)
            if (observations.isEmpty()) add("Coordinate di scatto non disponibili")
            for (point in observations) {
                add(point.source.label)
                add(listOfNotNull(pointText(point.coordinate), point.accuracyMeters?.let { "± ${reportNumber(it, 1)} m" })
                    .joinToString(" · "))
                point.observedAt?.let { add("Rilevata ${reportDate(it)}") }
            }
            image.selectionCoordinate?.let { selection ->
                add(listOfNotNull("Posizione di selezione · ${pointText(selection)}",
                    image.selectionAccuracyMeters?.let { "± ${reportNumber(it, 1)} m" }).joinToString(" · "))
            }
        }
    }

    /** Keeps at least the opening description with the photograph while preserving long descriptions in full. */
    fun description(sections: ReportSections, compact: Boolean): Pair<String, String> {
        if (!sections.notes) return "" to ""
        val description = image.caption.trim()
        val maxCharacters = if (compact) 180 else 380
        val fourthBreak = description.lineSequence().take(5).toList().takeIf { it.size == 5 }
            ?.take(4)?.sumOf { it.length + 1 } ?: description.length
        val limit = minOf(description.length, maxCharacters, fourthBreak)
        if (limit == description.length) return description to ""
        val boundary = description.take(limit).indexOfLast(Char::isWhitespace).takeIf { it >= limit / 2 } ?: limit
        val split = if (Character.isHighSurrogate(description[boundary - 1])) boundary - 1 else boundary
        return description.take(split).trimEnd() to description.substring(split).trimStart()
    }
}

internal fun List<ReportImage>.numbered(firstNumber: Int): List<NumberedReportPhoto> =
    mapIndexed { index, image -> NumberedReportPhoto(firstNumber + index, image) }
