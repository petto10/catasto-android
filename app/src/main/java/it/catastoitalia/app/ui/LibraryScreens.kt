package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.catastoitalia.app.TermsAcceptance
import it.catastoitalia.app.updates.UpdatesSettingsPanel

private val SearchSaver = listSaver<SearchQuery, String>(
    save = { listOf(it.municipality, it.section, it.sheet, it.parcel, it.attachment, it.development) },
    restore = { SearchQuery(it[0], it[1], it[2], it[3], it[4], it[5]) },
)

@Composable
internal fun SearchScreen(
    state: ScreenState,
    onBack: () -> Unit,
    onSearch: (SearchQuery) -> Unit,
    onSelect: (ParcelInfo) -> Unit,
) {
    var query by rememberSaveable(stateSaver = SearchSaver) { mutableStateOf(SearchQuery()) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var searched by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val hasQuery = listOf(query.municipality, query.section, query.sheet, query.parcel, query.attachment, query.development)
        .any { it.isNotBlank() }
    val submit = {
        if (hasQuery) {
            focusManager.clearFocus()
            searched = true
            onSearch(query)
        }
    }

    PageList {
        item {
            PageHeader(
                title = "Ricerca catastale",
                description = "Cerca nei comuni scaricati sul dispositivo.",
                onBack = onBack,
            )
        }
        item {
            Panel {
                SearchField(
                    value = query.municipality, label = "Comune o codice catastale", onSubmit = submit,
                    onChange = { query = query.copy(municipality = it) }, modifier = Modifier.fillMaxWidth().testTag("search-municipality"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SearchField(query.sheet, "Foglio", submit, { query = query.copy(sheet = it) }, Modifier.weight(1f), KeyboardType.Number)
                    SearchField(query.parcel, "Particella", submit, { query = query.copy(parcel = it) }, Modifier.weight(1f))
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Sezione, allegato e sviluppo")
                }
                if (expanded) {
                    SearchField(query.section, "Sezione", submit, { query = query.copy(section = it) }, Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SearchField(query.attachment, "Allegato", submit, { query = query.copy(attachment = it) }, Modifier.weight(1f))
                        SearchField(query.development, "Sviluppo", submit, { query = query.copy(development = it) }, Modifier.weight(1f))
                    }
                }
                Button(
                    onClick = submit,
                    enabled = hasQuery && !state.searchRunning,
                    modifier = Modifier.fillMaxWidth().testTag("search-submit"),
                ) {
                    Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Cerca")
                }
            }
        }
        if (state.searchRunning) {
            item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
        } else if (state.searchError != null) {
            item { Text(state.searchError, color = MaterialTheme.colorScheme.error) }
        } else if (state.searchResults.isNotEmpty()) {
            item {
                val count = if (state.searchTruncated) "Almeno ${state.searchResults.size}" else state.searchResults.size.toString()
                Text("$count risultati", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 5.dp))
            }
            items(state.searchResults, key = { it.id }) { result ->
                ParcelListRow(result, onClick = { onSelect(result) })
            }
        } else if (searched) {
            item { EmptyPanel(Icons.Outlined.SearchOff, "Nessun risultato", "Controlla i riferimenti e i comuni installati.") }
        }
    }
}

@Composable
private fun SearchField(
    value: String,
    label: String,
    onSubmit: () -> Unit,
    onChange: (String) -> Unit,
    modifier: Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
    )
}

@Composable
internal fun FavoritesScreen(favorites: List<ParcelInfo>, onSelect: (ParcelInfo) -> Unit, onRemove: (ParcelInfo) -> Unit) {
    PageList {
        item { PageHeader("Preferiti", "Ritrova le particelle salvate sul dispositivo.") }
        if (favorites.isEmpty()) {
            item {
                EmptyPanel(
                    Icons.Outlined.BookmarkBorder,
                    "Nessuna particella salvata",
                    "Apri una particella e tocca il segnalibro nella scheda.",
                )
            }
        }
        items(favorites, key = { it.id }) { parcel ->
            ParcelListRow(parcel, onClick = { onSelect(parcel) }, onRemove = { onRemove(parcel) })
        }
    }
}

