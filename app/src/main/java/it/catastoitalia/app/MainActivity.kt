package it.catastoitalia.app

import android.Manifest
import android.content.ActivityNotFoundException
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
import it.catastoitalia.app.ui.MeasureMode
import it.catastoitalia.app.ui.ParcelInfo
import it.catastoitalia.app.ui.ScreenActions
import it.catastoitalia.app.ui.ThemeMode
import it.catastoitalia.map.BaseMap as NativeBaseMap
import it.catastoitalia.map.CadastreMap
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var model: CatastoViewModel
    private lateinit var device: DevicePosition

    private val requestLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasPreciseLocation()) {
            model.setLocationEnabled(true)
        } else {
            model.setLocationEnabled(false)
            model.message("Per il riconoscimento catastale, abilita la posizione precisa per Catasto Italia.")
        }
    }

    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val createDocument = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val pending = model.pendingExport
        model.pendingExport = null
        val uri = result.data?.data
        if (uri != null && pending != null) model.export(pending.first, pending.second, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        model = ViewModelProvider(this)[CatastoViewModel::class.java]
        device = DevicePosition(this, model::onFix, model::locationMessage, model::onHeading, ::displayRotation)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    launch {
                        model.screen.map { it.location.active }.distinctUntilChanged().collect { active ->
                            if (active) device.start() else device.stop()
                        }
                    }
                    launch {
                        model.screen.map { it.mapPreferences.headingUp }.distinctUntilChanged().collect(device::setCompass)
                    }
                    awaitCancellation()
                } finally {
                    device.stop()
                    device.setCompass(false)
                }
            }
        }

        val actions = ScreenActions(
            onFinishWelcome = model::finishWelcome,
            onSearch = model::search,
            onSelectParcel = model::selectParcel,
            onCloseParcel = model::closeParcel,
            onToggleFavorite = model::toggleFavorite,
            onShareCoordinates = ::shareCoordinates,
            onExport = ::export,
            onNavigate = ::navigate,
            onLocate = ::locate,
            onStopLocation = { model.setLocationEnabled(false) },
            onNorth = model::north,
            onResample = model::resample,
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
        )

        setContent {
            val state = model.screen.collectAsStateWithLifecycle().value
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
                CatastoScreen(state, actions) { modifier ->
                    CadastreMap(
                        modifier = modifier,
                        packages = map.packages,
                        baseMap = base,
                        offlineRoad = map.roadFile,
                        onlineMaps = prefs.onlineBasemaps,
                        dark = dark,
                        cadastralOpacity = prefs.opacity,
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
                    )
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun displayRotation() = windowManager.defaultDisplay.rotation

    private fun hasPreciseLocation(): Boolean = ContextCompat.checkSelfPermission(
        this, Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED

    private fun locate() {
        if (hasPreciseLocation()) {
            model.setLocationEnabled(true)
        } else {
            requestLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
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
