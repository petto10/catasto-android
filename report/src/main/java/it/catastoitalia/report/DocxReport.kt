package it.catastoitalia.report

import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.OutputStream

/** Generates editable WordprocessingML, with a bitmap only for each map, logo, photo or QR code. */
object DocxReport {
    const val MIME_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    fun generate(output: OutputStream, config: ReportConfig, payload: ReportPayload) {
        require(payload.parcels.isNotEmpty() || payload.inspectionId != null || !payload.projectName.isNullOrBlank()) {
            "Il rapporto richiede una particella o un sopralluogo."
        }
        writeDocx(output) {
            header(config, payload)
            if (payload.parcels.isNotEmpty()) {
                text("Particelle incluse", "Heading1")
                table(
                    listOf("Comune catastale", "Foglio", "Particella", "Riferimento"),
                    payload.parcels.map { item ->
                        val parcel = item.parcel
                        listOf("${item.municipalityName} (${parcel.key.municipalityCode})",
                            parcel.sheet?.toString() ?: "—", parcel.number, parcel.reference)
                    },
                    listOf(3480, 1200, 1320, 4006),
                )
                payload.parcels.forEach { parcel(it, config.sections) }
            }
            projectNotes(config.sections, payload)
            if (config.sections.signature) signature()
            text("Fonti", "Heading2")
            text(CADASTRAL_CREDIT, "Caption")
            text("creativecommons.org/licenses/by/4.0/ · github.com/petto10/catasto-data", "Caption")
        }
    }
}

private fun DocxPackage.header(config: ReportConfig, payload: ReportPayload) {
    config.logo?.let { decodeImage(it, 400) }?.let { image(it, "Logo", 120.0, 64.0) }
    text(listOf(config.studio, config.office).filter(String::isNotBlank).joinToString(" · "), "Letterhead")
    text(config.header, "Letterhead")
    text(config.title.trim().ifBlank { "Relazione catastale" }, "Title")
    text(config.professional, "Caption")
    text(payload.projectName.orEmpty(), "Heading1")
    val metadata = buildList {
        payload.inspectionId?.takeIf(String::isNotBlank)?.let { add("ID sopralluogo" to it) }
        payload.reportId?.takeIf { it.isNotBlank() && it != payload.inspectionId }?.let { add("ID relazione" to it) }
        payload.category?.takeIf(String::isNotBlank)?.let { add("Tipologia del sopralluogo" to it) }
        payload.inspectionDate?.let { add("Data del sopralluogo" to reportDate(it)) }
        add("Generato" to reportDate(payload.generatedAt))
        addAll(payload.operator?.details(config).orEmpty())
    }
    table(listOf("Informazione", "Valore"), metadata.map { (label, value) -> listOf(label, value) }, listOf(3400, 6606))
}

