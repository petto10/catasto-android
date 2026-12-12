package it.catastoitalia.report

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.text.StaticLayout
import it.catastoitalia.cadastre.Coordinate
import java.io.OutputStream
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val italian = Locale.ITALY
private val timestampFormat = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", italian)
    .withZone(ZoneId.of("Europe/Rome"))
internal const val CADASTRAL_CREDIT = "Cartografia catastale © Agenzia delle Entrate, CC BY 4.0. Elaborazione catasto-data."

/** Creates an A4 document from local snapshots. The caller owns [OutputStream] and threading. */
object PdfReport {
    fun generate(output: OutputStream, config: ReportConfig, payload: ReportPayload) {
        require(payload.parcels.isNotEmpty() || payload.inspectionId != null || !payload.projectName.isNullOrBlank()) {
            "Il rapporto richiede una particella o un sopralluogo."
        }
        val pages = planReport(config, payload)
        val logo = config.logo?.let { decodeImage(it, 400) }
        val document = PdfDocument()
        try {
            pages.forEachIndexed { index, draft ->
                val page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, index + 1).create())
                try {
                    page.canvas.drawColor(Ink.paper)
                    page.canvas.drawHeader(config, payload, logo, draft.label)
                    draft.blocks.forEach { draw -> draw(page.canvas) }
                    page.canvas.drawFooter(index + 1, pages.size)
                } finally {
                    document.finishPage(page)
                }
            }
            document.writeTo(output)
        } finally {
            document.close()
            logo?.recycle()
        }
    }
}

private fun planReport(config: ReportConfig, payload: ReportPayload): List<ReportPages.Page> {
    val sections = config.sections
    val pages = ReportPages()
    val overview = payload.inspectionId != null || payload.parcels.size != 1
    if (overview) {
        pages.begin("Riepilogo del sopralluogo")
        pages.inspectionContext(config, payload)
        val counts = buildList {
            add("Mappali · ${payload.parcels.size}")
            if (sections.photos) add("Fotografie · ${payload.parcels.sumOf { it.photos.size } + payload.photos.size}")
        }
        pages.text(counts.joinToString("     |     "))
        if (sections.cartography && payload.parcels.isNotEmpty()) {
            pages.heading("Inquadramento catastale generale")
            pages.block(MAP_BLOCK_HEIGHT) { canvas, top -> canvas.drawReportOverview(payload.parcels, top) }
        }
        pages.heading("Particelle incluse")
        if (payload.parcels.isEmpty()) pages.text("Nessuna particella associata.")
        payload.parcels.forEachIndexed { index, item ->
            val photos = if (sections.photos) " · Foto ${item.photos.size}" else ""
            pages.text("${index + 1}. ${item.municipalityName} · ${item.parcel.reference}$photos")
        }
    }
    var photoNumber = 1
    payload.parcels.forEachIndexed { index, item ->
        val label = if (overview) "Mappale ${index + 1} di ${payload.parcels.size}" else "Scheda della particella"
        val photos = item.photos.numbered(photoNumber)
        photoNumber += photos.size
        pages.begin(label)
        if (!overview) pages.inspectionContext(config, payload)
        pages.cadastralIdentity(item, sections.measurements)
        if (sections.cartography) {
            pages.heading("Estratto vettoriale indicativo")
            pages.block(MAP_BLOCK_HEIGHT) { canvas, top ->
                val mapped = if (sections.photos && sections.gps && sections.coordinates) photos else emptyList()
                canvas.drawReportMap(item, item.gps.takeIf { sections.gps }, top, mapped)
            }
        }
        if (sections.coordinates || sections.qrCode) pages.coordinateReference(item, sections)
        if (sections.gps) pages.position(item)
        if (sections.notes) pages.notes("Note sulla particella", item.notes)
        if (sections.photos) pages.photographs(photos, config, "Fotografie del mappale")
    }
    if (sections.photos) pages.photographs(payload.photos.numbered(photoNumber), config, "Fotografie del sopralluogo")
    pages.projectSections(sections, payload)
    if (sections.signature) {
        pages.block(58f) { canvas, top ->
            canvas.drawLine(MARGIN, top + 44, MARGIN + 235, top + 44, stroke(Ink.muted, 0.65f))
            canvas.putText("Firma del professionista", MARGIN, top + 48, 235f, 9.5f, Ink.muted)
        }
    }
    return pages.pages
}

