package it.catastoitalia.app.updates

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import it.catastoitalia.app.ui.Panel
import it.catastoitalia.app.ui.ToggleRow
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AppUpdateStartup(onMessage: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val updates = remember(context) { AppUpdates(context) }
    val state by updates.states.collectAsStateWithLifecycle(initialValue = updates.state())
    LaunchedEffect(updates) { updates.onAcceptedStartup() }
    val found = state.candidate
    LaunchedEffect(found?.code) {
        if (found != null && updates.shouldShowAvailability(found)) {
            onMessage("Catasto Italia ${found.versionName} disponibile. Apri Impostazioni → Aggiornamenti.")
        }
    }
}

@Composable
internal fun UpdatesSettingsPanel() {
    val context = LocalContext.current
    val updates = remember(context) { AppUpdates(context) }
    val state by updates.states.collectAsStateWithLifecycle(initialValue = updates.state())
    val downloads by updates.downloads.collectAsStateWithLifecycle(initialValue = emptyList())
    val checks by updates.checks.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var showNotes by remember { mutableStateOf(false) }
    var installMessage by remember { mutableStateOf<String?>(null) }
    var verifyingInstall by remember { mutableStateOf(false) }
    var notificationGranted by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED)
    }
    val notificationRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notificationGranted = it }
    val runningDownload = downloads.firstOrNull { !it.state.isFinished }
    val checking = checks.any { !it.state.isFinished }
    val release = state.candidate

    Panel {
        Text("Aggiornamenti", style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("app-updates"))
        Text("Versione installata ${updates.installed.name} · codice ${updates.installed.code}")
        if (updates.installed.usesReleaseCertificate) {
            ToggleRow("Controlla automaticamente", state.automatic, updates::automatic,
                "All’apertura dell’app e circa ogni 24 ore.")
            ToggleRow("Scarica soltanto tramite Wi-Fi", state.wifiOnly, updates::wifiOnly)
            if (!notificationGranted && Build.VERSION.SDK_INT >= 33) {
                TextButton(onClick = { notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                    Text("Abilita notifiche sugli aggiornamenti")
                }
            }
        } else {
            Text("Gli aggiornamenti installabili sono disponibili per le versioni con il certificato permanente.",
                style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = updates::check, enabled = !checking, modifier = Modifier.testTag("app-updates-check")) {
            Text(if (checking) "Controllo in corso…" else "Controlla aggiornamenti")
        }
        if (state.lastCheck > 0) Text("Ultimo controllo ${formatDate(state.lastCheck)}", style = MaterialTheme.typography.bodySmall)
        if (release == null && state.lastCheck > 0 && state.checkError == null) Text("Nessun aggiornamento disponibile.")
        state.checkError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (release != null) {
            Text("Disponibile ${release.versionName}", style = MaterialTheme.typography.titleSmall)
            Text("Download ${formatMegabytes(release.apkBytes)} · codice ${release.code}", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { showNotes = true }) { Text("Novità") }
                if (runningDownload == null && updates.installed.usesReleaseCertificate) {
                    if (state.ready) {
                        Button(enabled = !verifyingInstall, onClick = {
                            verifyingInstall = true
                            installMessage = null
                            scope.launch {
                                try {
                                    val intent = updates.installerIntent(release)
                                    context.startActivity(intent)
                                    if (intent.action == Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES) {
                                        installMessage = "Consenti l’installazione da Catasto Italia in Android, poi torna qui e scegli Installa."
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (invalid: InvalidUpdate) {
                                    installMessage = invalid.message
                                } catch (_: Exception) {
                                    installMessage = "Impossibile aprire l’installazione Android."
                                } finally {
                                    verifyingInstall = false
                                }
                            }
                        }, modifier = Modifier.testTag("app-updates-install")) { Text(if (verifyingInstall) "Verifica APK…" else "Installa") }
                    } else {
                        Button(onClick = { updates.download(release) }, modifier = Modifier.testTag("app-updates-download")) {
                            Text(if (state.downloadError == null) "Scarica" else "Riprova il download")
                        }
                    }
                }
            }
        }
        if (runningDownload != null) {
            val bytes = runningDownload.progress.getLong(PROGRESS_BYTES, 0)
            val total = runningDownload.progress.getLong(PROGRESS_TOTAL, 0)
            if (total > 0) {
                LinearProgressIndicator(progress = { (bytes.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Text("${formatMegabytes(bytes)} su ${formatMegabytes(total)}", style = MaterialTheme.typography.bodySmall)
            } else if (runningDownload.state == WorkInfo.State.RUNNING) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (runningDownload.state == WorkInfo.State.ENQUEUED) {
                Text(if (state.wifiOnly) "In attesa di una connessione Wi-Fi o di un nuovo tentativo." else "In attesa della connessione o di un nuovo tentativo.")
            }
            TextButton(onClick = updates::pauseDownload) { Text("Sospendi download") }
        }
        state.downloadError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        installMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }

    if (showNotes && release != null) {
        AlertDialog(onDismissRequest = { showNotes = false }, title = { Text("Novità ${release.versionName}") }, text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(release.notes.ifBlank { "Note di rilascio non disponibili." })
            }
        }, confirmButton = { TextButton(onClick = { showNotes = false }) { Text("Chiudi") } })
    }
}

private fun formatMegabytes(size: Long): String {
    val formatted = NumberFormat.getNumberInstance(Locale.ITALY).apply { maximumFractionDigits = 1 }
    return "${formatted.format(size / 1_000_000.0)} MB"
}

private fun formatDate(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.ITALY).format(Date(time))
