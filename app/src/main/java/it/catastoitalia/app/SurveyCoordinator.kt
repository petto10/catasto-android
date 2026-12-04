package it.catastoitalia.app

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import it.catastoitalia.app.ui.CaptureConfirmation
import it.catastoitalia.app.ui.CapturePrompt
import it.catastoitalia.app.ui.CaptureReferenceOption
import it.catastoitalia.app.ui.CaptureStart
import it.catastoitalia.app.ui.ExportFormat
import it.catastoitalia.app.ui.InspectionDraft
import it.catastoitalia.app.ui.InspectionInfo
import it.catastoitalia.app.ui.InspectionParcelInfo
import it.catastoitalia.app.ui.InspectionPhotoInfo
import it.catastoitalia.app.ui.ParcelInfo
import it.catastoitalia.app.ui.ParcelOrigin
import it.catastoitalia.app.ui.ReportOptions
import it.catastoitalia.app.ui.ReportSection
import it.catastoitalia.app.ui.ReportTarget
import it.catastoitalia.app.ui.SavedParcelInfo
import it.catastoitalia.app.ui.SurveyActions
import it.catastoitalia.app.ui.SurveyState
import it.catastoitalia.cadastre.Polygon
import it.catastoitalia.photo.PhotoStamp
import it.catastoitalia.photo.SurveyPhotoStore
import it.catastoitalia.report.PdfReport
import it.catastoitalia.report.ReportConfig
import it.catastoitalia.report.ReportImage
import it.catastoitalia.report.ReportPayload
import it.catastoitalia.report.ReportSections
import it.catastoitalia.survey.PendingCapture
import it.catastoitalia.survey.SurveyEntry
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyPhoto
import it.catastoitalia.survey.SurveyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

class SurveyShareProvider : FileProvider()

internal sealed interface SurveyEvent {
    data class OpenCamera(val uri: Uri) : SurveyEvent
    data class ShareText(val title: String, val text: String) : SurveyEvent
    data class ShareFile(val title: String, val mime: String, val uri: Uri) : SurveyEvent
    data class SaveFile(val name: String, val mime: String, val file: File) : SurveyEvent
}

