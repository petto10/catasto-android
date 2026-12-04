package it.catastoitalia.app

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import it.catastoitalia.app.ui.DownloadArea
import it.catastoitalia.app.ui.DownloadItem
import it.catastoitalia.app.ui.DownloadPhase
import it.catastoitalia.app.ui.DownloadRegion
import it.catastoitalia.app.ui.DownloadTarget
import it.catastoitalia.app.ui.ExportFormat
import it.catastoitalia.app.ui.LocationStatus
import it.catastoitalia.app.ui.MapPreferences
import it.catastoitalia.app.ui.MeasureMode
import it.catastoitalia.app.ui.MeasurementReading
import it.catastoitalia.app.ui.ParcelInfo
import it.catastoitalia.app.ui.ParcelOrigin
import it.catastoitalia.app.ui.PositionCertainty
import it.catastoitalia.app.ui.ScreenState
import it.catastoitalia.app.ui.SearchQuery
import it.catastoitalia.app.ui.ThemeMode
import it.catastoitalia.cadastre.CadastreDatabase
import it.catastoitalia.cadastre.FIX_REFINEMENT_MILLIS
import it.catastoitalia.cadastre.FixRefinement
import it.catastoitalia.cadastre.FixRefinementFailure
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.GpsCatalog
import it.catastoitalia.cadastre.GpsFix
import it.catastoitalia.cadastre.Parcel
import it.catastoitalia.cadastre.ParcelKey
import it.catastoitalia.cadastre.ParcelQuery
import it.catastoitalia.cadastre.PositionAssessment
import it.catastoitalia.cadastre.Polygon
import it.catastoitalia.cadastre.Reliability
import it.catastoitalia.cadastre.PositionReason
import it.catastoitalia.cadastre.assessPosition
import it.catastoitalia.cadastre.distanceMeters
import it.catastoitalia.cadastre.refineFix
import it.catastoitalia.cadastre.measureAreaSquareMeters
import it.catastoitalia.cadastre.measurePathMeters
import it.catastoitalia.map.MapBounds
import it.catastoitalia.map.MapCamera
import it.catastoitalia.map.MapGps
import it.catastoitalia.map.MapPackage
import it.catastoitalia.map.MapPoint
import it.catastoitalia.map.downloadOfflineRoad
import it.catastoitalia.map.roadDownloadArea
import it.catastoitalia.packages.Bounds
import it.catastoitalia.packages.DownloadJob
import it.catastoitalia.packages.DownloadTarget as OfflineTarget
import it.catastoitalia.packages.InstalledMunicipality
import it.catastoitalia.packages.OfflinePackages
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyParcel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos

internal data class MapDisplay(
    val packages: List<MapPackage> = emptyList(),
    val selection: String? = null,
    val gps: MapGps? = null,
    val points: List<MapPoint> = emptyList(),
    val camera: MapCamera? = null,
    val roadFile: File? = null,
)

private const val SEARCH_LIMIT = 80
private const val FIX_QUERY_INTERVAL_MILLIS = 1_250L
private const val MAX_FIX_AGE_MILLIS = 10_000L
private const val BORDER_ALERT = "Sei vicino a un confine catastale. Rimani fermo per migliorare la rilevazione GPS."
private val ITALY_CAMERA = MapCamera(MapPoint(9.19, 45.46), 7.4)

