package it.catastoitalia.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import it.catastoitalia.app.ui.BaseMap
import it.catastoitalia.app.ui.CatastoScreen
import it.catastoitalia.app.ui.CatastoTheme
import it.catastoitalia.app.ui.ExportFormat
import it.catastoitalia.app.ui.GnssDuration
import it.catastoitalia.app.ui.MeasureMode
import it.catastoitalia.app.ui.ParcelInfo
import it.catastoitalia.app.ui.ScreenActions
import it.catastoitalia.app.ui.TermsGate
import it.catastoitalia.app.ui.ThemeMode
import it.catastoitalia.app.updates.AppUpdateStartup
import it.catastoitalia.map.BaseMap as NativeBaseMap
import it.catastoitalia.map.CadastreMap
import it.catastoitalia.photo.PhotoCaptureContract
import kotlinx.coroutines.CancellationException
import java.io.File
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val SURVEY_DOCUMENT_PATH = "survey_document_path"
private const val GNSS_PENDING_DURATION = "gnss_pending_duration"

class MainActivity : ComponentActivity() {
    private lateinit var model: CatastoViewModel
    private lateinit var device: DevicePosition
    private var documentToSave: File? = null
    private var pendingGnssDuration: GnssDuration? = null

    private val cameraCapture = registerForActivityResult(PhotoCaptureContract()) {
        model.survey.receivePhoto(it)
    }