internal class SurveyCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val snapshot: suspend (ParcelInfo, ParcelOrigin) -> SurveyReference?,
    private val currentCandidates: () -> List<ParcelInfo>,
    private val nearbyBoundaries: (SurveyParcel) -> List<Polygon>,
    private val needsConfirmation: (SurveyReference) -> Boolean,
    private val message: (String) -> Unit,
) {
    private val storage = SurveyStore(context)
    private val camera = SurveyPhotoStore(context)
    private val logo = File(context.filesDir, "survey/report-logo")
    private val output = File(context.cacheDir, "survey-export")
    private val _state = MutableStateFlow(SurveyState(reportLogoName = "Logo locale".takeIf { logo.isFile }))
    val state = _state.asStateFlow()
    private val outbound = Channel<SurveyEvent>(Channel.BUFFERED)
    val events = outbound.receiveAsFlow()
    private var choices: Map<String, CaptureChoice> = emptyMap()
    private var completingPhoto = false

    init {
        scope.launch {
            combine(storage.archive, storage.pending) { archive, pending -> archive to pending }
                .collect { (archive, pending) ->
                    val saved = archive.entries.map { entry ->
                        SavedParcelInfo(entry.id, entry.title, entry.notes, entry.snapshot().display(),
                            photos = entry.photos.mapNotNull(::photoInfo))
                    }
                    val inspections = archive.inspections.map { inspection ->
                        InspectionInfo(
                            inspection.id,
                            InspectionDraft(inspection.title, inspection.description,
                                Instant.ofEpochMilli(inspection.dateMillis).atZone(ZoneId.systemDefault()).toLocalDate(), inspection.notes),
                            inspection.entries.map { InspectionParcelInfo(it.id, it.snapshot().display()) },
                            inspection.photos.mapNotNull(::photoInfo),
                        )
                    }
                    val canRecover = pending?.let { storage.fileForOriginal(it).length() > 0L } == true
                    _state.update {
                        it.copy(savedParcels = saved, inspections = inspections, lockedReference = pending?.snapshot()?.display(),
                            canFinalizeInterruptedCapture = canRecover)
                    }
                }
        }
        scope.launch(Dispatchers.IO) {
            output.listFiles().orEmpty().filter {
                System.currentTimeMillis() - it.lastModified() > 7 * 24 * 60 * 60 * 1000L
            }.forEach { it.deleteRecursively() }
        }
    }

    val actions = SurveyActions(
        onArchiveParcel = { parcel, origin -> perform("Salvataggio del mappale non riuscito.") {
            val value = requireSnapshot(parcel, origin)
            storage.saveEntry(value.parcel, value.origin, value.fix)
            message("Mappale salvato nell’archivio.")
        } },
        onEditSavedParcel = { id, title, notes -> perform("Modifica del mappale non riuscita.") {
            storage.updateEntry(id, title, notes)
        } },
        onDeleteSavedParcel = { id -> perform("Eliminazione del mappale non riuscita.") { storage.deleteEntry(id) } },
        onShareSavedParcel = { id -> shareSaved(id) },
        onExportSavedParcel = { id, format -> exportSaved(id, format) },
        onSaveInspection = { id, draft -> saveInspection(id, draft) },
        onDeleteInspection = { id -> perform("Eliminazione del sopralluogo non riuscita.") { storage.deleteInspection(id) } },
        onAddInspectionParcel = { id, parcel, origin -> addInspectionParcel(id, parcel, origin) },
        onRemoveInspectionParcel = { inspectionId, entryId ->
            perform("Rimozione del mappale non riuscita.") { storage.unlinkEntry(inspectionId, entryId) }
        },
        onPrepareCapture = ::prepareCapture,
        onConfirmCapture = ::confirmCapture,
        onCancelCapture = ::cancelCapture,
        onFinalizeInterruptedCapture = ::resumeCapture,
        onEditPhoto = { _, id, notes -> perform("Salvataggio delle note non riuscito.") { storage.updatePhotoNotes(id, notes) } },
        onDeletePhoto = { _, id -> perform("Eliminazione della fotografia non riuscita.") { storage.deletePhoto(id) } },
        onSharePhoto = { _, id -> sharePhoto(id, original = false) },
        onShareOriginalPhoto = { id -> sharePhoto(id, original = true) },
        onClearReportLogo = ::clearLogo,
        onCreateReport = ::createReport,
    )

    private fun saveInspection(id: String?, draft: InspectionDraft) = perform("Salvataggio del sopralluogo non riuscito.") {
        val date = draft.date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (id == null) storage.saveInspection(draft.title, draft.description, date, draft.notes)
        else storage.updateInspection(id, draft.title, draft.description, date, draft.notes)
    }

    private fun addInspectionParcel(id: String, info: ParcelInfo, origin: ParcelOrigin) =
        perform("Impossibile aggiungere il mappale al sopralluogo.") {
            val value = requireSnapshot(info, origin)
            val linked = storage.archive.value.inspections.firstOrNull { it.id == id }?.entries.orEmpty()
            val identity = value.parcel.display().id
            if (linked.any { it.parcel.display().id == identity }) {
                message("Il mappale è già nel sopralluogo.")
                return@perform
            }
            val saved = storage.archive.value.entries.firstOrNull { it.parcel.display().id == identity }
            if (saved != null) storage.linkEntry(id, saved.id)
            else storage.saveEntry(value.parcel, value.origin, value.fix, inspectionId = id)
            message("Mappale aggiunto al sopralluogo.")
        }

    private fun prepareCapture(start: CaptureStart) = perform("Impossibile preparare il riferimento catastale.") {
        if (_state.value.captureInProgress || storage.pendingCapture() != null) {
            message("Completa o annulla la fotografia già avviata.")
            return@perform
        }
        val archive = storage.archive.value
        val inspection = archive.inspections.firstOrNull { it.id == start.inspectionId }
        val entry = archive.entries.firstOrNull { it.id == (start.savedParcelId ?: start.inspectionParcelId) }
        val options = buildList {
            if (entry != null) {
                val reference = entry.snapshot()
                add(CaptureChoice(reference, entry.id, reference.fix?.assessment?.let { it != "RELIABLE" } == true))
            } else if (start.parcel != null) {
                snapshot(start.parcel, start.origin)?.let { add(CaptureChoice(it, null, needsConfirmation(it))) }
            } else if (inspection != null && inspection.entries.isNotEmpty()) {
                inspection.entries.forEach {
                    val reference = it.snapshot()
                    add(CaptureChoice(reference, it.id, reference.fix?.assessment?.let { it != "RELIABLE" } == true))
                }
            } else {
                for (candidate in currentCandidates()) {
                    snapshot(candidate, ParcelOrigin.MANUAL)?.let { add(CaptureChoice(it, null, true)) }
                }
            }
        }
        if (options.isEmpty()) {
            message("Seleziona un mappale sulla mappa o aggiungilo al sopralluogo prima di scattare.")
            return@perform
        }
        choices = options.associateBy { it.entryId ?: it.reference.parcel.display().id }
        val references = choices.map { (id, value) ->
            CaptureReferenceOption(id, value.reference.display(), value.requiresConfirmation)
        }
        _state.update {
            it.copy(capturePrompt = CapturePrompt(
                UUID.randomUUID().toString(), references, references.singleOrNull()?.id, start.inspectionId, start.savedParcelId,
            ))
        }
    }

    private fun confirmCapture(confirmation: CaptureConfirmation) = perform("Impossibile avviare la fotocamera.") {
        val prompt = _state.value.capturePrompt ?: return@perform
        if (prompt.token != confirmation.token || _state.value.captureInProgress) return@perform
        val choice = choices[confirmation.referenceId] ?: return@perform
        if (choice.requiresConfirmation && !confirmation.acknowledgeUncertainty) return@perform
        _state.update { it.copy(capturePrompt = null, captureInProgress = true) }
        choices = emptyMap()
        try {
            val newTitle = confirmation.newInspectionTitle?.trim()?.takeIf(String::isNotEmpty)
            val inspectionId = prompt.inspectionId ?: confirmation.inspectionId ?: newTitle?.let {
                storage.saveInspection(it, "", System.currentTimeMillis(), "").id
            }
            val reference = choice.reference
            val pending = storage.prepareCapture(
                reference.parcel, reference.origin, reference.fix, choice.entryId, inspectionId,
            )
            val uri = camera.cameraUri(storage.fileForOriginal(pending))
            outbound.send(SurveyEvent.OpenCamera(uri))
        } catch (error: Exception) {
            _state.update { it.copy(captureInProgress = false) }
            throw error
        }
    }

    private fun cancelCapture() = perform("Impossibile annullare la fotografia.") {
        choices = emptyMap()
        _state.update { it.copy(capturePrompt = null) }
        if (!_state.value.captureInProgress) storage.pendingCapture()?.let { storage.cancelCapture(it.id) }
    }

    private fun resumeCapture() {
        if (!_state.value.captureInProgress) receivePhoto(saved = true)
    }

    fun receivePhoto(saved: Boolean) = perform("Fotografia non archiviata. Puoi riprendere o annullare lo scatto.") {
        if (completingPhoto) return@perform
        completingPhoto = true
        try {
            val pending = storage.pendingCapture() ?: return@perform
            if (!saved) {
                storage.cancelCapture(pending.id)
                return@perform
            }
            _state.update { it.copy(captureInProgress = true) }
            val reference = requireNotNull(pending.parcel)
            val fix = pending.selectionFix
            val artifact = camera.completeCapture(storage.fileForOriginal(pending), storage.fileForStamped(pending),
                PhotoStamp(
                    municipality = reference.municipality,
                    province = reference.provinceCode.orEmpty(),
                    section = reference.section.ifBlank { null },
                    sheet = reference.sheet?.toString().orEmpty(),
                    parcel = reference.parcel,
                    longitude = fix?.longitude ?: reference.longitude,
                    latitude = fix?.latitude ?: reference.latitude,
                    isParcelPoint = fix == null,
                    accuracyMetres = fix?.accuracyMetres,
                    captureStartedAtMillis = pending.startedAtMillis,
                ),
            )
            val shotLatitude = artifact.shotLatitude
            val shotLongitude = artifact.shotLongitude
            val shot = if (shotLatitude != null && shotLongitude != null) {
                SurveyFix(shotLatitude, shotLongitude, artifact.shotAccuracyMetres, artifact.capturedAtMillis)
            } else null
            storage.commitCapture(pending.id, artifact.original, artifact.stamped, shot, artifact.capturedAtMillis)
            message("Fotografia e originale salvati.")
        } finally {
            completingPhoto = false
            val canRecover = storage.pendingCapture()?.let { storage.fileForOriginal(it).length() > 0L } == true
            _state.update { it.copy(captureInProgress = false, canFinalizeInterruptedCapture = canRecover) }
        }
    }

    private fun shareSaved(id: String) = perform("Mappale non disponibile.") {
        val entry = entry(id)
        val parcel = entry.parcel
        val fix = entry.fix
        val text = buildList {
            add(entry.title)
            add("${parcel.municipality} · ${parcel.reference}")
            add("Versione cartografia ${parcel.sourceVersion}")
            if (fix != null) add("GPS ${fix.latitude}, ${fix.longitude} · ${fix.accuracyMetres?.let { "± $it m" } ?: "precisione non disponibile"}")
            else if (parcel.latitude != null) add("Punto del mappale ${parcel.latitude}, ${parcel.longitude}")
            if (entry.notes.isNotBlank()) add(entry.notes)
            add(CADASTRE_ATTRIBUTION)
        }.joinToString("\n")
        outbound.send(SurveyEvent.ShareText(entry.title, text))
    }

    private fun sharePhoto(id: String, original: Boolean) = perform("Fotografia non disponibile.") {
        val archive = storage.archive.value
        val photo = archive.entries.asSequence().flatMap { it.photos.asSequence() }.firstOrNull { it.id == id }
            ?: archive.inspections.asSequence().flatMap { it.photos.asSequence() }.firstOrNull { it.id == id }
            ?: error("Fotografia assente")
        val file = if (original) storage.fileForOriginal(photo) else storage.fileForStamped(photo)
        val label = if (original) "Condividi originale della fotocamera" else "Condividi fotografia catastale"
        outbound.send(SurveyEvent.ShareFile(label, "image/jpeg", camera.contentUri(file)))
    }

    private fun exportSaved(id: String, format: ExportFormat) = perform("Esportazione del mappale non riuscita.") {
        val entry = entry(id)
        val (mime, extension) = when (format) {
            ExportFormat.KML -> "application/vnd.google-earth.kml+xml" to "kml"
            ExportFormat.GPX -> "application/gpx+xml" to "gpx"
            ExportFormat.GEOJSON -> "application/geo+json" to "geojson"
        }
        val name = "Mappale-${entry.parcel.reference.filePart()}.$extension"
        val file = generatedFile(name) { entry.parcel.geometryParcel().export(format, it) }
        outbound.send(SurveyEvent.SaveFile(name, mime, file))
    }

    fun importLogo(uri: Uri) = perform("Immagine non valida oppure troppo grande (massimo 8 MB).") {
        withContext(Dispatchers.IO) {
            val parent = requireNotNull(logo.parentFile).apply { mkdirs() }
            val staged = File.createTempFile("logo-", ".tmp", parent)
            try {
                requireNotNull(context.contentResolver.openInputStream(uri)).use { source ->
                    staged.outputStream().use { destination ->
                        val buffer = ByteArray(32 * 1024)
                        var size = 0L
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            size += count
                            require(size <= 8_000_000L)
                            destination.write(buffer, 0, count)
                        }
                    }
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(staged.absolutePath, bounds)
                require(bounds.outWidth > 0 && bounds.outHeight > 0)
                Files.move(staged.toPath(), logo.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                staged.delete()
            }
        }
        _state.update { it.copy(reportLogoName = "Logo locale") }
    }

    private fun clearLogo() = perform("Rimozione del logo non riuscita.") {
        withContext(Dispatchers.IO) { check(!logo.isFile || logo.delete()) }
        _state.update { it.copy(reportLogoName = null) }
    }

    private fun createReport(target: ReportTarget, options: ReportOptions) = perform("Generazione del PDF non riuscita.") {
        if (_state.value.reportInProgress) return@perform
        _state.update { it.copy(reportInProgress = true) }
        try {
            val archive = storage.archive.value
            val inspectionId = when (target) {
                is ReportTarget.Inspection -> target.id
                is ReportTarget.InspectionParcel -> target.inspectionId
                is ReportTarget.CurrentParcel, is ReportTarget.SavedParcel -> null
            }
            val inspection = inspectionId?.let { id -> requireNotNull(archive.inspections.firstOrNull { it.id == id }) }
            val entries = when (target) {
                is ReportTarget.Inspection -> requireNotNull(inspection).entries
                is ReportTarget.InspectionParcel -> listOf(requireNotNull(inspection?.entries?.firstOrNull { it.id == target.parcelId }))
                is ReportTarget.SavedParcel -> listOf(entry(target.id))
                is ReportTarget.CurrentParcel -> emptyList()
            }
            val current = (target as? ReportTarget.CurrentParcel)?.let { requireSnapshot(it.parcel, it.origin) }
            val reportId = options.identifier.ifBlank { inspection?.id ?: entries.singleOrNull()?.id ?: UUID.randomUUID().toString() }
            val name = "Catasto-${reportId.filePart()}.pdf"
            val file = generatedFile(name) { stream ->
                val sections = options.sections
                val date = options.date.atStartOfDay(ZoneId.systemDefault()).toInstant()
                val reportParcels = if (current != null) listOf(current.forReport(
                    nearby = if (ReportSection.CARTOGRAPHY in sections) nearbyBoundaries(current.parcel) else emptyList(),
                )) else entries.map { entry ->
                    val images = if (ReportSection.PHOTOS in sections) {
                        val allowed = if (inspection != null) entry.photos.filter { it.inspectionId == null || it.inspectionId == inspection.id } else entry.photos
                        allowed.mapNotNull { photo ->
                            val file = if (ReportSection.GPS in sections && ReportSection.COORDINATES in sections)
                                storage.fileForStamped(photo) else storage.fileForOriginal(photo)
                            file.takeIf(File::isFile)?.let(photo::forReport)
                        }
                    } else emptyList()
                    entry.snapshot().forReport(entry.notes, images,
                        nearby = if (ReportSection.CARTOGRAPHY in sections) nearbyBoundaries(entry.parcel) else emptyList())
                }
                require(reportParcels.isNotEmpty())
                PdfReport.generate(stream, ReportConfig(
                    title = options.title,
                    studio = options.studio,
                    professional = options.surveyor,
                    header = options.header,
                    logo = logo.takeIf(File::isFile)?.let { file -> ReportImage { file.inputStream() } },
                    sections = ReportSections(
                        cartography = ReportSection.CARTOGRAPHY in sections,
                        coordinates = ReportSection.COORDINATES in sections,
                        gps = ReportSection.GPS in sections,
                        measurements = ReportSection.MEASUREMENTS in sections,
                        notes = ReportSection.NOTES in sections,
                        photos = ReportSection.PHOTOS in sections,
                        qrCode = ReportSection.QR in sections,
                        signature = ReportSection.SIGNATURE in sections,
                    ),
                ), ReportPayload(
                    parcels = reportParcels,
                    projectName = inspection?.title,
                    notes = listOfNotNull(inspection?.description, inspection?.notes).filter(String::isNotBlank).joinToString("\n"),
                    reportId = reportId,
                    inspectionId = inspection?.id,
                    inspectionDate = date,
                ))
            }
            if (options.share) outbound.send(SurveyEvent.ShareFile(options.title, "application/pdf", uriFor(file)))
            else outbound.send(SurveyEvent.SaveFile(name, "application/pdf", file))
        } finally {
            _state.update { it.copy(reportInProgress = false) }
        }
    }

    suspend fun writeExport(file: File, destination: Uri) {
        withContext(Dispatchers.IO) {
            require(file.isFile && file.canonicalFile.toPath().startsWith(output.canonicalFile.toPath()))
            requireNotNull(context.contentResolver.openOutputStream(destination, "wt")).use { stream ->
                file.inputStream().use { it.copyTo(stream) }
            }
        }
    }

    private suspend fun generatedFile(name: String, write: (java.io.OutputStream) -> Unit): File =
        withContext(Dispatchers.IO) {
            val directory = File(output, UUID.randomUUID().toString()).apply { mkdirs() }
            val file = File(directory, name)
            try {
                file.outputStream().use(write)
                file
            } catch (error: Exception) {
                directory.deleteRecursively()
                throw error
            }
        }

    private fun uriFor(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.survey-exports", file)

    private suspend fun requireSnapshot(parcel: ParcelInfo, origin: ParcelOrigin): SurveyReference =
        snapshot(parcel, origin) ?: error("Geometria non disponibile")

    private fun entry(id: String): SurveyEntry = requireNotNull(storage.archive.value.entries.firstOrNull { it.id == id })

    private fun photoInfo(photo: SurveyPhoto): InspectionPhotoInfo? {
        val parcel = photo.parcel ?: return null
        return InspectionPhotoInfo(photo.id, photo.capturedAtMillis,
            SurveyReference(parcel, photo.origin, photo.selectionFix, photo.capturedAtMillis).display(), photo.notes,
            storage.fileForStamped(photo).absolutePath, photo.shotFix?.display())
    }

    private fun PendingCapture.snapshot() = parcel?.let { SurveyReference(it, origin, selectionFix, startedAtMillis) }

    private fun perform(errorMessage: String, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message(errorMessage)
            }
        }
    }

    private data class CaptureChoice(val reference: SurveyReference, val entryId: String?, val requiresConfirmation: Boolean)
}

private fun String.filePart(): String = replace(Regex("[^A-Za-z0-9._-]"), "_").take(72).ifBlank { "relazione" }
