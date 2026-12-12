package it.catastoitalia.map

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import kotlin.math.roundToInt
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.RasterLayer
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
    visible: Boolean = true,
    orthoOpacity: Float = 1f,
    photos: List<MapPhoto> = emptyList(),
    onPhotosTap: (List<String>) -> Unit = {},
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val latestTap by rememberUpdatedState(onTap)
    val latestIdle by rememberUpdatedState(onCameraIdle)
    val latestError by rememberUpdatedState(onMapError)
    val latestPhotosTap by rememberUpdatedState(onPhotosTap)
    val useNetwork = onlineMaps && baseMap != BaseMap.CADASTRAL
    val connected = rememberInternetConnection(context, visible && useNetwork)
    val remoteBase = useNetwork && connected
    val localRoad = offlineRoad.takeIf { baseMap == BaseMap.ROAD && !remoteBase }
    var cameraMemory by rememberSaveable(stateSaver = CameraMemorySaver) {
        mutableStateOf(CameraMemory(camera ?: INITIAL_CAMERA, null))
    }
    val feed = MapContent(
        baseStyle = MapStyle(baseMap, remoteBase, localRoad, localRoad?.lastModified() ?: 0L, dark),
        packages = packages,
        parcels = CadastralDisplay(cadastralVisible, cadastralOpacity.coerceIn(0f, 1f), showParcels, showSheets, showLabels),
        selection = selectionGeoJson,
        gps = gps,
        measurement = measurement,
        closeMeasurement = closeMeasurement,
        camera = camera,
        orthoOpacity = orthoOpacity.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 1f,
        photos = photos,
    )
    key(owner) {
        AndroidView(
            factory = { viewContext ->
                HostedMapView(
                    context = viewContext,
                    owner = owner,
                    initial = cameraMemory,
                    saveCamera = { cameraMemory = it },
                    onTap = { latestTap(it) },
                    onPhotosTap = { latestPhotosTap(it) },
                    onCameraIdle = { latestIdle(it) },
                    onMapError = { latestError(it) },
                )
            },
            modifier = modifier,
            onReset = null,
            onRelease = HostedMapView::release,
            update = { it.update(visible, feed) },
        )
    }
}

private data class MapContent(
    val baseStyle: MapStyle,
    val packages: List<MapPackage>,
    val parcels: CadastralDisplay,
    val selection: String?,
    val gps: MapGps?,
    val measurement: List<MapPoint>,
    val closeMeasurement: Boolean,
    val camera: MapCamera?,
    val orthoOpacity: Float,
    val photos: List<MapPhoto>,
)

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

