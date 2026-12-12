package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
internal fun ActiveInspectionPanel(
    session: ActiveInspection,
    inspection: InspectionInfo,
    selected: ParcelInfo?,
    origin: ParcelOrigin,
    captureAvailable: Boolean,
    actions: ScreenActions,
    onOpenInspection: () -> Unit,
) {
    var now by remember(session.runningSinceMillis) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(session.runningSinceMillis) {
        if (session.running) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1_000)
            }
        }
    }
    var menu by remember { mutableStateOf(false) }
    var editingNote by rememberSaveable(inspection.id) { mutableStateOf(false) }
    var confirmEnd by rememberSaveable(inspection.id) { mutableStateOf(false) }
    val parcel = inspection.parcels.firstOrNull { it.id == session.entryId }
    val survey = actions.survey
    MapCard(Modifier.fillMaxWidth().testTag("active-inspection-panel")) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(inspection.details.title, style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("active-inspection-title"))
                    val status = if (session.running) "In corso" else "Sospeso"
                    val parcelCount = if (inspection.parcels.size == 1) "1 mappale" else "${inspection.parcels.size} mappali"
                    Text("$status · ${durationLabel(session.elapsedAt(now))} · $parcelCount · ${inspection.photos.size} foto",
                        style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag("active-inspection-options")) {
                    Icon(Icons.Outlined.MoreVert, "Opzioni sopralluogo")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Apri sopralluogo") }, onClick = { menu = false; onOpenInspection() })
                    if (session.running) {
                        DropdownMenuItem(text = { Text(if (session.tracking) "Disattiva rilevamento mappali" else "Attiva rilevamento mappali") },
                            onClick = { menu = false; actions.onInspectionTracking(!session.tracking) })
                        DropdownMenuItem(text = { Text("Sospendi sopralluogo") }, onClick = { menu = false; survey.onPauseActiveInspection() },
                            modifier = Modifier.testTag("active-inspection-pause"))
                    }
                    DropdownMenuItem(text = { Text("Termina sopralluogo") }, onClick = { menu = false; confirmEnd = true },
                        modifier = Modifier.testTag("active-inspection-end"))
                }
            }
            if (session.running) {
                parcel?.let { Text("Riferimento · ${it.reference.parcel.shortLabel()}",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 4.dp)) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    TextButton(onClick = {
                        survey.onPrepareCapture(CaptureStart(
                            parcel = selected.takeIf { parcel == null }, origin = origin,
                            inspectionId = inspection.id, inspectionParcelId = parcel?.id,
                        ))
                    }, enabled = captureAvailable && (parcel != null || selected != null || inspection.parcels.isNotEmpty()),
                        modifier = Modifier.testTag("active-inspection-photo")) { Text("Aggiungi foto") }
                    TextButton(onClick = { editingNote = true }, modifier = Modifier.testTag("active-inspection-note")) { Text("Annota") }
                }
            } else {
                TextButton(onClick = { survey.onStartActiveInspection(inspection.id) },
                    modifier = Modifier.testTag("active-inspection-resume")) { Text("Riprendi") }
            }
        }
    }
    if (editingNote) {
        var note by rememberSaveable(inspection.id, parcel?.id) { mutableStateOf(parcel?.notes ?: inspection.details.notes) }
        AlertDialog(
            onDismissRequest = { editingNote = false },
            title = { Text(if (parcel != null) "Annotazioni del mappale" else "Annotazioni del sopralluogo") },
            text = { OutlinedTextField(note, { note = it }, label = { Text("Annotazioni") }, minLines = 3, maxLines = 6) },
            confirmButton = { TextButton(onClick = {
                if (parcel == null) survey.onSaveInspection(inspection.id, inspection.details.copy(notes = note))
                else survey.onSetInspectionParcelNotes(inspection.id, parcel.id, note)
                editingNote = false
            }) { Text("Salva") } },
            dismissButton = { TextButton(onClick = { editingNote = false }) { Text("Annulla") } },
        )
    }
    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text("Terminare il sopralluogo?") },
            text = { Text("Puoi consultare e modificare mappali, foto e annotazioni nell’archivio.") },
            confirmButton = { TextButton(onClick = { confirmEnd = false; survey.onEndActiveInspection() }) { Text("Termina") } },
            dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text("Annulla") } },
        )
    }
}

