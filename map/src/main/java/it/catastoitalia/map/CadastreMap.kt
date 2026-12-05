package it.catastoitalia.map

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.view.Gravity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import kotlin.math.pow
import kotlin.math.roundToInt
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.textOpacity
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.sources.GeoJsonSource

private val INITIAL_CAMERA = MapCamera(MapPoint(9.56, 45.57), 7.5, 0.0)

@Composable
fun CadastreMap(
    modifier: Modifier = Modifier,
    packages: List<MapPackage> = emptyList(),
    baseMap: BaseMap = BaseMap.ROAD,
    offlineRoad: File? = null,
    onlineMaps: Boolean = true,
    dark: Boolean = false,
    cadastralVisible: Boolean = true,
    cadastralOpacity: Float = 1f,
    showParcels: Boolean = true,
    showSheets: Boolean = true,
    showLabels: Boolean = true,
    selectionGeoJson: String? = null,
    gps: MapGps? = null,
    measurement: List<MapPoint> = emptyList(),
    closeMeasurement: Boolean = false,
    camera: MapCamera? = null,
    onTap: (MapPoint) -> Unit = {},
    onCameraIdle: (MapCamera) -> Unit = {},
    onMapError: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val latestTap by rememberUpdatedState(onTap)
    val latestIdle by rememberUpdatedState(onCameraIdle)
    val latestMapError by rememberUpdatedState(onMapError)
    val connected = rememberInternetConnection(context)
    var nativeMap by remember(context, owner) { mutableStateOf<MapLibreMap?>(null) }
    var viewport by remember(context, owner) { mutableStateOf<ViewArea?>(null) }
    var renderedStyle by remember(context, owner) { mutableStateOf<RenderedMapStyle?>(null) }
    var cameraMemory by rememberSaveable(stateSaver = CameraMemorySaver) {
        mutableStateOf(CameraMemory(camera ?: INITIAL_CAMERA, null))
    }
    val view = remember(context, owner) { createMapView(context, cameraMemory.visible) }
    AndroidView(factory = { view }, modifier = modifier)

    DisposableEffect(view, owner) {
        val observer = MapViewLifecycle(view)
        val errorListener = MapView.OnDidFailLoadingMapListener { message -> latestMapError(message) }
        view.onCreate(null)
        view.addOnDidFailLoadingMapListener(errorListener)
        owner.lifecycle.addObserver(observer)
        view.getMapAsync { map -> nativeMap = map }
        onDispose {
            owner.lifecycle.removeObserver(observer)
            view.removeOnDidFailLoadingMapListener(errorListener)
            observer.destroy()
        }
    }

    val map = nativeMap
    DisposableEffect(map) {
        if (map == null) return@DisposableEffect onDispose { }
        val click = MapLibreMap.OnMapClickListener { position ->
            latestTap(position.point())
            true
        }
        val idle = MapLibreMap.OnCameraIdleListener {
            val current = map.currentCamera()
            if (current != null) {
                val visible = map.projection.visibleRegion.latLngBounds
                viewport = ViewArea(
                    MapBounds(visible.longitudeWest, visible.latitudeSouth, visible.longitudeEast, visible.latitudeNorth),
                    current,
                )
                cameraMemory = cameraMemory.copy(visible = current)
                latestIdle(current)
            }
        }
        map.addOnMapClickListener(click)
        map.addOnCameraIdleListener(idle)
        idle.onCameraIdle()
        onDispose {
            map.removeOnMapClickListener(click)
            map.removeOnCameraIdleListener(idle)
        }
    }

    LaunchedEffect(map, camera) {
        if (camera != null && map != null && cameraMemory.lastCommand != camera) {
            cameraMemory = cameraMemory.copy(lastCommand = camera)
            val target = CameraPosition.Builder(map.cameraPosition)
                .target(LatLng(camera.point.latitude, camera.point.longitude))
                .zoom(camera.zoom)
            if (camera.bearing != null) target.bearing(camera.bearing)
            map.moveCamera(CameraUpdateFactory.newCameraPosition(target.build()))
        }
    }

    val activePackages = remember(packages, viewport) { visiblePackages(packages, viewport) }
    val localRoadModified = offlineRoad?.lastModified() ?: 0L
    val styleSpec = remember(activePackages, baseMap, onlineMaps, connected, offlineRoad, localRoadModified, dark) {
        MapStyle(activePackages, baseMap, onlineMaps && connected, offlineRoad, localRoadModified, dark)
    }
    LaunchedEffect(map, styleSpec) {
        if (map != null) {
            renderedStyle = null
            map.setStyle(Style.Builder().fromJson(styleSpec.json())) { style ->
                renderedStyle = RenderedMapStyle(style, styleSpec.packages)
            }
        }
    }

    val activeStyle = renderedStyle
    val opacity = cadastralOpacity.coerceIn(0f, 1f)
    LaunchedEffect(activeStyle, cadastralVisible, opacity, showParcels, showSheets, showLabels) {
        if (activeStyle != null) {
            val style = activeStyle.style
            for (pkg in activeStyle.packages) {
                style.getLayer(parcelOutline(pkg.key))?.setProperties(
                    visibility(layerVisibility(cadastralVisible && showParcels)), lineOpacity(opacity * 0.83f),
                )
                style.getLayer(parcelLine(pkg.key))?.setProperties(
                    visibility(layerVisibility(cadastralVisible && showParcels)), lineOpacity(opacity),
                )
                style.getLayer(sheetLine(pkg.key))?.setProperties(
                    visibility(layerVisibility(cadastralVisible && showSheets)), lineOpacity(opacity),
                )
                style.getLayer(parcelLabel(pkg.key))?.setProperties(
                    visibility(layerVisibility(cadastralVisible && showLabels)), textOpacity(opacity),
                )
            }
        }
    }
    LaunchedEffect(activeStyle, selectionGeoJson, cadastralVisible) {
        val geometry = selectionGeoJson.takeIf { cadastralVisible } ?: EMPTY_COLLECTION
        activeStyle?.style?.getSourceAs<GeoJsonSource>(SELECTION_SOURCE)?.setGeoJson(geometry)
    }
    LaunchedEffect(activeStyle, gps) {
        activeStyle?.style?.getSourceAs<GeoJsonSource>(GPS_SOURCE)?.setGeoJson(gps.geoJson())
    }
    LaunchedEffect(activeStyle, measurement, closeMeasurement) {
        activeStyle?.style?.getSourceAs<GeoJsonSource>(MEASUREMENT_SOURCE)
            ?.setGeoJson(measurementGeoJson(measurement, closeMeasurement))
    }
}