/** Keeps all calls to MapLibre on the UI thread, within the lifetime of one AndroidView. */
private class HostedMapView(
    context: Context,
    private val owner: LifecycleOwner,
    initial: CameraMemory,
    private val saveCamera: (CameraMemory) -> Unit,
    private val onTap: (MapPoint) -> Unit,
    private val onPhotosTap: (List<String>) -> Unit,
    private val onCameraIdle: (MapCamera) -> Unit,
    private val onMapError: (String) -> Unit,
) : MapView(context, mapOptions(context, initial.visible)), DefaultLifecycleObserver {
    private val handler = Handler(Looper.getMainLooper())
    private var renderQueued = false
    private val updateMap = Runnable {
        renderQueued = false
        render()
    }
    private var nativeMap: MapLibreMap? = null
    private var desired: MapContent? = null
    private var visibleTab = false
    private var attached = false
    private var released = false
    private var started = false
    private var resumed = false
    private var viewport: ViewArea? = null
    private var memory = initial
    private var requestedStyle: MapStyle? = null
    private var loadingStyle = false
    private var rendered: LiveStyle? = null
    private var lastPackages: List<MapPackage>? = null
    private var lastViewport: ViewArea? = null
    private var nearby: List<MapPackage> = emptyList()
    private var photoLabels: List<PhotoMarker> = emptyList()
    private val labelSize = 11f * resources.displayMetrics.density
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
        textSize = labelSize
    }
    private val photoCameraListener = MapLibreMap.OnCameraMoveListener {
        if (resumed && !released && photoLabels.isNotEmpty()) postInvalidateOnAnimation()
    }
    private val tapListener = MapLibreMap.OnMapClickListener { coordinate ->
        if (resumed && !released) {
            val photos = photoIdsAt(coordinate)
            if (photos.isNotEmpty()) onPhotosTap(photos) else onTap(coordinate.point())
        }
        true
    }

    private fun photoIdsAt(coordinate: LatLng): List<String> {
        val map = nativeMap ?: return emptyList()
        if (loadingStyle || rendered == null || desired?.photos.isNullOrEmpty()) return emptyList()
        val point = map.projection.toScreenLocation(coordinate)
        val radius = 16f * resources.displayMetrics.density
        val hit = RectF(point.x - radius, point.y - radius, point.x + radius, point.y + radius)
        return map.queryRenderedFeatures(hit, PHOTO_POINTS_LAYER)
            .flatMap { it.getStringProperty("photos").orEmpty().split(',') }.filter(String::isNotEmpty).distinct()
    }
    private val idleListener = MapLibreMap.OnCameraIdleListener { recordViewport(notify = true) }
    private val errorListener = OnDidFailLoadingMapListener {
        if (!released && loadingStyle) {
            loadingStyle = false
            rendered = null
            if (resumed && requestedStyle == desired?.baseStyle) {
                onMapError("Impossibile caricare lo stile della mappa.")
            }
            requestRender()
        }
    }
    private val memoryCallbacks = object : ComponentCallbacks2 {
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onLowMemory() { if (!released) this@HostedMapView.onLowMemory() }
        override fun onConfigurationChanged(newConfig: Configuration) = Unit
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onTrimMemory(level: Int) {
            if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) onLowMemory()
        }
    }

    init {
        onCreate(null)
        addOnDidFailLoadingMapListener(errorListener)
        owner.lifecycle.addObserver(this)
        context.applicationContext.registerComponentCallbacks(memoryCallbacks)
        getMapAsync { map ->
            if (released) return@getMapAsync
            nativeMap = map
            map.addOnMapClickListener(tapListener)
            map.addOnCameraMoveListener(photoCameraListener)
            map.addOnCameraIdleListener(idleListener)
            requestRender()
        }
    }

    fun update(visible: Boolean, content: MapContent) {
        if (released) return
        if (desired?.photos != content.photos) {
            photoLabels = photoMarkers(content.photos)
            invalidate()
        }
        visibleTab = visible
        desired = content
        // The texture stays attached while another tab is open. It doesn't render or receive touches there.
        visibility = if (visible) View.VISIBLE else View.INVISIBLE
        syncLifecycle(owner.lifecycle.currentState)
        requestRender()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!resumed || released || loadingStyle || rendered == null || photoLabels.isEmpty()) return
        val projection = nativeMap?.projection ?: return
        val padding = 13f * resources.displayMetrics.density
        for (marker in photoLabels) {
            val point = projection.toScreenLocation(LatLng(marker.point.latitude, marker.point.longitude))
            if (point.x !in -padding..(width + padding) || point.y !in -padding..(height + padding)) continue
            labelPaint.textSize = labelSize
            val measured = labelPaint.measureText(marker.number)
            if (measured > 1.65f * padding) labelPaint.textSize *= 1.65f * padding / measured
            canvas.drawText(marker.number, point.x, point.y - (labelPaint.ascent() + labelPaint.descent()) / 2f, labelPaint)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        syncLifecycle(owner.lifecycle.currentState)
    }

    override fun onDetachedFromWindow() {
        attached = false
        syncLifecycle(owner.lifecycle.currentState)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        viewport = null
        requestRender()
    }

    override fun onStart(owner: LifecycleOwner) = syncLifecycle(Lifecycle.State.STARTED)
    override fun onResume(owner: LifecycleOwner) = syncLifecycle(Lifecycle.State.RESUMED)
    override fun onPause(owner: LifecycleOwner) = syncLifecycle(Lifecycle.State.STARTED)
    override fun onStop(owner: LifecycleOwner) = syncLifecycle(Lifecycle.State.CREATED)
    override fun onDestroy(owner: LifecycleOwner) = release()

    private fun syncLifecycle(state: Lifecycle.State) {
        if (released) return
        val shouldStart = attached && visibleTab && state.isAtLeast(Lifecycle.State.STARTED)
        val shouldResume = shouldStart && state.isAtLeast(Lifecycle.State.RESUMED)
        if (shouldStart && !started) {
            started = true
            onStart()
        }
        if (shouldResume && !resumed) {
            resumed = true
            onResume()
            requestRender()
        }
        if (!shouldResume && resumed) {
            resumed = false
            handler.removeCallbacks(updateMap)
            renderQueued = false
            onPause()
        }
        if (!shouldStart && started) {
            started = false
            onStop()
        }
    }

    fun release() {
        if (released) return
        syncLifecycle(Lifecycle.State.DESTROYED)
        released = true
        handler.removeCallbacks(updateMap)
        owner.lifecycle.removeObserver(this)
        context.applicationContext.unregisterComponentCallbacks(memoryCallbacks)
        nativeMap?.removeOnMapClickListener(tapListener)
        nativeMap?.removeOnCameraMoveListener(photoCameraListener)
        nativeMap?.removeOnCameraIdleListener(idleListener)
        removeOnDidFailLoadingMapListener(errorListener)
        nativeMap = null
        desired = null
        rendered = null
        onDestroy()
    }

    private fun requestRender() {
        if (released || !resumed || renderQueued) return
        renderQueued = true
        handler.post(updateMap)
    }

    private fun render() {
        if (released || !resumed || width == 0 || height == 0) return
        val map = nativeMap ?: return
        val content = desired ?: return
        val camera = content.camera
        if (camera != null && memory.lastCommand != camera) {
            memory = memory.copy(lastCommand = camera)
            saveCamera(memory)
            val target = CameraPosition.Builder(map.cameraPosition)
                .target(LatLng(camera.point.latitude, camera.point.longitude)).zoom(camera.zoom)
            camera.bearing?.let(target::bearing)
            map.moveCamera(CameraUpdateFactory.newCameraPosition(target.build()))
        }
        if (viewport == null) recordViewport(notify = false)
        if (loadingStyle) return
        if (requestedStyle != content.baseStyle) {
            rendered = null
            requestedStyle = content.baseStyle
            loadingStyle = true
            map.setStyle(Style.Builder().fromJson(content.baseStyle.json())) { style ->
                if (!released && map === nativeMap && map.style === style) {
                    loadingStyle = false
                    rendered = LiveStyle(style, content.baseStyle)
                    // MapLibre clears its style callback after it returns.
                    requestRender()
                }
            }
            return
        }
        val current = rendered?.takeIf { it.style === map.style } ?: return
        if (lastPackages != content.packages || lastViewport != viewport) {
            lastPackages = content.packages
            lastViewport = viewport
            nearby = visiblePackages(content.packages, viewport)
        }
        current.update(content, nearby)
        if (photoLabels.isNotEmpty()) invalidate()
    }

    private fun recordViewport(notify: Boolean) {
        val map = nativeMap ?: return
        if (released || !resumed || width == 0 || height == 0) return
        val position = map.cameraPosition
        val target = position.target ?: return
        val camera = MapCamera(target.point(), position.zoom, position.bearing)
        val visible = map.projection.visibleRegion.latLngBounds
        val updated = ViewArea(
            MapBounds(visible.longitudeWest, visible.latitudeSouth, visible.longitudeEast, visible.latitudeNorth),
            camera,
        )
        if (viewport == updated) return
        viewport = updated
        memory = memory.copy(visible = camera)
        saveCamera(memory)
        if (notify) {
            onCameraIdle(camera)
            requestRender()
        }
    }
}