@Composable
internal fun ParcelListRow(parcel: ParcelInfo, onClick: () -> Unit, onRemove: (() -> Unit)? = null) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        shape = RoundedCornerShape(15.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            Modifier.padding(start = 13.dp, end = 7.dp, top = 7.dp, bottom = 7.dp).heightIn(min = 45.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
                Icon(Icons.Outlined.GridOn, null, modifier = Modifier.padding(8.dp).size(18.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Particella ${parcel.parcel}", style = MaterialTheme.typography.titleSmall)
                Text(
                    parcelSummary(parcel),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                parcel.reference?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val latitude = parcel.latitude
                val longitude = parcel.longitude
                if (latitude != null && longitude != null) {
                    Text(
                        "${metric(latitude, 6)}° N, ${metric(longitude, 6)}° E",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove) { Icon(Icons.Outlined.Bookmark, "Rimuovi dai preferiti") }
            } else {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
            }
        }
    }
}

@Composable
internal fun OfflineScreen(
    state: ScreenState,
    actions: ScreenActions,
    onDownload: (DownloadItem) -> Unit,
    onDelete: (DownloadItem) -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf("") }
    var openRegions by rememberSaveable { mutableStateOf(listOf<String>()) }
    var openAreas by rememberSaveable { mutableStateOf(listOf<String>()) }
    fun toggle(items: List<String>, key: String) = if (key in items) items - key else items + key
    val filterQuery = filter.trim()
    val regionDefault = state.downloads.singleOrNull()?.item?.target?.region
    val installed = state.downloads.sumOf { it.item.installed }

    PageList {
        item { PageHeader("Mappe offline", "Scarica la cartografia per comune, area o regione.") }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (installed == 1) "1 comune installato" else "$installed comuni installati",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(
                    onClick = actions.onRefreshCatalog,
                    enabled = !state.catalogLoading,
                    modifier = Modifier.testTag("catalog-refresh"),
                ) {
                    Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Aggiorna catalogo")
                }
            }
        }
        if (state.catalogLoading) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
        state.catalogError?.let { error ->
            item { Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        }
        if (state.downloads.isEmpty() && !state.catalogLoading) {
            item { EmptyPanel(Icons.Outlined.CloudDownload, "Catalogo non disponibile", "Collegati a Internet e aggiorna il catalogo.") }
        }
        if (state.downloads.isNotEmpty()) {
            item {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    modifier = Modifier.fillMaxWidth().testTag("download-filter"),
                    label = { Text("Filtra per comune, area o regione") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    trailingIcon = if (filter.isBlank()) null else {
                        { IconButton(onClick = { filter = "" }) { Icon(Icons.Outlined.Close, "Cancella filtro") } }
                    },
                )
            }
        }

        val shownRegions = state.downloads.mapNotNull { region -> region.filtered(filterQuery) }
        if (shownRegions.isEmpty() && filterQuery.isNotEmpty()) {
            item { Text("Nessuna zona corrisponde al filtro.") }
        }
        shownRegions.forEach { region ->
            val regionKey = region.item.target.region
            val showRegion = filterQuery.isNotEmpty() ||
                if (regionDefault == regionKey) regionKey !in openRegions else regionKey in openRegions
            item(key = region.item.target.tag()) {
                DownloadRow(
                    region.item, Icons.Outlined.Public, actions, onDownload, onDelete,
                    expanded = showRegion, onExpand = { openRegions = toggle(openRegions, regionKey) },
                )
            }
            if (showRegion) {
                region.catalog?.let { catalog ->
                    item(key = catalog.target.tag()) {
                        DownloadRow(
                            catalog, Icons.Outlined.MyLocation, actions, onDownload, onDelete,
                            modifier = Modifier.padding(start = 12.dp), details = "Confini Istat per il GPS",
                        )
                    }
                }
                region.areas.forEach { area ->
                    val areaKey = area.item.target.tag()
                    val showArea = filterQuery.isNotEmpty() || areaKey in openAreas
                    item(key = areaKey) {
                        DownloadRow(
                            area.item, Icons.Outlined.Layers, actions, onDownload, onDelete,
                            modifier = Modifier.padding(start = 12.dp),
                            expanded = showArea, onExpand = { openAreas = toggle(openAreas, areaKey) },
                        )
                    }
                    if (showArea) {
                        items(area.municipalities, key = { it.target.tag() }) { municipality ->
                            DownloadRow(
                                municipality, Icons.Outlined.LocationOn, actions, onDownload, onDelete,
                                modifier = Modifier.padding(start = 24.dp),
                                details = municipality.target.municipality.orEmpty(),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun DownloadRegion.filtered(filter: String): DownloadRegion? {
    if (filter.isBlank() || item.matches(filter)) return this
    val matchingAreas = areas.mapNotNull { area ->
        if (area.item.matches(filter)) area else area.municipalities.filter { it.matches(filter) }
            .takeIf { it.isNotEmpty() }?.let { area.copy(municipalities = it) }
    }
    return matchingAreas.takeIf { it.isNotEmpty() }?.let { copy(areas = it) }
}

private fun DownloadItem.matches(query: String): Boolean =
    title.contains(query, ignoreCase = true) ||
        target.municipality?.equals(query, ignoreCase = true) == true ||
        target.area?.equals(query, ignoreCase = true) == true

internal fun DownloadTarget.tag(): String = "download-$region-${area.orEmpty()}-${municipality.orEmpty()}-$catalog"

@Composable
private fun DownloadRow(
    item: DownloadItem,
    icon: ImageVector,
    actions: ScreenActions,
    onDownload: (DownloadItem) -> Unit,
    onDelete: (DownloadItem) -> Unit,
    modifier: Modifier = Modifier,
    details: String? = null,
    expanded: Boolean? = null,
    onExpand: (() -> Unit)? = null,
) {
    val awaiting = item.phase == DownloadPhase.QUEUED || item.phase == DownloadPhase.DOWNLOADING
    val working = awaiting || item.phase == DownloadPhase.INSTALLING
    val paused = item.phase == DownloadPhase.PAUSED
    val installed = if (expanded == null) {
        if (item.isInstalled) "Installato" else null
    } else {
        "${item.installed}/${item.total} comuni installati"
    }

    Panel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(21.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall)
                val size = item.totalBytes?.let(::formatBytes)
                val info = listOfNotNull(details?.takeIf { it.isNotEmpty() }, installed, size).joinToString(" · ")
                if (info.isNotEmpty()) {
                    Text(info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val version = listOfNotNull(item.version?.let { "Versione $it" }, item.date).joinToString(" · ")
                if (version.isNotEmpty()) {
                    Text(version, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!working && !paused && (!item.isInstalled || item.updateAvailable)) {
                val label = when {
                    item.updateAvailable -> "Aggiorna"
                    item.phase == DownloadPhase.FAILED -> "Riprova"
                    else -> "Scarica"
                }
                IconButton(
                    onClick = { onDownload(item) },
                    enabled = item.totalBytes != null,
                    modifier = Modifier.testTag(item.target.tag()),
                ) {
                    Icon(if (item.updateAvailable) Icons.Outlined.SystemUpdate else Icons.Outlined.Download, "$label ${item.title}")
                }
            }
            if (onExpand != null) {
                IconButton(onClick = onExpand, modifier = Modifier.testTag("expand-${item.target.tag()}")) {
                    Icon(
                        if (expanded == true) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        if (expanded == true) "Comprimi ${item.title}" else "Espandi ${item.title}",
                    )
                }
            }
            if (!working && !paused && item.installed > 0) {
                IconButton(onClick = { onDelete(item) }) { Icon(Icons.Outlined.DeleteOutline, "Elimina ${item.title}") }
            }
        }

        val phaseLabel = when (item.phase) {
            DownloadPhase.IDLE -> null
            DownloadPhase.QUEUED -> "In coda"
            DownloadPhase.DOWNLOADING -> "Download in corso"
            DownloadPhase.PAUSED -> "Sospeso"
            DownloadPhase.INSTALLING -> "Verifica e installazione"
            DownloadPhase.FAILED -> item.error ?: "Download fallito"
        }
        if (phaseLabel != null) {
            Text(
                if (item.progress != null && (working || paused)) "$phaseLabel · ${(item.progress * 100).toInt()}%" else phaseLabel,
                style = MaterialTheme.typography.bodySmall,
                color = if (item.phase == DownloadPhase.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val progress = item.progress
        if (progress != null && (working || paused)) {
            LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        } else if (working) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (working || paused) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (awaiting) TextButton(onClick = { actions.onPauseDownload(item.target) }) { Text("Sospendi") }
                if (paused) TextButton(onClick = { actions.onResumeDownload(item.target) }) { Text("Riprendi") }
                TextButton(onClick = { actions.onCancelDownload(item.target) }) { Text("Annulla") }
            }
        }
    }
}

@Composable
internal fun SettingsScreen(
    state: ScreenState,
    actions: ScreenActions,
    acceptance: TermsAcceptance? = null,
    readOnly: Boolean = false,
    onRoadDownload: () -> Unit,
) {
    val map = state.mapPreferences
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 680.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PageHeader("Impostazioni")
            if (!readOnly) {
                Panel {
                    Text("Aspetto", style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(ThemeMode.SYSTEM to "Sistema", ThemeMode.LIGHT to "Chiaro", ThemeMode.DARK to "Scuro").forEach { (mode, label) ->
                            FilterChip(
                                selected = state.themeMode == mode,
                                onClick = { actions.onThemeMode(mode) },
                                label = { Text(label) },
                            )
                        }
                    }
                }
                OperatorProfilePanel(state.survey, actions.survey)
                InspectionCategoriesPanel(state.survey, actions.survey)
                ReportDefaultsPanel(state.survey, actions.survey)
                GnssSettingsPanel(state.location, actions, vibrateOnParcelChange = state.vibrateOnParcelChange)
                UpdatesSettingsPanel()
                Panel {
                    Text("Cartografia offline", style = MaterialTheme.typography.titleMedium)
                    ToggleRow(
                        "Aggiornamenti automatici sotto Wi-Fi",
                        state.autoUpdates,
                        actions.onAutoUpdates,
                        "Aggiorna i comuni già scaricati.",
                    )
                }
                Panel {
                    Text("Mappe di base", style = MaterialTheme.typography.titleMedium)
                    ToggleRow(
                        "Mappe di base online",
                        map.onlineBasemaps,
                        { actions.onMapPreferences(map.copy(onlineBasemaps = it)) },
                        "Consenti il caricamento delle tessere stradali e delle ortofoto visibili.",
                    )
                    map.offlineRoadMapName?.let { Text("Stradale offline: $it", style = MaterialTheme.typography.bodyMedium) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onRoadDownload, enabled = state.roadMapDownloadProgress == null, modifier = Modifier.weight(1f)) {
                            Text("Scarica strade attorno al centro")
                        }
                        if (map.offlineRoadMapName != null) {
                            IconButton(onClick = actions.onRemoveRoadMap) { Icon(Icons.Outlined.DeleteOutline, "Elimina mappa stradale offline") }
                        }
                    }
                    state.roadMapDownloadProgress?.let {
                        LinearProgressIndicator(progress = { it.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            BackupSettingsPanel(readOnly)
            DiagnosticsPanel()
            LegalDocumentsPanel(acceptance)
            Panel {
                Text("Informazioni sull’app", style = MaterialTheme.typography.titleMedium)
                version?.let { Text("Catasto Italia $it") }
                Text("L’app non richiede un account ed elabora il GPS sul dispositivo.")
                Text("Per caricare le mappe di base online, il fornitore riceve l’indirizzo IP e gli identificativi delle tessere richieste. Se centri la mappa sulla posizione, le tessere possono indicare la zona in cui ti trovi.")
                CreditLink("Catasto Data · Agenzia delle Entrate, CC BY 4.0") {
                    uriHandler.openUri("https://github.com/petto10/catasto-data/blob/main/DATA-LICENSE.md")
                }
                CreditLink("Catalogo GPS · confini e anagrafica Istat, CC BY 4.0") {
                    uriHandler.openUri("https://www.istat.it/notizia/confini-delle-unita-amministrative-a-fini-statistici-al-1-gennaio-2018-2/")
                }
                CreditLink("Stradale · OpenFreeMap, OpenMapTiles, OpenStreetMap") {
                    uriHandler.openUri("https://openfreemap.org/tos/")
                }
                CreditLink("Ortofoto 2024 · MASAF / AGEA, CC BY 4.0") {
                    uriHandler.openUri("https://geoportale.agea.gov.it/legal-notes")
                }
                Text("Catasto Italia è un’app non ufficiale. $PRECISION_NOTICE", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun CreditLink(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 0.dp)) {
        Text(label, modifier = Modifier.weight(1f))
        Icon(Icons.Outlined.OpenInNew, null, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    supporting: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp)
            .toggleable(value = checked, onValueChange = onCheckedChange, role = Role.Switch),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (supporting != null) {
                Text(supporting, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun PageList(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 720.dp).fillMaxHeight(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
            content = content,
        )
    }
}

@Composable
internal fun PageHeader(title: String, description: String? = null, onBack: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Torna alla mappa") }
            Text(title, style = MaterialTheme.typography.headlineLarge)
        }
        if (description != null) {
            Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(17.dp),
        tonalElevation = 1.dp,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp), content = content)
    }
}

@Composable
internal fun EmptyPanel(icon: ImageVector, title: String, detail: String) {
    Panel {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
