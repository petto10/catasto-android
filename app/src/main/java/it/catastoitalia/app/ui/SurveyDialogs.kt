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
import it.catastoitalia.report.ReportPhotoLayout
import it.catastoitalia.survey.InspectionCategory
import it.catastoitalia.survey.defaultInspectionCategories
import it.catastoitalia.survey.generalInspectionCategory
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
internal fun InspectionEditor(
    initial: InspectionDraft,
    editing: Boolean,
    onDismiss: () -> Unit,
    onSave: (InspectionDraft) -> Unit,
    categories: List<InspectionCategory> = defaultInspectionCategories,
) {
    var title by rememberSaveable { mutableStateOf(initial.title) }
    var description by rememberSaveable { mutableStateOf(initial.description) }
    var day by rememberSaveable { mutableStateOf(initial.date.toEpochDay()) }
    var notes by rememberSaveable { mutableStateOf(initial.notes) }
    var interventions by rememberSaveable { mutableStateOf(initial.suggestedInterventions) }
    val initialCategory = initial.category ?: generalInspectionCategory.takeUnless { editing }
    var categoryId by rememberSaveable { mutableStateOf(initialCategory?.id) }
    var categoryName by rememberSaveable { mutableStateOf(initialCategory?.name) }
    val category = categoryId?.let { id -> categoryName?.let { name -> InspectionCategory(id, name) } }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val date = LocalDate.ofEpochDay(day)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (editing) "Modifica sopralluogo" else "Nuovo sopralluogo") },
        text = {
            DialogColumn {
                EditorField(title, { title = it }, "Titolo", "inspection-title")
                EditorField(description, { description = it }, "Descrizione", lines = 2)
                Text("Tipologia di sopralluogo", style = MaterialTheme.typography.titleSmall)
                InspectionCategoryPicker(category, categories, "Senza categoria", Modifier.testTag("inspection-category")) {
                    categoryId = it?.id
                    categoryName = it?.name
                }
                DateButton(date, "Data del sopralluogo") { pickingDate = true }
                EditorField(notes, { notes = it }, "Conclusioni e annotazioni", lines = 3)
                EditorField(interventions, { interventions = it }, "Interventi suggeriti", lines = 3)
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank(),
                modifier = Modifier.testTag("inspection-save"),
                onClick = { onSave(InspectionDraft(title.trim(), description.trim(), date, notes.trim(), category, interventions.trim())) },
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
    initialSince: Long?,
    initialInspectionFilters: InspectionArchiveFilters,
    inspectionOptions: InspectionArchiveOptions?,
    onDismiss: () -> Unit,
    onApply: (ParcelOrigin?, Long?, InspectionArchiveFilters) -> Unit,
) {
    var origin by rememberSaveable { mutableStateOf(initialOrigin) }
    var since by rememberSaveable { mutableStateOf(initialSince) }
    var through by rememberSaveable { mutableStateOf(initialInspectionFilters.throughDay) }
    var categoryId by rememberSaveable { mutableStateOf(initialInspectionFilters.categoryId) }
    var municipality by rememberSaveable { mutableStateOf(initialInspectionFilters.municipality) }
    var operator by rememberSaveable { mutableStateOf(initialInspectionFilters.operator) }
    var pickDate by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val first = since?.let(LocalDate::ofEpochDay)
    val last = through?.let(LocalDate::ofEpochDay)
    val invalidRange = inspectionOptions != null && first != null && last != null && last.isBefore(first)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filtri archivio") },
        text = {
            DialogColumn {
                if (inspectionOptions != null) {
                    ArchiveFilterChoice("Categoria", categoryId, "Tutte le categorie",
                        mapOf("" to "Senza categoria") + inspectionOptions.categories, "archive-category-filter") { categoryId = it }
                    ArchiveFilterChoice("Comune", municipality, "Tutti i comuni",
                        inspectionOptions.municipalities.associateWith { it }, "archive-municipality-filter") { municipality = it }
                    ArchiveFilterChoice("Operatore", operator, "Tutti gli operatori",
                        mapOf("" to "Senza operatore") + inspectionOptions.operators.associateWith { it }, "archive-operator-filter") { operator = it }
                }
                Text("Origine del riferimento", style = MaterialTheme.typography.titleSmall)
                Column(Modifier.selectableGroup()) {
                    OptionRow("Qualsiasi", origin == null) { origin = null }
                    ParcelOrigin.entries.forEach { option ->
                        OptionRow(option.label, origin == option) { origin = option }
                    }
                }
                DateButton(first, "A partire da") { pickDate = false }
                if (first != null) TextButton(onClick = { since = null }) { Text("Rimuovi data iniziale") }
                if (inspectionOptions != null) {
                    DateButton(last, "Fino al") { pickDate = true }
                    if (last != null) TextButton(onClick = { through = null }) { Text("Rimuovi data finale") }
                    if (invalidRange) {
                        Text("La data finale deve essere uguale o successiva a quella iniziale.", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !invalidRange,
                onClick = { onApply(origin, since, InspectionArchiveFilters(categoryId, municipality, operator, through)) },
                modifier = Modifier.testTag("archive-apply-filters"),
            ) { Text("Applica") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
    pickDate?.let { pickingLast ->
        val initialDate = if (pickingLast) last ?: first else first ?: last
        SurveyDatePicker(initialDate ?: LocalDate.now(), onDismiss = { pickDate = null }, onChoose = {
            if (pickingLast) through = it.toEpochDay() else since = it.toEpochDay()
            pickDate = null
        })
    }
}

@Composable
private fun ArchiveFilterChoice(
    label: String,
    selected: String?,
    anyLabel: String,
    options: Map<String, String>,
    tag: String,
    onSelect: (String?) -> Unit,
) {
    val itemLabel: (String?) -> String = { id -> id?.let { options[it] ?: it } ?: anyLabel }
    Text(label, style = MaterialTheme.typography.titleSmall)
    CatalogChoice(itemLabel(selected), listOf<String?>(null) + options.keys, itemLabel, Modifier.testTag(tag), onSelect)
}

@Composable
internal fun CaptureReferenceDialog(
    prompt: CapturePrompt,
    inspections: List<InspectionInfo>,
    actions: SurveyActions,
    location: LocationStatus = LocationStatus(),
    onSample: (GnssDuration) -> Unit = {},
    onFinish: () -> Unit = {},
    onMonitor: () -> Unit = {},
) {
    val safeSuggestion = prompt.references.firstOrNull {
        it.id == prompt.suggestedReferenceId && !it.requiresManualConfirmation
    }
    var referenceId by rememberSaveable(prompt.token) { mutableStateOf(safeSuggestion?.id) }
    var destination by rememberSaveable(prompt.token) { mutableStateOf(ARCHIVE_DESTINATION) }
    var newTitle by rememberSaveable(prompt.token) { mutableStateOf("") }
    val choice = prompt.references.firstOrNull { it.id == referenceId }
    val isPhoto = prompt.purpose == SurveySavePurpose.PHOTO
    val live = choice != null && (choice.usesLiveGps || isPhoto)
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
                if (isPhoto) Text("Prima di aprire la fotocamera l’app blocca il mappale e la posizione GPS dell’operatore, se disponibile.")
                if (choice == null && prompt.references.any { it.requiresManualConfirmation }) {
                    Text(
                        "Verifica e scegli manualmente il riferimento catastale da bloccare.",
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
                if (choice != null && !choice.usesLiveGps) {
                    val historical = choice.reference.fix
                    Text("Posizione del rilievo originario", style = MaterialTheme.typography.titleSmall)
                    if (historical == null) {
                        Text("Il rilievo archiviato è privo di coordinate GPS.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        SurveyGpsCoordinates(historical)
                        Text(timeLabel(historical.observedAtMillis), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (choice != null && live) {
                    SurveyGpsPreview(
                        observation = fresh,
                        cadastralId = choice.reference.parcel.id,
                        ageMillis = fresh?.let { now - it.elapsedMillis },
                        location = location,
                        preCapture = isPhoto,
                        expired = fresh == null && (observed != null || location.signal == GpsSignal.NO_RECENT_FIX),
                        onSample = onSample,
                        onFinish = onFinish,
                        onMonitor = onMonitor,
                    )
                    if (fresh != null) {
                        ToggleRow(
                            label = if (isPhoto) "Non usare questa posizione GPS" else "Salva senza GPS",
                            checked = discardFix,
                            onCheckedChange = { discardFix = it },
                            modifier = Modifier.testTag("survey-without-gps"),
                        )
                    }
                }
                if (choice != null && requiresConfirmation) {
                    ToggleRow(
                        label = if (withoutGps) "Confermo senza GPS"
                        else "Confermo manualmente questo mappale",
                        checked = acknowledged,
                        onCheckedChange = { acknowledged = it },
                        supporting = when {
                            withoutGps && isPhoto -> "La posizione GPS dell’operatore prima dello scatto resterà assente."
                            withoutGps -> "Il mappale verrà salvato senza coordinate GPS del rilievo."
                            gpsUncertainty -> "La rilevazione GPS resta incerta rispetto al mappale scelto."
                            else -> "Conferma il riferimento catastale selezionato."
                        },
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
    preCapture: Boolean,
    expired: Boolean,
    onSample: (GnssDuration) -> Unit,
    onFinish: () -> Unit,
    onMonitor: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag("survey-gps-reading"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(if (preCapture) "Posizione GPS dell’operatore prima dello scatto" else "Posizione GPS dell’operatore",
            style = MaterialTheme.typography.titleSmall)
        if (observation == null) {
            val warning = if (expired) "La rilevazione GPS è scaduta. Avvia una nuova acquisizione."
            else location.message ?: location.signal?.description() ?: "Nessuna rilevazione GPS recente."
            Text(warning, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        } else {
            val reading = observation.readingFor(cadastralId)
            SurveyGpsCoordinates(reading)
            Text("Fonte · provider satellitare Android", style = MaterialTheme.typography.bodySmall)
            Text("Età della rilevazione ${ageMillis?.div(1_000) ?: 0} s", style = MaterialTheme.typography.bodySmall)
            Text(observation.quality.description(), style = MaterialTheme.typography.bodySmall)
            reading.boundaryDistanceMetres?.let {
                Text("Distanza stimata dal confine ${metric(it)} m", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                when (reading.certainty) {
                    PositionCertainty.RELIABLE -> "Compatibile con il mappale scelto"
                    PositionCertainty.BORDER -> "Lettura vicina a un confine catastale"
                    PositionCertainty.CAUTION_GENERIC -> "Compatibilità catastale da verificare"
                    PositionCertainty.AMBIGUOUS -> "Compatibilità con il mappale incerta"
                    null -> "Compatibilità con il mappale non valutata"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (observation.requiresAcknowledgement(cadastralId)) {
                Text("La posizione GPS può essere imprecisa o incompatibile con il mappale scelto.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        }
        GnssAcquisitionControls(location, onSample, onFinish, onMonitor)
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
            state.lockedOperatorFix?.let {
                Text("GPS operatore bloccato prima dello scatto", style = MaterialTheme.typography.bodySmall)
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
    var format by rememberSaveable { mutableStateOf(ReportFormat.PDF) }
    var photoLayout by rememberSaveable { mutableStateOf(ReportPhotoLayout.ONE_PER_ROW) }
    val pickLogo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            customLogoUri = uri.toString()
            useDefaultLogo = false
        }
    }
    val logo = customLogoUri?.let { ReportLogo.Custom(it) } ?: if (useDefaultLogo) ReportLogo.Default else ReportLogo.Omit
    val date = LocalDate.ofEpochDay(day)
    val generate: (Boolean) -> Unit = { share ->
        actions.onCreateReport(target, draft.options(date, identifier, share, logo).copy(format = format, photoLayout = photoLayout))
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Relazione ${format.label}") },
        text = {
            DialogColumn {
                initial?.title?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(ReportFormat.PDF, ReportFormat.DOCX).forEach { item ->
                        FilterChip(
                            selected = format == item,
                            onClick = { format = item },
                            label = { Text(item.label) },
                            modifier = Modifier.testTag("report-format-${item.name.lowercase()}"),
                        )
                    }
                }
                Text("Le modifiche valgono per questa relazione.", style = MaterialTheme.typography.bodySmall)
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
                    removeLabel = "Ometti logo per questa relazione",
                )
                if (!useDefaultLogo && state.reportLogo != null) {
                    TextButton(onClick = {
                        customLogoUri = null
                        useDefaultLogo = true
                    }) { Text("Usa logo predefinito") }
                }
                HorizontalDivider()
                ReportSectionToggles(draft, { draft = it })
                if (ReportSection.PHOTOS in draft.sections) {
                    Text("Impaginazione fotografie", style = MaterialTheme.typography.titleSmall)
                    Column(Modifier.selectableGroup()) {
                        ReportPhotoLayout.entries.forEach { layout ->
                            val label = when (layout) {
                                ReportPhotoLayout.ONE_PER_ROW -> "Una foto per riga"
                                ReportPhotoLayout.TWO_PER_ROW -> "Due foto per riga"
                                ReportPhotoLayout.FULL_PAGE -> "Una foto per pagina"
                            }
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .testTag("report-photo-layout-${layout.name.lowercase()}")
                                    .selectable(photoLayout == layout, role = Role.RadioButton, onClick = { photoLayout = layout }),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RadioButton(selected = photoLayout == layout, onClick = null)
                                Text(label)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = draft.title.isNotBlank() && !state.reportInProgress,
                onClick = { generate(true) },
                modifier = Modifier.testTag("report-share"),
            ) { Text("Condividi ${format.label}") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Annulla") }
                TextButton(
                    enabled = draft.title.isNotBlank() && !state.reportInProgress,
                    onClick = { generate(false) },
                    modifier = Modifier.testTag("report-save"),
                ) { Text("Salva ${format.label}") }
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
internal fun DateButton(date: LocalDate?, label: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Outlined.CalendarToday, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (date == null) label else "$label · ${dateLabel(date)}")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SurveyDatePicker(initial: LocalDate, onDismiss: () -> Unit, onChoose: (LocalDate) -> Unit) {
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
internal fun DialogColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}