    private val chooseLogo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model.survey::importLogo)
    }

    private val saveSurveyDocument = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val file = documentToSave
        documentToSave = null
        val destination = result.data?.data
        if (file != null && destination != null) {
            lifecycleScope.launch {
                try {
                    model.survey.writeExport(file, destination)
                    model.message("Documento salvato.")
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    model.message("Salvataggio del documento non riuscito.")
                }
            }
        }
    }

    private val requestLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasPreciseLocation() || hasLocationPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            model.setLocationEnabled(true)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) device.start()
        } else {
            model.setLocationEnabled(false)
            model.message("Per il riconoscimento catastale, abilita la posizione precisa per Catasto Italia.")
        }
    }

    private val requestSurveyLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val duration = pendingGnssDuration
        pendingGnssDuration = null
        if (hasPreciseLocation()) enableGnss(duration)
        else model.surveyLocationPermissionDenied()
    }

    private val requestInspectionLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.setInspectionTracking(hasPreciseLocation())
        if (!hasPreciseLocation()) model.message("Per rilevare i cambi di mappale, consenti la posizione precisa.")
    }

    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val createDocument = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val pending = model.pendingExport
        model.pendingExport = null
        val uri = result.data?.data
        if (uri != null && pending != null) model.export(pending.first, pending.second, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_CatastoItalia)
        super.onCreate(savedInstanceState)
        documentToSave = savedInstanceState?.getString(SURVEY_DOCUMENT_PATH)?.let(::File)
        pendingGnssDuration = savedInstanceState?.getString(GNSS_PENDING_DURATION)?.let { name ->
            GnssDuration.entries.firstOrNull { it.name == name }
        }
        enableEdgeToEdge()
        model = ViewModelProvider(this)[CatastoViewModel::class.java]
        device = DevicePosition(
            this, model::onFix, model::onDeviceGpsStatus,
            { model.message("Bussola non disponibile su questo dispositivo.") }, model::onHeading, ::displayRotation,
            onGnssStatus = model::onGnssStatus,
        )

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    launch {
                        model.screen.map { it.location.active }.distinctUntilChanged().collect { active ->
                            if (active) device.start() else device.stop()
                        }
                    }
                    launch {
                        combine(model.screen, model.termsAcceptance) { state, acceptance ->
                            acceptance != null && state.mapPreferences.headingUp
                        }.distinctUntilChanged().collect(device::setCompass)
                    }
                    launch { model.survey.events.collect(::handleSurveyEvent) }
                    awaitCancellation()
                } finally {
                    device.stop()
                    device.setCompass(false)
                    model.pauseLocation()
                }
            }
        }

        val actions = ScreenActions(
            onFinishWelcome = model::finishWelcome,
            onSearch = model::search,
            onSelectParcel = model::selectParcel,
            onSelectGpsParcel = model::selectGpsParcel,
            survey = model.survey.actions.copy(
                onPickReportLogo = { chooseLogo.launch(arrayOf("image/*")) },
                onStartActiveInspection = { model.startActiveInspection(it, hasPreciseLocation()) },
                onPauseActiveInspection = model::pauseActiveInspection,
                onEndActiveInspection = model::endActiveInspection,
                onShowInspectionParcel = model::showArchivedInspectionParcel,
            ),
            onCloseParcel = model::closeParcel,
            onToggleFavorite = model::toggleFavorite,
            onShareCoordinates = ::shareCoordinates,
            onExport = ::export,
            onNavigate = ::navigate,
            onLocate = ::locate,
            onStopLocation = { model.setLocationEnabled(false) },
            onNorth = model::north,
            onResample = model::resample,
            onSampleSurveyGps = { acquireSurveyPosition(GnssDuration.RAPID) },
            onStartGnssAcquisition = ::acquireSurveyPosition,
            onFinishGnssAcquisition = model::finishGnssAcquisition,
            onMonitorGnss = { acquireSurveyPosition(null) },
            onMeasure = model::setMeasurement,
            onUndoMeasure = model::undoMeasurement,
            onClearMeasure = model::clearMeasurement,
            onMapPreferences = model::setMapPreferences,
            onDownloadRoadMap = model::downloadRoadMap,
            onRemoveRoadMap = model::removeRoadMap,
            onThemeMode = model::setTheme,
            onAutoUpdates = model::setAutoUpdates,
            onVibrate = model::setVibration,
            onRefreshCatalog = model::refreshCatalog,
            onDownload = { model.download(it); enableDownloadNotifications() },
            onPauseDownload = model::pauseDownload,
            onResumeDownload = model::resumeDownload,
            onCancelDownload = model::cancelDownload,
            onDeleteDownload = model::deleteDownload,
            onMessageShown = { model.message(null) },
            onInspectionMapVisible = model::setInspectionMapVisible,
            onInspectionTracking = { enabled ->
                if (!enabled || hasPreciseLocation()) model.setInspectionTracking(enabled)
                else requestInspectionLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
            onUseActiveInspectionParcel = model::useActiveInspectionParcel,
            onAcceptInspectionOffer = model::acceptInspectionOffer,
            onDismissInspectionOffer = model::dismissInspectionOffer,
            onCloseInspectionPhoto = model::closeInspectionPhoto,
        )

        setContent {
            val state = model.screen.collectAsStateWithLifecycle().value
            val acceptance = model.termsAcceptance.collectAsStateWithLifecycle().value
            val map = model.map.collectAsStateWithLifecycle().value
            val prefs = state.mapPreferences
            val dark = state.themeMode == ThemeMode.DARK ||
                (state.themeMode == ThemeMode.SYSTEM && isSystemInDarkTheme())
            val base = when (prefs.baseMap) {
                BaseMap.ROAD -> NativeBaseMap.ROAD
                BaseMap.SATELLITE -> NativeBaseMap.SATELLITE
                BaseMap.CADASTRE -> NativeBaseMap.CADASTRAL
            }
            CatastoTheme(state.themeMode) {
                if (acceptance == null) {
                    TermsGate(state, actions, model::acceptTerms)
                    return@CatastoTheme
                }
                AppUpdateStartup(model::message)
                CatastoScreen(state, actions, acceptance) { modifier, mapVisible ->
                    CadastreMap(
                        modifier = modifier,
                        packages = map.packages,
                        baseMap = base,
                        offlineRoad = map.roadFile,
                        onlineMaps = prefs.onlineBasemaps,
                        dark = dark,
                        cadastralOpacity = prefs.opacity,
                        orthoOpacity = prefs.orthoOpacity,
                        showParcels = prefs.showParcels,
                        showSheets = prefs.showSheets,
                        showLabels = prefs.showLabels,
                        selectionGeoJson = map.selection,
                        gps = map.gps,
                        measurement = map.points,
                        closeMeasurement = state.measurement.mode == MeasureMode.AREA,
                        camera = map.camera,
                        onTap = model::onMapClick,
                        onCameraIdle = model::onCameraIdle,
                        onMapError = model::onMapError,
                        visible = mapVisible,
                        photos = map.inspectionPhotos,
                        onPhotosTap = model::showInspectionPhotos,
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        documentToSave?.let { outState.putString(SURVEY_DOCUMENT_PATH, it.absolutePath) }
        pendingGnssDuration?.let { outState.putString(GNSS_PENDING_DURATION, it.name) }
        super.onSaveInstanceState(outState)
    }

    private fun handleSurveyEvent(event: SurveyEvent) {
        try {
            when (event) {
                is SurveyEvent.OpenCamera -> cameraCapture.launch(event.uri)
                is SurveyEvent.ShareText -> {
                    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, event.text)
                    startActivity(Intent.createChooser(intent, event.title))
                }
                is SurveyEvent.ShareFile -> {
                    val intent = Intent(Intent.ACTION_SEND)
                        .setType(event.mime)
                        .putExtra(Intent.EXTRA_STREAM, event.uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    intent.clipData = ClipData.newRawUri(event.title, event.uri)
                    startActivity(Intent.createChooser(intent, event.title))
                }
                is SurveyEvent.SaveFile -> {
                    documentToSave = event.file
                    saveSurveyDocument.launch(Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(event.mime)
                        .putExtra(Intent.EXTRA_TITLE, event.name))
                }
            }
        } catch (_: ActivityNotFoundException) {
            if (event is SurveyEvent.OpenCamera) {
                model.survey.receivePhoto(false)
                model.message("Fotocamera non disponibile sul dispositivo.")
            } else {
                documentToSave = null
                model.message("Nessuna applicazione disponibile per questa operazione.")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun displayRotation() = windowManager.defaultDisplay.rotation

    private fun hasLocationPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasPreciseLocation(): Boolean = hasLocationPermission(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun locate() {
        if (hasPreciseLocation()) {
            model.setLocationEnabled(true)
        } else {
            requestLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    private fun acquireSurveyPosition(duration: GnssDuration?) {
        if (hasPreciseLocation()) enableGnss(duration)
        else {
            pendingGnssDuration = duration
            requestSurveyLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    private fun enableGnss(duration: GnssDuration?) {
        if (duration == null) model.startGnssMonitoring() else model.startSurveyAcquisition(duration)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) device.start()
    }

    private fun enableDownloadNotifications() {
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        val state = getPreferences(MODE_PRIVATE)
        if (!state.getBoolean("notifiche_richieste", false)) {
            state.edit().putBoolean("notifiche_richieste", true).apply()
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun export(info: ParcelInfo, format: ExportFormat) {
        model.pendingExport = info to format
        val (mime, extension) = when (format) {
            ExportFormat.KML -> "application/vnd.google-earth.kml+xml" to "kml"
            ExportFormat.GPX -> "application/gpx+xml" to "gpx"
            ExportFormat.GEOJSON -> "application/geo+json" to "geojson"
        }
        val name = "${info.cadastralCode}_${info.sheet}_${info.parcel}".replace(Regex("[^A-Za-z0-9_-]"), "_")
        createDocument.launch(
            Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime)
                .putExtra(Intent.EXTRA_TITLE, "$name.$extension"),
        )
    }

    private fun shareCoordinates(info: ParcelInfo) {
        val point = model.getDirectionsTarget(info) ?: return
        val description = "${info.municipality} · Foglio ${info.sheet} · Particella ${info.parcel}\n" +
            "${point.latitude}, ${point.longitude} (WGS 84)\n$CADASTRE_ATTRIBUTION"
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, description)
        startActivity(Intent.createChooser(intent, "Condividi coordinate"))
    }

    private fun navigate(info: ParcelInfo) {
        val point = model.getDirectionsTarget(info) ?: return
        val coordinates = "${point.latitude},${point.longitude}"
        val target = Uri.encode("$coordinates (${info.municipality} ${info.sheet}/${info.parcel})")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$coordinates?q=$target")))
        } catch (_: ActivityNotFoundException) {
            model.message("Installa un’app di navigazione oppure condividi le coordinate.")
        }
    }
}
