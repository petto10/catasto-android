package it.catastoitalia.app

import it.catastoitalia.app.ui.ExportFormat
import it.catastoitalia.app.ui.InspectionZipPart
import it.catastoitalia.cadastre.Polygon
import it.catastoitalia.report.DocxReport
import it.catastoitalia.report.PdfReport
import it.catastoitalia.report.ReportCartography
import it.catastoitalia.report.ReportConfig
import it.catastoitalia.report.ReportPayload
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyInspection
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyPhoto
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.time.Instant
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

/** Streams one snapshot into a ZIP. Consent and the lifetime of the resulting file belong to the caller. */
internal object InspectionZip {
    fun write(
        output: OutputStream,
        inspection: SurveyInspection,
        selected: Set<InspectionZipPart>,
        report: Pair<ReportConfig, ReportPayload>?,
        originalPhoto: (SurveyPhoto) -> File,
        stampedPhoto: (SurveyPhoto) -> File,
        nearbyBoundaries: (SurveyParcel) -> List<Polygon>,
    ): Map<InspectionZipPart, Int> {
        require(selected.isNotEmpty())
        val includesDocuments = InspectionZipPart.PDF in selected || InspectionZipPart.DOCX in selected
        require(!includesDocuments || report != null)
        val counts = linkedMapOf<InspectionZipPart, Int>()
        ZipOutputStream(EntryStream(output).buffered()).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            fun add(part: InspectionZipPart, path: String, write: (OutputStream) -> Unit) {
                zip.write(path, write)
                counts[part] = (counts[part] ?: 0) + 1
            }
            if (report != null && InspectionZipPart.PDF in selected) {
                add(InspectionZipPart.PDF, "documenti/relazione.pdf") { PdfReport.generate(it, report.first, report.second) }
            }
            if (report != null && InspectionZipPart.DOCX in selected) {
                add(InspectionZipPart.DOCX, "documenti/relazione.docx") { DocxReport.generate(it, report.first, report.second) }
            }
            if (InspectionZipPart.TECHNICAL in selected) {
                add(InspectionZipPart.TECHNICAL, "dati/tecnici.json") { it.writeJson(inspection.technical()) }
            }
            if (InspectionZipPart.GPS in selected) {
                add(InspectionZipPart.GPS, "dati/gps.json") { it.writeJson(inspection.gps()) }
            }

            val geoFormats = listOf(
                Triple(InspectionZipPart.KML, ExportFormat.KML, "kml"),
                Triple(InspectionZipPart.GPX, ExportFormat.GPX, "gpx"),
                Triple(InspectionZipPart.GEOJSON, ExportFormat.GEOJSON, "geojson"),
            ).filter { it.first in selected }
            val maps = InspectionZipPart.MAPS in selected
            for ((index, entry) in inspection.entries.withIndex()) {
                if (!maps && geoFormats.isEmpty()) break
                if (!entry.parcel.hasArchivedGeometry) continue
                val base = "${index + 1}-${entry.parcel.reference.safeZipName()}"
                if (maps) {
                    val map = entry.snapshot().forReport(nearby = nearbyBoundaries(entry.parcel))
                    add(InspectionZipPart.MAPS, "estratti/$base.png") {
                        ReportCartography.writePng(it, map, includeGps = InspectionZipPart.GPS in selected)
                    }
                }
                if (geoFormats.isNotEmpty()) {
                    val parcel = entry.parcel.geometryParcel()
                    for ((part, format, extension) in geoFormats) {
                        add(part, "geometrie/$extension/$base.$extension") { parcel.export(format, it) }
                    }
                }
            }

            for ((index, photo) in inspection.photos.distinctBy(SurveyPhoto::id).withIndex()) {
                val base = "${index + 1}-${photo.id.safeZipName()}"
                if (InspectionZipPart.ORIGINALS in selected) {
                    add(InspectionZipPart.ORIGINALS, "foto/originali/$base.jpg") { originalPhoto(photo).copyInto(it) }
                }
                if (InspectionZipPart.STAMPED in selected) {
                    add(InspectionZipPart.STAMPED, "foto/riferimenti/$base.jpg") { stampedPhoto(photo).copyInto(it) }
                }
            }
            require(counts.isNotEmpty()) { "Nessun dato disponibile per le sezioni selezionate." }
            zip.write("manifest.json") {
                it.writeJson(JSONObject()
                    .put("versione_formato", 1)
                    .put("sopralluogo_id", inspection.id)
                    .put("attribuzione", CADASTRE_ATTRIBUTION)
                    .put("licenza", "https://creativecommons.org/licenses/by/4.0/")
                    .put("contenuti", JSONObject(counts.mapKeys { (part, _) -> part.name.lowercase() })))
            }
        }
        return counts.toMap()
    }
}

internal fun String.safeZipName(): String = replace(Regex("[^A-Za-z0-9._-]"), "_")
    .trim('.', '-', '_').take(64).ifBlank { "elemento" }

