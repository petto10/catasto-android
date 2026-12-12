package it.catastoitalia.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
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
import it.catastoitalia.photo.decodePhotoThumbnail
import java.io.File

@Composable
internal fun SurveyPhotoCard(
    photo: InspectionPhotoInfo,
    onOpen: () -> Unit,
    onEdit: (String, String) -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    readOnly: Boolean = false,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    onCorrect: (() -> Unit)? = null,
) {
    var edit by rememberSaveable(photo.id) { mutableStateOf(false) }
    var delete by rememberSaveable(photo.id) { mutableStateOf(false) }
    var menu by rememberSaveable(photo.id) { mutableStateOf(false) }
    val parcel = photo.currentParcel ?: photo.reference?.parcel

    Panel(Modifier.testTag("inspection-photo-card-${photo.id}")) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(onClick = onOpen, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.testTag("photo-open-${photo.id}")) {
                LocalPhoto(photo.thumbnailPath ?: photo.stampedPath ?: photo.originalPath,
                    parcel?.let { "Apri foto della particella ${it.parcel}" } ?: "Apri foto archiviata",
                    Modifier.size(70.dp), ContentScale.Crop)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (photo.description.isNotBlank()) Text(photo.description, style = MaterialTheme.typography.titleSmall)
                Text(parcel?.let { "Particella ${it.parcel} · ${it.municipality}" } ?: "Foto di sopralluogo",
                    style = MaterialTheme.typography.titleSmall)
                Text(timeLabel(photo.capturedAtMillis), style = MaterialTheme.typography.labelSmall)
                if (photo.notes.isNotBlank()) Text(photo.notes, style = MaterialTheme.typography.bodySmall)
                if (photo.associationCorrections.isNotEmpty()) {
                    Text("Associazione corretta", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (!readOnly) IconButton(onClick = { edit = true }) { Icon(Icons.Outlined.Edit, "Modifica dettagli della foto") }
            IconButton(onClick = onShare) { Icon(Icons.Outlined.Share, "Condividi foto") }
            if (!readOnly) Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag("photo-actions-${photo.id}")) {
                    Icon(Icons.Outlined.MoreVert, "Azioni della foto")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    onMoveUp?.let {
                        DropdownMenuItem(text = { Text("Sposta prima") }, modifier = Modifier.testTag("photo-move-up-${photo.id}"),
                            onClick = { menu = false; it() })
                    }
                    onMoveDown?.let {
                        DropdownMenuItem(text = { Text("Sposta dopo") }, modifier = Modifier.testTag("photo-move-down-${photo.id}"),
                            onClick = { menu = false; it() })
                    }
                    onCorrect?.let {
                        DropdownMenuItem(text = { Text("Correggi mappale associato") },
                            modifier = Modifier.testTag("photo-correct-${photo.id}"), onClick = { menu = false; it() })
                    }
                    DropdownMenuItem(text = { Text("Elimina foto") }, onClick = { menu = false; delete = true })
                }
            }
        }
    }

    if (edit && !readOnly) {
        var description by rememberSaveable(photo.id) { mutableStateOf(photo.description) }
        var notes by rememberSaveable(photo.id) { mutableStateOf(photo.notes) }
        AlertDialog(
            onDismissRequest = { edit = false },
            title = { Text("Dettagli della foto") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = description, onValueChange = { description = it }, label = { Text("Descrizione") },
                        modifier = Modifier.testTag("photo-description-${photo.id}"), maxLines = 3,
                    )
                    OutlinedTextField(
                        value = notes, onValueChange = { notes = it }, label = { Text("Annotazioni") },
                        minLines = 3, maxLines = 7,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onEdit(description.trim(), notes.trim())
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhotoGallery(
    photos: List<InspectionPhotoInfo>,
    photoId: String,
    onOpenPhoto: (String) -> Unit,
    onDismiss: () -> Unit,
    onShareOriginal: (String) -> Unit,
) {
    val index = photos.indexOfFirst { it.id == photoId }
    val photo = photos.getOrNull(index) ?: return
    var showOriginal by rememberSaveable(photo.id) { mutableStateOf(false) }
    val stamped = photo.stampedPath ?: photo.thumbnailPath ?: photo.originalPath
    val current = if (showOriginal) photo.originalPath else stamped

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Foto ${index + 1} di ${photos.size}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LocalPhoto(
                    current, if (showOriginal) "Foto originale" else "Foto archiviata",
                    Modifier.fillMaxWidth().heightIn(min = 90.dp, max = 330.dp).clip(RoundedCornerShape(8.dp)),
                    ContentScale.Fit, maxDimension = 1280,
                )
                if (photo.originalPath != null && photo.originalPath != stamped) {
                    TextButton(onClick = { showOriginal = !showOriginal }) {
                        Text(if (showOriginal) "Mostra copia con riferimenti" else "Mostra originale")
                    }
                }
                if (photo.description.isNotBlank()) Text(photo.description, style = MaterialTheme.typography.titleMedium)
                Text("Scatto del ${timeLabel(photo.capturedAtMillis)}", style = MaterialTheme.typography.titleSmall)
                val reference = photo.reference
                if (reference != null) {
                    Text("Mappale registrato allo scatto", style = MaterialTheme.typography.titleSmall)
                    ReferenceDetails(reference, fixLabel = "Posizione del rilievo bloccata")
                } else {
                    Text("Riferimento catastale originario non disponibile", style = MaterialTheme.typography.bodySmall)
                    photo.lockedFix?.let { FixDetails("Posizione del rilievo bloccata", it) }
                }
                photo.operatorFix?.let { FixDetails("GPS dell’operatore prima della fotocamera", it) }
                    ?: Text("GPS prima della fotocamera non registrato", style = MaterialTheme.typography.bodySmall)
                photo.captureFix?.let { FixDetails("GPS dello scatto dai metadati EXIF", it) }
                    ?: Text("GPS EXIF dello scatto non disponibile", style = MaterialTheme.typography.bodySmall)
                if (photo.notes.isNotBlank()) {
                    Text("Annotazioni", style = MaterialTheme.typography.titleSmall)
                    Text(photo.notes)
                }
                PhotoCorrectionHistory(photo)
                if (photo.originalPath != null) {
                    TextButton(onClick = { onShareOriginal(photo.id) }) { Text("Condividi originale della fotocamera") }
                }
            }
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (index > 0) TextButton(onClick = { onOpenPhoto(photos[index - 1].id) }) { Text("Precedente") }
                if (index < photos.lastIndex) TextButton(onClick = { onOpenPhoto(photos[index + 1].id) }) { Text("Successiva") }
                TextButton(onClick = onDismiss) { Text("Chiudi") }
            }
        },
    )
}

@Composable
private fun PhotoCorrectionHistory(photo: InspectionPhotoInfo) {
    if (photo.associationCorrections.isEmpty()) return
    HorizontalDivider()
    Text("Cronologia delle associazioni", style = MaterialTheme.typography.titleSmall)
    photo.currentParcel?.let { Text("Mappale attuale · ${photoParcelLabel(it)}") }
    for (correction in photo.associationCorrections) {
        Text(timeLabel(correction.changedAtMillis), style = MaterialTheme.typography.labelMedium)
        val previous = correction.previousParcel?.let(::photoParcelLabel) ?: "Foto senza mappale associato"
        Text("Da $previous a ${photoParcelLabel(correction.newParcel)}", style = MaterialTheme.typography.bodySmall)
    }
}

private fun photoParcelLabel(parcel: ParcelInfo) = "particella ${parcel.parcel} · ${parcelSummary(parcel)}"

@Composable
internal fun LocalPhoto(
    path: String?,
    description: String,
    modifier: Modifier,
    contentScale: ContentScale,
    maxDimension: Int = 360,
) {
    key(path, maxDimension) {
        val bitmap by produceState<Bitmap?>(null) {
            value = path?.let { decodePhotoThumbnail(File(it), maxDimension) }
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
}
