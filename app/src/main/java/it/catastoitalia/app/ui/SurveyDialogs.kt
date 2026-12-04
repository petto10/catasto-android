package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
internal fun SavedParcelEditor(item: SavedParcelInfo, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var title by rememberSaveable(item.id) { mutableStateOf(item.title) }
    var notes by rememberSaveable(item.id) { mutableStateOf(item.notes) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Modifica mappale") },
        text = {
            DialogColumn {
                EditorField(title, { title = it }, "Titolo", "record-title")
                EditorField(notes, { notes = it }, "Annotazioni", lines = 3)
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank(),
                onClick = { onSave(title.trim(), notes.trim()) },
                modifier = Modifier.testTag("record-save"),
            ) { Text("Salva") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}

@Composable
internal fun InspectionEditor(initial: InspectionDraft, editing: Boolean, onDismiss: () -> Unit, onSave: (InspectionDraft) -> Unit) {
    var title by rememberSaveable { mutableStateOf(initial.title) }
    var description by rememberSaveable { mutableStateOf(initial.description) }
    var day by rememberSaveable { mutableStateOf(initial.date.toEpochDay()) }
    var notes by rememberSaveable { mutableStateOf(initial.notes) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val date = LocalDate.ofEpochDay(day)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (editing) "Modifica sopralluogo" else "Nuovo sopralluogo") },
        text = {
            DialogColumn {
                EditorField(title, { title = it }, "Titolo", "inspection-title")
                EditorField(description, { description = it }, "Descrizione", lines = 2)
                DateButton(date, "Data del sopralluogo") { pickingDate = true }
                EditorField(notes, { notes = it }, "Annotazioni", lines = 3)
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank(),
                modifier = Modifier.testTag("inspection-save"),
                onClick = { onSave(InspectionDraft(title.trim(), description.trim(), date, notes.trim())) },
            ) { Text("Salva") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )

    if (pickingDate) {
        SurveyDatePicker(date, onDismiss = { pickingDate = false }, onChoose = {
            day = it.toEpochDay()
            pickingDate = false
        })
    }
}

@Composable
internal fun ArchiveFilterDialog(
    initialOrigin: ParcelOrigin?,
    initialSince: LocalDate?,
    onDismiss: () -> Unit,
    onApply: (ParcelOrigin?, LocalDate?) -> Unit,
) {
    var origin by rememberSaveable { mutableStateOf(initialOrigin) }
    var since by rememberSaveable { mutableStateOf(initialSince?.toEpochDay()) }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    val date = since?.let(LocalDate::ofEpochDay)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filtri archivio") },
        text = {
            DialogColumn {
                Text("Origine del riferimento", style = MaterialTheme.typography.titleSmall)
                Column(Modifier.selectableGroup()) {
                    OptionRow("Qualsiasi", origin == null) { origin = null }
                    ParcelOrigin.entries.forEach { option ->
                        OptionRow(option.label, origin == option) { origin = option }
                    }
                }
                DateButton(date, "A partire da") { pickDate = true }
                if (date != null) TextButton(onClick = { since = null }) { Text("Rimuovi filtro data") }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(origin, date) }) { Text("Applica") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
    if (pickDate) {
        SurveyDatePicker(date ?: LocalDate.now(), onDismiss = { pickDate = false }, onChoose = {
            since = it.toEpochDay()
            pickDate = false
        })
    }
}

@Composable
internal fun CaptureReferenceDialog(
    prompt: CapturePrompt,
    inspections: List<InspectionInfo>,
    actions: SurveyActions,
) {
    val safeSuggestion = prompt.references.firstOrNull {
        it.id == prompt.suggestedReferenceId && !it.requiresManualConfirmation
    }
    var referenceId by rememberSaveable(prompt.token) { mutableStateOf(safeSuggestion?.id) }
    var destination by rememberSaveable(prompt.token) { mutableStateOf(ARCHIVE_DESTINATION) }
    var newTitle by rememberSaveable(prompt.token) { mutableStateOf("") }
    var acknowledged by rememberSaveable(prompt.token) { mutableStateOf(false) }
    val choice = prompt.references.firstOrNull { it.id == referenceId }
    val canOpenCamera = choice != null &&
        (!choice.requiresManualConfirmation || acknowledged) &&
        (destination != NEW_INSPECTION_DESTINATION || newTitle.isNotBlank())

    AlertDialog(
        onDismissRequest = actions.onCancelCapture,
        title = { Text("Conferma riferimento prima dello scatto") },
        text = {
            DialogColumn {
                Text("Il riferimento rimane associato alla foto anche se, dopo la conferma, ti sposti per scattare.")
                if (prompt.references.any { it.requiresManualConfirmation }) {
                    Text(
                        "Il GPS non identifica un solo mappale con sufficiente affidabilità. Verifica e scegli il riferimento manualmente.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (prompt.references.isEmpty()) {
                    Text("Seleziona un mappale dalla mappa o dalla ricerca.")
                }
                Column(Modifier.selectableGroup()) {
                    prompt.references.forEach { option ->
                        val parcel = option.reference.parcel
                        val title = "Particella ${parcel.parcel} · ${parcel.municipality}" +
                            (parcel.provinceCode?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")
                        val precision = option.reference.fix?.accuracyMetres?.let { " · ± ${metric(it)} m" }.orEmpty()
                        val details = buildList {
                            parcel.section?.takeIf { it.isNotBlank() }?.let { add("sez. $it") }
                            add("foglio ${parcel.sheet}")
                            parcel.attachment?.takeIf { it.isNotBlank() }?.let { add("all. $it") }
                            parcel.development?.takeIf { it.isNotBlank() }?.let { add("svil. $it") }
                            add(option.reference.origin.label + precision)
                        }.joinToString(" · ")
                        OptionRow(
                            label = title,
                            selected = referenceId == option.id,
                            supporting = details,
                            modifier = Modifier.testTag("capture-ref-${option.id}"),
                            onClick = {
                                referenceId = option.id
                                acknowledged = false
                            },
                        )
                    }
                }
                if (choice?.requiresManualConfirmation == true) {
                    ToggleRow(
                        label = "Confermo manualmente questo mappale",
                        checked = acknowledged,
                        onCheckedChange = { acknowledged = it },
                        supporting = "La rilevazione GPS resta incerta.",
                        modifier = Modifier.testTag("capture-acknowledge"),
                    )
                }
                if (prompt.inspectionId == null && prompt.savedParcelId == null) {
                    HorizontalDivider()
                    Text("Destinazione", style = MaterialTheme.typography.titleSmall)
                    Column(Modifier.selectableGroup()) {
                        OptionRow("Archivio mappali", destination == ARCHIVE_DESTINATION) {
                            destination = ARCHIVE_DESTINATION
                        }
                        inspections.forEach { inspection ->
                            OptionRow(inspection.details.title, destination == inspection.id, dateLabel(inspection.details.date)) {
                                destination = inspection.id
                            }
                        }
                        OptionRow("Nuovo sopralluogo", destination == NEW_INSPECTION_DESTINATION) {
                            destination = NEW_INSPECTION_DESTINATION
                        }
                    }
                    if (destination == NEW_INSPECTION_DESTINATION) {
                        EditorField(newTitle, { newTitle = it }, "Titolo del sopralluogo")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canOpenCamera,
                modifier = Modifier.testTag("capture-confirm"),
                onClick = {
                    val reference = choice ?: return@TextButton
                    val inspectionId = prompt.inspectionId ?: destination.takeUnless {
                        it == ARCHIVE_DESTINATION || it == NEW_INSPECTION_DESTINATION
                    }
                    actions.onConfirmCapture(
                        CaptureConfirmation(
                            token = prompt.token,
                            referenceId = reference.id,
                            inspectionId = inspectionId,
                            newInspectionTitle = newTitle.trim().takeIf { destination == NEW_INSPECTION_DESTINATION },
                            acknowledgeUncertainty = acknowledged,
                            savedParcelId = prompt.savedParcelId,
                        ),
                    )
                },
            ) { Text("Apri fotocamera") }
        },
        dismissButton = { TextButton(onClick = actions.onCancelCapture) { Text("Annulla") } },
    )
}

private const val ARCHIVE_DESTINATION = "archivio-mappali"
private const val NEW_INSPECTION_DESTINATION = "nuovo-sopralluogo"

@Composable
internal fun PendingCaptureBanner(state: SurveyState, actions: SurveyActions) {
    val locked = state.lockedReference ?: return
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(19.dp))
                Text(
                    "Riferimento bloccato · ${locked.parcel.municipality}, foglio ${locked.parcel.sheet}, part. ${locked.parcel.parcel}",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            if (!state.captureInProgress) {
                Row {
                    if (state.canFinalizeInterruptedCapture) {
                        TextButton(onClick = actions.onFinalizeInterruptedCapture) { Text("Completa salvataggio") }
                    }
                    TextButton(onClick = actions.onCancelInterruptedCapture) { Text("Annulla scatto") }
                }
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

@Composable
internal fun ReportOptionsDialog(
    target: ReportTarget,
    state: SurveyState,
    actions: SurveyActions,
    onDismiss: () -> Unit,
) {
    val initial = when (target) {
        is ReportTarget.Inspection -> state.inspections.firstOrNull { it.id == target.id }?.details
        is ReportTarget.InspectionParcel -> state.inspections.firstOrNull { it.id == target.inspectionId }?.details
        else -> null
    }
    var title by rememberSaveable { mutableStateOf("Relazione catastale") }
    var header by rememberSaveable { mutableStateOf("") }
    var studio by rememberSaveable { mutableStateOf("") }
    var surveyor by rememberSaveable { mutableStateOf("") }
    var identifier by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableStateOf((initial?.date ?: LocalDate.now()).toEpochDay()) }
    var enabledSections by rememberSaveable { mutableStateOf(ReportSection.entries.map { it.name }) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val date = LocalDate.ofEpochDay(day)
    val generate: (Boolean) -> Unit = { share ->
        actions.onCreateReport(
            target,
            ReportOptions(
                title = title.trim(),
                header = header.trim(),
                studio = studio.trim(),
                surveyor = surveyor.trim(),
                identifier = identifier.trim(),
                date = date,
                sections = ReportSection.entries.filter { it.name in enabledSections }.toSet(),
                share = share,
            ),
        )
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Relazione PDF") },
        text = {
            DialogColumn {
                initial?.title?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                EditorField(title, { title = it }, "Titolo", "report-title")
                EditorField(header, { header = it }, "Intestazione personalizzata", lines = 2)
                EditorField(studio, { studio = it }, "Studio o organizzazione")
                EditorField(surveyor, { surveyor = it }, "Rilevatore")
                EditorField(identifier, { identifier = it }, "ID sopralluogo o relazione")
                DateButton(date, "Data della relazione") { pickingDate = true }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = actions.onPickReportLogo, modifier = Modifier.weight(1f).testTag("report-logo")) {
                        Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.reportLogoName == null) "Scegli logo" else "Sostituisci logo")
                    }
                    if (state.reportLogoName != null) {
                        IconButton(onClick = actions.onClearReportLogo) { Icon(Icons.Outlined.DeleteOutline, "Rimuovi logo") }
                    }
                }
                state.reportLogoName?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                HorizontalDivider()
                Text("Contenuto", style = MaterialTheme.typography.titleMedium)
                ReportSection.entries.forEach { section ->
                    ToggleRow(section.label, section.name in enabledSections, { enabled ->
                        enabledSections = if (enabled) enabledSections + section.name else enabledSections - section.name
                    })
                }
                Text("I riferimenti catastali, le fonti e la numerazione delle pagine sono sempre inclusi.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() && !state.reportInProgress,
                onClick = { generate(true) },
                modifier = Modifier.testTag("report-share"),
            ) { Text("Condividi PDF") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Annulla") }
                TextButton(
                    enabled = title.isNotBlank() && !state.reportInProgress,
                    onClick = { generate(false) },
                    modifier = Modifier.testTag("report-save"),
                ) { Text("Salva PDF") }
            }
        },
    )
    if (pickingDate) {
        SurveyDatePicker(date, onDismiss = { pickingDate = false }, onChoose = {
            day = it.toEpochDay()
            pickingDate = false
        })
    }
}

@Composable
internal fun ChooseInspectionDialog(
    inspections: List<InspectionInfo>,
    onDismiss: () -> Unit,
    onChoose: (InspectionInfo) -> Unit,
    onCreate: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Aggiungi a sopralluogo") },
        text = {
            DialogColumn {
                if (inspections.isEmpty()) Text("Crea un sopralluogo per raggruppare mappali e fotografie.")
                inspections.forEach { inspection ->
                    Surface(
                        onClick = { onChoose(inspection) },
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(inspection.details.title, style = MaterialTheme.typography.titleSmall)
                            Text(dateLabel(inspection.details.date), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onCreate) { Text("Nuovo sopralluogo") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Chiudi") } },
    )
}

@Composable
internal fun DeleteConfirmation(
    title: String,
    description: String,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    confirmLabel: String = "Elimina",
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(description) },
        confirmButton = { TextButton(onClick = onDelete) { Text(confirmLabel, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}

@Composable
private fun OptionRow(
    label: String,
    selected: Boolean,
    supporting: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 45.dp).selectable(selected, onClick = onClick, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(start = 4.dp))
        Column(Modifier.weight(1f).padding(vertical = 5.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EditorField(
    value: String,
    change: (String) -> Unit,
    label: String,
    tag: String? = null,
    lines: Int = 1,
) {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        modifier = Modifier.fillMaxWidth().let { if (tag == null) it else it.testTag(tag) },
        label = { Text(label) },
        singleLine = lines == 1,
        minLines = lines,
        maxLines = if (lines == 1) 1 else 8,
    )
}

@Composable
private fun DateButton(date: LocalDate?, label: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Outlined.CalendarToday, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (date == null) label else "$label · ${dateLabel(date)}")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SurveyDatePicker(initial: LocalDate, onDismiss: () -> Unit, onChoose: (LocalDate) -> Unit) {
    val initialMillis = initial.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
    val state = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = {
                    state.selectedDateMillis?.let { onChoose(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()) }
                },
            ) { Text("Conferma") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    ) { DatePicker(state = state) }
}

@Composable
private fun DialogColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}