private data class CameraMemory(val visible: MapCamera, val lastCommand: MapCamera?)

private val CameraMemorySaver = listSaver<CameraMemory, Any>(
    save = { state -> state.visible.savedValues() + state.lastCommand?.savedValues().orEmpty() },
    restore = { values ->
        CameraMemory(values.cameraAt(0), if (values.size == 10) values.cameraAt(5) else null)
    },
)

private fun MapCamera.savedValues(): List<Any> =
    listOf(point.longitude, point.latitude, zoom, bearing ?: Double.NaN, requestId)

private fun List<Any>.cameraAt(offset: Int) = MapCamera(
    MapPoint(this[offset] as Double, this[offset + 1] as Double),
    this[offset + 2] as Double,
    (this[offset + 3] as Double).takeIf(Double::isFinite),
    this[offset + 4] as Long,
)

private data class ViewArea(val bounds: MapBounds, val camera: MapCamera)
private data class RenderedMapStyle(val style: Style, val packages: List<MapPackage>)

private fun visiblePackages(packages: List<MapPackage>, viewport: ViewArea?): List<MapPackage> {
    if (viewport == null || viewport.camera.zoom < 10.5) return emptyList()
    val expandedView = viewport.bounds.padded()
    val location = viewport.camera.point
    return packages.asSequence()
        .filter { it.file.isFile && (it.bounds?.intersects(expandedView) != false) }
        .distinctBy(MapPackage::key)
        .sortedBy { pkg ->
            pkg.bounds?.center?.let {
                (it.longitude - location.longitude).pow(2) + (it.latitude - location.latitude).pow(2)
            } ?: 0.0
        }
        .take(64)
        .sortedBy(MapPackage::key)
        .toList()
}

private fun createMapView(context: Context, initialCamera: MapCamera): MapView {
    MapLibre.getInstance(context.applicationContext)
    val density = context.resources.displayMetrics.density
    return MapView(
        context,
        MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
            .logoEnabled(false)
            .compassEnabled(true)
            .compassFadesWhenFacingNorth(false)
            .compassGravity(Gravity.TOP or Gravity.START)
            .compassMargins(intArrayOf((16 * density).roundToInt(), (128 * density).roundToInt(), 0, 0))
            .attributionGravity(Gravity.BOTTOM or Gravity.END)
            .camera(
                CameraPosition.Builder()
                    .target(LatLng(initialCamera.point.latitude, initialCamera.point.longitude))
                    .zoom(initialCamera.zoom)
                    .bearing(initialCamera.bearing ?: 0.0)
                    .build(),
            ),
    )
}

private class MapViewLifecycle(private val view: MapView) : DefaultLifecycleObserver {
    private var started = false
    private var resumed = false
    private var destroyed = false

    override fun onStart(owner: LifecycleOwner) {
        if (!started && !destroyed) {
            view.onStart()
            started = true
        }
    }

    override fun onResume(owner: LifecycleOwner) {
        if (!resumed && !destroyed) {
            view.onResume()
            resumed = true
        }
    }

    override fun onPause(owner: LifecycleOwner) {
        if (resumed) {
            view.onPause()
            resumed = false
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        if (started) {
            view.onStop()
            started = false
        }
    }

    fun destroy() {
        if (destroyed) return
        if (resumed) view.onPause()
        if (started) view.onStop()
        view.onDestroy()
        destroyed = true
    }
}

@Composable
private fun rememberInternetConnection(context: Context): Boolean {
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    var connected by remember(manager) { mutableStateOf(manager.isOnline()) }
    DisposableEffect(manager) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { connected = manager.isOnline() }
            override fun onLost(network: Network) { connected = manager.isOnline() }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                connected = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        connected = manager.isOnline()
        onDispose { manager.unregisterNetworkCallback(callback) }
    }
    return connected
}

private fun ConnectivityManager.isOnline(): Boolean {
    val capabilities = getNetworkCapabilities(activeNetwork) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

private fun LatLng.point() = MapPoint(longitude, latitude)

private fun MapLibreMap.currentCamera(): MapCamera? =
    cameraPosition.target?.let { MapCamera(it.point(), cameraPosition.zoom, cameraPosition.bearing) }

private fun layerVisibility(show: Boolean): String = if (show) Property.VISIBLE else Property.NONE