private fun ReportPages.inspectionContext(config: ReportConfig, payload: ReportPayload) {
    payload.category?.takeIf(String::isNotBlank)?.let { heading("Tipologia del sopralluogo · $it") }
    val details = payload.operator?.details(config).orEmpty()
    if (details.isNotEmpty()) {
        heading("Dati dell’operatore")
        details.forEach { (label, value) -> text("$label · $value") }
    }
}

private fun ReportPages.projectSections(sections: ReportSections, payload: ReportPayload) {
    if (sections.measurements && payload.measurements.isNotEmpty()) {
        heading("Misurazioni del sopralluogo")
        for (measurement in payload.measurements) {
            val metrics = listOfNotNull(
                measurement.distanceMeters?.let { "${reportNumber(it, 2)} m" },
                measurement.areaSquareMeters?.let { "${reportNumber(it, 2)} m²" },
            )
            text(listOf(measurement.title, metrics.joinToString(" · ")).filter(String::isNotBlank).joinToString("  |  "))
        }
    }
    if (sections.notes) {
        notes("Note del sopralluogo", payload.notes)
        notes("Conclusioni", payload.conclusions)
        notes("Interventi suggeriti", payload.suggestedInterventions)
    }
}

private fun ReportPages.cadastralIdentity(item: ReportParcel, includeArea: Boolean) {
    val parcel = item.parcel
    val administrative = listOfNotNull(item.municipalityName, item.provinceCode?.takeIf(String::isNotBlank), item.regionName)
        .joinToString(" · ")
    val territory = item.territoryName?.takeIf(String::isNotBlank)?.let { "Area di download ${it}" }
    val metrics = listOfNotNull(
        parcel.areaSquareMeters?.let { "Superficie geometrica ${reportNumber(it, 2)} m²" },
        parcel.perimeterMeters?.let { "Perimetro ${reportNumber(it, 2)} m" },
    ).joinToString("   ·   ")
    val sourceVersion = "Versione pacchetto ${parcel.key.version}"
    val datasetDates = listOfNotNull(
        item.dataUpdatedAt?.takeIf(String::isNotBlank)?.let { "Fornitura ${it}" },
        item.sourceBuiltAt?.takeIf(String::isNotBlank)?.let { "Pacchetto costruito ${it}" },
    ).joinToString("   ·   ")
    val identifiers = "Comune catastale ${parcel.key.municipalityCode}   ·   Sezione ${parcel.section.ifBlank { "—" }}   ·   " +
        "Foglio ${parcel.sheet ?: "—"}   ·   Particella ${parcel.number}"
    val attributes = listOfNotNull(
        "Allegato ${parcel.annex.ifBlank { "—" }}",
        "Sviluppo ${parcel.development.ifBlank { "—" }}",
        territory,
        item.selectionOrigin?.takeIf(String::isNotBlank)?.let { "Selezione ${it}" },
    ).joinToString("   ·   ")
    val width = CONTENT_WIDTH - 26
    val lines = listOfNotNull(
        textLayout(administrative, width, 10.5f, Ink.green, bold = true, maxLines = 2),
        textLayout(parcel.reference, width, 20f, Ink.deep, bold = true, maxLines = 2),
        textLayout(identifiers, width, 10.2f, bold = true, maxLines = 2),
        textLayout(attributes, width, 9.3f, Ink.muted, maxLines = 2),
        metrics.takeIf { includeArea && it.isNotEmpty() }?.let { textLayout(it, width, 9.8f, bold = true, maxLines = 2) },
        textLayout(sourceVersion, width, 8.6f, Ink.muted, maxLines = 2),
        textLayout(datasetDates.ifBlank { "Data della fornitura non disponibile" }, width, 8.6f, Ink.muted, maxLines = 2),
    )
    val height = 20f + lines.sumOf { it.height + 4 }
    block(height + 8f) { canvas, top ->
        val rect = RectF(MARGIN, top, PAGE_WIDTH - MARGIN, top + height)
        canvas.card(rect)
        var y = top + 10f
        lines.forEach { layout ->
            canvas.drawLayout(layout, MARGIN + 13f, y)
            y += layout.height + 4
        }
    }
}

