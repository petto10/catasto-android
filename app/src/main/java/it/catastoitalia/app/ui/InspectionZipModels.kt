package it.catastoitalia.app.ui

enum class InspectionZipPart(val label: String) {
    PDF("Relazione PDF"),
    DOCX("Relazione Word"),
    ORIGINALS("Fotografie originali"),
    STAMPED("Fotografie con riferimenti"),
    MAPS("Estratti cartografici PNG"),
    TECHNICAL("Dati tecnici e annotazioni"),
    GPS("Coordinate e informazioni GPS"),
    KML("Geometrie KML"),
    GPX("Geometrie GPX"),
    GEOJSON("Geometrie GeoJSON"),
}

internal val DEFAULT_INSPECTION_ZIP = setOf(InspectionZipPart.PDF, InspectionZipPart.TECHNICAL)

data class InspectionZipReady(
    val token: String,
    val title: String,
    val bytes: Long,
    val contents: Map<InspectionZipPart, Int>,
)

data class InspectionZipState(
    val selections: Set<InspectionZipPart> = DEFAULT_INSPECTION_ZIP,
    val preparingInspection: String? = null,
    val ready: InspectionZipReady? = null,
)
