package it.catastoitalia.app

import it.catastoitalia.app.ui.ParcelInfo
import it.catastoitalia.app.ui.ParcelOrigin
import it.catastoitalia.app.ui.PositionCertainty
import it.catastoitalia.app.ui.RecordedFix
import it.catastoitalia.app.ui.RecordedParcel
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.Parcel
import it.catastoitalia.cadastre.ParcelKey
import it.catastoitalia.cadastre.Polygon
import it.catastoitalia.report.ReportGps
import it.catastoitalia.report.ReportImage
import it.catastoitalia.report.ReportParcel
import it.catastoitalia.survey.SurveyEntry
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyInspection
import it.catastoitalia.survey.SurveyOrigin
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyPhoto
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.time.Instant

internal data class SurveyReference(
    val parcel: SurveyParcel,
    val origin: SurveyOrigin,
    val fix: SurveyFix?,
    val recordedAt: Long,
) {
    fun display() = RecordedParcel(parcel.display(), origin.display(), recordedAt, parcel.sourceVersion, fix?.display())
}

internal fun SurveyEntry.snapshot() = SurveyReference(parcel, origin, fix, createdAtMillis)

internal fun SurveyParcel.display() = ParcelInfo(
    id = "$cadastralCode|$sourceVersion|$sourceFid",
    municipality = municipality,
    sheet = sheet?.toString() ?: "–",
    parcel = parcel,
    cadastralCode = cadastralCode,
    section = section.ifBlank { null },
    attachment = annex.ifBlank { null },
    development = development.ifBlank { null },
    reference = reference,
    areaSquareMetres = areaSquareMetres,
    perimeterMetres = perimeterMetres,
    latitude = latitude,
    longitude = longitude,
    provinceCode = provinceCode,
)

internal fun ParcelOrigin.storage(): SurveyOrigin = when (this) {
    ParcelOrigin.MANUAL -> SurveyOrigin.MANUAL
    ParcelOrigin.GPS -> SurveyOrigin.GPS
}

internal fun SurveyOrigin.display(): ParcelOrigin = when (this) {
    SurveyOrigin.MANUAL -> ParcelOrigin.MANUAL
    SurveyOrigin.GPS -> ParcelOrigin.GPS
}

internal fun SurveyFix.display() = RecordedFix(
    latitude, longitude, accuracyMetres, timestampMillis,
    assessment?.let { value -> PositionCertainty.entries.firstOrNull { it.name == value } },
    boundaryDistanceMetres,
)

internal fun SurveyParcel.geometryParcel(): Parcel {
    val lng = requireNotNull(longitude)
    val lat = requireNotNull(latitude)
    val json = JSONObject(requireNotNull(geometryGeoJson))
    return Parcel(
        key = ParcelKey(cadastralCode, sourceVersion, sourceFid),
        section = section,
        sheet = sheet,
        number = parcel,
        annex = annex,
        development = development,
        reference = reference,
        areaSquareMeters = areaSquareMetres,
        perimeterMeters = perimeterMetres,
        coordinate = Coordinate(lng, lat),
        geometry = decodeArchivedGeometry(json),
        repaired = json.optJSONObject("properties")?.optBoolean("geometria_riparata_in_memoria") ?: false,
    )
}

internal fun decodeArchivedGeometry(json: JSONObject): List<Polygon> {
    val geometry = if (json.getString("type") == "Feature") json.getJSONObject("geometry") else json
    val coordinates = geometry.getJSONArray("coordinates")
    return when (geometry.getString("type")) {
        "Polygon" -> listOf(coordinates.polygon())
        "MultiPolygon" -> List(coordinates.length()) { coordinates.getJSONArray(it).polygon() }
        else -> error("Geometria dell’archivio non supportata")
    }
}

private fun JSONArray.polygon(): Polygon = Polygon(
    shell = getJSONArray(0).ring(),
    holes = List(length() - 1) { getJSONArray(it + 1).ring() },
)

private fun JSONArray.ring() = List(length()) { index ->
    getJSONArray(index).let { Coordinate(it.getDouble(0), it.getDouble(1)) }
}

internal fun SurveyReference.forReport(
    notes: String? = null,
    photos: List<ReportImage> = emptyList(),
    nearby: List<Polygon> = emptyList(),
    geometry: Parcel = parcel.geometryParcel(),
) = ReportParcel(
    parcel = geometry,
    municipalityName = parcel.municipality,
    dataUpdatedAt = parcel.sourceDate,
    gps = fix?.forReport(),
    notes = notes,
    photos = photos,
    nearbyBoundaries = nearby,
    provinceCode = parcel.provinceCode,
    selectionOrigin = if (origin == SurveyOrigin.GPS) "Rilevazione GPS" else "Selezione manuale",
    sourceBuiltAt = parcel.sourceBuiltAt,
)

private fun SurveyFix.forReport() = ReportGps(
    coordinate = Coordinate(longitude, latitude),
    accuracyMeters = accuracyMetres?.takeIf { it > 0 },
    assessment = when (assessment) {
        "RELIABLE" -> "Compatibilità GPS con un solo mappale"
        "BORDER" -> "Vicinanza al confine"
        "CAUTION_GENERIC" -> "Verifica aggiuntiva necessaria"
        "AMBIGUOUS" -> "Posizione GPS ambigua"
        else -> null
    },
    boundaryDistanceMeters = boundaryDistanceMetres,
    capturedAt = timestampMillis.takeIf { it > 0 }?.let(Instant::ofEpochMilli),
)

internal fun SurveyPhoto.forReport(file: File) = forReport { file.inputStream() }

internal fun SurveyPhoto.forReport(open: () -> InputStream) = ReportImage(
    caption = listOf(description, notes).filter(String::isNotBlank).distinct().joinToString("\n"),
    captureCoordinate = shotFix?.let { Coordinate(it.longitude, it.latitude) },
    capturedAt = Instant.ofEpochMilli(capturedAtMillis),
    captureAccuracyMeters = shotFix?.accuracyMetres,
    selectionCoordinate = selectionFix?.let { Coordinate(it.longitude, it.latitude) },
    selectionAccuracyMeters = selectionFix?.accuracyMetres,
    preCaptureGps = operatorFix?.forReport(),
    open = open,
)

private val photoReportOrder = compareBy(SurveyPhoto::sortOrder)
    .thenBy(SurveyPhoto::capturedAtMillis).thenBy(SurveyPhoto::id)

internal fun List<SurveyPhoto>.inReportOrder(): List<SurveyPhoto> = distinctBy(SurveyPhoto::id).sortedWith(photoReportOrder)

internal fun SurveyInspection.photosInReportOrder(): List<SurveyPhoto> {
    val entryRanks = entries.mapIndexed { index, entry -> entry.id to index }.toMap()
    return photos.distinctBy(SurveyPhoto::id)
        .sortedWith(compareBy<SurveyPhoto> { it.entryId?.let(entryRanks::get) ?: Int.MAX_VALUE }.then(photoReportOrder))
}