private fun ReportPages.coordinateReference(item: ReportParcel, sections: ReportSections) {
    val coordinate = item.parcel.coordinate
    val height = if (sections.qrCode) 94f else 61f
    block(height) { canvas, top ->
        canvas.card(RectF(MARGIN, top, PAGE_WIDTH - MARGIN, top + height - 8), Ink.paper)
        val width = CONTENT_WIDTH - if (sections.qrCode) 120f else 26f
        val left = MARGIN + 13
        canvas.putText("Riferimento geografico", left, top + 10, width, 11.6f, Ink.deep, bold = true)
        if (sections.coordinates) {
            canvas.putText(pointText(coordinate), left, top + 26, width, 10.2f)
            canvas.putText("Coordinate WGS 84 · Punto rappresentativo della particella", left, top + 42, width, 8.5f, Ink.muted)
        }
        if (sections.qrCode) {
            canvas.drawCoordinateQr(coordinate, PAGE_WIDTH - MARGIN - 83, top + 1, 76f)
            canvas.putText("Scansiona il QR per leggere il punto della particella.", left, top + if (sections.coordinates) 62 else 27,
                width, 8.8f, Ink.muted, maxLines = 2)
        }
    }
}

private fun ReportPages.position(item: ReportParcel) {
    heading("Posizione GPS e precisione")
    val gps = item.gps
    if (gps == null) {
        text("La selezione salvata non ha un rilevamento GPS associato.", color = Ink.muted)
        return
    }
    text("Posizione dell’operatore · ${pointText(gps.coordinate)}")
    val precision = gps.accuracyMeters?.let { "Precisione stimata ± ${reportNumber(it, 1)} m" }
        ?: "Precisione stimata non disponibile"
    val context = listOfNotNull(
        precision,
        gps.capturedAt?.let { "Rilevata il ${timestampFormat.format(it)}" },
        gps.boundaryDistanceMeters?.let { "Distanza stimata dal confine ${reportNumber(it, 1)} m" },
        gps.assessment?.takeIf(String::isNotBlank)?.let { "Affidabilità GPS · $it" },
    )
    text(context.joinToString("   ·   "), size = 9.4f, color = Ink.muted)
}

private fun ReportPages.notes(title: String, notes: String?) {
    if (!notes.isNullOrBlank()) {
        heading(title)
        text(notes)
    }
}

private fun ReportPages.photographs(photos: List<NumberedReportPhoto>, config: ReportConfig, title: String) {
    val compact = config.photoLayout == ReportPhotoLayout.TWO_PER_ROW
    val fullPage = config.photoLayout == ReportPhotoLayout.FULL_PAGE
    val columns = if (compact) 2 else 1
    val gap = 12f
    val cellWidth = if (compact) (CONTENT_WIDTH - gap) / 2 else CONTENT_WIDTH
    val imageHeight = when (config.photoLayout) {
        ReportPhotoLayout.ONE_PER_ROW -> 196f
        ReportPhotoLayout.TWO_PER_ROW -> 146f
        ReportPhotoLayout.FULL_PAGE -> 400f
    }
    photos.chunked(columns).forEachIndexed { rowIndex, row ->
        if (fullPage) beginNewPage()
        val cells = row.map { photo ->
            val (description, more) = photo.description(config.sections, compact)
            val paragraphs = listOf(textLayout(photo.title, cellWidth, 11f, Ink.deep, bold = true)) +
                listOf(description.takeIf(String::isNotBlank)?.let { textLayout(it, cellWidth, 10f) }).filterNotNull() +
                photo.metadata(config.sections).map { textLayout(it, cellWidth, 9f, Ink.muted) }
            PhotoCell(photo, paragraphs, more)
        }
        val heading = if (rowIndex == 0) 24f else 0f
        val textHeight = cells.maxOf { cell -> cell.paragraphs.sumOf { it.height + 4 } }
        block(heading + imageHeight + textHeight + 16) { canvas, top ->
            if (heading > 0) canvas.putText(title, MARGIN, top + 2, CONTENT_WIDTH, 13f, Ink.deep, bold = true)
            cells.forEachIndexed { column, cell ->
                val left = MARGIN + column * (cellWidth + gap)
                val y = top + heading
                canvas.drawLayout(cell.paragraphs.first(), left, y)
                val imageTop = y + cell.paragraphs.first().height + 5f
                canvas.drawPhotograph(cell.photo.image, RectF(left, imageTop, left + cellWidth, imageTop + imageHeight))
                var captionTop = imageTop + imageHeight + 5f
                cell.paragraphs.drop(1).forEach { paragraph ->
                    canvas.drawLayout(paragraph, left, captionTop)
                    captionTop += paragraph.height + 4f
                }
            }
        }
        cells.forEach { cell -> notes("${cell.photo.title} · Descrizione (continua)", cell.continuation) }
        if (fullPage) reserveRestOfPage()
    }
}