private class LiveStyle(val style: Style, configuration: MapStyle) {
    private val sources = CadastralSources(style, configuration.dark, configuration.baseMap == BaseMap.SATELLITE)
    private var previous: MapContent? = null

    fun update(content: MapContent, nearby: List<MapPackage>) {
        sources.update(nearby, content.parcels)
        val old = previous
        if (old?.orthoOpacity != content.orthoOpacity) {
            style.getLayerAs<RasterLayer>(AGEA_LAYER)?.setProperties(rasterOpacity(content.orthoOpacity))
        }
        if (old?.selection != content.selection || old?.parcels?.visible != content.parcels.visible) {
            val geometry = content.selection.takeIf { content.parcels.visible } ?: EMPTY_COLLECTION
            style.getSourceAs<GeoJsonSource>(SELECTION_SOURCE)?.setGeoJson(geometry)
        }
        if (old?.gps != content.gps) style.getSourceAs<GeoJsonSource>(GPS_SOURCE)?.setGeoJson(content.gps.geoJson())
        if (old?.photos != content.photos) {
            style.getSourceAs<GeoJsonSource>(PHOTO_SOURCE)?.setGeoJson(photoGeoJson(photoMarkers(content.photos)))
        }
        if (old?.measurement != content.measurement || old.closeMeasurement != content.closeMeasurement) {
            style.getSourceAs<GeoJsonSource>(MEASUREMENT_SOURCE)
                ?.setGeoJson(measurementGeoJson(content.measurement, content.closeMeasurement))
        }
        previous = content
    }
}

