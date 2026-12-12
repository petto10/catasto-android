package it.catastoitalia.app

import it.catastoitalia.app.ui.ExportFormat
import it.catastoitalia.app.ui.InspectionZipPart
import it.catastoitalia.cadastre.Polygon
import it.catastoitalia.report.DocxReport
import it.catastoitalia.report.PdfReport
import it.catastoitalia.report.ReportCartography
import it.catastoitalia.report.ReportConfig
import it.catastoitalia.report.ReportParcel
import it.catastoitalia.report.ReportPayload
import it.catastoitalia.survey.SurveyEntry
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
        val orderedPhotos = inspection.photosInReportOrder()
        val photoNumbers = orderedPhotos.mapIndexed { index, photo -> photo.id to index + 1 }.toMap()
        val entryPaths = inspection.entries.mapIndexed { index, entry -> entry.id to entry.parcel.zipPath("scheda-${index + 1}") }.toMap()
        val relatedPhotos = orderedPhotos.groupBy(SurveyPhoto::entryId)
        val unlinkedPhotos = orderedPhotos.filter { it.entryId !in entryPaths.keys }
        val unlinkedPaths = unlinkedPhotos.mapNotNull(SurveyPhoto::currentParcel).distinctBy(SurveyParcel::exportKey)
            .mapIndexed { index, parcel -> parcel.exportKey() to parcel.zipPath("foto-${index + 1}") }.toMap()
        fun photoPath(photo: SurveyPhoto): String =
            photo.entryId?.let(entryPaths::get) ?: photo.currentParcel?.exportKey()?.let(unlinkedPaths::get) ?: "foto-generali"

        val counts = linkedMapOf<InspectionZipPart, Int>()
        ZipOutputStream(EntryStream(output).buffered()).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            fun add(part: InspectionZipPart, path: String, write: (OutputStream) -> Unit) {
                zip.write(path, write)
                counts[part] = (counts[part] ?: 0) + 1
            }
            if (report != null && InspectionZipPart.PDF in selected) {
                add(InspectionZipPart.PDF, "relazione.pdf") { PdfReport.generate(it, report.first, report.second) }
            }
            if (report != null && InspectionZipPart.DOCX in selected) {
                add(InspectionZipPart.DOCX, "relazione.docx") { DocxReport.generate(it, report.first, report.second) }
            }
            if (InspectionZipPart.TECHNICAL in selected) {
                add(InspectionZipPart.TECHNICAL, "sopralluogo.json") {
                    it.writeJson(inspection.technical(entryPaths, unlinkedPhotos.map { photo ->
                        photo.technical(photoNumbers.getValue(photo.id), photoPath(photo))
                    }))
                }
            }
            if (InspectionZipPart.GPS in selected) {
                add(InspectionZipPart.GPS, "gps.json") {
                    it.writeJson(inspection.gps(orderedPhotos, photoNumbers, entryPaths, ::photoPath))
                }
            }

            val geoFormats = listOf(
                Triple(InspectionZipPart.KML, ExportFormat.KML, "kml"),
                Triple(InspectionZipPart.GPX, ExportFormat.GPX, "gpx"),
                Triple(InspectionZipPart.GEOJSON, ExportFormat.GEOJSON, "geojson"),
            ).filter { it.first in selected }
            val maps = InspectionZipPart.MAPS in selected
            val includeGps = InspectionZipPart.GPS in selected
            val overview = mutableListOf<ReportParcel>()
            for (entry in inspection.entries) {
                val path = entryPaths.getValue(entry.id)
                val photos = relatedPhotos[entry.id].orEmpty()
                if (InspectionZipPart.TECHNICAL in selected) {
                    add(InspectionZipPart.TECHNICAL, "$path/dati-tecnici.json") {
                        it.writeJson(entry.technical(photos.map { photo -> photo.technical(photoNumbers.getValue(photo.id), path) }))
                    }
                }
                if (!maps && geoFormats.isEmpty()) continue
                if (!entry.parcel.hasArchivedGeometry) continue
                val parcel = entry.parcel.geometryParcel()
                if (maps) {
                    val plottedPhotos = if (includeGps) photos.map { photo ->
                        photo.forReport { originalPhoto(photo).inputStream() }
                    } else emptyList()
                    val map = entry.snapshot().forReport(
                        photos = plottedPhotos, nearby = nearbyBoundaries(entry.parcel), geometry = parcel,
                    )
                    add(InspectionZipPart.MAPS, "$path/estratto.png") {
                        ReportCartography.writePng(it, map, includeGps, photos.firstOrNull()?.let { photo ->
                            photoNumbers.getValue(photo.id)
                        } ?: 1)
                    }
                    overview += map.copy(gps = map.gps.takeIf { includeGps }, nearbyBoundaries = emptyList())
                }
                for ((part, format, extension) in geoFormats) {
                    add(part, "$path/geometria.$extension") { parcel.export(format, it) }
                }
            }
            if (overview.isNotEmpty()) {
                add(InspectionZipPart.MAPS, "estratto-generale.png") { ReportCartography.writeOverviewPng(it, overview) }
            }

            val filenameWidth = orderedPhotos.size.toString().length.coerceAtLeast(2)
            for (photo in orderedPhotos) {
                val number = photoNumbers.getValue(photo.id).toString().padStart(filenameWidth, '0')
                val path = "${photoPath(photo)}/foto"
                val base = "$number-${photo.id.safeZipName()}"
                if (InspectionZipPart.ORIGINALS in selected) {
                    add(InspectionZipPart.ORIGINALS, "$path/originali/$base.jpg") { originalPhoto(photo).copyInto(it) }
                }
                if (InspectionZipPart.STAMPED in selected) {
                    add(InspectionZipPart.STAMPED, "$path/riferimenti/$base.jpg") { stampedPhoto(photo).copyInto(it) }
                }
            }
            require(counts.isNotEmpty()) { "Nessun dato disponibile per le sezioni selezionate." }
            zip.write("manifest.json") {
                it.writeJson(JSONObject()
                    .put("versione_formato", 2)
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

private fun SurveyParcel.exportKey() = Triple(cadastralCode, sourceVersion, sourceFid)

private fun SurveyParcel.zipPath(suffix: String): String {
    val municipalityFolder = "${municipality.safeZipName()}-${cadastralCode.safeZipName()}"
    val sectionSuffix = section.takeIf(String::isNotBlank)?.let { "-sezione-${it.safeZipName()}" }.orEmpty()
    return "comuni/$municipalityFolder/foglio-${sheet ?: "nd"}$sectionSuffix/mappale-${parcel.safeZipName()}-$suffix"
}

private fun SurveyInspection.technical(entryPaths: Map<String, String>, otherPhotos: List<JSONObject>): JSONObject = JSONObject()
    .put("id", id)
    .put("titolo", title)
    .put("tipologia", category?.name ?: JSONObject.NULL)
    .put("data", Instant.ofEpochMilli(dateMillis).toString())
    .put("descrizione", description)
    .put("conclusioni", notes)
    .put("interventi_suggeriti", suggestedInterventions)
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
        JSONObject()
            .put("mappale_id", entry.id)
            .put("riferimento", entry.parcel.reference)
            .put("cartella", entryPaths.getValue(entry.id))
    }))
    .put("fotografie_non_collegate", JSONArray(otherPhotos))

