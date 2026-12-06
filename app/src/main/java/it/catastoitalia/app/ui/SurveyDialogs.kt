package it.catastoitalia.app.ui

import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import it.catastoitalia.app.freshAt
import it.catastoitalia.app.readingFor
import it.catastoitalia.app.requiresAcknowledgement
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.delay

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
    location: LocationStatus = LocationStatus(),
    onSample: () -> Unit = {},
) {
    val safeSuggestion = prompt.references.firstOrNull {
        it.id == prompt.suggestedReferenceId && !it.requiresManualConfirmation
    }
    var referenceId by rememberSaveable(prompt.token) { mutableStateOf(safeSuggestion?.id) }
    var destination by rememberSaveable(prompt.token) { mutableStateOf(ARCHIVE_DESTINATION) }
    var newTitle by rememberSaveable(prompt.token) { mutableStateOf("") }
    val choice = prompt.references.firstOrNull { it.id == referenceId }
    val isPhoto = prompt.purpose == SurveySavePurpose.PHOTO
    val live = choice?.usesLiveGps == true
    val observed = location.surveyObservation.takeIf { live }
    val now by produceState(SystemClock.elapsedRealtime(), observed?.elapsedMillis) {
        value = SystemClock.elapsedRealtime()
        while (observed?.freshAt(value) == true) {
            delay(250)
            value = SystemClock.elapsedRealtime()
        }
    }
    val fresh = observed?.takeIf { it.freshAt(now) }
    var discardFix by rememberSaveable(prompt.token, referenceId) { mutableStateOf(false) }
    val withoutGps = live && (fresh == null || discardFix)
    val gpsUncertainty = choice?.let { fresh?.requiresAcknowledgement(it.reference.parcel.id) } == true
    val requiresConfirmation = choice?.requiresManualConfirmation == true || withoutGps || gpsUncertainty
    var acknowledged by rememberSaveable(prompt.token, referenceId, withoutGps, requiresConfirmation) { mutableStateOf(false) }
    val canConfirm = choice != null && (!requiresConfirmation || acknowledged) &&
        (!live || location.resampleProgress == null || withoutGps) &&
        (destination != NEW_INSPECTION_DESTINATION || newTitle.isNotBlank())

    AlertDialog(
        onDismissRequest = actions.onCancelCapture,
        title = { Text(when (prompt.purpose) {
            SurveySavePurpose.PHOTO -> "Conferma riferimento prima dello scatto"
            SurveySavePurpose.ARCHIVE -> "Conferma salvataggio mappale"
            SurveySavePurpose.INSPECTION -> "Aggiungi mappale al sopralluogo"
        }) },
        text = {
            DialogColumn {
                if (isPhoto) Text("Il riferimento catastale e la posizione del rilievo vengono bloccati prima della foto.")
                if (choice == null && prompt.references.any { it.requiresManualConfirmation }) {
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
                        val details = buildList {
                            parcel.section?.takeIf { it.isNotBlank() }?.let { add("sez. $it") }
                            add("foglio ${parcel.sheet}")
                            parcel.attachment?.takeIf { it.isNotBlank() }?.let { add("all. $it") }
                            parcel.development?.takeIf { it.isNotBlank() }?.let { add("svil. $it") }
                            add(option.reference.origin.label)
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
                if (choice != null && live) {
                    SurveyGpsPreview(
                        observation = fresh,
                        cadastralId = choice.reference.parcel.id,
                        ageMillis = fresh?.let { now - it.elapsedMillis },
                        location = location,
                        onSample = onSample,
                    )
                    if (fresh != null) {
                        ToggleRow(
                            label = "Salva senza GPS",
                            checked = discardFix,
                            onCheckedChange = { discardFix = it },
                            modifier = Modifier.testTag("survey-without-gps"),
                        )
                    }
                } else if (choice != null) {
                    val historical = choice.reference.fix
                    if (historical == null) {
                        Text("Il riferimento archiviato è privo di posizione GPS.", color = MaterialTheme.colorScheme.error)
                    } else {
                        Text("Posizione GPS del rilievo archiviato", style = MaterialTheme.typography.titleSmall)
                        SurveyGpsCoordinates(historical)
                        Text(timeLabel(historical.observedAtMillis), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (choice != null && requiresConfirmation) {
                    ToggleRow(
                        label = if (withoutGps || !live && choice.reference.fix == null) "Confermo senza GPS"
                        else "Confermo manualmente questo mappale",
                        checked = acknowledged,
                        onCheckedChange = { acknowledged = it },
                        supporting = if (withoutGps || !live && choice.reference.fix == null) "Il rilievo resterà privo di coordinate GPS."
                        else "La rilevazione GPS resta incerta.",
                        modifier = Modifier.testTag("capture-acknowledge"),
                    )
                }
                if (isPhoto && prompt.inspectionId == null && prompt.savedParcelId == null) {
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
                enabled = canConfirm,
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
                            observation = fresh.takeUnless { withoutGps },
                            withoutGps = withoutGps,
                        ),
                    )
                },
            ) { Text(when (prompt.purpose) {
                SurveySavePurpose.PHOTO -> "Apri fotocamera"
                SurveySavePurpose.ARCHIVE -> "Salva mappale"
                SurveySavePurpose.INSPECTION -> "Aggiungi mappale"
            }) }
        },
        dismissButton = { TextButton(onClick = actions.onCancelCapture) { Text("Annulla") } },
    )
}

@Composable
private fun SurveyGpsPreview(
    observation: SurveyGpsObservation?,
    cadastralId: String,
    ageMillis: Long?,
    location: LocationStatus,
    onSample: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag("survey-gps-reading"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Posizione GPS dell’operatore", style = MaterialTheme.typography.titleSmall)
        if (observation == null) {
            Text(location.message ?: location.signal?.description() ?: "Nessuna rilevazione GPS recente.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        } else {
            SurveyGpsCoordinates(observation.readingFor(cadastralId))
            Text("Età della rilevazione ${ageMillis?.div(1_000) ?: 0} s", style = MaterialTheme.typography.bodySmall)
            Text(observation.quality.description(), style = MaterialTheme.typography.bodySmall)
            if (observation.requiresAcknowledgement(cadastralId)) {
                Text("La posizione GPS può essere imprecisa o incompatibile con il mappale scelto.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        }
        val progress = location.resampleProgress
        if (progress != null) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Text("Acquisizione in corso · ${(progress * 20).toInt()} di 20 s", style = MaterialTheme.typography.bodySmall)
        }
        location.resampleResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        location.resampleAccuracyMetres?.let { Text("Precisione raggiunta ± ${metric(it)} m", style = MaterialTheme.typography.bodySmall) }
        TextButton(onClick = onSample, enabled = progress == null, modifier = Modifier.testTag("survey-gps-refresh")) {
            Text("Acquisisci per 20 secondi")
        }
    }
}

@Composable
private fun SurveyGpsCoordinates(fix: RecordedFix) {
    Text("Latitudine ${metric(fix.latitude, 6)} · Longitudine ${metric(fix.longitude, 6)}",
        style = MaterialTheme.typography.bodyMedium)
    Text(fix.accuracyMetres?.let { "Precisione stimata ± ${metric(it)} m" } ?: "Precisione non disponibile",
        style = MaterialTheme.typography.bodySmall)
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
    var draft by rememberSaveable(stateSaver = ReportDefaultsSaver) { mutableStateOf(state.reportDefaults) }
    var identifier by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableStateOf((initial?.date ?: LocalDate.now()).toEpochDay()) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var useDefaultLogo by rememberSaveable { mutableStateOf(true) }
    var customLogoUri by rememberSaveable { mutableStateOf<String?>(null) }
    val pickLogo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            customLogoUri = uri.toString()
            useDefaultLogo = false
        }
    }
    val logo = customLogoUri?.let { ReportLogo.Custom(it) } ?: if (useDefaultLogo) ReportLogo.Default else ReportLogo.Omit
    val date = LocalDate.ofEpochDay(day)
    val generate: (Boolean) -> Unit = { share ->
        actions.onCreateReport(target, draft.options(date, identifier, share, logo))
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Relazione PDF") },
        text = {
            DialogColumn {
                initial?.title?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                Text("Le modifiche valgono per questo PDF.", style = MaterialTheme.typography.bodySmall)
                ReportFields(draft, { draft = it }, "report")
                EditorField(identifier, { identifier = it }, "ID sopralluogo o relazione")
                DateButton(date, "Data della relazione") { pickingDate = true }

                ReportLogoControls(
                    asset = customLogoUri?.let { ReportLogoInfo(it) } ?: state.reportLogo.takeIf { useDefaultLogo },
                    onPick = { pickLogo.launch(arrayOf("image/*")) },
                    onRemove = {
                        customLogoUri = null
                        useDefaultLogo = false
                    },
                    tag = "report-logo",
                    removeLabel = "Ometti logo per questo PDF",
                )
                if (!useDefaultLogo && state.reportLogo != null) {
                    TextButton(onClick = {
                        customLogoUri = null
                        useDefaultLogo = true
                    }) { Text("Usa logo predefinito") }
                }
                HorizontalDivider()
                ReportSectionToggles(draft, { draft = it })
            }
        },
        confirmButton = {
            TextButton(
                enabled = draft.title.isNotBlank() && !state.reportInProgress,
                onClick = { generate(true) },
                modifier = Modifier.testTag("report-share"),
            ) { Text("Condividi PDF") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Annulla") }
                TextButton(
                    enabled = draft.title.isNotBlank() && !state.reportInProgress,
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