private data class ViewArea(val bounds: MapBounds, val camera: MapCamera)

private fun visiblePackages(packages: List<MapPackage>, viewport: ViewArea?): List<MapPackage> {
    if (viewport == null || viewport.camera.zoom < 10.5) return emptyList()
    val expandedView = viewport.bounds.padded()
    val location = viewport.camera.point
    return packages.asSequence()
        .filter { it.bounds?.intersects(expandedView) != false }
        .distinctBy(MapPackage::key)
        .sortedBy { pkg ->
            pkg.bounds?.center?.let {
                val dx = it.longitude - location.longitude
                val dy = it.latitude - location.latitude
                dx * dx + dy * dy
            } ?: 0.0
        }
        .take(64)
        .sortedBy(MapPackage::key)
        .toList()
}

private fun mapOptions(context: Context, initialCamera: MapCamera): MapLibreMapOptions {
    MapLibre.getInstance(context.applicationContext)
    val density = context.resources.displayMetrics.density
    return MapLibreMapOptions.createFromAttributes(context)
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
        )
}

@Composable
private fun rememberInternetConnection(context: Context, active: Boolean): Boolean {
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    var connected by remember(manager) { mutableStateOf(manager.isOnline()) }
    DisposableEffect(manager, active) {
        if (!active) return@DisposableEffect onDispose { }
        val handler = Handler(Looper.getMainLooper())
        val refresh = Runnable { connected = manager.isOnline() }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { handler.post(refresh) }
            override fun onLost(network: Network) { handler.post(refresh) }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { handler.post(refresh) }
        }
        manager.registerDefaultNetworkCallback(callback, handler)
        refresh.run()
        onDispose {
            manager.unregisterNetworkCallback(callback)
            handler.removeCallbacks(refresh)
        }
    }
    return connected
}

private fun ConnectivityManager.isOnline(): Boolean {
    val capabilities = getNetworkCapabilities(activeNetwork) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

private fun LatLng.point() = MapPoint(longitude, latitude)
