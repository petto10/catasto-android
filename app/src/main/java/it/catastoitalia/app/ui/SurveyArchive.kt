package it.catastoitalia.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
internal fun SurveyArchive(
    state: SurveyState,
    actions: SurveyActions,
    onAddParcelToInspection: (String) -> Unit,
    onReport: (ReportTarget) -> Unit,
    readOnly: Boolean = false,
) {
    var inspections by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var origin by rememberSaveable { mutableStateOf<ParcelOrigin?>(null) }
    var since by rememberSaveable { mutableStateOf<Long?>(null) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var selectedParcelId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedInspectionId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingInspection by remember { mutableStateOf(false) }
    val selectedParcel = state.savedParcels.firstOrNull { it.id == selectedParcelId }
    val selectedInspection = state.inspections.firstOrNull { it.id == selectedInspectionId }

    BackHandler(selectedParcel != null || selectedInspection != null) {
        selectedParcelId = null
        selectedInspectionId = null
    }

    when {
        selectedParcel != null -> SavedParcelDetail(
            selectedParcel,
            actions,
            onBack = { selectedParcelId = null },
            onReport = { onReport(ReportTarget.SavedParcel(selectedParcel.id)) },
            readOnly = readOnly,
        )
        selectedInspection != null -> InspectionDetail(
            selectedInspection,
            actions,
            onBack = { selectedInspectionId = null },
            onEdit = { editingInspection = true },
            onAddParcel = { onAddParcelToInspection(selectedInspection.id) },
            onReport = onReport,
            readOnly = readOnly,
        )
        else -> {
            val words = remember(query) { query.trim().split(Regex("\\s+")).filter { it.isNotBlank() } }
            val sinceDay = since
            val parcelOrigin = origin
            val savedParcels = remember(state.savedParcels, words, parcelOrigin, sinceDay) {
                state.savedParcels.filter { saved ->
                    val reference = saved.reference
                    reference.matches(parcelOrigin, sinceDay) &&
                        listOf(saved.title, saved.notes, reference.keywords()).matches(words)
                }
            }
            val filteredInspections = remember(state.inspections, words, parcelOrigin, sinceDay) {
                state.inspections.filter { inspection ->
                    (sinceDay == null || inspection.details.date.toEpochDay() >= sinceDay) &&
                        (parcelOrigin == null || inspection.parcels.any { it.reference.origin == parcelOrigin }) &&
                        listOf(inspection.details.title, inspection.details.description, inspection.details.notes, dateLabel(inspection.details.date))
                            .plus(inspection.parcels.map { it.reference.keywords() }).matches(words)
                }
            }
            PageList {
                item {
                    PageHeader("Archivio", "Mappali salvati e sopralluoghi sul dispositivo.")
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !inspections,
                            onClick = { inspections = false },
                            label = { Text("Mappali") },
                            modifier = Modifier.testTag("archive-parcels"),
                        )
                        FilterChip(
                            selected = inspections,
                            onClick = { inspections = true },
                            label = { Text("Sopralluoghi") },
                            modifier = Modifier.testTag("archive-inspections"),
                        )
                    }
                }
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth().testTag("archive-search"),
                        label = { Text(if (inspections) "Cerca sopralluoghi" else "Cerca mappali salvati") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotBlank()) {
                                IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Cancella ricerca") }
                            }
                        },
                    )
                }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { showFilters = true }) {
                            Icon(Icons.Outlined.FilterList, contentDescription = null, modifier = Modifier.size(19.dp))
                            Spacer(Modifier.width(6.dp))
                            val active = listOf(origin, since).count { it != null }
                            Text(if (active > 0) "Filtri ($active)" else "Filtri")
                        }
                        Spacer(Modifier.weight(1f))
                        if (inspections && !readOnly) {
                            FilledTonalButton(
                                onClick = { editingInspection = true },
                                modifier = Modifier.testTag("inspection-new"),
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(19.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Nuovo")
                            }
                        }
                    }
                }
                if (inspections) {
                    items(filteredInspections, key = { it.id }) { inspection ->
                        ArchiveItem(
                            Icons.Outlined.FolderOpen,
                            inspection.details.title,
                            dateLabel(inspection.details.date) +
                                " · ${inspection.parcels.size} mappali · ${inspection.photos.size} foto",
                            inspection.details.description,
                            onOpen = { selectedInspectionId = inspection.id },
                        )
                    }
                    if (filteredInspections.isEmpty()) {
                        item {
                            if (state.inspections.isEmpty()) {
                                EmptyPanel(Icons.Outlined.FolderOpen, "Nessun sopralluogo",
                                    if (readOnly) "L’archivio dei sopralluoghi è vuoto." else "Crea un sopralluogo per raggruppare mappali, foto e annotazioni.")
                            } else {
                                EmptyPanel(Icons.Outlined.SearchOff, "Nessuna corrispondenza", "Prova altri termini o modifica i filtri.")
                            }
                        }
                    }
                } else {
                    items(savedParcels, key = { it.id }) { saved ->
                        ArchiveItem(
                            Icons.Outlined.GridOn,
                            saved.title,
                            "${parcelSummary(saved.reference.parcel)} · part. ${saved.reference.parcel.parcel}",
                            "${saved.reference.origin.label} · ${timeLabel(saved.reference.recordedAtMillis)}",
                            onOpen = { selectedParcelId = saved.id },
                        )
                    }
                    if (savedParcels.isEmpty()) {
                        item {
                            if (state.savedParcels.isEmpty()) {
                                EmptyPanel(Icons.Outlined.GridOn, "Nessun mappale salvato",
                                    if (readOnly) "L’archivio dei mappali è vuoto." else "Apri un mappale sulla mappa e salvalo nell’archivio.")
                            } else {
                                EmptyPanel(Icons.Outlined.SearchOff, "Nessuna corrispondenza", "Prova altri termini o modifica i filtri.")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFilters) {
        ArchiveFilterDialog(origin, since?.let(LocalDate::ofEpochDay), onDismiss = { showFilters = false }) { selectedOrigin, selectedSince ->
            origin = selectedOrigin
            since = selectedSince?.toEpochDay()
            showFilters = false
        }
    }

    if (editingInspection && !readOnly) {
        InspectionEditor(
            initial = selectedInspection?.details ?: InspectionDraft(),
            editing = selectedInspection != null,
            onDismiss = { editingInspection = false },
            onSave = {
                actions.onSaveInspection(selectedInspection?.id, it)
                editingInspection = false
            },
        )
    }
}

@Composable
private fun ArchiveItem(icon: ImageVector, title: String, subtitle: String, detail: String, onOpen: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        onClick = onOpen,
        shape = RoundedCornerShape(17.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Row(
            Modifier.padding(12.dp).heightIn(min = 45.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Icon(icon, contentDescription = null, modifier = Modifier.padding(10.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Outlined.ChevronRight, contentDescription = null)
        }
    }
}

private fun List<String>.matches(words: List<String>) = words.all { word -> any { it.contains(word, ignoreCase = true) } }

private fun RecordedParcel.matches(originFilter: ParcelOrigin?, since: Long?): Boolean =
    (originFilter == null || origin == originFilter) &&
        (since == null || Instant.ofEpochMilli(recordedAtMillis).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay() >= since)

private fun RecordedParcel.keywords() = listOfNotNull(
    parcelSummary(parcel), parcel.parcel, parcel.cadastralCode, parcel.reference, mapVersion, timeLabel(recordedAtMillis),
).joinToString(" ")

internal val ParcelOrigin.label: String get() = when (this) {
    ParcelOrigin.MANUAL -> "Selezione manuale"
    ParcelOrigin.GPS -> "Rilevamento GPS"
}

private val dateFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.ITALY)
private val dateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    .withLocale(Locale.ITALY).withZone(ZoneId.systemDefault())

internal fun dateLabel(date: LocalDate): String = dateFormatter.format(date)
internal fun timeLabel(epochMillis: Long): String = dateTimeFormatter.format(Instant.ofEpochMilli(epochMillis))

@Composable
internal fun ReferenceDetails(reference: RecordedParcel) {
    val parcel = reference.parcel
    Text("Particella ${parcel.parcel} · ${parcelSummary(parcel)}", style = MaterialTheme.typography.titleMedium)
    parcel.reference?.takeIf { it.isNotBlank() }?.let { Text("Riferimento $it") }
    Text(reference.origin.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    Text("Registrato il ${timeLabel(reference.recordedAtMillis)}", style = MaterialTheme.typography.bodySmall)
    Text("Versione cartografica ${reference.mapVersion}", style = MaterialTheme.typography.bodySmall)
    val mapLat = parcel.latitude
    val mapLon = parcel.longitude
    if (mapLat != null && mapLon != null) {
        Text("Coordinate del mappale (WGS 84) ${metric(mapLat, 6)}, ${metric(mapLon, 6)}")
    }
    parcel.areaSquareMetres?.let { Text("Superficie geometrica ${metric(it)} m²", style = MaterialTheme.typography.bodySmall) }
    parcel.perimeterMetres?.let { Text("Perimetro ${metric(it)} m", style = MaterialTheme.typography.bodySmall) }
    reference.fix?.let { FixDetails("GPS della selezione", it) }
}

@Composable
internal fun FixDetails(label: String, fix: RecordedFix) {
    Text("$label (WGS 84)", style = MaterialTheme.typography.titleSmall)
    val accuracy = fix.accuracyMetres?.let { "± ${metric(it)} m" } ?: "precisione non disponibile"
    Text("${metric(fix.latitude, 6)}, ${metric(fix.longitude, 6)} · $accuracy")
    fix.boundaryDistanceMetres?.let { Text("Distanza dal confine ${metric(it)} m", style = MaterialTheme.typography.bodySmall) }
    Text(timeLabel(fix.observedAtMillis), style = MaterialTheme.typography.bodySmall)
    if (fix.certainty != null && fix.certainty != PositionCertainty.RELIABLE) {
        Text(
            "Associazione catastale incerta al momento della rilevazione.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}
