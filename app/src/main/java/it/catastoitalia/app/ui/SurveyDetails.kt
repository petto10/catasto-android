package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

@Composable
internal fun SavedParcelDetail(
    item: SavedParcelInfo,
    actions: SurveyActions,
    onBack: () -> Unit,
    onReport: () -> Unit,
    readOnly: Boolean = false,
) {
    var edit by rememberSaveable(item.id) { mutableStateOf(false) }
    var delete by rememberSaveable(item.id) { mutableStateOf(false) }
    var export by rememberSaveable(item.id) { mutableStateOf(false) }
    var galleryPhotoId by rememberSaveable(item.id) { mutableStateOf<String?>(null) }

    PageList {
        item { PageHeader(item.title, "Mappale archiviato", onBack) }
        item {
            Panel {
                ReferenceDetails(item.reference)
                if (item.notes.isNotBlank()) {
                    HorizontalDivider(Modifier.padding(vertical = 3.dp))
                    Text("Annotazioni", style = MaterialTheme.typography.titleSmall)
                    Text(item.notes)
                }
                if (!readOnly) {
                    TextButton(onClick = { edit = true }, modifier = Modifier.testTag("record-edit")) {
                        Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Modifica titolo e annotazioni")
                    }
                }
            }
        }
        item {
            Panel {
                RecordTools(
                    onPhoto = if (readOnly) null else {
                        { actions.onPrepareCapture(CaptureStart(
                            parcel = item.reference.parcel,
                            origin = item.reference.origin,
                            savedParcelId = item.id,
                        )) }
                    },
                    onReport = onReport,
                )
                TextButton(onClick = { actions.onShareSavedParcel(item.id) }) { Text("Condividi riferimenti") }
                TextButton(onClick = { export = true }) { Text("Esporta geometria") }
            }
        }
        if (item.photos.isNotEmpty()) item { Text("Foto", style = MaterialTheme.typography.titleLarge) }
        items(item.photos, key = { it.id }) { photo ->
            SurveyPhotoCard(
                photo,
                onOpen = { galleryPhotoId = photo.id },
                onEdit = { description, notes ->
                    if (photo.description != description) actions.onSetPhotoDescription(photo.id, description)
                    if (photo.notes != notes) actions.onEditPhoto("", photo.id, notes)
                },
                onDelete = { actions.onDeletePhoto("", photo.id) },
                onShare = { actions.onSharePhoto("", photo.id) },
                readOnly = readOnly,
            )
        }
        if (!readOnly) item {
            TextButton(onClick = { delete = true }) {
                Text("Elimina mappale dall’archivio", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    galleryPhotoId?.let { photoId ->
        PhotoGallery(item.photos, photoId, onOpenPhoto = { galleryPhotoId = it },
            onDismiss = { galleryPhotoId = null }, onShareOriginal = actions.onShareOriginalPhoto)
    }
    if (edit && !readOnly) {
        SavedParcelEditor(item, onDismiss = { edit = false }) { title, notes ->
            actions.onEditSavedParcel(item.id, title, notes)
            edit = false
        }
    }
    if (delete && !readOnly) {
        DeleteConfirmation(
            title = "Eliminare il mappale salvato?",
            description = "Il mappale, le annotazioni e le foto associate saranno rimossi dall’archivio.",
            onDismiss = { delete = false },
            onDelete = {
                actions.onDeleteSavedParcel(item.id)
                delete = false
                onBack()
            },
        )
    }
    if (export) {
        AlertDialog(
            onDismissRequest = { export = false },
            title = { Text("Esporta geometria") },
            text = {
                Column {
                    ExportFormat.entries.forEach { format ->
                        TextButton(onClick = {
                            export = false
                            actions.onExportSavedParcel(item.id, format)
                        }) { Text(if (format == ExportFormat.GEOJSON) "GeoJSON" else format.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { export = false }) { Text("Chiudi") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InspectionDetail(
    inspection: InspectionInfo,
    actions: SurveyActions,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onAddParcel: () -> Unit,
    onReport: (ReportTarget) -> Unit,
    readOnly: Boolean = false,
    zipState: InspectionZipState = InspectionZipState(),
    activeInspectionId: String? = null,
    activeInspectionPaused: Boolean = false,
) {
    var delete by rememberSaveable(inspection.id) { mutableStateOf(false) }
    var endSession by rememberSaveable(inspection.id) { mutableStateOf(false) }
    var expandedIds by rememberSaveable(inspection.id) { mutableStateOf(arrayListOf<String>()) }
    var removeId by rememberSaveable(inspection.id) { mutableStateOf<String?>(null) }
    var editNotesId by rememberSaveable(inspection.id) { mutableStateOf<String?>(null) }
    var galleryPhotoId by rememberSaveable(inspection.id) { mutableStateOf<String?>(null) }
    var correctionPhotoId by rememberSaveable(inspection.id) { mutableStateOf<String?>(null) }
    val details = inspection.details
    val isActive = activeInspectionId == inspection.id
    val groups = remember(inspection.parcels, inspection.photos) {
        val parcelIds = inspection.parcels.map { it.id }.toSet()
        inspection.photos.sortedWith(compareBy(InspectionPhotoInfo::sortOrder)
            .thenByDescending(InspectionPhotoInfo::capturedAtMillis).thenBy(InspectionPhotoInfo::id))
            .groupBy { it.inspectionParcelId?.takeIf(parcelIds::contains) }
    }
    val unassigned = groups[null].orEmpty()

    fun toggle(key: String) {
        expandedIds = ArrayList(expandedIds.toMutableSet().apply { if (!remove(key)) add(key) })
    }

    PageList {
        item { PageHeader(details.title, dateLabel(details.date), onBack) }
        item {
            Panel {
                details.category?.let { Text(it.name, style = MaterialTheme.typography.titleSmall) }
                inspection.operatorLabel()?.let {
                    Text("Operatore · $it", style = MaterialTheme.typography.bodyMedium)
                }
                if (details.description.isNotBlank()) Text(details.description)
                if (details.notes.isNotBlank()) {
                    Text("Conclusioni e annotazioni", style = MaterialTheme.typography.titleSmall)
                    Text(details.notes)
                }
                if (details.suggestedInterventions.isNotBlank()) {
                    Text("Interventi suggeriti", style = MaterialTheme.typography.titleSmall)
                    Text(details.suggestedInterventions)
                }
                if (!readOnly) {
                    TextButton(onClick = onEdit, modifier = Modifier.testTag("inspection-edit")) {
                        Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Modifica sopralluogo")
                    }
                    if (isActive) {
                        Text(if (activeInspectionPaused) "Sopralluogo in pausa" else "Sopralluogo in corso",
                            style = MaterialTheme.typography.titleSmall)
                    }
                    if (isActive || activeInspectionId == null) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!isActive || activeInspectionPaused) {
                                FilledTonalButton(
                                    onClick = { actions.onStartActiveInspection(inspection.id) },
                                    modifier = Modifier.testTag("inspection-session-start"),
                                ) { Text(if (isActive) "Riprendi sopralluogo" else "Avvia sopralluogo") }
                            } else {
                                FilledTonalButton(onClick = actions.onPauseActiveInspection,
                                    modifier = Modifier.testTag("inspection-session-pause")) { Text("Metti in pausa") }
                            }
                            if (isActive) {
                                TextButton(onClick = { endSession = true },
                                    modifier = Modifier.testTag("inspection-session-end")) { Text("Concludi sopralluogo") }
                            }
                        }
                    } else {
                        Text("Un altro sopralluogo è già in corso.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            Panel {
                RecordTools(
                    onPhoto = if (readOnly || inspection.parcels.isEmpty()) null else {
                        { actions.onPrepareCapture(CaptureStart(inspectionId = inspection.id)) }
                    },
                    onReport = { onReport(ReportTarget.Inspection(inspection.id)) },
                )
                InspectionZipButton(inspection, zipState, actions)
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Mappali · ${inspection.parcels.size}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (!readOnly) {
                    FilledTonalButton(onClick = onAddParcel, modifier = Modifier.testTag("inspection-add-parcel")) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Aggiungi")
                    }
                }
            }
        }
        if (inspection.parcels.isEmpty() && !readOnly) {
            item { Text("Seleziona un mappale dalla mappa o dalla ricerca.", style = MaterialTheme.typography.bodyMedium) }
        }
        inspection.parcels.forEach { entry ->
            val photos = groups[entry.id].orEmpty()
            val expanded = entry.id in expandedIds
            item(key = "inspection-parcel-${entry.id}") {
                Panel {
                    val parcel = entry.reference.parcel
                    ExpandableArchiveHeading(
                        title = "Particella ${parcel.parcel} · ${parcelSummary(parcel)}",
                        count = photoCount(photos.size),
                        expanded = expanded,
                        onToggle = { toggle(entry.id) },
                        tag = "inspection-parcel-${entry.id}",
                    )
                    if (expanded) {
                        ArchivedParcelPreview(entry.geometryGeoJson, entry.reference.parcel, entry.reference.fix)
                        ReferenceDetails(entry.reference, showTitle = false)
                        if (entry.notes.isNotBlank()) {
                            Text("Annotazioni del mappale", style = MaterialTheme.typography.titleSmall)
                            Text(entry.notes)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (!readOnly) {
                                TextButton(onClick = { actions.onShowInspectionParcel(entry) },
                                    modifier = Modifier.testTag("inspection-parcel-map-${entry.id}")) { Text("Vedi sulla mappa") }
                                TextButton(onClick = {
                                    actions.onPrepareCapture(CaptureStart(
                                        parcel = parcel, origin = entry.reference.origin,
                                        inspectionId = inspection.id, inspectionParcelId = entry.id,
                                    ))
                                }, modifier = Modifier.testTag("inspection-parcel-photo-${entry.id}")) { Text("Aggiungi foto") }
                                TextButton(onClick = { editNotesId = entry.id }) { Text("Modifica annotazioni") }
                            }
                            TextButton(onClick = { onReport(ReportTarget.InspectionParcel(inspection.id, entry.id)) }) {
                                Text("Esporta scheda mappale")
                            }
                            photos.firstOrNull()?.let { first ->
                                TextButton(onClick = { galleryPhotoId = first.id },
                                    modifier = Modifier.testTag("inspection-gallery-${entry.id}")) { Text("Apri galleria") }
                            }
                            if (!readOnly) {
                                TextButton(onClick = { removeId = entry.id }) {
                                    Text("Rimuovi dal sopralluogo", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
            if (expanded) items(photos, key = { "inspection-photo-${it.id}" }) { photo ->
                InspectionPhotoCard(inspection, entry.id, photos, photo, actions, readOnly,
                    onOpen = { galleryPhotoId = photo.id }, onCorrect = { correctionPhotoId = photo.id })
            }
        }
        if (unassigned.isNotEmpty()) {
            val expanded = UNASSIGNED_PHOTOS in expandedIds
            item(key = UNASSIGNED_PHOTOS) {
                Panel {
                    ExpandableArchiveHeading("Foto senza mappale associato", photoCount(unassigned.size), expanded,
                        { toggle(UNASSIGNED_PHOTOS) }, "inspection-unassigned-photos")
                    if (expanded) TextButton(onClick = { galleryPhotoId = unassigned.first().id }) { Text("Apri galleria") }
                }
            }
            if (expanded) items(unassigned, key = { "inspection-photo-${it.id}" }) { photo ->
                InspectionPhotoCard(inspection, null, unassigned, photo, actions, readOnly,
                    onOpen = { galleryPhotoId = photo.id }, onCorrect = { correctionPhotoId = photo.id })
            }
        }
        if (!readOnly) item {
            TextButton(onClick = { delete = true }) {
                Text("Elimina sopralluogo", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    val gallery = groups.values.firstOrNull { photos -> photos.any { it.id == galleryPhotoId } }
    if (gallery != null) {
        PhotoGallery(gallery, requireNotNull(galleryPhotoId), onOpenPhoto = { galleryPhotoId = it },
            onDismiss = { galleryPhotoId = null }, onShareOriginal = actions.onShareOriginalPhoto)
    }
    if (readOnly) return

    if (endSession && isActive) {
        AlertDialog(
            onDismissRequest = { endSession = false },
            title = { Text("Concludere il sopralluogo?") },
            text = { Text("Mappali, foto e annotazioni resteranno nell’archivio.") },
            confirmButton = {
                TextButton(onClick = {
                    actions.onEndActiveInspection()
                    endSession = false
                }, modifier = Modifier.testTag("inspection-session-end-confirm")) { Text("Concludi") }
            },
            dismissButton = { TextButton(onClick = { endSession = false }) { Text("Annulla") } },
        )
    }
    if (delete) {
        DeleteConfirmation(
            title = "Eliminare il sopralluogo?",
            description = "La scheda, le annotazioni e le foto del sopralluogo verranno rimosse.",
            onDismiss = { delete = false },
            onDelete = {
                actions.onDeleteInspection(inspection.id)
                delete = false
                onBack()
            },
        )
    }
    inspection.parcels.firstOrNull { it.id == removeId }?.let { entry ->
        DeleteConfirmation(
            title = "Rimuovere il mappale dal sopralluogo?",
            description = "Le foto resteranno nell’archivio con i riferimenti registrati durante gli scatti.",
            onDismiss = { removeId = null },
            onDelete = {
                actions.onRemoveInspectionParcel(inspection.id, entry.id)
                removeId = null
            },
            confirmLabel = "Rimuovi",
        )
    }
    inspection.parcels.firstOrNull { it.id == editNotesId }?.let { entry ->
        EditInspectionParcelNotes(entry, onDismiss = { editNotesId = null }) { notes ->
            actions.onSetInspectionParcelNotes(inspection.id, entry.id, notes)
            editNotesId = null
        }
    }
    inspection.photos.firstOrNull { it.id == correctionPhotoId }?.let { photo ->
        CorrectPhotoParcel(photo, inspection.parcels.filterNot { it.id == photo.inspectionParcelId },
            onDismiss = { correctionPhotoId = null }) { target ->
            actions.onReassociatePhoto(photo.id, inspection.id, target)
            correctionPhotoId = null
        }
    }
}

private const val UNASSIGNED_PHOTOS = "inspection-unassigned"

private fun photoCount(size: Int) = if (size == 1) "1 foto" else "$size foto"

@Composable
private fun ExpandableArchiveHeading(title: String, count: String, expanded: Boolean, onToggle: () -> Unit, tag: String) {
    Surface(onClick = onToggle, modifier = Modifier.fillMaxWidth().testTag(tag).semantics {
        stateDescription = if (expanded) "Espanso" else "Compresso"
    }, color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp)) {
        Row(Modifier.padding(vertical = 5.dp).heightIn(min = 45.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(count, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
        }
    }
}

@Composable
private fun InspectionPhotoCard(
    inspection: InspectionInfo,
    parcelId: String?,
    photos: List<InspectionPhotoInfo>,
    photo: InspectionPhotoInfo,
    actions: SurveyActions,
    readOnly: Boolean,
    onOpen: () -> Unit,
    onCorrect: () -> Unit,
) {
    val index = photos.indexOfFirst { it.id == photo.id }
    fun move(offset: Int) {
        val order = photos.map { it.id }.toMutableList()
        order.removeAt(index)
        order.add(index + offset, photo.id)
        actions.onReorderPhotos(inspection.id, parcelId, order)
    }
    SurveyPhotoCard(
        photo,
        onOpen = onOpen,
        onEdit = { description, notes ->
            if (photo.description != description) actions.onSetPhotoDescription(photo.id, description)
            if (photo.notes != notes) actions.onEditPhoto(inspection.id, photo.id, notes)
        },
        onDelete = { actions.onDeletePhoto(inspection.id, photo.id) },
        onShare = { actions.onSharePhoto(inspection.id, photo.id) },
        readOnly = readOnly,
        onMoveUp = { move(-1) }.takeIf { index > 0 },
        onMoveDown = { move(1) }.takeIf { index < photos.lastIndex },
        onCorrect = onCorrect.takeIf { inspection.parcels.any { it.id != parcelId } },
    )
}

@Composable
private fun EditInspectionParcelNotes(entry: InspectionParcelInfo, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var notes by rememberSaveable(entry.id) { mutableStateOf(entry.notes) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Annotazioni del mappale") },
        text = { OutlinedTextField(notes, { notes = it }, label = { Text("Annotazioni") }, minLines = 3, maxLines = 7) },
        confirmButton = { TextButton(onClick = { onSave(notes.trim()) }) { Text("Salva") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}

@Composable
private fun CorrectPhotoParcel(
    photo: InspectionPhotoInfo,
    targets: List<InspectionParcelInfo>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var selected by rememberSaveable(photo.id) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Correggi associazione della foto") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Scegli un altro mappale del sopralluogo. Lo scatto e la sua didascalia originale verranno conservati. La correzione sarà registrata nella cronologia.")
                targets.forEach { entry ->
                    val parcel = entry.reference.parcel
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(selected == entry.id, role = Role.RadioButton, onClick = { selected = entry.id })
                        .testTag("photo-correction-target-${entry.id}"), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected == entry.id, onClick = null, modifier = Modifier.padding(horizontal = 8.dp))
                        Text("Particella ${parcel.parcel} · ${parcelSummary(parcel)}")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = targets.any { it.id == selected },
                onClick = { selected?.let(onConfirm) },
                modifier = Modifier.testTag("photo-correction-confirm"),
            ) { Text("Conferma correzione") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}

@Composable
private fun RecordTools(onPhoto: (() -> Unit)?, onReport: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onPhoto != null) {
            FilledTonalButton(onClick = onPhoto, modifier = Modifier.weight(1f)) {
                Icon(Icons.Outlined.CameraAlt, contentDescription = null, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(5.dp))
                Text("Aggiungi foto")
            }
        }
        OutlinedButton(onClick = onReport, modifier = Modifier.weight(1f)) {
            Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(5.dp))
            Text("Esporta relazione")
        }
    }
}
