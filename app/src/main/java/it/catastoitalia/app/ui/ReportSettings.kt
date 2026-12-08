package it.catastoitalia.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import it.catastoitalia.app.reportLogoThumbnail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val ReportDefaultsSaver = listSaver<ReportDefaults, String>(
    save = { listOf(it.title, it.header, it.studio, it.office, it.surveyor) + it.sections.map(ReportSection::name) },
    restore = {
        ReportDefaults(
            title = it[0], header = it[1], studio = it[2], office = it[3], surveyor = it[4],
            sections = ReportSection.entries.filter { section -> section.name in it.drop(5) }.toSet(),
        )
    },
)

@Composable
internal fun ReportDefaultsPanel(state: SurveyState, actions: SurveyActions) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Panel(Modifier.testTag("report-settings")) {
        Text("Report PDF e Word", style = MaterialTheme.typography.titleMedium)
        ReportLogoControls(
            asset = state.reportLogo,
            onPick = actions.onPickReportLogo,
            onRemove = actions.onClearReportLogo,
            tag = "report-default-logo",
            removeLabel = "Rimuovi logo predefinito",
        )
        if (state.reportDefaultRightsRequired) {
            Text("Conferma i diritti d’uso per il logo e le intestazioni già configurati.",
                style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = actions.onAuthorizeReportDefaults, modifier = Modifier.testTag("report-default-authorize")) {
                Text("Conferma diritti d’uso")
            }
        }
        OutlinedButton(onClick = { editing = true }, modifier = Modifier.testTag("report-default-edit")) {
            Text("Configura intestazione e contenuti")
        }
    }
    if (editing) {
        var draft by rememberSaveable(stateSaver = ReportDefaultsSaver) { mutableStateOf(state.reportDefaults) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Preferenze dei report PDF e Word") },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ReportFields(draft, { draft = it }, "report-default")
                    ReportSectionToggles(draft, { draft = it })
                }
            },
            confirmButton = {
                TextButton(
                    enabled = draft.title.isNotBlank(),
                    onClick = {
                        actions.onSaveReportDefaults(draft)
                        editing = false
                    },
                    modifier = Modifier.testTag("report-default-save"),
                ) { Text("Salva preferenze") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Annulla") } },
        )
    }
}

@Composable
internal fun ReportFields(value: ReportDefaults, onChange: (ReportDefaults) -> Unit, tag: String) {
    ReportField(value.title, { onChange(value.copy(title = it)) }, "Titolo", "$tag-title")
    ReportField(value.header, { onChange(value.copy(header = it)) }, "Intestazione", "$tag-header", lines = 2)
    ReportField(value.studio, { onChange(value.copy(studio = it)) }, "Comune, ente o studio", "$tag-studio")
    ReportField(value.office, { onChange(value.copy(office = it)) }, "Ufficio", "$tag-office")
    ReportField(value.surveyor, { onChange(value.copy(surveyor = it)) }, "Nome del rilevatore", "$tag-surveyor")
}

@Composable
private fun ReportField(value: String, onChange: (String) -> Unit, label: String, tag: String, lines: Int = 1) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = lines == 1,
        minLines = lines,
        maxLines = if (lines == 1) 1 else 4,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

@Composable
internal fun ReportSectionToggles(value: ReportDefaults, onChange: (ReportDefaults) -> Unit) {
    Text("Contenuto", style = MaterialTheme.typography.titleMedium)
    ReportSection.entries.forEach { section ->
        ToggleRow(section.label, section in value.sections, { enabled ->
            onChange(value.copy(sections = if (enabled) value.sections + section else value.sections - section))
        })
    }
    Text("I riferimenti catastali, le fonti e la numerazione delle pagine sono sempre inclusi.",
        style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun ReportLogoControls(
    asset: ReportLogoInfo?,
    onPick: () -> Unit,
    onRemove: () -> Unit,
    tag: String,
    removeLabel: String,
) {
    val context = LocalContext.current.applicationContext
    val preview by produceState<Bitmap?>(null, asset) {
        value = asset?.let { image ->
            withContext(Dispatchers.IO) { runCatching { reportLogoThumbnail(context, image) }.getOrNull() }
        }
    }
    preview?.let { bitmap ->
        Image(bitmap.asImageBitmap(), "Anteprima logo", Modifier.size(width = 136.dp, height = 72.dp)
            .testTag("$tag-preview"), contentScale = ContentScale.Fit)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = onPick, modifier = Modifier.weight(1f).testTag(tag)) {
            Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (asset == null) "Scegli logo" else "Sostituisci logo")
        }
        if (asset != null) {
            IconButton(onClick = onRemove, modifier = Modifier.testTag("$tag-remove")) {
                Icon(Icons.Outlined.DeleteOutline, removeLabel)
            }
        }
    }
}

private val ReportSection.label: String get() = when (this) {
    ReportSection.CARTOGRAPHY -> "Inquadramento cartografico"
    ReportSection.COORDINATES -> "Coordinate del mappale"
    ReportSection.GPS -> "Posizione GPS e precisione"
    ReportSection.MEASUREMENTS -> "Superficie geometrica e perimetro"
    ReportSection.NOTES -> "Descrizione e annotazioni"
    ReportSection.PHOTOS -> "Foto con riferimenti catastali"
    ReportSection.QR -> "QR code del riferimento"
    ReportSection.SIGNATURE -> "Spazio per la firma"
}
