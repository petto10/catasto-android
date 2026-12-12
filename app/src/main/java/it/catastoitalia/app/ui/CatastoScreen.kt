package it.catastoitalia.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.catastoitalia.app.R
import it.catastoitalia.app.TermsAcceptance

private enum class Destination(val title: String, val tag: String, val icon: ImageVector) {
    MAP("Mappa", "tab-map", Icons.Outlined.Map),
    OFFLINE("Offline", "tab-offline", Icons.Outlined.CloudDownload),
    ARCHIVE("Archivio", "tab-archive", Icons.Outlined.FolderOpen),
    FAVORITES("Preferiti", "tab-favorites", Icons.Outlined.BookmarkBorder),
    SETTINGS("Impostazioni", "tab-settings", Icons.Outlined.Settings),
    SEARCH("Ricerca", "tab-search", Icons.Outlined.Search),
}

private val mainDestinations = Destination.entries.filter { it != Destination.SEARCH }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CatastoScreen(
    state: ScreenState,
    actions: ScreenActions,
    acceptance: TermsAcceptance? = null,
    map: @Composable (Modifier, Boolean) -> Unit,
) {
    var destination by rememberSaveable { mutableStateOf(Destination.MAP) }
    var showLayers by rememberSaveable { mutableStateOf(false) }
    var showMeasure by rememberSaveable { mutableStateOf(false) }
    var showPosition by rememberSaveable { mutableStateOf(false) }
    var showOperatorSetup by rememberSaveable { mutableStateOf(false) }
    var showRoadDownload by rememberSaveable { mutableStateOf(false) }
    var pendingDownload by remember { mutableStateOf<DownloadItem?>(null) }
    var pendingDelete by remember { mutableStateOf<DownloadItem?>(null) }
    var reportTarget by remember { mutableStateOf<ReportTarget?>(null) }
    var associationId by rememberSaveable { mutableStateOf<String?>(null) }
    var chooseInspectionFor by remember { mutableStateOf<CaptureStart?>(null) }
    var createInspection by rememberSaveable { mutableStateOf(false) }
    var openInspectionId by rememberSaveable { mutableStateOf<String?>(null) }
    val association = state.survey.inspections.firstOrNull { it.id == associationId }
    val snackbar = remember { SnackbarHostState() }
    val navigationState = rememberSaveableStateHolder()

    LaunchedEffect(destination, state.showWelcome) {
        actions.onInspectionMapVisible(destination == Destination.MAP && !state.showWelcome)
    }
    DisposableEffect(Unit) { onDispose { actions.onInspectionMapVisible(false) } }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            actions.onMessageShown()
        }
    }

    BackHandler(destination != Destination.MAP || state.selectedParcel != null) {
        if (destination != Destination.MAP) destination = Destination.MAP else actions.onCloseParcel()
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 720.dp
        val compactNav = maxWidth < 400.dp
        Scaffold(
            bottomBar = {
                if (!wide) {
                    NavigationBar {
                        mainDestinations.forEach { item ->
                            NavigationBarItem(
                                modifier = Modifier.testTag(item.tag),
                                selected = item == destination || item == Destination.MAP && destination == Destination.SEARCH,
                                icon = { Icon(item.icon, contentDescription = null) },
                                label = {
                                    Text(if (compactNav && item == Destination.SETTINGS) "Opzioni" else item.title, maxLines = 1)
                                },
                                onClick = { destination = item },
                            )
                        }
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding)) {
                if (wide) {
                    NavigationRail(Modifier.fillMaxHeight()) {
                        mainDestinations.forEach { item ->
                            NavigationRailItem(
                                modifier = Modifier.testTag(item.tag),
                                selected = item == destination || item == Destination.MAP && destination == Destination.SEARCH,
                                icon = { Icon(item.icon, contentDescription = null) },
                                label = { Text(item.title, maxLines = 1) },
                                onClick = { destination = item },
                            )
                        }
                    }
                }
                Surface(Modifier.weight(1f).fillMaxHeight(), color = MaterialTheme.colorScheme.background) {
                    Column {
                        PendingCaptureBanner(state.survey, actions.survey)
                        if (state.survey.reportInProgress) {
                            Row(
                                Modifier.fillMaxWidth().padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Preparazione della relazione…", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        Box(Modifier.weight(1f)) {
                            map(Modifier.fillMaxSize(), destination == Destination.MAP)
                            navigationState.SaveableStateProvider(destination.name) {
                                when (destination) {
                                    Destination.MAP -> MapHome(
                                        state = state, actions = actions,
                                        onSearch = { destination = Destination.SEARCH },
                                        onOffline = { destination = Destination.OFFLINE },
                                        onLayers = { showLayers = true },
                                        onMeasure = { showMeasure = true },
                                        onPosition = { showPosition = true },
                                        onDownload = { pendingDownload = it },
                                        association = association,
                                        onFinishAssociation = {
                                            associationId = null
                                            destination = Destination.ARCHIVE
                                        },
                                        onAddToInspection = { parcel, origin ->
                                            if (association != null) {
                                                actions.survey.onAddInspectionParcel(association.id, parcel, origin)
                                            } else if (state.activeInspection?.running == true) {
                                                actions.onUseActiveInspectionParcel(parcel, origin)
                                            } else {
                                                chooseInspectionFor = CaptureStart(parcel, origin)
                                            }
                                        },
                                        onOpenActiveInspection = { id ->
                                            openInspectionId = id
                                            destination = Destination.ARCHIVE
                                        },
                                        onReport = { reportTarget = it },
                                    )
                                    Destination.SEARCH -> SearchScreen(
                                        state, onBack = { destination = Destination.MAP }, onSearch = actions.onSearch,
                                        onSelect = { parcel ->
                                            actions.onSelectParcel(parcel)
                                            destination = Destination.MAP
                                        },
                                    )
                                    Destination.OFFLINE -> OfflineScreen(
                                        state, actions, onDownload = { pendingDownload = it }, onDelete = { pendingDelete = it },
                                    )
                                    Destination.ARCHIVE -> SurveyArchive(
                                        state = state.survey,
                                        actions = actions.survey.copy(
                                            onStartActiveInspection = { id ->
                                                actions.survey.onStartActiveInspection(id)
                                                associationId = null
                                                destination = Destination.MAP
                                            },
                                            onShowInspectionParcel = {
                                                actions.survey.onShowInspectionParcel(it)
                                                associationId = null
                                                destination = Destination.MAP
                                            },
                                        ),
                                        onAddParcelToInspection = {
                                            associationId = it
                                            destination = Destination.MAP
                                        },
                                        onReport = { reportTarget = it },
                                        openInspectionId = openInspectionId,
                                        onInspectionOpened = { openInspectionId = null },
                                    )
                                    Destination.FAVORITES -> FavoritesScreen(
                                        state.favorites,
                                        onSelect = { parcel ->
                                            actions.onSelectParcel(parcel)
                                            destination = Destination.MAP
                                        },
                                        onRemove = actions.onToggleFavorite,
                                    )
                                    Destination.SETTINGS -> SettingsScreen(state, actions, acceptance) { showRoadDownload = true }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (destination == Destination.MAP && state.survey.capturePrompt == null && !state.survey.captureInProgress) {
        state.inspectionOffer?.let { offer ->
            InspectionOfferDialog(offer, actions, onManual = {
                actions.onDismissInspectionOffer()
                actions.onCloseParcel()
            }, onRefine = {
                actions.onDismissInspectionOffer()
                showPosition = true
            })
        }
        if (state.inspectionPhotoIds.isNotEmpty()) {
            val inspection = state.survey.inspections.firstOrNull { it.id == state.activeInspection?.id }
            val byId = inspection?.photos.orEmpty().associateBy { it.id }
            InspectionMapPhotoDialog(state.inspectionPhotoIds.mapNotNull(byId::get), actions.onCloseInspectionPhoto)
        }
    }

    if (showLayers) {
        ModalBottomSheet(onDismissRequest = { showLayers = false }) {
            LayersContent(state, actions) {
                showLayers = false
                showRoadDownload = true
            }
        }
    }
    if (showMeasure) {
        AlertDialog(
            onDismissRequest = { showMeasure = false },
            title = { Text("Misurazioni") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Tocca la mappa per aggiungere i vertici della misura.")
                    MeasureMode.entries.filter { it != MeasureMode.NONE }.forEach { mode ->
                        FilledTonalButton(
                            onClick = {
                                actions.onMeasure(mode)
                                showMeasure = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (mode == MeasureMode.DISTANCE) "Misura distanza" else "Misura superficie")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showMeasure = false }) { Text("Chiudi") } },
        )
    }

    if (showPosition) {
        ModalBottomSheet(onDismissRequest = { showPosition = false }) {
            LocationDetails(
                state.location,
                onSample = actions.onStartGnssAcquisition,
                onFinish = actions.onFinishGnssAcquisition,
                onMonitor = actions.onMonitorGnss,
                onStop = {
                    actions.onStopLocation()
                    showPosition = false
                },
                onDownload = {
                    showPosition = false
                    pendingDownload = it
                },
                onSelect = { parcel ->
                    actions.onSelectGpsParcel(parcel)
                    showPosition = false
                },
            )
        }
    }

    pendingDownload?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDownload = null },
            title = { Text(if (item.updateAvailable) "Aggiorna ${item.title}" else "Scarica ${item.title}") },
            text = {
                val size = item.totalBytes
                Text(
                    if (size == null) {
                        "Verifica le dimensioni aggiornando il catalogo prima di scaricare."
                    } else {
                        "Il trasferimento richiede ${formatBytes(size)}. Servirà spazio aggiuntivo per installare i dati."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("download-confirm"),
                    enabled = item.totalBytes != null,
                    onClick = {
                        actions.onDownload(item.target)
                        pendingDownload = null
                    },
                ) { Text(if (item.updateAvailable) "Aggiorna" else "Scarica") }
            },
            dismissButton = { TextButton(onClick = { pendingDownload = null }) { Text("Annulla") } },
        )
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Elimina ${item.title}?") },
            text = { Text("I dati locali verranno rimossi. Potrai scaricarli di nuovo dal catalogo.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        actions.onDeleteDownload(item.target)
                        pendingDelete = null
                    },
                ) { Text("Elimina", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Annulla") } },
        )
    }

    if (showRoadDownload) {
        AlertDialog(
            onDismissRequest = { showRoadDownload = false },
            title = { Text("Mappa stradale offline") },
            text = {
                Text("Scarica circa 10 × 10 km intorno al centro della mappa. Il trasferimento può richiedere fino a 50 MB. La fonte è OpenFreeMap.")
            },
            confirmButton = {
                TextButton(
                    enabled = state.roadMapDownloadProgress == null,
                    onClick = {
                        showRoadDownload = false
                        actions.onDownloadRoadMap()
                    },
                ) { Text("Scarica") }
            },
            dismissButton = { TextButton(onClick = { showRoadDownload = false }) { Text("Annulla") } },
        )
    }

    state.survey.capturePrompt?.let {
        CaptureReferenceDialog(
            it, state.survey.inspections, actions.survey, state.location,
            actions.onStartGnssAcquisition, actions.onFinishGnssAcquisition, actions.onMonitorGnss,
        )
    }
    reportTarget?.let { ReportOptionsDialog(it, state.survey, actions.survey) { reportTarget = null } }
    ReportConsentDialogs(state.survey, actions.survey)
    val pendingAssociation = chooseInspectionFor
    if (pendingAssociation != null && pendingAssociation.parcel != null && !createInspection) {
        ChooseInspectionDialog(
            state.survey.inspections,
            onDismiss = { chooseInspectionFor = null },
            onChoose = {
                actions.survey.onAddInspectionParcel(it.id, pendingAssociation.parcel, pendingAssociation.origin)
                chooseInspectionFor = null
            },
            onCreate = { createInspection = true },
        )
    }
    if (createInspection) {
        InspectionEditor(
            InspectionDraft(),
            editing = false,
            categories = state.survey.inspectionCategories,
            onDismiss = { createInspection = false },
            onSave = {
                actions.survey.onSaveInspection(null, it)
                createInspection = false
            },
        )
    }

    if (state.showWelcome) {
        val configure = if (state.survey.offerOperatorSetup) {
            {
                actions.onFinishWelcome()
                showOperatorSetup = true
            }
        } else null
        WelcomeDialog(actions.onFinishWelcome, onConfigureOperator = configure)
    }
    if (showOperatorSetup && !state.showWelcome) {
        OperatorSetupDialog(state.survey, actions.survey) { showOperatorSetup = false }
    }
}

@Composable
private fun MapHome(
    state: ScreenState,
    actions: ScreenActions,
    onSearch: () -> Unit,
    onOffline: () -> Unit,
    onLayers: () -> Unit,
    onMeasure: () -> Unit,
    onPosition: () -> Unit,
    onDownload: (DownloadItem) -> Unit,
    association: InspectionInfo?,
    onFinishAssociation: () -> Unit,
    onAddToInspection: (ParcelInfo, ParcelOrigin) -> Unit,
    onOpenActiveInspection: (String) -> Unit,
    onReport: (ReportTarget) -> Unit,
) {
    var dismissedOfflineHint by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactHeight = maxHeight < 450.dp
        val showLocation = state.location.active || state.location.message != null

        Column(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                Modifier.align(Alignment.CenterHorizontally).widthIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    onClick = onSearch,
                    modifier = Modifier.fillMaxWidth().testTag("search"),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 4.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(start = 9.dp, end = 16.dp, top = 7.dp, bottom = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BrandMark()
                        Column(Modifier.weight(1f)) {
                            Text("Catasto Italia", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Cerca comune, foglio o particella",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(Icons.Outlined.Search, contentDescription = null)
                    }
                }
                if (showLocation) LocationSummary(state.location, onPosition)
                state.activeInspection?.let { session ->
                    state.survey.inspections.firstOrNull { it.id == session.id }?.let { inspection ->
                        ActiveInspectionPanel(session, inspection, state.selectedParcel, state.selectedParcelOrigin,
                            captureAvailable = state.survey.lockedReference == null && !state.survey.captureInProgress,
                            actions = actions, onOpenInspection = { onOpenActiveInspection(session.id) })
                    }
                }
                if (association != null) {
                    MapCard(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 12.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Aggiungi mappali · ${association.details.title}",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onFinishAssociation) { Text("Apri archivio") }
                        }
                    }
                }
            }

            val tools: @Composable () -> Unit = {
                MapControl(Icons.Outlined.Layers, "Livelli cartografici", "layers", onLayers)
                MapControl(Icons.Outlined.Explore, "Orienta a nord", "north", actions.onNorth)
                MapControl(Icons.Outlined.MyLocation, "Geolocalizza", "gps", actions.onLocate, state.location.active)
                MapControl(Icons.Outlined.Architecture, "Misura", "measure", onMeasure, state.measurement.mode != MeasureMode.NONE)
            }
            if (compactHeight || state.selectedParcel != null || state.measurement.mode != MeasureMode.NONE) {
                Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) { tools() }
            } else {
                Column(Modifier.align(Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) { tools() }
            }
        }

        Column(
            modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp).widthIn(max = 520.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val cardLimit = if (compactHeight) 146.dp else 270.dp
            val parcel = state.selectedParcel
            when {
                state.measurement.mode != MeasureMode.NONE -> {
                    MapCard(Modifier.fillMaxWidth()) { MeasurementCard(state.measurement, actions) }
                }
                parcel != null -> {
                    MapCard(Modifier.fillMaxWidth().heightIn(max = cardLimit).testTag("selected-parcel")) {
                        ParcelCard(
                            parcel = parcel, favorite = state.favorites.any { it.id == parcel.id },
                            choices = state.selectedParcelChoices,
                            actions = actions.copy(survey = actions.survey.copy(onPrepareCapture = { start ->
                                val inspection = state.activeInspection?.takeIf { it.running }
                                actions.survey.onPrepareCapture(start.copy(inspectionId = start.inspectionId ?: inspection?.id))
                            })),
                            origin = state.selectedParcelOrigin,
                            captureEnabled = state.survey.lockedReference == null && !state.survey.captureInProgress,
                            onAddToInspection = { onAddToInspection(parcel, state.selectedParcelOrigin) },
                            onReport = { onReport(ReportTarget.CurrentParcel(parcel, state.selectedParcelOrigin)) },
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                        )
                    }
                }
                state.location.suggestion != null -> {
                    val suggestion = state.location.suggestion
                    MapCard(Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                            Column(Modifier.weight(1f)) {
                                Text(suggestion.title, style = MaterialTheme.typography.titleSmall)
                                Text("Cartografia della zona disponibile", style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = { onDownload(suggestion) }) { Text("Scarica") }
                        }
                    }
                }
                !dismissedOfflineHint && !compactHeight && !state.location.active &&
                    state.downloads.none { region -> region.item.installed > 0 } -> {
                    OfflineHint(onOffline, { dismissedOfflineHint = true })
                }
            }
            Surface(
                modifier = Modifier.padding(bottom = 6.dp),
                shape = RoundedCornerShape(7.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            ) {
                Text(
                    text = mapCredits(state),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun BrandMark(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.ic_launcher_foreground),
        contentDescription = null,
        modifier = modifier.size(42.dp),
    )
}

@Composable
internal fun MapCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        shadowElevation = 5.dp,
        content = content,
    )
}

@Composable
private fun MapControl(icon: ImageVector, label: String, tag: String, onClick: () -> Unit, selected: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        shadowElevation = 3.dp,
    ) {
        IconButton(onClick = onClick, modifier = Modifier.size(48.dp).testTag(tag)) {
            Icon(icon, contentDescription = label)
        }
    }
}

private fun mapCredits(state: ScreenState): String = buildList {
    add(state.attribution ?: "Cartografia catastale © Agenzia delle Entrate, CC BY 4.0. Elaborazione catasto-data.")
    val preferences = state.mapPreferences
    when (preferences.baseMap) {
        BaseMap.ROAD -> if (preferences.onlineBasemaps || preferences.offlineRoadMapName != null) {
            add("OpenFreeMap · © OpenMapTiles · © collaboratori OpenStreetMap")
        }
        BaseMap.SATELLITE -> if (preferences.onlineBasemaps) {
            add("Ortofoto 2024 · MASAF / AGEA · CC BY 4.0")
        }
        BaseMap.CADASTRE -> Unit
    }
}.joinToString("\n")
