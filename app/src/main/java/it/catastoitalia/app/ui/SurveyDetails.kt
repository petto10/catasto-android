package it.catastoitalia.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
                onEdit = { notes -> actions.onEditPhoto("", photo.id, notes) },
                onDelete = { actions.onDeletePhoto("", photo.id) },
                onShare = { actions.onSharePhoto("", photo.id) },
                onShareOriginal = { actions.onShareOriginalPhoto(photo.id) },
                readOnly = readOnly,
            )
        }
        if (!readOnly) item {
            TextButton(onClick = { delete = true }) {
                Text("Elimina mappale dall’archivio", color = MaterialTheme.colorScheme.error)
            }
        }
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
) {
    var delete by rememberSaveable(inspection.id) { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<InspectionParcelInfo?>(null) }
    val details = inspection.details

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
                    Text("Annotazioni", style = MaterialTheme.typography.titleSmall)
                    Text(details.notes)
                }
                if (!readOnly) {
                    TextButton(onClick = onEdit, modifier = Modifier.testTag("inspection-edit")) {
                        Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Modifica sopralluogo")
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
        items(inspection.parcels, key = { it.id }) { entry ->
            Panel {
                ReferenceDetails(entry.reference)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (!readOnly) {
                        TextButton(onClick = {
                            actions.onPrepareCapture(CaptureStart(
                                parcel = entry.reference.parcel,
                                origin = entry.reference.origin,
                                inspectionId = inspection.id,
                                inspectionParcelId = entry.id,
                            ))
                        }) { Text("Aggiungi foto") }
                    }
                    TextButton(onClick = { onReport(ReportTarget.InspectionParcel(inspection.id, entry.id)) }) { Text("PDF mappale") }
                    if (!readOnly) {
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { pendingRemove = entry }) { Icon(Icons.Outlined.LinkOff, "Rimuovi mappale dal sopralluogo") }
                    }
                }
            }
        }

        if (inspection.photos.isNotEmpty()) {
            item { Text("Foto · ${inspection.photos.size}", style = MaterialTheme.typography.titleLarge) }
            items(inspection.photos, key = { "photo-${it.id}" }) { photo ->
                SurveyPhotoCard(
                    photo,
                    onEdit = { actions.onEditPhoto(inspection.id, photo.id, it) },
                    onDelete = { actions.onDeletePhoto(inspection.id, photo.id) },
                    onShare = { actions.onSharePhoto(inspection.id, photo.id) },
                    onShareOriginal = { actions.onShareOriginalPhoto(photo.id) },
                    readOnly = readOnly,
                )
            }
        }
        if (!readOnly) item {
            TextButton(onClick = { delete = true }) {
                Text("Elimina sopralluogo", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (delete && !readOnly) {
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
    pendingRemove?.takeUnless { readOnly }?.let { entry ->
        DeleteConfirmation(
            title = "Rimuovere il mappale dal sopralluogo?",
            description = "Il riferimento catastale rimarrà nelle fotografie già scattate.",
            onDismiss = { pendingRemove = null },
            onDelete = {
                actions.onRemoveInspectionParcel(inspection.id, entry.id)
                pendingRemove = null
            },
            confirmLabel = "Rimuovi",
        )
    }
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

@Composable
private fun SurveyPhotoCard(
    photo: InspectionPhotoInfo,
    onEdit: (String) -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    onShareOriginal: () -> Unit,
    readOnly: Boolean = false,
) {
    var expanded by rememberSaveable(photo.id) { mutableStateOf(false) }
    var edit by rememberSaveable(photo.id) { mutableStateOf(false) }
    var delete by rememberSaveable(photo.id) { mutableStateOf(false) }
    val parcel = photo.reference.parcel

    Panel {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(onClick = { expanded = true }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                LocalPhoto(photo.thumbnailPath, "Apri foto della particella ${parcel.parcel}", Modifier.size(70.dp), ContentScale.Crop)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Particella ${parcel.parcel} · ${parcel.municipality}", style = MaterialTheme.typography.titleSmall)
                Text(timeLabel(photo.capturedAtMillis), style = MaterialTheme.typography.labelSmall)
                if (photo.notes.isNotBlank()) Text(photo.notes, style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (!readOnly) IconButton(onClick = { edit = true }) { Icon(Icons.Outlined.Edit, "Modifica annotazioni della foto") }
            IconButton(onClick = onShare) { Icon(Icons.Outlined.Share, "Condividi foto") }
            if (!readOnly) IconButton(onClick = { delete = true }) { Icon(Icons.Outlined.DeleteOutline, "Elimina foto") }
        }
    }

    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text("Foto · particella ${parcel.parcel}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LocalPhoto(
                        photo.thumbnailPath, "Foto con riferimenti catastali",
                        Modifier.fillMaxWidth().heightIn(min = 90.dp, max = 330.dp).clip(RoundedCornerShape(8.dp)),
                        ContentScale.Fit,
                        maxDimension = 1280,
                    )
                    ReferenceDetails(photo.reference)
                    Text("Scatto del ${timeLabel(photo.capturedAtMillis)}", style = MaterialTheme.typography.titleSmall)
                    val shot = photo.captureFix
                    if (shot != null) {
                        FixDetails("GPS dello scatto", shot)
                    } else {
                        Text("GPS dello scatto non disponibile", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onShareOriginal) { Text("Condividi originale della fotocamera") }
                    if (photo.notes.isNotBlank()) Text(photo.notes)
                }
            },
            confirmButton = { TextButton(onClick = { expanded = false }) { Text("Chiudi") } },
        )
    }
    if (edit && !readOnly) {
        var notes by rememberSaveable(photo.id) { mutableStateOf(photo.notes) }
        AlertDialog(
            onDismissRequest = { edit = false },
            title = { Text("Annotazioni della foto") },
            text = {
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Annotazioni") },
                    minLines = 3,
                    maxLines = 7,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onEdit(notes.trim())
                    edit = false
                }) { Text("Salva") }
            },
            dismissButton = { TextButton(onClick = { edit = false }) { Text("Annulla") } },
        )
    }
    if (delete && !readOnly) {
        DeleteConfirmation(
            "Eliminare questa foto?", "Le immagini e le annotazioni della foto verranno rimosse.",
            onDismiss = { delete = false },
            onDelete = {
                onDelete()
                delete = false
            },
        )
    }
}

@Composable
private fun LocalPhoto(
    path: String?,
    description: String,
    modifier: Modifier,
    contentScale: ContentScale,
    maxDimension: Int = 360,
) {
    val bitmap by produceState<Bitmap?>(null, path, maxDimension) {
        value = path?.let { withContext(Dispatchers.IO) { loadThumbnail(it, maxDimension) } }
    }
    val image = bitmap
    if (image != null) {
        Image(image.asImageBitmap(), description, modifier, contentScale = contentScale)
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Image, contentDescription = description, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun loadThumbnail(path: String, maxDimension: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    val dimension = maxOf(bounds.outWidth, bounds.outHeight)
    while (dimension / (sample * 2) >= maxDimension) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}