@Composable
internal fun InspectionOfferDialog(
    offer: InspectionParcelOffer,
    actions: ScreenActions,
    onManual: () -> Unit,
    onRefine: () -> Unit,
) {
    val existing = offer.existingEntryId != null
    AlertDialog(
        onDismissRequest = actions.onDismissInspectionOffer,
        title = { Text(if (existing) "Mappale già nel sopralluogo" else "Mappale rilevato") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(when {
                    existing -> "Vuoi usare il mappale già raccolto come riferimento?"
                    offer.firstParcel -> "Vuoi aggiungere il mappale rilevato al sopralluogo corrente?"
                    else -> "Sei entrato in un nuovo mappale. Vuoi aggiungerlo al sopralluogo corrente?"
                })
                Text(offer.parcel.shortLabel(), style = MaterialTheme.typography.titleSmall)
                Text("Precisione GPS stimata ${accuracyLabel(offer.fix.accuracyMetres)}")
                offer.fix.boundaryDistanceMetres?.let { Text("Distanza stimata dal confine ${metres(it)}") }
                TextButton(onClick = onManual) { Text("Seleziona sulla mappa") }
                TextButton(onClick = onRefine) { Text("Migliora la rilevazione GNSS") }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { actions.onAcceptInspectionOffer(false) }, modifier = Modifier.testTag("inspection-offer-accept")) {
                    Text(if (existing) "Usa mappale" else "Aggiungi mappale")
                }
                TextButton(onClick = { actions.onAcceptInspectionOffer(true) }) {
                    Text(if (existing) "Usa e scatta" else "Aggiungi e scatta")
                }
            }
        },
        dismissButton = { TextButton(onClick = actions.onDismissInspectionOffer) { Text("Ignora") } },
    )
}

@Composable
internal fun InspectionMapPhotoDialog(photos: List<InspectionPhotoInfo>, close: () -> Unit) {
    if (photos.isEmpty()) return
    var current by rememberSaveable(photos.map { it.id }) { mutableLongStateOf(0) }
    val index = current.toInt().coerceIn(0, photos.lastIndex)
    val photo = photos[index]
    val date = Instant.ofEpochMilli(photo.capturedAtMillis).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(Locale.ITALY))
    AlertDialog(
        onDismissRequest = close,
        title = { Text(photo.description.ifBlank { "Fotografia" }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                val reference = photo.currentParcel ?: photo.reference?.parcel
                LocalPhoto(photo.thumbnailPath ?: photo.stampedPath ?: photo.originalPath, "Fotografia del sopralluogo",
                    Modifier.fillMaxWidth().heightIn(min = 90.dp, max = 220.dp), ContentScale.Fit, maxDimension = 720)
                Text(reference?.shortLabel() ?: "Mappale non associato", style = MaterialTheme.typography.titleSmall)
                Text(date)
                photo.captureFix?.let { PhotoPointFix("Scatto · metadati EXIF", it) }
                photo.operatorFix?.let { PhotoPointFix("Operatore · prima dello scatto", it) }
                if (photo.notes.isNotBlank()) Text(photo.notes)
                if (photos.size > 1) Text("${index + 1} di ${photos.size} fotografie in questo punto")
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Chiudi") } },
        dismissButton = {
            if (photos.size > 1) TextButton(onClick = { current = ((index + 1) % photos.size).toLong() }) { Text("Altra foto") }
        },
    )
}

@Composable
private fun PhotoPointFix(label: String, fix: RecordedFix) {
    Text(label, style = MaterialTheme.typography.titleSmall)
    Text(String.format(Locale.ITALY, "Lat %.6f · Lon %.6f", fix.latitude, fix.longitude))
    Text("Precisione stimata ${accuracyLabel(fix.accuracyMetres)}", style = MaterialTheme.typography.bodySmall)
}

private fun ParcelInfo.shortLabel() = "$municipality · Foglio $sheet · Particella $parcel"
private fun metres(value: Double) = String.format(Locale.ITALY, "%.1f m", value)
private fun accuracyLabel(value: Double?) = value?.let { "± ${metres(it)}" } ?: "non disponibile"
private fun durationLabel(millis: Long): String {
    val seconds = millis / 1_000
    return String.format(Locale.ITALY, "%02d:%02d:%02d", seconds / 3_600, (seconds / 60) % 60, seconds % 60)
}
