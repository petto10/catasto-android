package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun InspectionZipButton(inspection: InspectionInfo, state: InspectionZipState, actions: SurveyActions) {
    var editing by rememberSaveable(inspection.id) { mutableStateOf(false) }
    var mask by rememberSaveable(inspection.id) { mutableIntStateOf(0) }
    val available = remember(inspection.hasArchivedGeometry, inspection.hasArchivedCoordinates, inspection.photos.isEmpty()) {
        InspectionZipPart.entries.filter { part ->
            when (part) {
                InspectionZipPart.ORIGINALS, InspectionZipPart.STAMPED -> inspection.photos.isNotEmpty()
                InspectionZipPart.MAPS, InspectionZipPart.KML, InspectionZipPart.GPX, InspectionZipPart.GEOJSON -> inspection.hasArchivedGeometry
                InspectionZipPart.GPS -> inspection.hasArchivedCoordinates
                else -> true
            }
        }
    }
    OutlinedButton(
        enabled = state.preparingInspection == null && state.ready == null,
        onClick = {
            mask = available.filter { it in state.selections }.fold(0) { bits, part -> bits or part.bit }
            editing = true
        },
        modifier = Modifier.fillMaxWidth().testTag("inspection-zip-open"),
    ) {
        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(19.dp))
        Spacer(Modifier.size(7.dp))
        Text(if (state.preparingInspection == inspection.id) "Preparazione archivio ZIP…" else "Esporta archivio ZIP")
    }
    if (!editing) return
    val selected = available.filterTo(mutableSetOf()) { mask and it.bit != 0 }
    AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text("Esporta sopralluogo") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(inspection.details.title, style = MaterialTheme.typography.titleSmall)
                Text("Mappali · ${inspection.parcels.size}    Foto · ${inspection.photos.size}")
                for (part in available) {
                    ToggleRow(part.label, part in selected, onCheckedChange = { checked ->
                        mask = if (checked) mask or part.bit else mask and part.bit.inv()
                    }, modifier = Modifier.testTag("inspection-zip-include-${part.name.lowercase()}"))
                }
                if (InspectionZipPart.ORIGINALS in selected || InspectionZipPart.STAMPED in selected) {
                    Text("Le foto sono allegate come file separati e possono contenere dati personali o coordinate.",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected.isNotEmpty(),
                onClick = {
                    editing = false
                    actions.onPrepareInspectionZip(inspection.id, selected)
                },
                modifier = Modifier.testTag("inspection-zip-prepare"),
            ) { Text("Prepara ZIP") }
        },
        dismissButton = { TextButton(onClick = { editing = false }) { Text("Annulla") } },
    )
}

@Composable
internal fun InspectionZipReadyDialog(ready: InspectionZipReady, actions: SurveyActions) {
    val dismiss = { actions.onDismissInspectionZip(ready.token) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Archivio ZIP pronto") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(ready.title, style = MaterialTheme.typography.titleSmall)
                Text("Dimensione · ${formatBytes(ready.bytes)}")
                for ((part, count) in ready.contents) {
                    Text("${part.label} · $count file")
                }
                Text("L’archivio può contenere dati personali. Verifica contenuto e destinatario prima di condividerlo.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.onSendInspectionZip(ready.token, true) }, modifier = Modifier.testTag("inspection-zip-share")) {
                Text("Condividi ZIP")
            }
        },
        dismissButton = {
            TextButton(onClick = dismiss) { Text("Annulla") }
            TextButton(onClick = { actions.onSendInspectionZip(ready.token, false) }, modifier = Modifier.testTag("inspection-zip-save")) {
                Text("Salva ZIP")
            }
        },
    )
}

private val InspectionZipPart.bit: Int get() = 1 shl ordinal
