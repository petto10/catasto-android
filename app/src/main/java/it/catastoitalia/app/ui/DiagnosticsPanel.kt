package it.catastoitalia.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.catastoitalia.app.diagnostics.DiagnosticSnapshot
import it.catastoitalia.app.diagnostics.Diagnostics
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DiagnosticsPanel() {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Panel {
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth().testTag("diagnostics-expand").semantics {
                stateDescription = if (expanded) "Espansa" else "Chiusa"
            },
        ) {
            Text("Diagnostica", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
        }
        if (expanded) DiagnosticDetails()
    }
}

@Composable
private fun DiagnosticDetails() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val changes by Diagnostics.changes.collectAsStateWithLifecycle()
    var snapshot by remember { mutableStateOf<DiagnosticSnapshot?>(null) }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val saveLog = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            status = diagnosticOperation("Log salvato.", "Esportazione del log non riuscita.") {
                Diagnostics.export(context, uri)
            }
        }
    }
    LaunchedEffect(changes) {
        try {
            snapshot = withContext(Dispatchers.IO) { Diagnostics.snapshot(context) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            status = "Lettura della diagnostica non riuscita."
        }
    }

    Text("I log restano sul dispositivo fino all’esportazione.", style = MaterialTheme.typography.bodyMedium)
    snapshot?.let { info ->
        Text("App ${info.app} · Android ${info.android}")
        Text(info.device)
        Text(info.mapEngine, style = MaterialTheme.typography.bodyMedium)
        Text(info.memory, style = MaterialTheme.typography.bodyMedium)
        HorizontalDivider()
        Text(
            if (info.records.isEmpty()) "Nessun errore registrato." else "Eventi registrati · ${info.records.size}",
            Modifier.testTag("diagnostics-count"), style = MaterialTheme.typography.titleSmall,
        )
        info.records.takeLast(4).asReversed().forEach { record ->
            val date = remember(record.timestampMillis) { diagnosticDate.format(Instant.ofEpochMilli(record.timestampMillis)) }
            Text("$date · ${record.problem.label}", style = MaterialTheme.typography.bodySmall)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        TextButton(onClick = { saveLog.launch("catasto-italia-diagnostica.txt") }, modifier = Modifier.testTag("diagnostics-export")) {
            Text("Esporta log diagnostici")
        }
        TextButton(onClick = { confirmClear = true }, modifier = Modifier.testTag("diagnostics-clear"), enabled = snapshot != null) {
            Text("Cancella log")
        }
    }
    status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Cancellare il registro diagnostico?") },
            text = { Text("Gli eventi registrati sul dispositivo verranno rimossi.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch {
                        status = diagnosticOperation("Log cancellato.", "Cancellazione del log non riuscita.") { Diagnostics.clear() }
                    }
                }, modifier = Modifier.testTag("diagnostics-confirm-clear")) { Text("Cancella") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Annulla") } },
        )
    }
}

private val diagnosticDate = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
    .withLocale(Locale.ITALIAN).withZone(ZoneId.systemDefault())

private suspend fun diagnosticOperation(success: String, failure: String, operation: () -> Unit): String = try {
    withContext(Dispatchers.IO) { operation() }
    success
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    failure
}