private fun DocxPackage.parcel(item: ReportParcel, sections: ReportSections) {
    val parcel = item.parcel
    val title = "${item.municipalityName} · ${parcel.reference}"
    text(title, "Heading1")
    val rows = buildList {
        add("Codice comune catastale" to parcel.key.municipalityCode)
        item.provinceCode?.takeIf(String::isNotBlank)?.let { add("Provincia" to it) }
        add("Sezione" to parcel.section.ifBlank { "—" })
        add("Foglio" to (parcel.sheet?.toString() ?: "—"))
        add("Particella" to parcel.number)
        parcel.annex.takeIf(String::isNotBlank)?.let { add("Allegato" to it) }
        parcel.development.takeIf(String::isNotBlank)?.let { add("Sviluppo" to it) }
        item.selectionOrigin?.takeIf(String::isNotBlank)?.let { add("Selezione" to it) }
        add("Versione pacchetto" to parcel.key.version)
        item.dataUpdatedAt?.takeIf(String::isNotBlank)?.let { add("Data della fornitura" to it) }
        item.sourceBuiltAt?.takeIf(String::isNotBlank)?.let { add("Pacchetto costruito" to it) }
        if (sections.measurements) {
            parcel.areaSquareMeters?.let { add("Superficie geometrica" to "${reportNumber(it, 2)} m²") }
            parcel.perimeterMeters?.let { add("Perimetro" to "${reportNumber(it, 2)} m") }
        }
        if (sections.coordinates) add("Punto rappresentativo WGS 84" to pointText(parcel.coordinate))
        if (sections.gps) {
            val gps = item.gps
            if (gps == null) {
                add("Posizione GPS" to "La selezione salvata non ha un rilevamento GPS associato.")
            } else {
                add("Posizione GPS dell’operatore" to pointText(gps.coordinate))
                add("Precisione stimata" to (gps.accuracyMeters?.let { "± ${reportNumber(it, 1)} m" } ?: "Non disponibile"))
                gps.capturedAt?.let { add("Rilevata" to reportDate(it)) }
                gps.boundaryDistanceMeters?.let { add("Distanza stimata dal confine" to "${reportNumber(it, 1)} m") }
                gps.assessment?.takeIf(String::isNotBlank)?.let { add("Affidabilità GPS" to it) }
            }
        }
    }
    table(listOf("Dati catastali", "Valore"), rows.map { (label, value) -> listOf(label, value) }, listOf(3400, 6606))
    if (sections.cartography) {
        text("Estratto vettoriale indicativo", "Heading2")
        image(ReportCartography.bitmap(item, sections.gps), "Estratto catastale $title", 495.0, 251.0)
    }
    if (sections.qrCode) {
        text("QR del punto rappresentativo", "Heading2")
        val qr = Bitmap.createBitmap(360, 360, Bitmap.Config.ARGB_8888)
        try {
            Canvas(qr).drawCoordinateQr(parcel.coordinate, 0f, 0f, 360f)
        } catch (error: Exception) {
            qr.recycle()
            throw error
        }
        image(qr, "QR del punto catastale $title", 100.0, 100.0)
    }
    if (sections.notes && !item.notes.isNullOrBlank()) {
        text("Annotazioni sul mappale", "Heading2")
        text(item.notes)
    }
    if (sections.photos) photographs("Fotografie del mappale", item.photos, sections)
}

private fun DocxPackage.projectNotes(sections: ReportSections, payload: ReportPayload) {
    if (sections.notes && !payload.notes.isNullOrBlank()) {
        text("Annotazioni del sopralluogo", "Heading1")
        text(payload.notes)
    }
    if (sections.measurements && payload.measurements.isNotEmpty()) {
        text("Misurazioni del sopralluogo", "Heading1")
        val rows = payload.measurements.map { measured ->
            listOf(measured.title, measured.distanceMeters?.let { "${reportNumber(it, 2)} m" } ?: "—",
                measured.areaSquareMeters?.let { "${reportNumber(it, 2)} m²" } ?: "—")
        }
        table(listOf("Misurazione", "Distanza", "Superficie"), rows, listOf(4406, 2800, 2800))
    }
    if (sections.photos) photographs("Fotografie del sopralluogo", payload.photos, sections)
}

private fun DocxPackage.photographs(title: String, images: List<ReportImage>, sections: ReportSections) {
    if (images.isEmpty()) return
    text(title, "Heading2")
    images.forEachIndexed { index, photo ->
        val pixels = decodeImage(photo, 1_600)
        if (pixels == null) text("Immagine ${index + 1} non disponibile.", "Caption")
        else image(pixels, "Fotografia ${index + 1}", 495.0, 285.0, jpeg = true)
        if (sections.notes) text(photo.caption)
        photo.capturedAt?.let { text("Scatto ${reportDate(it)}", "Caption") }
        if (sections.gps && sections.coordinates) {
            val records = listOf(
                Triple("Posizione di selezione", photo.selectionCoordinate, photo.selectionAccuracyMeters),
                Triple("Posizione di scatto", photo.captureCoordinate, photo.captureAccuracyMeters),
            )
            records.forEach { (label, point, accuracy) ->
                if (point != null) text(listOfNotNull(label, pointText(point), accuracy?.let { "± ${reportNumber(it, 1)} m" })
                    .joinToString(" · "), "Caption")
            }
        }
    }
}
