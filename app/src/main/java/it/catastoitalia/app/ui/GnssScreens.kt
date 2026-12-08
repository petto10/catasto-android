package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun GnssSettingsPanel(location: LocationStatus, actions: ScreenActions, vibrateOnParcelChange: Boolean = false) {
    Panel {
        Text("GPS e GNSS", style = MaterialTheme.typography.titleMedium)
        ToggleRow("Vibrazione al cambio di particella", vibrateOnParcelChange, actions.onVibrate)
        GnssStatusButton(location, actions.onMonitorGnss, actions.onStopLocation)
    }
}

@Composable
internal fun GnssAcquisitionControls(
    location: LocationStatus,
    onSample: (GnssDuration) -> Unit,
    onFinish: () -> Unit,
    onMonitor: () -> Unit,
) {
    var mode by rememberSaveable { mutableStateOf(GnssDuration.RAPID) }
    var modeMenu by rememberSaveable { mutableStateOf(false) }
    val acquisition = location.acquisition
    val progress = location.resampleProgress
    if (acquisition != null) {
        Text("${acquisition.duration.label} · trascorsi ${acquisition.elapsedSeconds} s · restano ${acquisition.remainingSeconds} s")
        Text("Campioni accettati ${acquisition.samples}", style = MaterialTheme.typography.bodySmall)
        val spread = acquisition.spreadMetres
        val accuracy = location.precisionMetres
        val stability = when {
            location.signal == GpsSignal.UNSTABLE -> "Salto di posizione in verifica"
            spread == null -> "Stabilità da valutare"
            accuracy != null && spread > accuracy -> "Letture disperse · scostamento ${metric(spread)} m"
            else -> "Scostamento recente tra i campioni ${metric(spread)} m"
        }
        Text(stability, style = MaterialTheme.typography.bodySmall)
        if (acquisition.finishing) {
            Text("Verifica dei campioni…", style = MaterialTheme.typography.bodySmall)
        } else {
            TextButton(onClick = onFinish, modifier = Modifier.testTag("gnss-finish")) { Text("Termina e verifica la lettura") }
        }
    } else if (progress != null) {
        Text("Rilevazione in corso · ${(progress * 100).toInt()}%")
    } else {
        Box {
            OutlinedButton(onClick = { modeMenu = true }, modifier = Modifier.testTag("gnss-mode")) {
                Text("${mode.label} · ${mode.seconds} s")
            }
            DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                GnssDuration.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text("${option.label} · ${option.seconds} s") },
                        onClick = { mode = option; modeMenu = false },
                    )
                }
            }
        }
        FilledTonalButton(onClick = { onSample(mode) }, modifier = Modifier.testTag("survey-gps-refresh")) {
            Text("Avvia acquisizione")
        }
    }
    if (progress != null) LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
    location.resampleResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    location.resampleAccuracyMetres?.let { Text("Precisione stimata del risultato ± ${metric(it)} m", style = MaterialTheme.typography.bodySmall) }
    if (acquisition != null) GnssStatusSummary(location.gnss)
    GnssStatusButton(location, onMonitor)
    Text("Una durata maggiore può offrire più osservazioni. La precisione dipende anche dal ricevitore e dall’ambiente.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun GnssStatusSummary(snapshot: GnssSnapshot) {
    if (snapshot.availability == GnssAvailability.REPORTING) {
        Text("Satelliti visibili ${snapshot.visible} · usati nel fix ${snapshot.used}", style = MaterialTheme.typography.bodySmall)
        val used = snapshot.constellations.filter { it.used > 0 }.map { it.name }
        if (used.isNotEmpty()) Text("Costellazioni usate ${used.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
        val frequencies = snapshot.constellations.flatMap { it.frequencies }.distinct()
        if (frequencies.isNotEmpty()) Text("Frequenze osservate ${frequencies.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
    } else {
        Text(when (snapshot.availability) {
            GnssAvailability.INACTIVE -> "Ricevitore inattivo"
            GnssAvailability.WAITING_FOR_STATUS -> "Attesa dei dati satellitari da Android"
            GnssAvailability.UNAVAILABLE -> "Stato satellitare non disponibile"
            GnssAvailability.REPORTING -> error("Stato già gestito")
        }, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun GnssStatusButton(location: LocationStatus, onMonitor: () -> Unit, onStop: (() -> Unit)? = null) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.testTag("gnss-status")) { Text("Stato GNSS") }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Stato GNSS") },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Fonte della posizione di rilievo · provider satellitare Android", style = MaterialTheme.typography.bodySmall)
                    GnssStatusSummary(location.gnss)
                    if (location.gnss.availability == GnssAvailability.REPORTING) {
                        location.gnss.constellations.forEach { system ->
                            HorizontalDivider()
                            Text(system.name, style = MaterialTheme.typography.titleSmall)
                            Text("${system.visible} visibili · ${system.used} usati nel fix")
                            Text(system.frequencies.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "Frequenze non comunicate",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("Disponibilità di costellazioni e frequenze determinata dal dispositivo e dalle osservazioni di Android.",
                        style = MaterialTheme.typography.bodySmall)
                    if (!location.active || location.signal == GpsSignal.PRECISE_PERMISSION_REQUIRED || location.signal == GpsSignal.UNAVAILABLE) {
                        FilledTonalButton(onClick = onMonitor) { Text("Attiva ricevitore GNSS") }
                    }
                    if (onStop != null && location.active) TextButton(onClick = onStop) { Text("Ferma GNSS") }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Chiudi") } },
        )
    }
}