private fun SurveyEntry.technical(photos: List<JSONObject>) = JSONObject()
    .put("id", id)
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
    .put("origine_selezione", origin.name)
    .put("annotazioni", inspectionNotes ?: notes)
    .put("fotografie", JSONArray(photos))

private fun SurveyPhoto.technical(number: Int, path: String) = JSONObject()
    .put("id", id)
    .put("numero", number)
    .put("cartella", path)
    .put("mappale_id", entryId ?: JSONObject.NULL)
    .put("riferimento_corrente", currentParcel?.reference ?: JSONObject.NULL)
    .put("riferimento_al_blocco", parcel?.reference ?: JSONObject.NULL)
    .put("data_scatto", Instant.ofEpochMilli(capturedAtMillis).toString())
    .put("descrizione", description)
    .put("annotazioni", notes)
    .put("correzioni_associazione", JSONArray(associationCorrections.map { correction ->
        JSONObject()
            .put("riferimento_precedente", correction.previousParcel?.reference ?: JSONObject.NULL)
            .put("nuovo_riferimento", correction.newParcel.reference)
            .put("data_correzione", Instant.ofEpochMilli(correction.changedAtMillis).toString())
    }))

private fun SurveyInspection.gps(
    orderedPhotos: List<SurveyPhoto>,
    photoNumbers: Map<String, Int>,
    entryPaths: Map<String, String>,
    photoPath: (SurveyPhoto) -> String,
): JSONObject = JSONObject()
    .put("sistema_coordinate", "WGS 84 (EPSG:4326)")
    .put("riferimenti", JSONArray(entries.map { entry ->
        JSONObject()
            .put("id", entry.id)
            .put("cartella", entryPaths.getValue(entry.id))
            .put("riferimento", entry.parcel.reference)
            .put("posizione_operatore", entry.fix.asJson())
            .put("punto_rappresentativo_mappale", entry.parcel.latitude?.let {
                JSONObject().put("latitudine", it).put("longitudine", entry.parcel.longitude)
            } ?: JSONObject.NULL)
    }))
    .put("fotografie", JSONArray(orderedPhotos.map { photo ->
        JSONObject()
            .put("id", photo.id)
            .put("numero", photoNumbers.getValue(photo.id))
            .put("cartella", photoPath(photo))
            .put("mappale_id", photo.entryId ?: JSONObject.NULL)
            .put("riferimento", photo.currentParcel?.reference ?: JSONObject.NULL)
            .put("data_scatto", Instant.ofEpochMilli(photo.capturedAtMillis).toString())
            .put("posizione_al_blocco", photo.selectionFix.asJson())
            .put("posizione_operatore_pre_fotocamera", photo.operatorFix.asJson())
            .put("posizione_scatto_exif", photo.shotFix.asJson())
            .put("fonte_posizione_foto", when {
                photo.shotFix != null -> "EXIF"
                photo.operatorFix != null -> "GNSS_PRE_FOTOCAMERA_STIMATA"
                else -> JSONObject.NULL
            })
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
