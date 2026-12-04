package it.catastoitalia.app

import it.catastoitalia.app.ui.ParcelInfo
import it.catastoitalia.app.ui.ParcelOrigin
import it.catastoitalia.app.ui.PositionCertainty
import it.catastoitalia.app.ui.RecordedFix
import it.catastoitalia.app.ui.RecordedParcel
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.GpsFix
import it.catastoitalia.cadastre.Parcel
import it.catastoitalia.cadastre.ParcelKey
import it.catastoitalia.cadastre.Polygon
import it.catastoitalia.report.ReportGps
import it.catastoitalia.report.ReportImage
import it.catastoitalia.report.ReportParcel
import it.catastoitalia.survey.SurveyEntry
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyOrigin
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyPhoto
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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
    val geometry = if (json.getString("type") == "Feature") json.getJSONObject("geometry") else json
    val coordinates = geometry.getJSONArray("coordinates")
    val polygons = when (geometry.getString("type")) {
        "Polygon" -> listOf(coordinates.polygon())
        "MultiPolygon" -> List(coordinates.length()) { coordinates.getJSONArray(it).polygon() }
        else -> error("Geometria dell’archivio non supportata")
    }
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
        geometry = polygons,
        repaired = json.optJSONObject("properties")?.optBoolean("geometria_riparata_in_memoria") ?: false,
    )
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
): ReportParcel {
    val recordedFix = fix
    val gps = recordedFix?.accuracyMetres?.takeIf { it > 0 }?.let { accuracy ->
        ReportGps(
            fix = GpsFix(Coordinate(recordedFix.longitude, recordedFix.latitude), accuracy, 0),
            assessment = when (recordedFix.assessment) {
                "RELIABLE" -> "Compatibilità GPS con un solo mappale"
                "BORDER" -> "Vicinanza al confine"
                "CAUTION_GENERIC" -> "Verifica aggiuntiva necessaria"
                "AMBIGUOUS" -> "Posizione GPS ambigua"
                else -> null
            },
            boundaryDistanceMeters = recordedFix.boundaryDistanceMetres,
            capturedAt = Instant.ofEpochMilli(recordedFix.timestampMillis),
        )
    }
    return ReportParcel(
        parcel = parcel.geometryParcel(),
        municipalityName = parcel.municipality,
        dataUpdatedAt = parcel.sourceDate,
        gps = gps,
        notes = notes,
        photos = photos,
        nearbyBoundaries = nearby,
        provinceCode = parcel.provinceCode,
        selectionOrigin = if (origin == SurveyOrigin.GPS) "Rilevazione GPS" else "Selezione manuale",
        sourceBuiltAt = parcel.sourceBuiltAt,
    )
}

internal fun SurveyPhoto.forReport(file: File) = ReportImage(
    caption = notes,
    captureCoordinate = shotFix?.let { Coordinate(it.longitude, it.latitude) },
    capturedAt = Instant.ofEpochMilli(capturedAtMillis),
    captureAccuracyMeters = shotFix?.accuracyMetres,
    selectionCoordinate = selectionFix?.let { Coordinate(it.longitude, it.latitude) },
    selectionAccuracyMeters = selectionFix?.accuracyMetres,
) { file.inputStream() }
