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
            val overview = payload.inspectionId != null || payload.parcels.size != 1
            if (overview) overview(config.sections, payload)
            var photoNumber = 1
            payload.parcels.forEachIndexed { index, item ->
                if (overview) pageBreak()
                val photos = item.photos.numbered(photoNumber)
                photoNumber += photos.size
                parcel(item, config, index + 1, photos)
            }
            if (config.sections.photos) photographs("Fotografie del sopralluogo", payload.photos.numbered(photoNumber), config)
            projectNotes(config.sections, payload)
            if (config.sections.signature) signature()
            text("Fonti", "Heading2")
            text(CADASTRAL_CREDIT, "Caption")
            text("creativecommons.org/licenses/by/4.0/ · github.com/petto10/catasto-data", "Caption")
        }
    }
}

private fun DocxPackage.overview(sections: ReportSections, payload: ReportPayload) {
    text("Riepilogo del sopralluogo", "Heading1")
    val counts = buildList {
        add("Mappali · ${payload.parcels.size}")
        if (sections.photos) add("Fotografie · ${payload.parcels.sumOf { it.photos.size } + payload.photos.size}")
    }
    text(counts.joinToString("     |     "))
    if (sections.cartography && payload.parcels.isNotEmpty()) {
        text("Inquadramento catastale generale", "Heading2")
        image(ReportCartography.overviewBitmap(payload.parcels), "Inquadramento catastale generale", 495.0, 257.0)
    }
    text("Particelle incluse", "Heading2")
    if (payload.parcels.isEmpty()) {
        text("Nessuna particella associata.")
    } else {
        val headers = listOf("N.", "Comune catastale", "Foglio", "Riferimento")
        val widths = listOf(610, 3390, 1050, 4956)
        val photoWidth = 900
        val rows = payload.parcels.mapIndexed { index, item ->
            val parcel = item.parcel
            val line = listOf((index + 1).toString(), "${item.municipalityName} (${parcel.key.municipalityCode})",
                parcel.sheet?.toString() ?: "—", parcel.reference)
            if (sections.photos) line + item.photos.size.toString() else line
        }
        table(
            if (sections.photos) headers + "Foto" else headers,
            rows,
            if (sections.photos) widths.dropLast(1) + (widths.last() - photoWidth) + photoWidth else widths,
        )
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

private fun DocxPackage.parcel(item: ReportParcel, config: ReportConfig, index: Int, photos: List<NumberedReportPhoto>) {
    val sections = config.sections
    val parcel = item.parcel
    val title = "${item.municipalityName} · ${parcel.reference}"
    text("Mappale $index · $title", "Heading1")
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
        val mapped = if (sections.photos && sections.gps && sections.coordinates) photos else emptyList()
        image(ReportCartography.bitmap(item, sections.gps, mapped), "Estratto catastale $title", 495.0, 257.0)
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
    if (sections.photos) photographs("Fotografie del mappale", photos, config)
}

private fun DocxPackage.projectNotes(sections: ReportSections, payload: ReportPayload) {
    if (sections.measurements && payload.measurements.isNotEmpty()) {
        text("Misurazioni del sopralluogo", "Heading1")
        val rows = payload.measurements.map { measured ->
            listOf(measured.title, measured.distanceMeters?.let { "${reportNumber(it, 2)} m" } ?: "—",
                measured.areaSquareMeters?.let { "${reportNumber(it, 2)} m²" } ?: "—")
        }
        table(listOf("Misurazione", "Distanza", "Superficie"), rows, listOf(4406, 2800, 2800))
    }
    if (sections.notes) {
        notes("Annotazioni del sopralluogo", payload.notes)
        notes("Conclusioni", payload.conclusions)
        notes("Interventi suggeriti", payload.suggestedInterventions)
    }
}

private fun DocxPackage.notes(title: String, content: String?) {
    if (!content.isNullOrBlank()) {
        text(title, "Heading1")
        text(content)
    }
}

private fun DocxPackage.photographs(title: String, photos: List<NumberedReportPhoto>, config: ReportConfig) {
    val compact = config.photoLayout == ReportPhotoLayout.TWO_PER_ROW
    val fullPage = config.photoLayout == ReportPhotoLayout.FULL_PAGE
    val columns = if (compact) 2 else 1
    val height = when (config.photoLayout) {
        ReportPhotoLayout.ONE_PER_ROW -> 196.0
        ReportPhotoLayout.TWO_PER_ROW -> 146.0
        ReportPhotoLayout.FULL_PAGE -> 400.0
    }
    photos.chunked(columns).forEachIndexed { index, row ->
        if (fullPage) pageBreak()
        if (index == 0) text(title, "Heading2")
        val descriptions = row.map { it.description(config.sections, compact) }
        if (fullPage) {
            photograph(row.single(), config.sections, descriptions.single().first, 495.0, height)
        } else {
            val width = if (compact) 240.0 else 489.0
            val cells = row.zip(descriptions).map { (photo, description) ->
                val write: DocxPackage.() -> Unit = { photograph(photo, config.sections, description.first, width, height) }
                write
            }
            photoRow(columns, cells)
        }
        row.zip(descriptions).forEach { (photo, description) ->
            notes("${photo.title} · Descrizione (continua)", description.second)
        }
        if (fullPage) pageBreak()
    }
}

private fun DocxPackage.photograph(photo: NumberedReportPhoto, sections: ReportSections, description: String, width: Double, height: Double) {
    text(photo.title, "PhotoTitle")
    val pixels = decodeImage(photo.image, 1_200)
    if (pixels == null) text("Immagine non disponibile.", "PhotoCaption")
    else image(pixels, photo.title, width, height, jpeg = true, keepWithNext = true)
    text(description, "PhotoCaption")
    val details = photo.metadata(sections)
    details.forEachIndexed { index, detail ->
        text(detail, if (index == details.lastIndex) "Caption" else "PhotoCaption")
    }
}
