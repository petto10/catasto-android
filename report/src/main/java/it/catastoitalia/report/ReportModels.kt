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
)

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
)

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