internal class CatastoViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("catasto", Context.MODE_PRIVATE)
    private val packages = OfflinePackages(application)
    private val road = File(application.filesDir, "strade.pmtiles")
    private val _screen = MutableStateFlow(
        ScreenState(
            themeMode = preferences.enum("tema", ThemeMode.SYSTEM),
            showWelcome = !preferences.getBoolean("benvenuto", false),
            autoUpdates = packages.autoUpdate,
            vibrateOnParcelChange = preferences.getBoolean("vibrazione", false),
            mapPreferences = readMapPreferences(),
            favorites = readFavorites(),
            attribution = CADASTRE_ATTRIBUTION,
        ),
    )
    private val _map = MutableStateFlow(MapDisplay(roadFile = localRoad()))
    val screen = _screen.asStateFlow()
    val map = _map.asStateFlow()
    private var visibleCamera = ITALY_CAMERA
    private var nextRequest = 0L
    private var followLocation = false
    private var searchJob: Job? = null
    private var tapJob: Job? = null
    private var gpsJob: Job? = null
    private var manifestJob: Job? = null
    private var resampleJob: Job? = null
    private var roadJob: Job? = null
    private var gpsTimeout: Job? = null
    private var lastGps: GpsFix? = null
    private var lastReliable: ReliableMatch? = null
    private var pendingReliable: ReliableMatch? = null
    private var lastAssessment: PositionAssessment? = null
    private var lastPositionQuery = -FIX_QUERY_INTERVAL_MILLIS
    private var lastResample = -60_000L
    private var lastHeading = 0.0
    private var samples = mutableListOf<GpsFix>()
    private var measurePoints = emptyList<Coordinate>()
    private var selected: Parcel? = null
    private var selectedInfo: ParcelInfo? = null
    var pendingExport: Pair<ParcelInfo, ExportFormat>? = null
    private var downloadTreeKey: Any? = null
    private var lastMapError: String? = null
    val survey = SurveyCoordinator(
        application, viewModelScope, ::surveySnapshot,
        currentCandidates = { _screen.value.location.candidates },
        nearbyBoundaries = ::surveyMapContext,
        needsConfirmation = ::confirmSurveyReference,
        message = ::message,
    )

    init {
        viewModelScope.launch { survey.state.collect { value -> _screen.update { it.copy(survey = value) } } }
        viewModelScope.launch {
            combine(packages.catalog, packages.installed, packages.gpsCatalogs, packages.jobs) { a, b, c, d ->
                CatalogSnapshot(a, b, c, d)
            }.collect { snapshot ->
                updateDownloads(snapshot)
                _map.update { view ->
                    view.copy(packages = snapshot.installed.map { item ->
                        MapPackage(item.id.toString() + item.version, item.pmtiles, item.bounds.map())
                    })
                }
            }
        }
        refreshCatalog()
    }

    fun finishWelcome() {
        preferences.edit().putBoolean("benvenuto", true).apply()
        _screen.update { it.copy(showWelcome = false) }
    }

    fun setTheme(mode: ThemeMode) {
        preferences.edit().putString("tema", mode.name).apply()
        _screen.update { it.copy(themeMode = mode) }
    }

    fun setAutoUpdates(enabled: Boolean) {
        packages.setAutoUpdate(enabled)
        _screen.update { it.copy(autoUpdates = enabled) }
    }

    fun setVibration(enabled: Boolean) {
        preferences.edit().putBoolean("vibrazione", enabled).apply()
        _screen.update { it.copy(vibrateOnParcelChange = enabled) }
    }

    fun setMapPreferences(value: MapPreferences) {
        val north = _screen.value.mapPreferences.headingUp && !value.headingUp
        preferences.edit()
            .putString("base", value.baseMap.name)
            .putFloat("opacita", value.opacity)
            .putBoolean("particelle", value.showParcels)
            .putBoolean("fogli", value.showSheets)
            .putBoolean("etichette", value.showLabels)
            .putBoolean("orientamento", value.headingUp)
            .putBoolean("basi_online", value.onlineBasemaps)
            .apply()
        _screen.update { it.copy(mapPreferences = value.copy(offlineRoadMapName = localRoadName())) }
        if (north) _map.update { it.copy(camera = visibleCamera.copy(bearing = 0.0, requestId = ++nextRequest)) }
    }

    fun refreshCatalog() {
        if (manifestJob?.isActive == true) return
        manifestJob = viewModelScope.launch {
            _screen.update { it.copy(catalogLoading = true, catalogError = null) }
            try {
                packages.refreshManifest()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _screen.update { it.copy(catalogError = "Catalogo online non disponibile. Le mappe installate restano consultabili.") }
            } finally {
                _screen.update { it.copy(catalogLoading = false) }
            }
        }
    }

    fun download(target: DownloadTarget) {
        val request = target.offline()
        val estimate = packages.estimate(request)
        if (estimate != null && !estimate.enoughSpace) {
            message("Spazio libero insufficiente per scaricare e installare il pacchetto.")
            return
        }
        packages.download(request)
    }

    fun pauseDownload(target: DownloadTarget) = packages.pause(target.offline())
    fun resumeDownload(target: DownloadTarget) = packages.resume(target.offline())
    fun cancelDownload(target: DownloadTarget) = packages.cancel(target.offline())

    fun deleteDownload(target: DownloadTarget) {
        viewModelScope.launch {
            try {
                packages.remove(target.offline())
                val current = selectedInfo
                if (current != null && packages.installed.value.none { it.id.code == current.cadastralCode }) closeParcel()
                message("Dati locali eliminati.")
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message("Eliminazione non riuscita.")
            }
        }
    }

    fun search(query: SearchQuery) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val sheet = query.sheet.trim().toIntOrNull()
            if (query.sheet.isNotBlank() && sheet == null) {
                _screen.update { it.copy(searchRunning = false, searchError = "Inserisci un numero di foglio valido.", searchResults = emptyList()) }
                return@launch
            }
            val term = query.municipality.normalized()
            val sources = packages.installed.value.filter {
                term.isEmpty() || it.id.code.normalized() == term || it.name.normalized().contains(term)
            }
            _screen.update { it.copy(searchRunning = true, searchError = null, searchResults = emptyList(), searchTruncated = false) }
            if (sources.isEmpty()) {
                _screen.update { it.copy(searchRunning = false, searchError = "Scarica la cartografia del comune per cercare le particelle.") }
                return@launch
            }
            try {
                val results = withContext(Dispatchers.IO) {
                    buildList {
                        for (source in sources) {
                            if (size > SEARCH_LIMIT) break
                            source.database().use { database ->
                                val request = ParcelQuery(
                                    source.id.code, query.section.trim().ifEmpty { null }, sheet,
                                    query.parcel.trim().ifEmpty { null }, query.attachment.trim().ifEmpty { null },
                                    query.development.trim().ifEmpty { null },
                                )
                                addAll(database.search(request, SEARCH_LIMIT + 1 - size).map { it.info(source.name) })
                            }
                        }
                    }
                }
                _screen.update {
                    it.copy(searchResults = results.take(SEARCH_LIMIT), searchRunning = false, searchTruncated = results.size > SEARCH_LIMIT)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _screen.update { it.copy(searchRunning = false, searchError = "Impossibile interrogare la cartografia scaricata.") }
            }
        }
    }

    fun onMapClick(point: MapPoint) {
        val coordinate = Coordinate(point.longitude, point.latitude)
        val mode = _screen.value.measurement.mode
        if (mode != MeasureMode.NONE) {
            measurePoints = measurePoints + coordinate
            updateMeasurement(mode)
            return
        }
        tapJob?.cancel()
        tapJob = viewModelScope.launch {
            try {
                val candidates = withContext(Dispatchers.IO) {
                    packages.installed.value.asSequence().filter { it.bounds.near(coordinate, 0.1) }.flatMap { item ->
                        item.database().use { db ->
                            db.candidates(coordinate, 0.1).filter { it.contains }.map { it.parcel to item.name }
                        }.asSequence()
                    }.take(SEARCH_LIMIT).toList()
                }
                if (candidates.isEmpty()) {
                    closeParcel()
                    if (visibleCamera.zoom >= 13) message("Nessuna particella scaricata in questo punto.")
                } else if (candidates.size == 1) {
                    val (parcel, name) = candidates.first()
                    showParcel(parcel, name, center = false)
                } else {
                    val (parcel, name) = candidates.first()
                    showParcel(parcel, name, center = false)
                    _screen.update { state ->
                        state.copy(selectedParcelChoices = candidates.map { (entry, label) -> entry.info(label) })
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message("Impossibile interrogare la particella in questo punto.")
            }
        }
    }

    fun selectParcel(info: ParcelInfo) = selectParcel(info, fromGps = false)
    fun selectGpsParcel(info: ParcelInfo) = selectParcel(info, fromGps = true)

    private fun selectParcel(info: ParcelInfo, fromGps: Boolean) {
        tapJob?.cancel()
        tapJob = viewModelScope.launch {
            val parcel = loadParcel(info)
            if (parcel == null) {
                message("La geometria di questa particella richiede il pacchetto del comune.")
                return@launch
            }
            val origin = if (fromGps && reliableSelection(info.id)) ParcelOrigin.GPS else ParcelOrigin.MANUAL
            showParcel(parcel, info.municipality, center = true, origin = origin)
        }
    }

    fun closeParcel() {
        selected = null
        selectedInfo = null
        _map.update { it.copy(selection = null) }
        _screen.update { it.copy(selectedParcel = null, selectedParcelChoices = emptyList()) }
    }

    fun toggleFavorite(info: ParcelInfo) {
        val current = _screen.value.favorites
        val updated = if (current.any { it.id == info.id }) current.filterNot { it.id == info.id } else current + info
        preferences.edit().putString("preferiti", JSONArray(updated.map { it.json() }).toString()).apply()
        _screen.update { it.copy(favorites = updated) }
    }

    fun export(info: ParcelInfo, format: ExportFormat, uri: Uri) {
        viewModelScope.launch {
            try {
                val parcel = loadParcel(info)
                if (parcel == null) {
                    message("Scarica il pacchetto del comune per esportare la geometria.")
                    return@launch
                }
                withContext(Dispatchers.IO) {
                    requireNotNull(getApplication<Application>().contentResolver.openOutputStream(uri, "wt")).use {
                        parcel.export(format, it)
                    }
                }
                message("Geometria esportata in ${format.name}.")
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message("Esportazione non riuscita.")
            }
        }
    }

    fun setLocationEnabled(value: Boolean) {
        if (value) {
            followLocation = true
            val fix = lastGps?.takeIf { SystemClock.elapsedRealtime() - it.elapsedMillis <= MAX_FIX_AGE_MILLIS }
            if (fix != null) {
                move(fix.coordinate, 17.0)
                return
            }
            _screen.update { it.copy(location = LocationStatus(active = true, message = "Ricerca della posizione GPS…")) }
        } else {
            followLocation = false
            gpsJob?.cancel()
            gpsTimeout?.cancel()
            resampleJob?.cancel()
            lastGps = null
            lastReliable = null
            pendingReliable = null
            lastAssessment = null
            lastPositionQuery = -FIX_QUERY_INTERVAL_MILLIS
            _map.update { it.copy(gps = null) }
            _screen.update { it.copy(location = LocationStatus()) }
        }
    }

    fun locationMessage(value: String) {
        if (value == "Posizione GPS disattivata.") {
            gpsJob?.cancel()
            gpsTimeout?.cancel()
            resampleJob?.cancel()
            lastGps = null
            _map.update { it.copy(gps = null) }
            _screen.update { it.copy(location = LocationStatus(active = it.location.active, message = value)) }
        } else {
            _screen.update { it.copy(location = it.location.copy(message = value)) }
        }
    }

    fun onFix(fix: GpsFix) {
        if (!_screen.value.location.active || !fix.accuracyMeters.isFinite()) return
        val time = SystemClock.elapsedRealtime()
        if (time - fix.elapsedMillis !in 0..MAX_FIX_AGE_MILLIS) return
        val first = lastGps == null
        lastGps = fix
        if (resampleJob?.isActive == true && samples.lastOrNull()?.elapsedMillis != fix.elapsedMillis) samples.add(fix)
        _map.update { it.copy(gps = MapGps(fix.coordinate.point(), fix.accuracyMeters)) }
        if (first && followLocation) move(fix.coordinate, 17.0)
        else if (followLocation) move(fix.coordinate, visibleCamera.zoom)
        gpsTimeout?.cancel()
        gpsTimeout = viewModelScope.launch {
            delay((MAX_FIX_AGE_MILLIS - (time - fix.elapsedMillis)).coerceAtLeast(0L))
            lastGps = null
            _map.update { it.copy(gps = null) }
            _screen.update { state ->
                state.copy(location = LocationStatus(active = true, message = "Segnale GPS assente o non recente."))
            }
        }
        if (gpsJob?.isActive == true || resampleJob?.isActive == true || time - lastPositionQuery < FIX_QUERY_INTERVAL_MILLIS) return
        lastPositionQuery = time
        gpsJob = viewModelScope.launch {
            val assessment = position(fix) ?: return@launch
            if (SystemClock.elapsedRealtime() - fix.elapsedMillis > MAX_FIX_AGE_MILLIS || !_screen.value.location.active) return@launch
            showAssessment(assessment)
            val nearBoundary = assessment.nearBoundary
            if (assessment.status != Reliability.RELIABLE && nearBoundary && time - lastResample >= 60_000L) resample()
        }
    }

    fun onHeading(bearing: Double) {
        if (!_screen.value.mapPreferences.headingUp) return
        val delta = abs(bearing - lastHeading).let { minOf(it, 360 - it) }
        if (delta < 7) return
        lastHeading = bearing
        _map.update { it.copy(camera = visibleCamera.copy(bearing = bearing, requestId = ++nextRequest)) }
    }

    fun north() {
        if (_screen.value.mapPreferences.headingUp) setMapPreferences(_screen.value.mapPreferences.copy(headingUp = false))
        _map.update { it.copy(camera = visibleCamera.copy(bearing = 0.0, requestId = ++nextRequest)) }
    }

    fun onCameraIdle(camera: MapCamera) {
        val fix = lastGps
        if (followLocation && fix != null && distanceMeters(fix.coordinate, Coordinate(camera.point.longitude, camera.point.latitude)) > 60) {
            followLocation = false
        }
        visibleCamera = camera
    }

    fun onMapError(error: String) {
        if (lastMapError == error) return
        lastMapError = error
        message(error)
    }

    fun resample() {
        if (resampleJob?.isActive == true || !_screen.value.location.active) return
        resampleJob = viewModelScope.launch {
            lastResample = SystemClock.elapsedRealtime()
            samples = mutableListOf()
            lastGps?.takeIf { lastResample - it.elapsedMillis <= MAX_FIX_AGE_MILLIS }?.let(samples::add)
            try {
                while (true) {
                    val elapsed = SystemClock.elapsedRealtime() - lastResample
                    if (elapsed >= FIX_REFINEMENT_MILLIS) break
                    _screen.update { it.copy(location = it.location.copy(resampleProgress = elapsed / FIX_REFINEMENT_MILLIS.toFloat(), resampleResult = null)) }
                    delay(200)
                }
                val observations = samples.toList()
                val refinement = withContext(Dispatchers.Default) { refineFix(observations) }
                val usable = (refinement as? FixRefinement.Success)?.fix?.takeIf(::isFresh)
                val assessment = usable?.let { position(it) }
                if (assessment != null) showAssessment(assessment)
                val result = when (assessment?.status) {
                    Reliability.RELIABLE -> "Rilevazione migliorata. Una sola particella compatibile."
                    Reliability.CAUTION, Reliability.AMBIGUOUS ->
                        "L’incertezza persiste. Se possibile e in sicurezza, spostati verso l’interno della particella."
                    null -> when ((refinement as? FixRefinement.Rejected)?.reason) {
                        FixRefinementFailure.MOVEMENT -> "La posizione è cambiata durante la rilevazione. Fermati in un punto sicuro e riprova."
                        else -> "Campioni GPS insufficienti o non recenti. L’incertezza della posizione resta invariata."
                    }
                }
                _screen.update { it.copy(location = it.location.copy(resampleProgress = null, resampleResult = result)) }
            } finally {
                samples.clear()
                _screen.update { it.copy(location = it.location.copy(resampleProgress = null)) }
            }
        }
    }

    fun setMeasurement(mode: MeasureMode) {
        if (mode != _screen.value.measurement.mode) measurePoints = emptyList()
        updateMeasurement(mode)
    }

    fun undoMeasurement() {
        measurePoints = measurePoints.dropLast(1)
        updateMeasurement(_screen.value.measurement.mode)
    }

    fun clearMeasurement() {
        measurePoints = emptyList()
        updateMeasurement(_screen.value.measurement.mode)
    }

    fun getDirectionsTarget(info: ParcelInfo): Coordinate? {
        val lat = info.latitude ?: return null
        val lon = info.longitude ?: return null
        return Coordinate(lon, lat)
    }

    fun downloadRoadMap() {
        if (roadJob?.isActive == true) return
        val bounds = roadDownloadArea(visibleCamera.point)
        roadJob = viewModelScope.launch {
            _screen.update { it.copy(roadMapDownloadProgress = 0f) }
            try {
                downloadOfflineRoad(bounds, road) { progress ->
                    _screen.update { it.copy(roadMapDownloadProgress = progress.completedTiles / progress.totalTiles.toFloat()) }
                }
                refreshLocalRoad()
                message("Mappa stradale utilizzabile senza Internet.")
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message("Download della mappa stradale non riuscito. L’eventuale copia precedente è disponibile.")
            } finally {
                _screen.update { it.copy(roadMapDownloadProgress = null) }
            }
        }
    }

    fun removeRoadMap() {
        if (roadJob?.isActive == true) {
            roadJob?.cancel()
            return
        }
        road.delete()
        refreshLocalRoad()
    }

    fun message(value: String?) {
        _screen.update { it.copy(message = value) }
    }

    private fun updateMeasurement(mode: MeasureMode) {
        val length = measurePathMeters(measurePoints)
        val close = mode == MeasureMode.AREA && measurePoints.size >= 3
        val perimeter = if (close) length + distanceMeters(measurePoints.last(), measurePoints.first()) else length
        _screen.update {
            it.copy(measurement = MeasurementReading(mode, measurePoints.size, perimeter.takeIf { measurePoints.size >= 2 },
                measureAreaSquareMeters(measurePoints).takeIf { close }))
        }
        _map.update { it.copy(points = measurePoints.map(Coordinate::point)) }
    }

    private suspend fun position(fix: GpsFix): PositionAssessment? = try {
        withContext(Dispatchers.IO) {
            val radius = fix.accuracyMeters.coerceAtMost(150.0) + 35
            val availableCatalogs = packages.gpsCatalogs.value.filter { it.bounds.near(fix.coordinate, radius) }
            val installed = packages.installed.value
            val installedCodes = installed.map { it.id.code }.toSet()
            val published = packages.catalog.value?.regions.orEmpty().asSequence().flatMap { region ->
                region.areas.asSequence().flatMap { it.municipalities.asSequence() }
            }
            val known = availableCatalogs.flatMap { entry ->
                GpsCatalog(entry.database).use { it.candidates(fix.coordinate, radius) }
            }.map { match ->
                val oldCode = match.cadastralCode
                val activeCode = match.adminCadastralCode
                if (activeCode != null && oldCode != activeCode &&
                    published.none { it.id.code == oldCode } && oldCode !in installedCodes &&
                    (activeCode in installedCodes || published.any { it.id.code == activeCode })
                ) match.copy(cadastralCode = activeCode) else match
            }
            val sources = installed.filter { it.bounds.near(fix.coordinate, radius) }
            val databases = mutableListOf<CadastreDatabase>()
            try {
                sources.forEach { databases += it.database() }
                assessPosition(fix, databases, known, installedMunicipalities = installedCodes)
            } finally {
                databases.forEach { it.close() }
            }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        locationMessage("Impossibile interrogare la cartografia in corrispondenza del GPS.")
        null
    }

    private fun showAssessment(assessment: PositionAssessment) {
        lastAssessment = assessment
        val fix = assessment.fix
        val candidates = assessment.candidates.map { it.parcel.info(name(it.parcel.key.municipalityCode)) }
        val suggestion = findSuggestion(assessment)
        val certainty = when (assessment.status) {
            Reliability.RELIABLE -> PositionCertainty.RELIABLE
            Reliability.CAUTION -> if (assessment.nearBoundary) PositionCertainty.BORDER else PositionCertainty.CAUTION_GENERIC
            Reliability.AMBIGUOUS -> PositionCertainty.AMBIGUOUS
        }
        val localAdmin = assessment.missingMunicipalities.firstOrNull { it.contains }
        val hasCoverage = packages.gpsCatalogs.value.any { it.bounds.near(fix.coordinate, 0.0) }
        val description = when {
            assessment.accuracyTooLow -> "Precisione GPS insufficiente per individuare una particella."
            assessment.missingMunicipalities.isNotEmpty() && candidates.isNotEmpty() ->
                "La cartografia del comune adiacente non è disponibile."
            candidates.isNotEmpty() && !hasCoverage ->
                "Scarica l’indice GPS regionale per verificare la copertura dei comuni adiacenti."
            candidates.isNotEmpty() && assessment.nearBoundary -> BORDER_ALERT
            assessment.reason == PositionReason.INVALID_SOURCE_GEOMETRY -> "Geometria sorgente invalida. Verifica la posizione sulla mappa."
            candidates.size > 1 -> "Più particelle sono compatibili con questa posizione."
            localAdmin?.adminCadastralCode in setOf("E800", "L468") && suggestion == null ->
                "${localAdmin?.adminName} è nel catalogo GPS. La cartografia catastale di Trento non è pubblicata in Catasto Data."
            suggestion != null -> "Scarica la cartografia suggerita per identificare la particella."
            candidates.isEmpty() -> "Nessuna particella compatibile nella cartografia disponibile."
            else -> null
        }
        _screen.update { current ->
            current.copy(location = current.location.copy(
                active = true,
                message = description,
                municipality = candidates.firstOrNull()?.municipality ?: localAdmin?.adminName ?: suggestion?.title,
                precisionMetres = fix.accuracyMeters,
                borderMetres = assessment.boundaryDistanceMeters,
                nearBoundary = assessment.nearBoundary,
                certainty = certainty,
                candidates = candidates,
                suggestion = suggestion,
            ))
        }
        updateReliableTransition(assessment)
    }

    private fun updateReliableTransition(assessment: PositionAssessment) {
        val parcel = assessment.candidates.singleOrNull()?.parcel?.takeIf { assessment.status == Reliability.RELIABLE }
        if (parcel == null) {
            pendingReliable = null
            return
        }
        val current = ReliableMatch(parcel.key, parcel.reference)
        if (pendingReliable != current) {
            pendingReliable = current
            return
        }
        val previous = lastReliable
        lastReliable = current
        if (previous != null && previous != current &&
            (previous.key.version == current.key.version || previous.reference != current.reference ||
                previous.key.municipalityCode != current.key.municipalityCode)
        ) {
            message("Particella cambiata: ${parcel.number}, foglio ${parcel.sheet ?: "–"}.")
            if (_screen.value.vibrateOnParcelChange) vibrate()
        }
    }

    private fun reliableSelection(id: String): Boolean {
        val assessment = lastAssessment ?: return false
        return isFresh(assessment.fix) && assessment.status == Reliability.RELIABLE &&
            assessment.candidates.singleOrNull()?.parcel?.key?.identifier() == id
    }

    private fun confirmSurveyReference(reference: SurveyReference): Boolean {
        val scan = reference.fix ?: return false
        return scan.assessment != PositionCertainty.RELIABLE.name || !reliableSelection(reference.parcel.display().id)
    }

    private fun isFresh(fix: GpsFix): Boolean =
        SystemClock.elapsedRealtime() - fix.elapsedMillis in 0..MAX_FIX_AGE_MILLIS

    private fun surveyMapContext(saved: SurveyParcel): List<Polygon> {
        val longitude = saved.longitude ?: return emptyList()
        val latitude = saved.latitude ?: return emptyList()
        val source = packages.installed.value.firstOrNull {
            it.id.code == saved.cadastralCode && it.version == saved.sourceVersion
        } ?: return emptyList()
        return try {
            val site = Coordinate(longitude, latitude)
            source.database().use { database ->
                database.candidates(site, 30.0).asSequence()
                    .filter { it.parcel.key.fid != saved.sourceFid }
                    .sortedBy { it.distanceMeters }
                    .take(14)
                    .flatMap { it.parcel.geometry.asSequence() }
                    .take(20)
                    .toList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun surveySnapshot(info: ParcelInfo, requestedOrigin: ParcelOrigin): SurveyReference? {
        val timestamp = System.currentTimeMillis()
        val assessment = lastAssessment?.takeIf { isFresh(it.fix) }
        val observed = assessment?.fix ?: lastGps?.takeIf(::isFresh)
        val trustworthy = reliableSelection(info.id)
        val origin = if (requestedOrigin == ParcelOrigin.GPS && trustworthy) ParcelOrigin.GPS else ParcelOrigin.MANUAL
        val fix = observed?.let {
            val certainty = when (assessment?.status) {
                Reliability.RELIABLE -> if (trustworthy) PositionCertainty.RELIABLE else PositionCertainty.AMBIGUOUS
                Reliability.CAUTION -> if (assessment.nearBoundary) PositionCertainty.BORDER else PositionCertainty.CAUTION_GENERIC
                Reliability.AMBIGUOUS -> PositionCertainty.AMBIGUOUS
                null -> null
            }
            SurveyFix(it.coordinate.latitude, it.coordinate.longitude, it.accuracyMeters,
                timestamp - (SystemClock.elapsedRealtime() - it.elapsedMillis), certainty?.name, assessment?.boundaryDistanceMeters)
        }
        val parcel = loadParcel(info)?.takeIf { it.key.identifier() == info.id } ?: return null
        val installed = packages.installed.value.firstOrNull { it.id.code == parcel.key.municipalityCode && it.version == parcel.key.version }
        val province = installed?.provinceCode ?: packages.catalog.value?.regions.orEmpty().asSequence()
            .flatMap { it.areas.asSequence() }.flatMap { it.municipalities.asSequence() }
            .firstOrNull { it.id.code == parcel.key.municipalityCode }?.provinceCode
        val snapshot = withContext(Dispatchers.Default) {
            SurveyParcel(
                cadastralCode = parcel.key.municipalityCode,
                municipality = info.municipality,
                provinceCode = province,
                section = parcel.section,
                sheet = parcel.sheet,
                parcel = parcel.number,
                annex = parcel.annex,
                development = parcel.development,
                reference = parcel.reference,
                sourceVersion = parcel.key.version,
                sourceFid = parcel.key.fid,
                latitude = parcel.coordinate.latitude,
                longitude = parcel.coordinate.longitude,
                geometryGeoJson = parcel.geoJson().toString(),
                areaSquareMetres = parcel.areaSquareMeters,
                perimeterMetres = parcel.perimeterMeters,
                sourceDate = installed?.sourceDate,
                sourceBuiltAt = installed?.builtAt,
            )
        }
        return SurveyReference(snapshot, origin.storage(), fix, timestamp)
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        getApplication<Application>().getSystemService(Vibrator::class.java)
            ?.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun findSuggestion(assessment: PositionAssessment): DownloadItem? {
        val downloads = _screen.value.downloads
        val missing = assessment.missingMunicipalities.mapNotNull { it.cadastralCode }.toSet()
        val regions = packages.catalog.value?.regions.orEmpty()
        val position = assessment.fix.coordinate
        val installed = packages.installed.value
        val catalogInstalled = packages.gpsCatalogs.value
        val matchingRegion = regions.firstOrNull { it.bounds.near(position, assessment.fix.accuracyMeters) }
        val matchingDownloads = downloads.firstOrNull { it.item.target.region == matchingRegion?.key }
        val missingItem = matchingDownloads?.areas?.asSequence()?.flatMap { it.municipalities.asSequence() }
            ?.firstOrNull { it.target.municipality in missing && !it.isInstalled }
        if (missingItem != null) return missingItem
        if (matchingRegion != null && catalogInstalled.none { it.region == matchingRegion.key }) {
            return matchingDownloads?.catalog
        }
        if (matchingRegion == null || assessment.candidates.isNotEmpty()) return null
        val byBounds = matchingRegion.areas.asSequence().flatMap { it.municipalities.asSequence() }
            .filter { it.bounds.near(position, 0.0) && installed.none { local -> local.id == it.id } }
            .take(2).toList()
        val unique = byBounds.singleOrNull() ?: return null
        return matchingDownloads?.areas?.firstOrNull { it.item.target.area == unique.id.area }?.municipalities
            ?.firstOrNull { it.target.municipality == unique.id.code }
    }

    private fun showParcel(
        parcel: Parcel,
        municipality: String,
        center: Boolean,
        origin: ParcelOrigin = ParcelOrigin.MANUAL,
    ) {
        selected = parcel
        val info = parcel.info(municipality)
        selectedInfo = info
        _map.update { it.copy(selection = parcel.geoJson().toString()) }
        _screen.update { it.copy(selectedParcel = info, selectedParcelChoices = emptyList(), selectedParcelOrigin = origin) }
        if (center) {
            followLocation = false
            move(parcel.coordinate, 18.0)
        }
    }

    private fun move(point: Coordinate, zoom: Double) {
        val heading = lastHeading.takeIf { _screen.value.mapPreferences.headingUp }
        _map.update { it.copy(camera = MapCamera(point.point(), zoom, heading, ++nextRequest)) }
    }

    private suspend fun loadParcel(info: ParcelInfo): Parcel? {
        selected?.takeIf { it.key.identifier() == info.id }?.let { return it }
        return try {
            withContext(Dispatchers.IO) {
                val codes = info.id.split('|', limit = 3)
                val source = packages.installed.value.firstOrNull { it.id.code == info.cadastralCode } ?: return@withContext null
                source.database().use { db ->
                    if (codes.size == 3 && codes[1] == source.version) {
                        codes[2].toLongOrNull()?.let { db.find(it) }
                    } else {
                        val query = ParcelQuery(source.id.code, info.section, info.sheet.toIntOrNull(), info.parcel,
                            info.attachment, info.development)
                        db.search(query, 100).filter { it.reference == info.reference }.singleOrNull()
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    private fun name(code: String): String = packages.installed.value.firstOrNull { it.id.code == code }?.name ?: code

    private fun localRoad(): File? = road.takeIf(File::isFile)
    private fun localRoadName(): String? = "OpenFreeMap · Area scaricata".takeIf { localRoad() != null }

    private fun refreshLocalRoad() {
        _map.update { it.copy(roadFile = localRoad()) }
        _screen.update { it.copy(mapPreferences = it.mapPreferences.copy(offlineRoadMapName = localRoadName())) }
    }

    private fun readMapPreferences() = MapPreferences(
        baseMap = preferences.enum("base", it.catastoitalia.app.ui.BaseMap.ROAD),
        opacity = preferences.getFloat("opacita", 0.9f),
        showParcels = preferences.getBoolean("particelle", true),
        showSheets = preferences.getBoolean("fogli", true),
        showLabels = preferences.getBoolean("etichette", true),
        headingUp = preferences.getBoolean("orientamento", false),
        onlineBasemaps = preferences.getBoolean("basi_online", true),
        offlineRoadMapName = localRoadName(),
    )

    private fun readFavorites(): List<ParcelInfo> = runCatching {
        val values = JSONArray(preferences.getString("preferiti", "[]"))
        List(values.length()) { values.getJSONObject(it).parcelInfo() }
    }.getOrDefault(emptyList())

    private fun updateDownloads(snapshot: CatalogSnapshot) {
        if (snapshot == downloadTreeKey) return
        downloadTreeKey = snapshot
        val catalog = snapshot.catalog ?: return
        val installed = snapshot.installed.associateBy { it.id }
        val jobs = snapshot.jobs.associateBy { it.target }
        val catalogLocal = snapshot.gps.associateBy { it.region }
        val regions = catalog.regions.map { region ->
            val total = region.areas.sumOf { it.municipalities.size }
            val localCount = snapshot.installed.count { it.id.region == region.key }
            val regionTarget = DownloadTarget(region.key)
            val areas = region.areas.map { area ->
                val areaTarget = DownloadTarget(region.key, area.code)
                val municipalities = area.municipalities.map { municipality ->
                    val local = installed[municipality.id]
                    val target = DownloadTarget(region.key, area.code, municipality.id.code)
                    item(municipality.name, target, municipality.downloadBytes, if (local == null) 0 else 1, 1, jobs,
                        local?.version ?: municipality.packageVersion, local?.sourceDate ?: municipality.sourceDate,
                        local != null && local.version != municipality.packageVersion)
                }
                DownloadArea(
                    item(area.name, areaTarget, catalog.downloadBytes(areaTarget.offline()), municipalities.count { it.isInstalled },
                        municipalities.size, jobs, update = municipalities.any { it.updateAvailable }),
                    municipalities,
                )
            }
            val gps = region.gpsCatalog?.let { remote ->
                val target = DownloadTarget(region.key, catalog = true)
                val local = catalogLocal[region.key]
                item("Indice GPS · ${region.name}", target, catalog.downloadBytes(target.offline()), if (local == null) 0 else 1,
                    1, jobs, local?.version ?: remote.version, local?.builtAt ?: remote.builtAt,
                    local != null && local.version != remote.version)
            }
            DownloadRegion(
                item(region.name, regionTarget, catalog.downloadBytes(regionTarget.offline()), localCount, total, jobs,
                    update = areas.any { it.item.updateAvailable }),
                gps,
                areas,
            )
        }
        _screen.update { it.copy(downloads = regions) }
    }

    private fun item(
        name: String,
        target: DownloadTarget,
        bytes: Long?,
        installed: Int,
        count: Int,
        jobs: Map<OfflineTarget, DownloadJob>,
        version: String? = null,
        date: String? = null,
        update: Boolean = false,
    ): DownloadItem {
        val job = jobs[target.offline()]
        val phase = when (job?.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> DownloadPhase.QUEUED
            WorkInfo.State.RUNNING -> if (job.totalBytes > 0 && job.downloadedBytes >= job.totalBytes) DownloadPhase.INSTALLING else DownloadPhase.DOWNLOADING
            WorkInfo.State.FAILED -> DownloadPhase.FAILED
            WorkInfo.State.CANCELLED -> if (job.paused) DownloadPhase.PAUSED else DownloadPhase.IDLE
            else -> DownloadPhase.IDLE
        }
        val progress = job?.totalBytes?.takeIf { it > 0 }?.let { (job.downloadedBytes.toDouble() / it).toFloat().coerceIn(0f, 1f) }
        return DownloadItem(name, target, bytes, installed, count, version, date, phase, progress, job?.message, update)
    }
}

private data class CatalogSnapshot(
    val catalog: it.catastoitalia.packages.PackageCatalog?,
    val installed: List<InstalledMunicipality>,
    val gps: List<it.catastoitalia.packages.InstalledGpsCatalog>,
    val jobs: List<DownloadJob>,
)

private fun DownloadTarget.offline() = OfflineTarget(region, area, municipality, catalog)
private fun InstalledMunicipality.database() = CadastreDatabase(gpkg, id.code, version)
private fun Bounds.map() = MapBounds(west, south, east, north)
private fun Coordinate.point() = MapPoint(longitude, latitude)

private fun Bounds.near(point: Coordinate, radius: Double): Boolean {
    val latitudeRadius = radius / 110_000
    val scale = abs(cos(Math.toRadians(point.latitude))).coerceAtLeast(0.005)
    val longitudeRadius = latitudeRadius / scale
    return point.longitude in (west - longitudeRadius)..(east + longitudeRadius) &&
        point.latitude in (south - latitudeRadius)..(north + latitudeRadius)
}

private fun ParcelKey.identifier() = "$municipalityCode|$version|$fid"

private fun Parcel.info(municipality: String) = ParcelInfo(
    key.identifier(), municipality, sheet?.toString() ?: "–", number, key.municipalityCode,
    section.ifBlank { null }, annex.ifBlank { null }, development.ifBlank { null }, reference,
    areaSquareMeters, perimeterMeters, coordinate.latitude, coordinate.longitude, repaired,
)

private inline fun <reified T : Enum<T>> android.content.SharedPreferences.enum(key: String, fallback: T): T =
    enumValues<T>().firstOrNull { it.name == getString(key, null) } ?: fallback

private fun String.normalized(): String = Normalizer.normalize(trim(), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").uppercase(Locale.ROOT)

private fun ParcelInfo.json() = JSONObject()
    .put("id", id).put("municipality", municipality).put("sheet", sheet).put("parcel", parcel)
    .put("code", cadastralCode).put("section", section).put("annex", attachment)
    .put("development", development).put("reference", reference)
    .put("area", areaSquareMetres).put("perimeter", perimeterMetres)
    .put("lat", latitude).put("lon", longitude).put("invalid", invalidGeometry)

private fun JSONObject.parcelInfo() = ParcelInfo(
    getString("id"), getString("municipality"), getString("sheet"), getString("parcel"),
    optional("code"), optional("section"), optional("annex"), optional("development"), optional("reference"),
    optDouble("area").takeIf(Double::isFinite), optDouble("perimeter").takeIf(Double::isFinite),
    optDouble("lat").takeIf(Double::isFinite), optDouble("lon").takeIf(Double::isFinite), optBoolean("invalid"),
)

private fun JSONObject.optional(name: String) = if (isNull(name)) null else getString(name)

private data class ReliableMatch(val key: ParcelKey, val reference: String)