internal val SurveyParcel.hasArchivedGeometry: Boolean
    get() = !geometryGeoJson.isNullOrBlank() && latitude != null && longitude != null

private fun SurveyInspection.technical(): JSONObject = JSONObject()
    .put("id", id)
    .put("titolo", title)
    .put("tipologia", category?.name ?: JSONObject.NULL)
    .put("data", Instant.ofEpochMilli(dateMillis).toString())
    .put("descrizione", description)
    .put("annotazioni", notes)
    .put("operatore", operator?.let { value ->
        JSONObject()
            .put("nome", value.fullName)
            .put("qualifica_autodichiarata", value.qualification)
            .put("ente", value.organization)
            .put("ufficio", value.office)
            .put("identificativo", value.employeeId)
            .put("albo", value.registration)
            .put("recapito", value.contact)
    } ?: JSONObject.NULL)
    .put("riferimenti", JSONArray(entries.map { entry ->
        val parcel = entry.parcel
        JSONObject()
            .put("id", entry.id)
            .put("comune", parcel.municipality)
            .put("comune_catastale", parcel.cadastralCode)
            .put("provincia", parcel.provinceCode ?: JSONObject.NULL)
            .put("riferimento", parcel.reference)
            .put("sezione", parcel.section)
            .put("foglio", parcel.sheet ?: JSONObject.NULL)
            .put("particella", parcel.parcel)
            .put("allegato", parcel.annex)
            .put("sviluppo", parcel.development)
            .put("superficie_geometrica_m2", parcel.areaSquareMetres ?: JSONObject.NULL)
            .put("perimetro_m", parcel.perimeterMetres ?: JSONObject.NULL)
            .put("versione_pacchetto", parcel.sourceVersion)
            .put("data_cartografia", parcel.sourceDate ?: JSONObject.NULL)
            .put("origine_selezione", entry.origin.name)
            .put("annotazioni", entry.notes)
    }))
    .put("fotografie", JSONArray(photos.distinctBy(SurveyPhoto::id).map { photo ->
        JSONObject()
            .put("id", photo.id)
            .put("mappale_id", photo.entryId ?: JSONObject.NULL)
            .put("riferimento", photo.parcel?.reference ?: JSONObject.NULL)
            .put("data_scatto", Instant.ofEpochMilli(photo.capturedAtMillis).toString())
            .put("annotazioni", photo.notes)
    }))

private fun SurveyInspection.gps(): JSONObject = JSONObject()
    .put("sistema_coordinate", "WGS 84 (EPSG:4326)")
    .put("riferimenti", JSONArray(entries.map { entry ->
        JSONObject()
            .put("id", entry.id)
            .put("riferimento", entry.parcel.reference)
            .put("posizione_operatore", entry.fix.asJson())
            .put("punto_rappresentativo_mappale", entry.parcel.latitude?.let {
                JSONObject().put("latitudine", it).put("longitudine", entry.parcel.longitude)
            } ?: JSONObject.NULL)
    }))
    .put("fotografie", JSONArray(photos.distinctBy(SurveyPhoto::id).map { photo ->
        JSONObject()
            .put("id", photo.id)
            .put("mappale_id", photo.entryId ?: JSONObject.NULL)
            .put("riferimento", photo.parcel?.reference ?: JSONObject.NULL)
            .put("data_scatto", Instant.ofEpochMilli(photo.capturedAtMillis).toString())
            .put("posizione_selezione", photo.selectionFix.asJson())
            .put("posizione_scatto", photo.shotFix.asJson())
    }))

private fun SurveyFix?.asJson(): Any = this?.let { fix ->
    JSONObject()
        .put("latitudine", fix.latitude)
        .put("longitudine", fix.longitude)
        .put("precisione_m", fix.accuracyMetres ?: JSONObject.NULL)
        .put("data_rilevazione", Instant.ofEpochMilli(fix.timestampMillis).toString())
        .put("affidabilita", fix.assessment ?: JSONObject.NULL)
        .put("distanza_confine_m", fix.boundaryDistanceMetres ?: JSONObject.NULL)
} ?: JSONObject.NULL

private fun OutputStream.writeJson(value: JSONObject) = write(value.toString(2).toByteArray(Charsets.UTF_8))

private fun File.copyInto(stream: OutputStream) {
    inputStream().buffered().use { it.copyTo(stream) }
}

private fun ZipOutputStream.write(path: String, body: (OutputStream) -> Unit) {
    putNextEntry(ZipEntry(path))
    body(EntryStream(this))
    closeEntry()
}

/** Nested document writers may close their stream before the remaining entries are written. */
private class EntryStream(stream: OutputStream) : FilterOutputStream(stream) {
    override fun write(buffer: ByteArray, offset: Int, length: Int) = out.write(buffer, offset, length)
    override fun close() = flush()
}
