package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.NumberFormat
import java.util.Locale

internal const val BORDER_WARNING =
    "Sei vicino a un confine catastale. Rimani fermo per migliorare la rilevazione GPS."

internal fun metric(value: Double, maximumDigits: Int = 1): String =
    NumberFormat.getNumberInstance(Locale.ITALY).apply { maximumFractionDigits = maximumDigits }.format(value)

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "${metric(bytes / 1e9, 2)} GB"
    bytes >= 1_000_000 -> "${metric(bytes / 1e6, 1)} MB"
    bytes >= 1_000 -> "${metric(bytes / 1e3, 0)} kB"
    else -> "$bytes B"
}

private val BaseMap.title: String get() = when (this) {
    BaseMap.ROAD -> "Stradale"
    BaseMap.SATELLITE -> "Ortofoto AGEA"
    BaseMap.CADASTRE -> "Solo catasto"
}

private val BaseMap.icon: ImageVector get() = when (this) {
    BaseMap.ROAD -> Icons.Outlined.Map
    BaseMap.SATELLITE -> Icons.Outlined.Satellite
    BaseMap.CADASTRE -> Icons.Outlined.GridOn
}

@Composable
internal fun LayersContent(state: ScreenState, actions: ScreenActions, onRoadDownload: () -> Unit) {
    val preferences = state.mapPreferences
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Livelli cartografici", style = MaterialTheme.typography.headlineMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BaseMap.entries.forEach { baseMap ->
                val selected = preferences.baseMap == baseMap
                Surface(
                    modifier = Modifier.weight(1f).selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { actions.onMapPreferences(preferences.copy(baseMap = baseMap)) },
                    ),
                    shape = RoundedCornerShape(16.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(
                        Modifier.padding(horizontal = 8.dp, vertical = 13.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(baseMap.icon, contentDescription = null)
                        Text(baseMap.title, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        if (preferences.baseMap == BaseMap.SATELLITE) {
            Text(
                if (preferences.onlineBasemaps) "Riprese aeree 2024 disponibili online, anche in Lombardia. Fuori copertura la base è neutra. Per vedere le strade, scegli Stradale."
                else "Attiva le mappe di base online nelle impostazioni per vedere le ortofoto.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ToggleRow("Confini delle particelle", preferences.showParcels, {
            actions.onMapPreferences(preferences.copy(showParcels = it))
        })
        ToggleRow("Numeri delle particelle", preferences.showLabels, {
            actions.onMapPreferences(preferences.copy(showLabels = it))
        })
        ToggleRow("Confini dei fogli", preferences.showSheets, {
            actions.onMapPreferences(preferences.copy(showSheets = it))
        })
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Opacità catastale", style = MaterialTheme.typography.titleSmall)
                Text("${(preferences.opacity * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
            }
            Slider(
                value = preferences.opacity.coerceIn(0f, 1f),
                onValueChange = { actions.onMapPreferences(preferences.copy(opacity = it)) },
            )
        }
        if (preferences.baseMap == BaseMap.SATELLITE) {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Opacità ortofoto", style = MaterialTheme.typography.titleSmall)
                    Text("${(preferences.orthoOpacity * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                }
                Slider(
                    value = preferences.orthoOpacity,
                    onValueChange = { actions.onMapPreferences(preferences.copy(orthoOpacity = it)) },
                    enabled = preferences.onlineBasemaps,
                    modifier = Modifier.testTag("ortho-opacity"),
                )
            }
        }
        HorizontalDivider()
        ToggleRow("Segui la bussola", preferences.headingUp, {
            actions.onMapPreferences(preferences.copy(headingUp = it))
        })
        TextButton(onClick = onRoadDownload, enabled = state.roadMapDownloadProgress == null) {
            Icon(Icons.Outlined.CloudDownload, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Scarica strade attorno al centro")
        }
        state.roadMapDownloadProgress?.let { progress ->
            LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ParcelCard(
    parcel: ParcelInfo,
    favorite: Boolean,
    choices: List<ParcelInfo>,
    actions: ScreenActions,
    origin: ParcelOrigin,
    captureEnabled: Boolean,
    onAddToInspection: () -> Unit,
    onReport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showExport by rememberSaveable(parcel.id) { mutableStateOf(false) }
    Column(
        modifier.padding(start = 16.dp, end = 12.dp, top = 7.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 4.dp)) {
                Text("Particella ${parcel.parcel}", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = parcelSummary(parcel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(origin.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = { actions.onToggleFavorite(parcel) }) {
                Icon(
                    if (favorite) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                    contentDescription = if (favorite) "Rimuovi dai preferiti" else "Salva nei preferiti",
                )
            }
            IconButton(onClick = actions.onCloseParcel) { Icon(Icons.Outlined.Close, "Chiudi scheda particella") }
        }
        Button(
            onClick = { actions.survey.onPrepareCapture(CaptureStart(parcel, origin)) },
            enabled = captureEnabled,
            modifier = Modifier.fillMaxWidth().testTag("parcel-photo"),
        ) {
            Icon(Icons.Outlined.CameraAlt, contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text("Salva mappale con foto")
        }
        if (choices.size > 1) {
            var showChoices by rememberSaveable(parcel.id) { mutableStateOf(false) }
            TextButton(onClick = { showChoices = true }) { Text("Mostra i ${choices.size} mappali al tocco") }
            if (showChoices) {
                AlertDialog(
                    onDismissRequest = { showChoices = false },
                    title = { Text("Mappali nel punto selezionato") },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            choices.forEach { choice ->
                                ParcelListRow(choice, onClick = {
                                    showChoices = false
                                    actions.onSelectParcel(choice)
                                })
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showChoices = false }) { Text("Chiudi") } },
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricPanel(parcel.areaSquareMetres?.let { "${metric(it)} m²" } ?: "—", "Superficie geometrica", Modifier.weight(1f))
            MetricPanel(parcel.perimeterMetres?.let { "${metric(it)} m" } ?: "—", "Perimetro", Modifier.weight(1f))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
                onClick = { actions.survey.onArchiveParcel(parcel, origin) },
                modifier = Modifier.testTag("parcel-archive"),
            ) { Text("Salva in archivio") }
            TextButton(
                onClick = onAddToInspection,
                modifier = Modifier.testTag("parcel-add-inspection"),
            ) { Text("Aggiungi a sopralluogo") }
            TextButton(onClick = onReport, modifier = Modifier.testTag("parcel-report")) {
                Icon(Icons.Outlined.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Genera PDF")
            }
        }
        Text("Gli open data cartografici non riportano la superficie catastale censuaria.", style = MaterialTheme.typography.bodySmall)
        val latitude = parcel.latitude
        val longitude = parcel.longitude
        if (latitude != null && longitude != null) {
            Text(
                "${metric(latitude, 6)}° N   ${metric(longitude, 6)}° E",
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
            )
        }
        parcel.reference?.takeIf { it.isNotBlank() }?.let {
            Text("Riferimento $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (parcel.invalidGeometry) {
            Text("Geometria sorgente topologicamente invalida. Le misure richiedono verifica.", color = MaterialTheme.colorScheme.error)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { actions.onNavigate(parcel) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Outlined.NearMe, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Naviga", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = { showExport = true }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Condividi", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (showExport) {
        AlertDialog(
            onDismissRequest = { showExport = false },
            title = { Text("Condividi particella") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextButton(onClick = {
                        showExport = false
                        actions.onShareCoordinates(parcel)
                    }) { Text("Coordinate geografiche") }
                    ExportFormat.entries.forEach { format ->
                        TextButton(onClick = {
                            showExport = false
                            actions.onExport(parcel, format)
                        }) { Text(if (format == ExportFormat.GEOJSON) "GeoJSON" else format.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showExport = false }) { Text("Chiudi") } },
        )
    }
}

internal fun parcelSummary(parcel: ParcelInfo): String = buildList {
    add(parcel.municipality)
    parcel.section?.takeIf { it.isNotBlank() }?.let { add("sez. $it") }
    add("foglio ${parcel.sheet}")
    parcel.attachment?.takeIf { it.isNotBlank() }?.let { add("all. $it") }
    parcel.development?.takeIf { it.isNotBlank() }?.let { add("svil. $it") }
}.joinToString(" · ")

@Composable
private fun MetricPanel(value: String, label: String, modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(9.dp)) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun MeasurementCard(reading: MeasurementReading, actions: ScreenActions) {
    Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (reading.mode == MeasureMode.AREA) "Misura superficie" else "Misura distanza",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = actions.onUndoMeasure, enabled = reading.points > 0) {
                Icon(Icons.Outlined.Undo, "Rimuovi ultimo punto")
            }
            IconButton(onClick = actions.onClearMeasure, enabled = reading.points > 0) {
                Icon(Icons.Outlined.DeleteOutline, "Azzera misurazione")
            }
            IconButton(onClick = { actions.onMeasure(MeasureMode.NONE) }) { Icon(Icons.Outlined.Close, "Termina misurazione") }
        }
        val value = when (reading.mode) {
            MeasureMode.AREA -> reading.areaSquareMetres?.let { "${metric(it)} m²" }
            MeasureMode.DISTANCE -> reading.distanceMetres?.let { "${metric(it)} m" }
            MeasureMode.NONE -> null
        }
        Text(
            text = value ?: "Tocca la mappa per aggiungere i punti.",
            style = if (value == null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleLarge,
        )
        Text(
            "${reading.points} punti · stima geometrica",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private fun LocationStatus.isNearBorder(): Boolean =
    nearBoundary || certainty == PositionCertainty.BORDER

private fun LocationStatus.label(): String = when (certainty) {
    PositionCertainty.RELIABLE -> "Posizione affidabile"
    PositionCertainty.BORDER -> "Vicino al confine"
    PositionCertainty.CAUTION_GENERIC -> "Verifica necessaria"
    PositionCertainty.AMBIGUOUS -> "Particella non univoca"
    null -> if (active) "Posizione GPS" else "GPS"
}

@Composable
private fun LocationStatus.dotColor(): Color = when (certainty) {
    PositionCertainty.RELIABLE -> Color(0xFF359763)
    PositionCertainty.BORDER, PositionCertainty.CAUTION_GENERIC -> Color(0xFFD59A16)
    PositionCertainty.AMBIGUOUS -> MaterialTheme.colorScheme.error
    null -> Color(0xFF438CDC)
}

internal fun GpsSignal.description(): String = when (this) {
    GpsSignal.SEARCHING -> "Ricerca del segnale GPS…"
    GpsSignal.GOOD -> "Qualità GPS buona"
    GpsSignal.LIMITED -> "Qualità GPS limitata"
    GpsSignal.WEAK -> "Segnale GPS debole. La posizione può oscillare."
    GpsSignal.INSUFFICIENT -> "Precisione GPS insufficiente per individuare una particella."
    GpsSignal.UNSTABLE -> "Posizione GPS instabile. Attendi una nuova rilevazione."
    GpsSignal.NO_RECENT_FIX -> "Segnale GPS assente o non recente."
    GpsSignal.PRECISE_PERMISSION_REQUIRED -> "Abilita la posizione precisa per identificare la particella."
    GpsSignal.UNAVAILABLE -> "GPS non disponibile."
}

@Composable
internal fun LocationSummary(location: LocationStatus, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("gps-summary"),
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 3.dp,
    ) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(Modifier.size(9.dp), color = location.dotColor(), shape = CircleShape) {}
                Text(location.label(), style = MaterialTheme.typography.labelLarge)
                location.precisionMetres?.let {
                    Text("± ${metric(it)} m", style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                }
                Icon(Icons.Outlined.ExpandMore, "Dettagli della posizione", modifier = Modifier.size(16.dp))
            }
            when {
                location.isNearBorder() -> Text(
                    BORDER_WARNING,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall,
                )
                location.certainty == PositionCertainty.RELIABLE && location.candidates.size == 1 -> {
                    val parcel = location.candidates.single()
                    Text("${parcelSummary(parcel)} · particella ${parcel.parcel}", style = MaterialTheme.typography.bodySmall)
                }
                !location.message.isNullOrBlank() -> Text(location.message, style = MaterialTheme.typography.bodySmall)
                !location.municipality.isNullOrBlank() -> Text(location.municipality, style = MaterialTheme.typography.bodySmall)
            }
            location.signal?.takeIf { it.description() != location.message }?.let {
                Text(it.description(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            location.resampleProgress?.let {
                LinearProgressIndicator(progress = { it.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
internal fun LocationDetails(
    location: LocationStatus,
    onSample: () -> Unit,
    onStop: () -> Unit,
    onDownload: (DownloadItem) -> Unit,
    onSelect: (ParcelInfo) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 26.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(Modifier.size(12.dp), color = location.dotColor(), shape = CircleShape) {}
            Text(location.label(), style = MaterialTheme.typography.headlineMedium)
        }
        location.municipality?.let {
            Text(it, style = MaterialTheme.typography.titleMedium)
            Text("Catalogo comunale Istat, CC BY 4.0", style = MaterialTheme.typography.labelSmall)
        }
        location.message?.let { Text(it) }
        location.signal?.takeIf { it.description() != location.message }?.let {
            Text(it.description(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricPanel(location.precisionMetres?.let { "± ${metric(it)} m" } ?: "—", "Precisione GPS stimata", Modifier.weight(1f))
            MetricPanel(location.borderMetres?.let { "${metric(it)} m" } ?: "—", "Distanza dal confine", Modifier.weight(1f))
        }
        if (location.isNearBorder() && location.message?.contains(BORDER_WARNING) != true) Text(BORDER_WARNING)
        val progress = location.resampleProgress
        if (progress != null) {
            Text("Rilevazione in corso · ${(progress * 100).toInt()}%")
            LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        }
        location.resampleResult?.let {
            Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (location.candidates.isNotEmpty()) {
            Text("Mappali compatibili", style = MaterialTheme.typography.titleMedium)
            location.candidates.forEach { parcel -> ParcelListRow(parcel, onClick = { onSelect(parcel) }) }
        }
        location.suggestion?.let { suggestion ->
            OutlinedButton(onClick = { onDownload(suggestion) }) { Text("Scarica ${suggestion.title}") }
        }
        if (location.active) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val canMeasure = progress == null && location.signal != GpsSignal.PRECISE_PERMISSION_REQUIRED &&
                    location.signal != GpsSignal.UNAVAILABLE
                FilledTonalButton(onClick = onSample, enabled = canMeasure) { Text("Nuova rilevazione") }
                TextButton(onClick = onStop) { Text("Ferma GPS") }
            }
        }
        Text(PRECISION_NOTICE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal const val PRECISION_NOTICE = "Le misurazioni geometriche e GPS non sostituiscono un rilievo professionale."

@Composable
internal fun OfflineHint(onOffline: () -> Unit, onDismiss: () -> Unit) {
    MapCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = 14.dp, end = 5.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Icon(Icons.Outlined.CloudDownload, null, modifier = Modifier.padding(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text("Mappe catastali", style = MaterialTheme.typography.titleSmall)
                Text("Scarica il tuo comune per consultarlo offline.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onOffline, contentPadding = PaddingValues(0.dp)) { Text("Scegli una zona") }
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Chiudi suggerimento") }
        }
    }
}

@Composable
internal fun WelcomeDialog(onFinish: () -> Unit) {
    Dialog(onDismissRequest = onFinish, properties = DialogProperties(dismissOnClickOutside = false)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().widthIn(max = 450.dp),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(23.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                BrandMark()
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Catasto Italia", style = MaterialTheme.typography.headlineLarge)
                    Text("Consulta la cartografia catastale sul campo.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                WelcomeFeature(Icons.Outlined.Download, "Scarica la zona", "Porta con te le mappe dei comuni che ti servono.")
                WelcomeFeature(Icons.Outlined.MyLocation, "Trova la particella", "La posizione GPS viene elaborata sul dispositivo.")
                Text(
                    "App non ufficiale. $PRECISION_NOTICE",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onFinish, modifier = Modifier.fillMaxWidth().testTag("welcome-finish")) { Text("Apri la mappa") }
            }
        }
    }
}

@Composable
private fun WelcomeFeature(icon: ImageVector, title: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(13.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Icon(icon, contentDescription = null, modifier = Modifier.padding(10.dp))
        }
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}