private data class PhotoCell(val photo: NumberedReportPhoto, val paragraphs: List<StaticLayout>, val continuation: String)

private fun Canvas.drawPhotograph(image: ReportImage, bounds: RectF) {
    card(bounds, Ink.mapGround)
    val pixels = decodeImage(image, 1_200)
    if (pixels == null) {
        putText("Immagine non disponibile.", bounds.left + 12, bounds.top + 10, bounds.width() - 24, 10.5f, Ink.muted)
    } else {
        try {
            drawFitted(pixels, RectF(bounds).apply { inset(5f, 5f) })
        } finally {
            pixels.recycle()
        }
    }
}

private fun Canvas.drawHeader(config: ReportConfig, payload: ReportPayload, logo: Bitmap?, label: String) {
    val left = if (logo == null) MARGIN else MARGIN + 66
    val width = PAGE_WIDTH - MARGIN - left
    drawRect(0f, 0f, PAGE_WIDTH.toFloat(), 7f, fill(Ink.green))
    if (logo != null) {
        val rect = RectF(MARGIN, 22f, MARGIN + 55, 74f)
        drawFitted(logo, rect)
    }
    val organization = listOf(config.studio, config.office).filter(String::isNotBlank).joinToString(" · ")
    val heading = listOf(config.header, config.professional).filter(String::isNotBlank).joinToString(" · ")
    if (organization.isNotBlank() && heading.isNotBlank()) {
        putText(organization, left, 16f, width, 9f, Ink.green, bold = true)
        putText(heading, left, 29f, width, 9f, Ink.muted)
    } else {
        val first = organization.ifBlank { heading.ifBlank { "CATASTO ITALIA" } }
        putText(first, left, 24f, width, 9f, Ink.green, bold = true)
    }
    putText(config.title.trim().ifBlank { "Relazione catastale" }, left, 39f, width, 23f, Ink.deep, bold = true)
    val identity = listOfNotNull(
        payload.projectName?.takeIf(String::isNotBlank),
        (payload.reportId ?: payload.inspectionId)?.takeIf(String::isNotBlank)?.let { "ID ${it}" },
    )
    val headerDetail = (listOf(label) + identity).joinToString(" · ")
    putText(headerDetail, left, 70f, width, 10f, Ink.muted)
    val date = payload.inspectionDate?.let { "Sopralluogo ${timestampFormat.format(it)}   ·   " }.orEmpty()
    putText("${date}Generato ${timestampFormat.format(payload.generatedAt)}", left, 86f, width, 8.4f, Ink.muted)
    drawLine(MARGIN, 105f, PAGE_WIDTH - MARGIN, 105f, stroke(Ink.rule, 0.75f))
}

private fun Canvas.drawFooter(page: Int, total: Int) {
    drawLine(MARGIN, 779f, PAGE_WIDTH - MARGIN, 779f, stroke(Ink.rule, 0.75f))
    putText(CADASTRAL_CREDIT,
        MARGIN, 789f, CONTENT_WIDTH - 70f, 8f, Ink.deep)
    putText("Pagina $page di $total", PAGE_WIDTH - MARGIN - 70, 789f, 70f, 8f, Ink.deep, bold = true, right = true)
    putText("creativecommons.org/licenses/by/4.0/  ·  github.com/petto10/catasto-data",
        MARGIN, 801f, CONTENT_WIDTH, 8f, Ink.muted)
}

internal fun reportNumber(value: Double, decimals: Int): String =
    NumberFormat.getNumberInstance(italian).apply { maximumFractionDigits = decimals }.format(value)

internal fun reportDate(instant: Instant): String = timestampFormat.format(instant)

internal fun pointText(point: Coordinate): String {
    val axis = NumberFormat.getNumberInstance(italian).apply {
        isGroupingUsed = false
        minimumFractionDigits = 6
        maximumFractionDigits = 6
    }
    return "Lat ${axis.format(point.latitude)}°   Lon ${axis.format(point.longitude)}°"
}
