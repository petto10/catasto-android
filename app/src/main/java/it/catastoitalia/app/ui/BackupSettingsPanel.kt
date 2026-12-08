package it.catastoitalia.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import it.catastoitalia.app.backup.AppBackup
import it.catastoitalia.app.backup.BackupPreview
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BackupSettingsPanel(readOnly: Boolean) {
    val context = LocalContext.current.applicationContext
    val backup = remember(context) { AppBackup(context) }
    val scope = rememberCoroutineScope()
    var showExport by remember { mutableStateOf(false) }
    var includeMaps by remember { mutableStateOf(false) }
    var protect by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var exportOptions by remember { mutableStateOf<BackupExportOptions?>(null) }
    var protectedInput by remember { mutableStateOf<Uri?>(null) }
    var importPassword by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<BackupPreview?>(null) }
    var restoreMaps by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var operation by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var documents by remember { mutableStateOf(listOf<File>()) }
    var showDocuments by remember { mutableStateOf(false) }
    var documentToCopy by remember { mutableStateOf<File?>(null) }
    val activePreview by rememberUpdatedState(preview)
    val activeExport by rememberUpdatedState(exportOptions)
    val isBusy by rememberUpdatedState(busy)

    DisposableEffect(backup) {
        onDispose {
            activeExport?.password?.fill('\u0000')
            if (!isBusy) activePreview?.stage?.let { directory ->
                CoroutineScope(Dispatchers.IO).launch { directory.deleteRecursively() }
            }
        }
    }

    fun run(label: String, onFailure: String, block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            operation = label
            notice = null
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                notice = error.message?.takeIf { it in backupErrors } ?: onFailure
            } finally {
                operation = null
                busy = false
            }
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val options = exportOptions
        exportOptions = null
        if (uri != null && options != null) run("Creazione del backup…", "Creazione del backup non riuscita.") {
            try {
                backup.export(uri, options.maps, options.password)
                notice = "Backup salvato nella destinazione selezionata."
            } finally {
                options.password?.fill('\u0000')
            }
        } else options?.password?.fill('\u0000')
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !readOnly) run("Controllo dell’archivio…", "Il backup non è leggibile o non è compatibile.") {
            if (backup.encrypted(uri)) protectedInput = uri else preview = backup.preview(uri, null)
        }
    }
    val copy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file = documentToCopy
        documentToCopy = null
        if (uri != null && file != null) run("Copia del documento…", "Copia del documento non riuscita.") {
            backup.copyDocument(file, uri)
            notice = "Documento copiato nella destinazione selezionata."
        }
    }

    Panel {
        Text("Backup e ripristino", style = MaterialTheme.typography.titleMedium)
        Text("Il backup può contenere dati personali, fotografie e coordinate. Scegli una destinazione fidata.")
        Button(onClick = { showExport = true }, enabled = !busy) { Text("Crea backup") }
        if (!readOnly) TextButton(onClick = { open.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Anteprima e ripristino") }
        TextButton(onClick = {
            run("Lettura dei documenti…", "Elenco documenti non disponibile.") {
                documents = withContext(Dispatchers.IO) { backup.storedDocuments() }
                showDocuments = true
            }
        }, enabled = !busy) { Text("Documenti ripristinati") }
        operation?.let { Text(it) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        notice?.let { Text(it) }
    }

    if (showExport) AlertDialog(
        onDismissRequest = { showExport = false; password = ""; confirmation = "" },
        title = { Text("Crea backup") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Salva l’archivio dei sopralluoghi, i documenti locali disponibili e le preferenze supportate.")
                ToggleRow("Includi mappe scaricate", includeMaps, { includeMaps = it }, "La dimensione del backup può aumentare di diversi gigabyte.")
                ToggleRow("Proteggi con password", protect, {
                    protect = it
                    if (!it) { password = ""; confirmation = "" }
                })
                if (protect) {
                    BackupPassword("Password", password) { password = it }
                    BackupPassword("Ripeti la password", confirmation) { confirmation = it }
                    Text("Usa almeno 8 caratteri. Conserva la password, perché serve per ripristinare il backup.")
                }
            }
        },
        confirmButton = {
            Button(enabled = !protect || password.length in 8..128 && password == confirmation, onClick = {
                exportOptions = BackupExportOptions(includeMaps, password.takeIf { protect }?.toCharArray())
                showExport = false
                val name = if (protect) "catasto-italia.catbackup" else "catasto-italia.zip"
                password = ""
                confirmation = ""
                save.launch(name)
            }) { Text("Scegli destinazione") }
        },
        dismissButton = { TextButton(onClick = { showExport = false; password = ""; confirmation = "" }) { Text("Annulla") } },
    )

    protectedInput?.let { uri ->
        fun close() { protectedInput = null; importPassword = "" }
        AlertDialog(
            onDismissRequest = ::close,
            title = { Text("Backup protetto") },
            text = { BackupPassword("Password del backup", importPassword) { importPassword = it } },
            confirmButton = {
                Button(enabled = importPassword.length in 8..128, onClick = {
                    val key = importPassword.toCharArray()
                    close()
                    run("Verifica del backup protetto…", "Password errata o backup danneggiato.") {
                        try { preview = backup.preview(uri, key) } finally { key.fill('\u0000') }
                    }
                }) { Text("Mostra anteprima") }
            },
            dismissButton = { TextButton(onClick = ::close) { Text("Annulla") } },
        )
    }

    preview?.let { item ->
        fun close() {
            preview = null
            restoreMaps = false
            scope.launch(Dispatchers.IO) { item.stage.deleteRecursively() }
        }
        val created = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.manifest.createdAt))
        AlertDialog(
            onDismissRequest = { if (!busy) close() },
            title = { Text("Anteprima del ripristino") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Backup del $created · Catasto Italia ${item.manifest.applicationVersion}")
                    Text("${item.content.entries} mappali · ${item.content.inspections} sopralluoghi · ${item.content.photos} fotografie")
                    Text("${item.documents.size} documenti. Elementi con un identificativo già presente: ${item.content.existing}.")
                    if (item.settings != null || item.logo != null) Text("Contiene anche preferenze, profilo operatore o logo.")
                    Text("I dati già presenti vengono conservati. Le preferenze disponibili vengono aggiunte dove mancano. Il profilo e il logo importati richiedono le dichiarazioni applicabili.")
                    if (item.mapCount > 0) ToggleRow("Ripristina mappe", restoreMaps, { if (!busy) restoreMaps = it }, "${item.mapCount} mappe o cataloghi GPS nel backup.")
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(enabled = !busy && !readOnly, onClick = {
                    run("Ripristino dell’archivio…", "Ripristino interrotto. Riapri il backup per riprovare ad aggiungere i dati mancanti.") {
                        try {
                            val result = backup.restore(item, restoreMaps)
                            notice = "Aggiunti ${result.content.entries} mappali, ${result.content.inspections} sopralluoghi, " +
                                "${result.content.photos} fotografie, ${result.documents} documenti e ${result.maps} mappe o cataloghi. " +
                                "Già presenti o non aggiunti: ${result.content.existing} elementi e ${result.skippedMaps} mappe. " +
                                "Alcune preferenze avranno effetto al prossimo avvio dell’app."
                        } finally {
                            preview = null
                            restoreMaps = false
                            withContext(Dispatchers.IO + NonCancellable) { item.stage.deleteRecursively() }
                        }
                    }
                }) { Text("Aggiungi i dati") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = ::close) { Text("Annulla") } },
        )
    }

    if (showDocuments) AlertDialog(
        onDismissRequest = { showDocuments = false },
        title = { Text("Documenti ripristinati") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (documents.isEmpty()) Text("Nessun documento ripristinato.")
                for (file in documents) TextButton(onClick = {
                    documentToCopy = file
                    showDocuments = false
                    copy.launch(file.name)
                }) { Text("Copia ${file.name}") }
            }
        },
        confirmButton = { TextButton(onClick = { showDocuments = false }) { Text("Chiudi") } },
    )
}

@Composable
private fun BackupPassword(label: String, value: String, update: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= 128) update(it) }, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
}

private data class BackupExportOptions(val maps: Boolean, val password: CharArray?)
private val backupErrors = setOf("Spazio insufficiente per esaminare il backup.", "Versione del backup non compatibile.", "Il backup è incompleto.")
