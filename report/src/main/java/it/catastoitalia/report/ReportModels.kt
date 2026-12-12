package it.catastoitalia.report

import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.Parcel
import it.catastoitalia.cadastre.Polygon
import java.io.InputStream
import java.time.Instant

data class ReportConfig(
    val title: String = "Relazione catastale",
    val studio: String = "",
    val professional: String = "",
    val header: String = "",
    val logo: ReportImage? = null,
    val sections: ReportSections = ReportSections(),
    val office: String = "",
    val photoLayout: ReportPhotoLayout = ReportPhotoLayout.ONE_PER_ROW,
)

enum class ReportPhotoLayout { ONE_PER_ROW, TWO_PER_ROW, FULL_PAGE }

data class ReportSections(
    val cartography: Boolean = true,
    val coordinates: Boolean = true,
    val gps: Boolean = true,
    val measurements: Boolean = true,
    val notes: Boolean = true,
    val photos: Boolean = true,
    val qrCode: Boolean = true,
    val signature: Boolean = true,
)

data class ReportPayload(
    val parcels: List<ReportParcel>,
    val generatedAt: Instant = Instant.now(),
    val projectName: String? = null,
    val notes: String? = null,
    val photos: List<ReportImage> = emptyList(),
    val measurements: List<ReportMeasurement> = emptyList(),
    val reportId: String? = null,
    val inspectionId: String? = null,
    val inspectionDate: Instant? = null,
    val category: String? = null,
    val operator: ReportOperator? = null,
    val conclusions: String? = null,
    val suggestedInterventions: String? = null,
)

data class ReportOperator(
    val name: String,
    val qualification: String,
    val organization: String = "",
    val office: String = "",
    val identifier: String = "",
    val registration: String = "",
    val contact: String = "",
) {
    internal fun details(config: ReportConfig): List<Pair<String, String>> = listOf(
        "Operatore" to name.unlessAlreadyShown(config.professional),
        "Qualifica" to qualification,
        "Ente" to organization.unlessAlreadyShown(config.studio),
        "Ufficio" to office.unlessAlreadyShown(config.office),
        "Matricola o identificativo" to identifier,
        "Iscrizione all’albo" to registration,
        "Recapito professionale" to contact,
    ).filter { (_, value) -> value.isNotBlank() }
}

private fun String.unlessAlreadyShown(displayed: String): String =
    if (trim().equals(displayed.trim(), ignoreCase = true)) "" else this

data class ReportParcel(
    val parcel: Parcel,
    val municipalityName: String,
    val regionName: String? = null,
    val territoryName: String? = null,
    val dataUpdatedAt: String? = null,
    val gps: ReportGps? = null,
    val notes: String? = null,
    val photos: List<ReportImage> = emptyList(),
    val nearbyBoundaries: List<Polygon> = emptyList(),
    val provinceCode: String? = null,
    val selectionOrigin: String? = null,
    val sourceBuiltAt: String? = null,
)

/** Reopens the same local image for bounded decoding and optional EXIF orientation. */
data class ReportImage(
    val caption: String = "",
    val captureCoordinate: Coordinate? = null,
    val capturedAt: Instant? = null,
    val captureAccuracyMeters: Double? = null,
    val selectionCoordinate: Coordinate? = null,
    val selectionAccuracyMeters: Double? = null,
    /** A recent satellite fix recorded independently immediately before opening the camera. */
    val preCaptureGps: ReportGps? = null,
    val open: () -> InputStream,
)

data class ReportGps(
    val coordinate: Coordinate,
    val accuracyMeters: Double? = null,
    val assessment: String? = null,
    val boundaryDistanceMeters: Double? = null,
    val capturedAt: Instant? = null,
) {
    init {
        require(accuracyMeters == null || (accuracyMeters.isFinite() && accuracyMeters > 0))
    }
}

data class ReportMeasurement(
    val title: String,
    val distanceMeters: Double? = null,
    val areaSquareMeters: Double? = null,
)
