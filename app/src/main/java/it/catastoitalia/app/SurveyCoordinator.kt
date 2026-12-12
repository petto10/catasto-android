package it.catastoitalia.app

import android.content.Context
import android.net.Uri
import android.os.SystemClock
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
import it.catastoitalia.app.ui.DEFAULT_INSPECTION_ZIP
import it.catastoitalia.app.ui.InspectionZipPart
import it.catastoitalia.app.ui.InspectionZipReady
import it.catastoitalia.app.ui.InspectionZipState
import it.catastoitalia.app.ui.ParcelInfo
import it.catastoitalia.app.ui.ParcelOrigin
import it.catastoitalia.app.ui.PhotoCorrectionInfo
import it.catastoitalia.app.ui.ReportFormat
import it.catastoitalia.app.ui.ReportOptions
import it.catastoitalia.app.ui.ReportSection
import it.catastoitalia.app.ui.ReportTarget
import it.catastoitalia.app.ui.SavedParcelInfo
import it.catastoitalia.app.ui.SurveyActions
import it.catastoitalia.app.ui.SurveySavePurpose
import it.catastoitalia.app.ui.SurveyState
import it.catastoitalia.cadastre.Polygon
import it.catastoitalia.photo.PhotoOperatorPosition
import it.catastoitalia.photo.PhotoStamp
import it.catastoitalia.photo.SurveyPhotoStore
import it.catastoitalia.report.DocxReport
import it.catastoitalia.report.PdfReport
import it.catastoitalia.report.ReportConfig
import it.catastoitalia.report.ReportImage
import it.catastoitalia.report.ReportOperator
import it.catastoitalia.report.ReportPayload
import it.catastoitalia.report.ReportSections
import it.catastoitalia.survey.PendingCapture
import it.catastoitalia.survey.SurveyEntry
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyInspection
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyPhoto
import it.catastoitalia.survey.SurveyStore
import it.catastoitalia.survey.generalInspectionCategory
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
    private val onInspectionParcelConfirmed: (String, String) -> Unit = { _, _ -> },
) {
    private val storage = SurveyStore(context)
    private val camera = SurveyPhotoStore(context)
    private val operatorStore = OperatorProfileStore(context)
    private val categoryStore = CustomCategoryStore(context)
    private val reportDefaults = ReportDefaultsStore(context)
    private val zipPreferences = context.getSharedPreferences("catasto", Context.MODE_PRIVATE)
    private val output = File(context.cacheDir, "survey-export")
    private val _state = MutableStateFlow(SurveyState(
        reportDefaults = reportDefaults.read(),
        reportLogo = reportDefaults.logoInfo(),
        inspectionZip = InspectionZipState(selections = zipPreferences.getStringSet("inspection_zip_parts", null)
            ?.mapNotNull { name -> InspectionZipPart.entries.firstOrNull { it.name == name } }
            ?.toSet()?.takeUnless { it.isEmpty() } ?: DEFAULT_INSPECTION_ZIP),
        offerOperatorSetup = operatorStore.offerSetup,
    ))
    private val reportConsent = ReportConsentController(context, reportDefaults, output, _state)
    val state = _state.asStateFlow()
    private val outbound = Channel<SurveyEvent>(Channel.BUFFERED)
    val events = outbound.receiveAsFlow()
    private var choices: Map<String, CaptureChoice> = emptyMap()
    private var preparingReference = false
    private var completingPhoto = false
    private var preparedInspectionZip: Pair<String, File>? = null

    init {
        scope.launch {
            combine(operatorStore.changes, categoryStore.changes) { _, _ -> Unit }.collect {
                val draft = operatorStore.read()
                val confirmed = operatorStore.effective()
                val categories = categoryStore.categories()
                _state.update { state -> state.copy(operatorDraft = draft, operatorProfile = confirmed,
                    offerOperatorSetup = operatorStore.offerSetup, inspectionCategories = categories) }
            }
        }
        scope.launch {
            combine(storage.archive, storage.pending) { archive, pending -> archive to pending }
                .collect { (archive, pending) ->
                    val saved = archive.entries.map { entry ->
                        SavedParcelInfo(entry.id, entry.title, entry.notes, entry.snapshot().display(),
                            photos = entry.photos.map(::photoInfo))
                    }
                    val inspections = archive.inspections.map { inspection ->
                        InspectionInfo(
                            inspection.id,
                            InspectionDraft(inspection.title, inspection.description,
                                Instant.ofEpochMilli(inspection.dateMillis).atZone(ZoneId.systemDefault()).toLocalDate(),
                                inspection.notes, inspection.category, inspection.suggestedInterventions),
                            inspection.entries.map {
                                InspectionParcelInfo(
                                    it.id, it.snapshot().display(), geometryGeoJson = it.parcel.geometryGeoJson,
                                    notes = it.inspectionNotes.orEmpty(),
                                )
                            },
                            inspection.photos.map(::photoInfo),
                            inspection.operator,
                            hasArchivedGeometry = inspection.entries.any { it.parcel.hasArchivedGeometry },
                            hasArchivedCoordinates = inspection.entries.any { it.fix != null || it.parcel.latitude != null } ||
                                inspection.photos.any { it.selectionFix != null || it.operatorFix != null || it.shotFix != null },
                        )
                    }
                    val canRecover = pending?.let { storage.fileForOriginal(it).length() > 0L } == true
                    _state.update {
                        it.copy(savedParcels = saved, inspections = inspections, lockedReference = pending?.snapshot()?.display(),
                            lockedOperatorFix = pending?.operatorFix?.display(),
                            canFinalizeInterruptedCapture = canRecover)
                    }
                }
        }
        perform("Lettura delle preferenze delle relazioni non riuscita.", reportConsent::initialize)
        scope.launch(Dispatchers.IO) {
            output.listFiles().orEmpty().filter {
                System.currentTimeMillis() - it.lastModified() > 7 * 24 * 60 * 60 * 1000L
            }.forEach { it.deleteRecursively() }
        }
    }

    val actions = SurveyActions(
        onArchiveParcel = { parcel, origin -> prepareCapture(CaptureStart(parcel, origin), SurveySavePurpose.ARCHIVE) },
        onEditSavedParcel = { id, title, notes -> perform("Modifica del mappale non riuscita.") {
            storage.updateEntry(id, title, notes)
        } },
        onDeleteSavedParcel = { id -> perform("Eliminazione del mappale non riuscita.") { storage.deleteEntry(id) } },
        onShareSavedParcel = { id -> shareSaved(id) },
        onExportSavedParcel = { id, format -> exportSaved(id, format) },
        onPrepareInspectionZip = ::requestInspectionZip,
        onSendInspectionZip = ::sendInspectionZip,
        onDismissInspectionZip = ::discardInspectionZip,
        onSaveInspection = { id, draft -> saveInspection(id, draft) },
        onDeleteInspection = { id -> perform("Eliminazione del sopralluogo non riuscita.") { storage.deleteInspection(id) } },
        onAddInspectionParcel = { id, parcel, origin ->
            prepareCapture(CaptureStart(parcel, origin, inspectionId = id), SurveySavePurpose.INSPECTION)
        },
        onRemoveInspectionParcel = { inspectionId, entryId ->
            perform("Rimozione del mappale non riuscita.") { storage.unlinkEntry(inspectionId, entryId) }
        },
        onSetInspectionParcelNotes = { inspectionId, entryId, notes ->
            perform("Salvataggio delle note del mappale non riuscito.") {
                storage.updateInspectionParcelNotes(inspectionId, entryId, notes)
            }
        },
        onPrepareCapture = { prepareCapture(it) },
        onConfirmCapture = ::confirmCapture,
        onCancelCapture = ::cancelCapture,
        onFinalizeInterruptedCapture = ::resumeCapture,
        onEditPhoto = { _, id, notes -> perform("Salvataggio delle note non riuscito.") { storage.updatePhotoNotes(id, notes) } },
        onSetPhotoDescription = { id, description -> perform("Salvataggio della descrizione non riuscito.") {
            storage.updatePhotoDescription(id, description)
        } },
        onReorderPhotos = { inspectionId, entryId, orderedPhotoIds -> perform("Riordino delle fotografie non riuscito.") {
            storage.reorderPhotos(inspectionId, entryId, orderedPhotoIds)
        } },
        onReassociatePhoto = { photoId, inspectionId, entryId -> perform("Cambio di associazione non riuscito.") {
            storage.reassociatePhoto(photoId, inspectionId, entryId)
        } },
        onDeletePhoto = { _, id -> perform("Eliminazione della fotografia non riuscita.") { storage.deletePhoto(id) } },
        onSharePhoto = { _, id -> sharePhoto(id, original = false) },
        onShareOriginalPhoto = { id -> sharePhoto(id, original = true) },
        onClearReportLogo = { perform("Rimozione del logo non riuscita.", reportConsent::clearLogo) },
        onSaveReportDefaults = { defaults -> perform("Salvataggio delle preferenze delle relazioni non riuscito.") {
            reportConsent.saveDefaults(defaults)
        } },
        onAuthorizeReportDefaults = { perform("Registrazione della dichiarazione non riuscita.", reportConsent::authorizeDefaults) },
        onCreateReport = ::requestReport,
        onConfirmReportConsent = { token, rights, responsibility -> perform("Conferma per l’esportazione non riuscita.") {
            reportConsent.confirm(token, rights, responsibility)
        } },
        onDismissReportConsent = { token -> perform("Chiusura della dichiarazione non riuscita.") {
            reportConsent.dismiss(token)
        } },
        onSaveOperatorProfile = { profile, declared -> perform("Salvataggio del profilo non riuscito.") {
            withContext(Dispatchers.IO) { operatorStore.save(profile, declared) }
        } },
        onSkipOperatorSetup = { perform("Salvataggio della preferenza non riuscito.") {
            withContext(Dispatchers.IO) { operatorStore.skip() }
        } },
        onSaveInspectionCategory = { id, name -> perform("Categoria non salvata. Verifica che il nome sia univoco.") {
            withContext(Dispatchers.IO) { categoryStore.save(id, name) }
        } },
        onDeleteInspectionCategory = { id -> perform("Rimozione della categoria non riuscita.") {
            withContext(Dispatchers.IO) { categoryStore.remove(id) }
        } },
    )

    private fun saveInspection(id: String?, draft: InspectionDraft) = perform("Salvataggio del sopralluogo non riuscito.") {
        val date = draft.date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (id == null) storage.saveInspection(
            draft.title, draft.description, date, draft.notes, draft.category, operatorStore.effective(),
            suggestedInterventions = draft.suggestedInterventions,
        ) else storage.updateInspection(
            id, draft.title, draft.description, date, draft.notes, draft.category, suggestedInterventions = draft.suggestedInterventions,
        )
    }

    private fun prepareCapture(start: CaptureStart, purpose: SurveySavePurpose = SurveySavePurpose.PHOTO) = perform("Impossibile preparare il riferimento catastale.") {
        if (preparingReference || _state.value.capturePrompt != null) return@perform
        preparingReference = true
        try {
            if (_state.value.captureInProgress || storage.pendingCapture() != null) {
                message("Completa o annulla la fotografia già avviata.")
                return@perform
            }
            prepareChoices(start, purpose)
        } finally {
            preparingReference = false
        }
    }

    private suspend fun prepareChoices(start: CaptureStart, purpose: SurveySavePurpose) {
        val archive = storage.archive.value
        val inspection = archive.inspections.firstOrNull { it.id == start.inspectionId }
        if (start.inspectionId != null && inspection == null) {
            message("Il sopralluogo non è più disponibile.")
            return
        }
        val entry = when {
            start.inspectionParcelId != null -> inspection?.entries?.firstOrNull { it.id == start.inspectionParcelId }
            start.savedParcelId != null -> archive.entries.firstOrNull { it.id == start.savedParcelId }
            else -> null
        }
        if (entry == null && (start.inspectionParcelId != null || start.savedParcelId != null)) {
            message("Il mappale archiviato non è più disponibile.")
            return
        }
        val options = buildList {
            if (entry != null) {
                val reference = entry.snapshot()
                add(CaptureChoice(reference, entry.id, reference.fix?.assessment != "RELIABLE", usesLiveGps = false))
            } else if (start.parcel != null) {
                snapshot(start.parcel, start.origin)?.let {
                    add(CaptureChoice(it, null, start.origin == ParcelOrigin.GPS && needsConfirmation(it), usesLiveGps = true))
                }
            } else if (inspection != null && inspection.entries.isNotEmpty()) {
                inspection.entries.forEach {
                    val reference = it.snapshot()
                    add(CaptureChoice(reference, it.id, reference.fix?.assessment != "RELIABLE", usesLiveGps = false))
                }
            } else {
                for (candidate in currentCandidates()) {
                    snapshot(candidate, ParcelOrigin.MANUAL)?.let { add(CaptureChoice(it, null, true, usesLiveGps = true)) }
                }
            }
        }
        if (options.isEmpty()) {
            message("Seleziona un mappale sulla mappa o dalla ricerca.")
            return
        }
        choices = options.associateBy { it.entryId ?: it.reference.parcel.display().id }
        val references = choices.map { (id, value) ->
            CaptureReferenceOption(id, value.reference.display(), value.requiresConfirmation, value.usesLiveGps)
        }
        _state.update {
            it.copy(capturePrompt = CapturePrompt(
                UUID.randomUUID().toString(), references, references.singleOrNull()?.id, start.inspectionId, start.savedParcelId,
                purpose,
            ))
        }
    }

    private fun confirmCapture(confirmation: CaptureConfirmation) = perform("Salvataggio del riferimento non riuscito.") {
        val prompt = _state.value.capturePrompt ?: return@perform
        if (prompt.token != confirmation.token || _state.value.captureInProgress) return@perform
        val choice = choices[confirmation.referenceId] ?: return@perform
        if (choice.requiresConfirmation && !confirmation.acknowledgeUncertainty) return@perform
        val isPhoto = prompt.purpose == SurveySavePurpose.PHOTO
        val liveFix = if (isPhoto || choice.usesLiveGps) {
            val observation = confirmation.observation
            val cadastralId = choice.reference.parcel.display().id
            if (confirmation.withoutGps) {
                if (!confirmation.acknowledgeUncertainty) return@perform
                null
            } else {
                if (observation?.requiresAcknowledgement(cadastralId) == true && !confirmation.acknowledgeUncertainty) return@perform
                observation?.freezeFor(cadastralId, SystemClock.elapsedRealtime()) ?: run {
                    message("Rilevazione GPS scaduta. Acquisisci di nuovo la posizione o conferma senza GPS.")
                    return@perform
                }
            }
        } else null
        val reference = if (choice.usesLiveGps) choice.reference.withLiveFix(liveFix, System.currentTimeMillis()) else choice.reference
        _state.update { it.copy(capturePrompt = null, captureInProgress = isPhoto) }
        choices = emptyMap()
        if (!isPhoto) {
            val inspectionId = if (prompt.purpose == SurveySavePurpose.INSPECTION) requireNotNull(prompt.inspectionId) else null
            if (inspectionId == null) {
                storage.saveEntry(reference.parcel, reference.origin, reference.fix)
                message("Mappale salvato nell’archivio.")
            } else {
                val entry = storage.attachOrReuseEntry(inspectionId, reference.parcel, reference.origin, reference.fix, reference.recordedAt)
                onInspectionParcelConfirmed(inspectionId, entry.id)
                message("Mappale presente nel sopralluogo.")
            }
            return@perform
        }
        try {
            val newTitle = confirmation.newInspectionTitle?.trim()?.takeIf(String::isNotEmpty)
            val inspectionId = prompt.inspectionId ?: confirmation.inspectionId ?: newTitle?.let {
                storage.saveInspection(it, "", System.currentTimeMillis(), "", generalInspectionCategory, operatorStore.effective()).id
            }
            val pending = if (choice.usesLiveGps) {
                storage.prepareNewCapture(reference.parcel, reference.origin, reference.fix, inspectionId, operatorFix = liveFix)
            } else {
                storage.prepareCapture(reference.parcel, reference.origin, reference.fix, choice.entryId, inspectionId, operatorFix = liveFix)
            }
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
                    showOperatorPosition = true,
                    operatorPosition = pending.operatorFix?.let {
                        PhotoOperatorPosition(it.latitude, it.longitude, it.accuracyMetres, it.assessment)
                    },
                ),
            )
            val shotLatitude = artifact.shotLatitude
            val shotLongitude = artifact.shotLongitude
            val shot = if (shotLatitude != null && shotLongitude != null) {
                SurveyFix(shotLatitude, shotLongitude, artifact.shotAccuracyMetres, artifact.capturedAtMillis)
            } else null
            val photo = storage.commitCapture(pending.id, artifact.original, artifact.stamped, shot, artifact.capturedAtMillis)
            val inspectionId = photo.inspectionId
            val entryId = photo.entryId
            if (inspectionId != null && entryId != null) onInspectionParcelConfirmed(inspectionId, entryId)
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
        reportConsent.importLogo(uri)
    }

    private fun requestInspectionZip(id: String, selected: Set<InspectionZipPart>) = perform("Preparazione dell’archivio ZIP non riuscita.") {
        val current = _state.value
        if (selected.isEmpty() || current.inspectionZip.preparingInspection != null ||
            current.inspectionZip.ready != null || current.reportInProgress || current.reportConsent != null
        ) return@perform
        val inspection = requireNotNull(storage.archive.value.inspections.firstOrNull { it.id == id })
        val parts = selected.toSet()
        if (InspectionZipPart.PDF !in parts && InspectionZipPart.DOCX !in parts) {
            prepareInspectionZip(inspection, parts, null, null)
            return@perform
        }
        val report = _state.value.reportDefaults.options(
            date = Instant.ofEpochMilli(inspection.dateMillis).atZone(ZoneId.systemDefault()).toLocalDate(),
            identifier = inspection.id,
            share = false,
        )
        val options = report.copy(format = ReportFormat.ZIP, sections = report.sections.filterTo(mutableSetOf()) { section ->
            when (section) {
                ReportSection.PHOTOS -> false
                ReportSection.GPS -> InspectionZipPart.GPS in parts
                ReportSection.CARTOGRAPHY -> InspectionZipPart.MAPS in parts
                else -> true
            }
        })
        reportConsent.requestDocument(options) { logo -> prepareInspectionZip(inspection, parts, options, logo) }
    }

    private suspend fun prepareInspectionZip(inspection: SurveyInspection, parts: Set<InspectionZipPart>, options: ReportOptions?, logo: File?) {
        if (_state.value.inspectionZip.preparingInspection != null || preparedInspectionZip != null) return
        _state.update { it.copy(inspectionZip = it.inspectionZip.copy(preparingInspection = inspection.id)) }
        try {
            val name = "Sopralluogo-${inspection.title.safeZipName()}-${inspection.id.take(8).safeZipName()}.zip"
            val material = options?.let { reportMaterial(ReportTarget.Inspection(inspection.id), it, logo, inspection) }
            var contents = emptyMap<InspectionZipPart, Int>()
            val file = generatedFile(name) { stream ->
                contents = InspectionZip.write(stream, inspection, parts, material,
                    storage::fileForOriginal, storage::fileForStamped, nearbyBoundaries)
            }
            val token = UUID.randomUUID().toString()
            preparedInspectionZip = token to file
            zipPreferences.edit().putStringSet("inspection_zip_parts", parts.mapTo(mutableSetOf()) { it.name }).apply()
            _state.update { it.copy(inspectionZip = InspectionZipState(
                selections = parts, ready = InspectionZipReady(token, inspection.title, file.length(), contents),
            )) }
        } finally {
            _state.update { it.copy(inspectionZip = it.inspectionZip.copy(preparingInspection = null)) }
        }
    }

    private fun sendInspectionZip(token: String, share: Boolean) = perform("Apertura dell’archivio ZIP non riuscita.") {
        val file = preparedInspectionZip?.takeIf { it.first == token }?.second ?: return@perform
        check(file.isFile)
        val event = if (share) SurveyEvent.ShareFile("Condividi sopralluogo", "application/zip", uriFor(file))
        else SurveyEvent.SaveFile(file.name, "application/zip", file)
        preparedInspectionZip = null
        _state.update { it.copy(inspectionZip = it.inspectionZip.copy(ready = null)) }
        outbound.send(event)
    }

    private fun discardInspectionZip(token: String) = perform("Chiusura dell’archivio ZIP non riuscita.") {
        val file = preparedInspectionZip?.takeIf { it.first == token }?.second ?: return@perform
        preparedInspectionZip = null
        _state.update { it.copy(inspectionZip = it.inspectionZip.copy(ready = null)) }
        withContext(Dispatchers.IO) { file.parentFile?.deleteRecursively() }
    }

    private fun requestReport(target: ReportTarget, options: ReportOptions) = perform("Preparazione della relazione non riuscita.") {
        require(options.format != ReportFormat.ZIP)
        reportConsent.requestDocument(options) { logoFile -> createApprovedReport(target, options, logoFile) }
    }

    private suspend fun createApprovedReport(target: ReportTarget, options: ReportOptions, logoFile: File?) {
        _state.update { it.copy(reportInProgress = true) }
        try {
            val (config, payload) = reportMaterial(target, options, logoFile)
            val (extension, mime) = when (options.format) {
                ReportFormat.PDF -> "pdf" to "application/pdf"
                ReportFormat.DOCX -> "docx" to DocxReport.MIME_TYPE
                ReportFormat.ZIP -> error("Formato della relazione non valido.")
            }
            val name = "Catasto-${requireNotNull(payload.reportId).filePart()}.$extension"
            val file = generatedFile(name) { stream ->
                when (options.format) {
                    ReportFormat.PDF -> PdfReport.generate(stream, config, payload)
                    ReportFormat.DOCX -> DocxReport.generate(stream, config, payload)
                    ReportFormat.ZIP -> error("Formato della relazione non valido.")
                }
            }
            if (options.share) outbound.send(SurveyEvent.ShareFile(options.title, mime, uriFor(file)))
            else outbound.send(SurveyEvent.SaveFile(name, mime, file))
        } finally {
            _state.update { it.copy(reportInProgress = false) }
        }
    }

    private suspend fun reportMaterial(
        target: ReportTarget,
        options: ReportOptions,
        logoFile: File?,
        inspectionSnapshot: SurveyInspection? = null,
    ): Pair<ReportConfig, ReportPayload> = withContext(Dispatchers.IO) {
        val archive = storage.archive.value
        val inspectionId = when (target) {
            is ReportTarget.Inspection -> target.id
            is ReportTarget.InspectionParcel -> target.inspectionId
            is ReportTarget.CurrentParcel, is ReportTarget.SavedParcel -> null
        }
        val inspection = inspectionId?.let { id ->
            requireNotNull(inspectionSnapshot?.takeIf { it.id == id } ?: archive.inspections.firstOrNull { it.id == id })
        }
        val entries = when (target) {
            is ReportTarget.Inspection -> requireNotNull(inspection).entries
            is ReportTarget.InspectionParcel -> listOf(requireNotNull(inspection?.entries?.firstOrNull { it.id == target.parcelId }))
            is ReportTarget.SavedParcel -> listOf(entry(target.id))
            is ReportTarget.CurrentParcel -> emptyList()
        }
        val current = (target as? ReportTarget.CurrentParcel)?.let { requireSnapshot(it.parcel, it.origin) }
        val reportId = options.identifier.ifBlank { inspection?.id ?: entries.singleOrNull()?.id ?: UUID.randomUUID().toString() }
        val sections = options.sections
        val inspectionPhotos = inspection?.takeIf { ReportSection.PHOTOS in sections }?.photosInReportOrder().orEmpty()
        val photosByEntry = inspectionPhotos.groupBy(SurveyPhoto::entryId)
        fun reportPhoto(photo: SurveyPhoto): ReportImage? {
            val file = if (ReportSection.GPS in sections && ReportSection.COORDINATES in sections)
                storage.fileForStamped(photo) else storage.fileForOriginal(photo)
            return file.takeIf(File::isFile)?.let(photo::forReport)
        }
        val reportParcels = if (current != null) listOf(current.forReport(
            nearby = if (ReportSection.CARTOGRAPHY in sections) nearbyBoundaries(current.parcel) else emptyList(),
        )) else entries.map { entry ->
            val images = if (ReportSection.PHOTOS in sections) {
                val allowed = if (inspection != null) photosByEntry[entry.id].orEmpty() else entry.photos.inReportOrder()
                allowed.mapNotNull(::reportPhoto)
            } else emptyList()
            entry.snapshot().forReport(entry.inspectionNotes ?: entry.notes, images,
                nearby = if (ReportSection.CARTOGRAPHY in sections) nearbyBoundaries(entry.parcel) else emptyList())
        }
        val generalPhotos = if (target is ReportTarget.Inspection) {
            val parcelIds = entries.mapTo(mutableSetOf(), SurveyEntry::id)
            inspectionPhotos.filter { it.entryId !in parcelIds }.mapNotNull(::reportPhoto)
        } else emptyList()
        val operator = if (inspection != null) inspection.operator else operatorStore.effective()
        val config = ReportConfig(
            title = options.title,
            studio = options.studio,
            office = options.office,
            professional = options.surveyor,
            header = options.header,
            logo = logoFile?.let { file -> ReportImage { file.inputStream() } },
            photoLayout = options.photoLayout,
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
        )
        val payload = ReportPayload(
            parcels = reportParcels,
            projectName = inspection?.title,
            notes = inspection?.description?.takeIf(String::isNotBlank),
            photos = generalPhotos,
            reportId = reportId,
            inspectionId = inspection?.id,
            inspectionDate = options.date.atStartOfDay(ZoneId.systemDefault()).toInstant(),
            category = inspection?.category?.name,
            operator = operator?.let {
                ReportOperator(it.fullName, it.qualification, it.organization, it.office, it.employeeId, it.registration, it.contact)
            },
            conclusions = inspection?.notes?.takeIf(String::isNotBlank),
            suggestedInterventions = inspection?.suggestedInterventions?.takeIf(String::isNotBlank),
        )
        config to payload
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

    private fun photoInfo(photo: SurveyPhoto): InspectionPhotoInfo {
        val stamped = storage.fileForStamped(photo).absolutePath
        return InspectionPhotoInfo(
            id = photo.id,
            capturedAtMillis = photo.capturedAtMillis,
            reference = photo.parcel?.let { SurveyReference(it, photo.origin, photo.selectionFix, photo.capturedAtMillis).display() },
            lockedFix = photo.selectionFix?.display(),
            notes = photo.notes,
            thumbnailPath = stamped,
            captureFix = photo.shotFix?.display(),
            operatorFix = photo.operatorFix?.display(),
            description = photo.description,
            sortOrder = photo.sortOrder,
            associationCorrections = photo.associationCorrections.map {
                PhotoCorrectionInfo(it.id, it.previousParcel?.display(), it.newParcel.display(), it.changedAtMillis)
            },
            originalPath = storage.fileForOriginal(photo).absolutePath,
            stampedPath = stamped,
            currentParcel = photo.currentParcel?.display(),
            inspectionParcelId = photo.entryId,
        )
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

    private data class CaptureChoice(
        val reference: SurveyReference,
        val entryId: String?,
        val requiresConfirmation: Boolean,
        val usesLiveGps: Boolean,
    )
}

private fun String.filePart(): String = replace(Regex("[^A-Za-z0-9._-]"), "_").take(72).ifBlank { "relazione" }
