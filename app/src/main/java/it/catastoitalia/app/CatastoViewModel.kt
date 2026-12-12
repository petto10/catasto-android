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
import it.catastoitalia.app.diagnostics.DiagnosticProblem
import it.catastoitalia.app.diagnostics.Diagnostics
import it.catastoitalia.app.ui.DownloadArea
import it.catastoitalia.app.ui.DownloadItem
import it.catastoitalia.app.ui.DownloadPhase
import it.catastoitalia.app.ui.DownloadRegion
import it.catastoitalia.app.ui.DownloadTarget
import it.catastoitalia.app.ui.ExportFormat
import it.catastoitalia.app.ui.GpsSignal
import it.catastoitalia.app.ui.AcquisitionStatus
import it.catastoitalia.app.ui.ActiveInspection
import it.catastoitalia.app.ui.CaptureStart
import it.catastoitalia.app.ui.InspectionParcelInfo
import it.catastoitalia.app.ui.InspectionParcelOffer
import it.catastoitalia.app.ui.GnssDuration
import it.catastoitalia.app.ui.GnssSnapshot
import it.catastoitalia.app.ui.LocationStatus
import it.catastoitalia.app.ui.MapPreferences
import it.catastoitalia.app.ui.MeasureMode
import it.catastoitalia.app.ui.MeasurementReading
import it.catastoitalia.app.ui.ParcelInfo
import it.catastoitalia.app.ui.ParcelOrigin
import it.catastoitalia.app.ui.PositionCertainty
import it.catastoitalia.app.ui.RecordedFix
import it.catastoitalia.app.ui.SurveyGpsMatch
import it.catastoitalia.app.ui.SurveyGpsObservation
import it.catastoitalia.app.ui.ScreenState
import it.catastoitalia.app.ui.SearchQuery
import it.catastoitalia.app.ui.ThemeMode
import it.catastoitalia.cadastre.CadastreDatabase
import it.catastoitalia.cadastre.FixRefinement
import it.catastoitalia.cadastre.FixRefinementFailure
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.GpsCatalog
import it.catastoitalia.cadastre.GpsFix
import it.catastoitalia.cadastre.MAX_PARCEL_GPS_ACCURACY_METERS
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
import it.catastoitalia.map.MapPhoto
import it.catastoitalia.map.MapPoint
import it.catastoitalia.map.downloadOfflineRoad
import it.catastoitalia.map.roadDownloadArea
import it.catastoitalia.packages.Bounds
import it.catastoitalia.packages.DownloadJob
import it.catastoitalia.packages.DownloadTarget as OfflineTarget
import it.catastoitalia.packages.InstalledGpsCatalog
import it.catastoitalia.packages.InstalledMunicipality
import it.catastoitalia.packages.OfflinePackages
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    val inspectionPhotos: List<MapPhoto> = emptyList(),
)

private const val SEARCH_LIMIT = 80
private const val FIX_QUERY_INTERVAL_MILLIS = 1_250L
private const val STATIONARY_QUERY_INTERVAL_MILLIS = 4_000L
private const val BORDER_ALERT = "Sei vicino a un confine catastale. Rimani fermo per migliorare la rilevazione GPS."
private val ITALY_CAMERA = MapCamera(MapPoint(9.19, 45.46), 7.4)

internal class CatastoViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("catasto", Context.MODE_PRIVATE)
    private val inspectionSession = ActiveInspectionSession(application)
    private val inspectionArchive = SurveyStore(application)
    private val inspectionTransition = InspectionParcelTransition()
    private var inspectionTracking = false
    private var inspectionMapVisible = false
    private var inspectionOwnsLocation = false
    private var inspectionOfferJob: Job? = null
    private var inspectionCandidateId: String? = null
    private val termsStore = TermsAcceptanceStore(application)
    private val _termsAcceptance = MutableStateFlow(termsStore.readCurrent())
    val termsAcceptance = _termsAcceptance.asStateFlow()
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
            activeInspection = inspectionSession.current,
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
    private val gpsFixFilter = GpsFixFilter()
    private val gpsQueryMutex = Mutex()
    private var lastGps: GpsFix? = null
    private var refinedSurveyFix: GpsFix? = null
    private var pendingSurveyAcquisition: GnssDuration? = null
    private var providerReady = false
    private var pendingGpsJump = false
    private var lastReliable: ReliableMatch? = null
    private var pendingReliable: ReliableMatch? = null
    private var lastAssessment: PositionAssessment? = null
    private var lastPositionQuery = -FIX_QUERY_INTERVAL_MILLIS
    private var lastResample = -60_000L
    private var lastHeading = 0.0
    private var refinementWindow: RefinementWindow? = null
    private var gpsPackageInventory: GpsPackageInventory? = null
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
        onInspectionParcelConfirmed = ::confirmActiveInspectionReference,
    )

    init {
        viewModelScope.launch {
            survey.state.collect { value ->
                val active = inspectionSession.current
                if (active != null && _screen.value.survey.inspections.any { it.id == active.id } &&
                    value.inspections.none { it.id == active.id }) endActiveInspection()
                if (active != null && value.inspections.any { inspection ->
                    inspection.id == active.id && inspection.parcels.none { it.id == active.entryId }
                }) inspectionSession.confirmReference(active.id, null)
                _screen.update { it.copy(survey = value) }
                syncInspectionLocation()
                updateActiveInspection()
            }
        }
        viewModelScope.launch {
            combine(packages.catalog, packages.installed, packages.gpsCatalogs, packages.jobs) { a, b, c, d ->
                CatalogSnapshot(a, b, c, d)
            }.collect { snapshot ->
                val inventory = GpsPackageInventory(snapshot.installed, snapshot.gps)
                if (gpsPackageInventory != inventory) {
                    if (gpsPackageInventory?.municipalities != inventory.municipalities) {
                        _map.update { view ->
                            view.copy(packages = inventory.municipalities.map { item ->
                                MapPackage(item.id.toString() + item.version, item.pmtiles, item.bounds.map())
                            })
                        }
                    }
                    gpsPackageInventory = inventory
                    gpsJob?.cancel()
                    gpsJob = null
                    lastPositionQuery = -FIX_QUERY_INTERVAL_MILLIS
                    if (!pendingGpsJump) lastGps?.takeIf(::isFresh)?.let { fix ->
                        clearPositionAssessment(fix)
                        queryPosition(fix, SystemClock.elapsedRealtime())
                    }
                }
                updateDownloads(snapshot)
            }
        }
        refreshCatalog()
    }

    fun acceptTerms() {
        if (_termsAcceptance.value != null) return
        viewModelScope.launch {
            try {
                _termsAcceptance.value = withContext(Dispatchers.IO) { termsStore.accept() }
                refreshCatalog()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message("Accettazione delle condizioni non salvata. Riprova.")
            }
        }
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
            .putFloat("opacita_ortofoto", value.orthoOpacity)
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
        if (_termsAcceptance.value == null || manifestJob?.isActive == true) return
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
        val coordinate = point.cadastralCoordinate() ?: return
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

    fun startActiveInspection(id: String, hasPermission: Boolean) {
        if (_screen.value.survey.inspections.none { it.id == id }) return
        if (inspectionSession.current?.id != id || inspectionSession.current?.running != true) resetInspectionTransition()
        inspectionSession.start(id, System.currentTimeMillis())
        setInspectionTracking(hasPermission)
    }

    fun pauseActiveInspection() {
        inspectionSession.pause(System.currentTimeMillis())
        setInspectionTracking(false)
    }

    fun endActiveInspection() {
        inspectionSession.end()
        resetInspectionTransition()
        setInspectionTracking(false)
        closeInspectionPhoto()
    }

    fun setInspectionMapVisible(visible: Boolean) {
        if (inspectionMapVisible == visible) return
        inspectionMapVisible = visible
        if (!visible) interruptInspectionTracking()
        syncInspectionLocation()
    }

    fun setInspectionTracking(enabled: Boolean) {
        inspectionTracking = enabled && inspectionSession.current?.running == true
        if (!inspectionTracking) interruptInspectionTracking()
        syncInspectionLocation()
        updateActiveInspection()
    }

    private fun syncInspectionLocation() {
        val needed = inspectionTracking && inspectionMapVisible
        if (needed && !_screen.value.location.active) {
            inspectionOwnsLocation = true
            ensureGnssMonitoring()
        } else if (!needed && inspectionOwnsLocation && refinementWindow == null && pendingSurveyAcquisition == null &&
            _screen.value.survey.capturePrompt == null) {
            inspectionOwnsLocation = false
            stopLocation()
        }
    }

    private fun updateActiveInspection() {
        val active = inspectionSession.current
            ?.takeIf { session -> _screen.value.survey.inspections.any { it.id == session.id } }
            ?.copy(tracking = inspectionTracking)
        _screen.update { screen ->
            screen.copy(activeInspection = active, survey = screen.survey.copy(
                activeInspectionId = active?.id, activeInspectionPaused = active != null && !active.running,
            ))
        }
        val photos = inspectionArchive.inspections.value.firstOrNull { it.id == active?.id }
            ?.photosInReportOrder().orEmpty().mapIndexedNotNull { index, photo ->
                val fix = photo.shotFix ?: photo.operatorFix ?: return@mapIndexedNotNull null
                MapPhoto(photo.id, index + 1, MapPoint(fix.longitude, fix.latitude), photo.shotFix == null)
            }
        _map.update { it.copy(inspectionPhotos = photos) }
    }

    private fun confirmActiveInspectionReference(inspectionId: String, entryId: String) {
        if (inspectionSession.current?.id != inspectionId) return
        inspectionSession.confirmReference(inspectionId, entryId)
        dismissInspectionOffer()
        updateActiveInspection()
    }

    fun useActiveInspectionParcel(parcel: ParcelInfo, origin: ParcelOrigin) {
        val active = inspectionSession.current?.takeIf { it.running } ?: return
        val existing = _screen.value.survey.inspections.firstOrNull { it.id == active.id }
            ?.parcels?.firstOrNull { it.reference.parcel.id == parcel.id }
        if (existing != null) {
            confirmActiveInspectionReference(active.id, existing.id)
            message("Mappale già presente. Riferimento del sopralluogo selezionato.")
        } else survey.actions.onAddInspectionParcel(active.id, parcel, origin)
    }

    private fun considerInspectionParcel(assessment: PositionAssessment, candidates: List<ParcelInfo>) {
        val active = inspectionSession.current?.takeIf { it.running && inspectionTracking && inspectionMapVisible } ?: return
        val candidate = candidates.singleOrNull()?.takeIf {
            assessment.status == Reliability.RELIABLE && !assessment.nearBoundary
        }
        if (inspectionCandidateId != candidate?.id) invalidateInspectionOffer()
        inspectionCandidateId = candidate?.id
        val confirmed = _screen.value.survey.inspections.firstOrNull { it.id == active.id }
            ?.parcels?.firstOrNull { it.id == active.entryId }?.reference?.parcel?.id
        if (!inspectionTransition.observe(candidate?.id, assessment.fix.elapsedMillis, confirmed) || candidate == null) return
        inspectionOfferJob = viewModelScope.launch {
            val reference = surveySnapshot(candidate, ParcelOrigin.GPS) ?: return@launch
            val existing = inspectionArchive.findInspectionParcel(active.id, reference.parcel)
            if (!reliableSelection(candidate.id) || !inspectionTracking || !inspectionMapVisible ||
                inspectionSession.current?.takeIf { it.running }?.id != active.id ||
                (existing != null && existing.id == inspectionSession.current?.entryId)) return@launch
            val fix = reference.fix?.takeIf { it.assessment == PositionCertainty.RELIABLE.name } ?: return@launch
            _screen.update { it.copy(inspectionOffer = InspectionParcelOffer(candidate, fix.display(), existing?.id, confirmed == null)) }
            if (_screen.value.vibrateOnParcelChange) vibrate()
        }
    }

    fun acceptInspectionOffer(takePhoto: Boolean) {
        val offer = _screen.value.inspectionOffer ?: return
        val active = inspectionSession.current?.takeIf(ActiveInspection::running) ?: return
        dismissInspectionOffer()
        viewModelScope.launch {
            try {
                val reference = surveySnapshot(offer.parcel, ParcelOrigin.GPS)
                if (!reliableSelection(offer.parcel.id) || reference?.fix?.assessment != PositionCertainty.RELIABLE.name) {
                    message("La posizione è cambiata. Seleziona il mappale sulla mappa o migliora la rilevazione GNSS.")
                    return@launch
                }
                if (inspectionSession.current?.takeIf(ActiveInspection::running)?.id != active.id) return@launch
                val entry = inspectionArchive.attachOrReuseEntry(active.id, reference.parcel, reference.origin, reference.fix, reference.recordedAt)
                if (inspectionSession.current?.takeIf(ActiveInspection::running)?.id != active.id) return@launch
                confirmActiveInspectionReference(active.id, entry.id)
                if (takePhoto) survey.actions.onPrepareCapture(CaptureStart(inspectionId = active.id, inspectionParcelId = entry.id))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message("Impossibile aggiungere il mappale al sopralluogo.")
            }
        }
    }

    fun dismissInspectionOffer() = invalidateInspectionOffer()

    private fun invalidateInspectionOffer() {
        inspectionOfferJob?.cancel()
        inspectionOfferJob = null
        if (_screen.value.inspectionOffer != null) _screen.update { it.copy(inspectionOffer = null) }
    }

    private fun interruptInspectionTracking() {
        inspectionCandidateId = null
        invalidateInspectionOffer()
        inspectionTransition.observe(null, 0, null)
    }

    private fun resetInspectionTransition() {
        interruptInspectionTracking()
        inspectionTransition.restart()
    }

    fun showInspectionPhotos(ids: List<String>) {
        _screen.update { it.copy(inspectionPhotoIds = ids) }
    }

    fun closeInspectionPhoto() = showInspectionPhotos(emptyList())

    fun showArchivedInspectionParcel(entry: InspectionParcelInfo) {
        val info = entry.reference.parcel
        val geometry = entry.geometryGeoJson
        val lon = info.longitude
        val lat = info.latitude
        if (geometry == null || lon == null || lat == null) {
            selectParcel(info)
            return
        }
        closeParcel()
        followLocation = false
        _map.update { it.copy(selection = geometry) }
        move(Coordinate(lon, lat), 18.0)
    }

    fun setLocationEnabled(value: Boolean) {
        if (value) {
            inspectionOwnsLocation = false
            followLocation = true
            if (_screen.value.location.active && pendingGpsJump) return
            val fix = lastGps?.takeIf(::isFresh)
            if (fix != null) {
                move(fix.coordinate, if (fix.accuracyMeters > MAX_PARCEL_GPS_ACCURACY_METERS) 13.0 else 17.0)
                return
            }
            if (!_screen.value.location.active) {
                _screen.update { it.copy(location = LocationStatus(active = true, signal = GpsSignal.SEARCHING)) }
            }
        } else {
            setInspectionTracking(false)
            stopLocation()
        }
    }

    private fun stopLocation() {
        followLocation = false
        lastReliable = null
        pendingSurveyAcquisition = null
        resetLocation()
        _screen.update { it.copy(location = LocationStatus()) }
    }

    fun startSurveyAcquisition(duration: GnssDuration = GnssDuration.RAPID) {
        if (providerReady) {
            startRefinement(duration)
        } else {
            pendingSurveyAcquisition = duration
            ensureGnssMonitoring()
        }
    }

    fun startGnssMonitoring() {
        inspectionOwnsLocation = false
        ensureGnssMonitoring()
    }

    private fun ensureGnssMonitoring() {
        if (!_screen.value.location.active) {
            _screen.update { it.copy(location = LocationStatus(active = true, signal = GpsSignal.SEARCHING)) }
        }
    }

    fun onGnssStatus(snapshot: GnssSnapshot) {
        if (_screen.value.location.active) {
            _screen.update { it.copy(location = it.location.copy(gnss = snapshot)) }
        }
    }

    fun surveyLocationPermissionDenied() {
        pendingSurveyAcquisition = null
        _screen.update { it.copy(location = it.location.copy(
            signal = GpsSignal.PRECISE_PERMISSION_REQUIRED,
            message = "Posizione precisa non autorizzata. Puoi confermare il salvataggio senza GPS.",
        )) }
    }

    fun pauseLocation() {
        if (!_screen.value.location.active) return
        resetLocation()
        _screen.update { it.copy(location = LocationStatus(active = true, signal = GpsSignal.SEARCHING)) }
    }

    fun onDeviceGpsStatus(status: DeviceGpsStatus) {
        if (!_screen.value.location.active) return
        when (status) {
            DeviceGpsStatus.SEARCHING -> {
                resetLocation()
                providerReady = true
                _screen.update { it.copy(location = LocationStatus(active = true, signal = GpsSignal.SEARCHING)) }
                expireLocationAfter(MAX_FIX_AGE_MILLIS)
                val duration = pendingSurveyAcquisition
                pendingSurveyAcquisition = null
                if (duration != null) startRefinement(duration)
            }
            DeviceGpsStatus.PRECISE_PERMISSION_REQUIRED -> {
                pendingSurveyAcquisition = null
                resetLocation()
                _screen.update { it.copy(location = LocationStatus(active = true, signal = GpsSignal.PRECISE_PERMISSION_REQUIRED)) }
            }
            DeviceGpsStatus.DISABLED, DeviceGpsStatus.UNAVAILABLE -> {
                pendingSurveyAcquisition = null
                resetLocation()
                val message = if (status == DeviceGpsStatus.DISABLED) "Attiva la posizione GPS nelle impostazioni del dispositivo."
                    else "Ricevitore GPS non disponibile."
                _screen.update { it.copy(location = LocationStatus(active = true, signal = GpsSignal.UNAVAILABLE, message = message)) }
            }
        }
    }

    fun onFix(fix: GpsFix) {
        if (!_screen.value.location.active) return
        val time = SystemClock.elapsedRealtime()
        when (gpsFixFilter.evaluate(fix, time)) {
            GpsFixFilter.Decision.IGNORE -> return
            GpsFixFilter.Decision.UNCONFIRMED_JUMP -> {
                interruptInspectionTracking()
                pendingGpsJump = true
                pendingReliable = null
                refinedSurveyFix = null
                clearPositionAssessment(signal = GpsSignal.UNSTABLE)
                _map.update { it.copy(gps = null) }
                return
            }
            GpsFixFilter.Decision.ACCEPT -> pendingGpsJump = false
        }
        val previous = lastGps
        lastGps = fix
        if (refinedSurveyFix?.covers(fix) == false) refinedSurveyFix = null
        refinementWindow?.let { window ->
            if (fix.elapsedMillis in window.startedAt..window.effectiveEndMillis) window.samples.add(fix)
        }
        if (lastAssessment?.fix?.covers(fix) != true) clearPositionAssessment(fix)
        else _screen.update { state ->
            state.copy(location = state.location.copy(precisionMetres = fix.accuracyMeters, signal = fix.signal(),
                surveyObservation = surveyObservation()))
        }
        _map.update { it.copy(gps = MapGps(fix.coordinate.point(), fix.accuracyMeters)) }
        if (followLocation) {
            if ((previous == null || previous.accuracyMeters > MAX_PARCEL_GPS_ACCURACY_METERS) &&
                fix.accuracyMeters <= MAX_PARCEL_GPS_ACCURACY_METERS
            ) move(fix.coordinate, 17.0)
            else if (previous == null) move(fix.coordinate, 13.0)
            else if (distanceMeters(fix.coordinate, Coordinate(visibleCamera.point.longitude, visibleCamera.point.latitude)) >
                (fix.accuracyMeters / 2).coerceIn(2.0, 25.0)
            ) move(fix.coordinate, visibleCamera.zoom)
        }
        expireLocationAfter(MAX_FIX_AGE_MILLIS - (time - fix.elapsedMillis))
        queryPosition(fix, time)
    }

    private fun resetLocation() {
        interruptInspectionTracking()
        gpsJob?.cancel()
        gpsJob = null
        gpsTimeout?.cancel()
        resampleJob?.cancel()
        resampleJob = null
        refinementWindow = null
        gpsFixFilter.reset()
        pendingGpsJump = false
        lastGps = null
        refinedSurveyFix = null
        providerReady = false
        lastAssessment = null
        pendingReliable = null
        lastPositionQuery = -FIX_QUERY_INTERVAL_MILLIS
        _map.update { it.copy(gps = null) }
    }

    private fun expireLocationAfter(delayMillis: Long) {
        gpsTimeout?.cancel()
        gpsTimeout = viewModelScope.launch {
            delay(delayMillis)
            lastGps = null
            refinedSurveyFix = null
            pendingGpsJump = false
            pendingReliable = null
            interruptInspectionTracking()
            clearPositionAssessment()
            _map.update { it.copy(gps = null) }
        }
    }

    private fun clearPositionAssessment(
        fix: GpsFix? = null,
        message: String? = null,
        signal: GpsSignal = fix?.signal() ?: GpsSignal.NO_RECENT_FIX,
    ) {
        lastAssessment = null
        _screen.update { state ->
            state.copy(location = LocationStatus(
                active = true,
                signal = signal,
                precisionMetres = fix?.accuracyMeters,
                message = message,
                resampleProgress = state.location.resampleProgress,
                resampleResult = state.location.resampleResult,
                resampleAccuracyMetres = state.location.resampleAccuracyMetres,
                surveyObservation = surveyObservation(),
                acquisition = state.location.acquisition,
                gnss = state.location.gnss,
            ))
        }
    }

    private fun queryPosition(fix: GpsFix, time: Long) {
        if (gpsJob?.isActive == true || _screen.value.location.acquisition?.finishing == true) return
        val stable = lastAssessment?.let { it.status == Reliability.RELIABLE && assessmentIsCurrent(it) } == true &&
            pendingReliable == lastReliable
        val interval = if (stable || resampleJob?.isActive == true) STATIONARY_QUERY_INTERVAL_MILLIS else FIX_QUERY_INTERVAL_MILLIS
        if (time - lastPositionQuery < interval) return
        lastPositionQuery = time
        gpsJob = viewModelScope.launch {
            val assessment = position(fix) ?: return@launch
            if (!assessmentIsCurrent(assessment) || _screen.value.location.acquisition?.finishing == true) return@launch
            showAssessment(assessment)
            val nearBoundary = assessment.nearBoundary
            if (assessment.status != Reliability.RELIABLE && nearBoundary && time - lastResample >= 60_000L) resample()
        }
    }

    private fun assessmentIsCurrent(assessment: PositionAssessment): Boolean =
        _screen.value.location.active && !pendingGpsJump && isFresh(assessment.fix) &&
            lastGps?.let { isFresh(it) && assessment.fix.covers(it) } == true

    fun onHeading(bearing: Double) {
        if (!_screen.value.mapPreferences.headingUp || !bearing.isFinite()) return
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
        val centre = camera.point.cadastralCoordinate() ?: return
        if (!camera.zoom.isFinite() || camera.bearing?.isFinite() == false) return
        val fix = lastGps
        if (followLocation && fix != null && distanceMeters(fix.coordinate, centre) > 60) {
            followLocation = false
        }
        visibleCamera = camera.copy(point = centre.point())
    }

    fun onMapError(error: String) {
        if (lastMapError == error) return
        lastMapError = error
        Diagnostics.record(DiagnosticProblem.MAP_LOAD_FAILED)
        message(error)
    }

    fun resample() = startRefinement(GnssDuration.RAPID)

    fun finishGnssAcquisition() {
        val window = refinementWindow ?: return
        if (window.stopAtMillis == null) {
            window.stopAtMillis = SystemClock.elapsedRealtime().coerceIn(window.startedAt, window.endedAt)
            _screen.update { it.copy(location = it.location.copy(acquisition = window.status(window.effectiveEndMillis, finishing = true))) }
        }
    }

    private fun startRefinement(duration: GnssDuration) {
        if (resampleJob?.isActive == true || !_screen.value.location.active) return
        if (_screen.value.location.signal in setOf(GpsSignal.PRECISE_PERMISSION_REQUIRED, GpsSignal.UNAVAILABLE)) return
        resampleJob = viewModelScope.launch {
            lastResample = SystemClock.elapsedRealtime()
            val window = RefinementWindow(lastResample, duration)
            refinementWindow = window
            _screen.update { it.copy(location = it.location.copy(
                resampleProgress = 0f, resampleResult = null, resampleAccuracyMetres = null,
                acquisition = window.status(lastResample),
            )) }
            try {
                while (window.stopAtMillis == null) {
                    val now = SystemClock.elapsedRealtime()
                    if (now >= window.endedAt) break
                    val status = window.status(now)
                    _screen.update { it.copy(location = it.location.copy(
                        resampleProgress = status.elapsedMillis / duration.millis.toFloat(), acquisition = status,
                    )) }
                    delay(250)
                }
                val end = window.effectiveEndMillis
                val stoppedEarly = end < window.endedAt
                _screen.update { it.copy(location = it.location.copy(acquisition = window.status(end, finishing = true))) }
                gpsJob?.cancel()
                val observations = window.samples.toList()
                val refinement = withContext(Dispatchers.Default) { refineFix(observations, end, window.startedAt) }
                val failure = (refinement as? FixRefinement.Rejected)?.reason
                val aggregate = (refinement as? FixRefinement.Success)?.fix
                // An early stop can reuse a recent accepted hardware fix when there are
                // too few compatible observations for a stationary estimate.
                val latest = if (stoppedEarly && aggregate == null && failure != FixRefinementFailure.MOVEMENT) {
                    observations.lastOrNull { it.elapsedMillis in (end - 5_000L)..end && it.accuracyMeters <= MAX_PARCEL_GPS_ACCURACY_METERS }
                } else null
                val usable = (aggregate ?: latest)?.takeIf { estimated ->
                    !pendingGpsJump && isFresh(estimated) && lastGps?.let { isFresh(it) && estimated.covers(it) } == true
                }
                val assessment = usable?.let { position(it) }?.takeIf(::assessmentIsCurrent)
                refinedSurveyFix = usable?.takeIf { estimated ->
                    !pendingGpsJump && isFresh(estimated) && lastGps?.let { isFresh(it) && estimated.covers(it) } == true
                }
                if (assessment != null) showAssessment(assessment)
                val result = when {
                    latest != null && refinedSurveyFix != null ->
                        "Usata l’ultima lettura GNSS valida. I campioni non bastano per una stima combinata."
                    assessment?.status == Reliability.RELIABLE -> "Stima disponibile. Una sola particella compatibile."
                    assessment != null ->
                        "L’incertezza persiste. Se possibile e in sicurezza, spostati verso l’interno della particella."
                    refinedSurveyFix != null -> "Rilevazione GPS disponibile. Affidabilità catastale non valutata."
                    failure == FixRefinementFailure.MOVEMENT ->
                        "La posizione è cambiata durante la rilevazione. Fermati in un punto sicuro e riprova."
                    failure == null -> "La rilevazione GPS va ripetuta per confermare la posizione corrente."
                    else -> "Campioni GPS insufficienti o non recenti. L’incertezza della posizione resta invariata."
                }
                _screen.update { it.copy(location = it.location.copy(
                    resampleProgress = null, resampleResult = result, resampleAccuracyMetres = refinedSurveyFix?.accuracyMeters,
                    surveyObservation = surveyObservation(),
                    acquisition = null,
                )) }
            } finally {
                if (refinementWindow === window) {
                    refinementWindow = null
                    _screen.update { it.copy(location = it.location.copy(resampleProgress = null, acquisition = null)) }
                    syncInspectionLocation()
                }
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

    private suspend fun position(fix: GpsFix): PositionAssessment? = gpsQueryMutex.withLock {
        val inventory = gpsInventory()
        val manifest = packages.catalog.value
        try {
            val assessment = withContext(Dispatchers.IO) {
                val radius = fix.accuracyMeters.coerceAtMost(MAX_PARCEL_GPS_ACCURACY_METERS) + 35
                val availableCatalogs = inventory.catalogs.filter { it.bounds.near(fix.coordinate, radius) }
                val installed = inventory.municipalities
                val installedCodes = installed.map { it.id.code }.toSet()
                val published = manifest?.regions.orEmpty().asSequence().flatMap { region ->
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
                val databases = mutableListOf<CadastreDatabase>()
                try {
                    if (fix.accuracyMeters <= MAX_PARCEL_GPS_ACCURACY_METERS) {
                        installed.filter { it.bounds.near(fix.coordinate, radius) }.forEach { databases += it.database() }
                    }
                    assessPosition(fix, databases, known, installedMunicipalities = installedCodes)
                } finally {
                    databases.forEach { it.close() }
                }
            }
            assessment.takeIf { inventory == gpsInventory() }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Diagnostics.record(DiagnosticProblem.GPS_QUERY_FAILED, error)
            if (inventory == gpsInventory() && _screen.value.location.active) {
                clearPositionAssessment(lastGps?.takeIf(::isFresh), "Impossibile interrogare la cartografia in corrispondenza del GPS.")
            }
            null
        }
    }

    private fun gpsInventory() = GpsPackageInventory(packages.installed.value, packages.gpsCatalogs.value)

    private fun showAssessment(assessment: PositionAssessment) {
        lastAssessment = assessment
        val fix = assessment.fix
        val candidates = assessment.candidates.map { it.parcel.info(name(it.parcel.key.municipalityCode)) }
        val suggestion = findSuggestion(assessment)
        val certainty = assessment.certainty()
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
                signal = fix.signal(),
                borderMetres = assessment.boundaryDistanceMeters,
                compatibilityMetres = assessment.uncertaintyRadiusMeters,
                nearBoundary = assessment.nearBoundary,
                certainty = certainty,
                candidates = candidates,
                suggestion = suggestion,
                surveyObservation = surveyObservation(),
            ))
        }
        updateReliableTransition(assessment)
        considerInspectionParcel(assessment, candidates)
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
        if (!inspectionTracking && previous != null && previous != current &&
            (previous.key.version == current.key.version || previous.reference != current.reference ||
                previous.key.municipalityCode != current.key.municipalityCode)
        ) {
            message("Particella cambiata: ${parcel.number}, foglio ${parcel.sheet ?: "–"}.")
            if (_screen.value.vibrateOnParcelChange) vibrate()
        }
    }

    private fun reliableSelection(id: String): Boolean {
        val assessment = lastAssessment ?: return false
        return assessmentIsCurrent(assessment) && assessment.status == Reliability.RELIABLE &&
            assessment.candidates.singleOrNull()?.parcel?.key?.identifier() == id
    }

    private fun confirmSurveyReference(reference: SurveyReference): Boolean {
        val scan = reference.fix ?: return false
        return scan.assessment != PositionCertainty.RELIABLE.name || !reliableSelection(reference.parcel.display().id)
    }

    private fun isFresh(fix: GpsFix): Boolean =
        fix.isFreshAt(SystemClock.elapsedRealtime())

    private fun surveyObservation(): SurveyGpsObservation? {
        val now = SystemClock.elapsedRealtime()
        val latest = lastGps?.takeIf { _screen.value.location.active && !pendingGpsJump && it.isFreshAt(now) } ?: return null
        val assessment = lastAssessment?.takeIf(::assessmentIsCurrent)
        val refined = refinedSurveyFix?.takeIf { it.isFreshAt(now) && it.covers(latest) }
        val observed = refined ?: assessment?.fix ?: latest
        val matches = assessment?.takeIf { it.fix == observed }?.let { result ->
            result.candidates.associate { candidate ->
                candidate.parcel.key.identifier() to SurveyGpsMatch(result.certainty(), candidate.distanceToBoundaryMeters)
            }
        }
        return SurveyGpsObservation(
            RecordedFix(observed.coordinate.latitude, observed.coordinate.longitude, observed.accuracyMeters,
                System.currentTimeMillis() - (now - observed.elapsedMillis)),
            observed.elapsedMillis,
            observed.signal(),
            matches,
        )
    }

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
        val fix = surveyObservation()?.freezeFor(info.id, SystemClock.elapsedRealtime())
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
        return SurveyReference(snapshot, requestedOrigin.storage(), null, timestamp).withLiveFix(fix, timestamp)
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
        orthoOpacity = preferences.getFloat("opacita_ortofoto", 1f).takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 1f,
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
    val gps: List<InstalledGpsCatalog>,
    val jobs: List<DownloadJob>,
)

private data class GpsPackageInventory(
    val municipalities: List<InstalledMunicipality>,
    val catalogs: List<InstalledGpsCatalog>,
)

private class RefinementWindow(val startedAt: Long, val duration: GnssDuration) {
    val endedAt = startedAt + duration.millis
    var stopAtMillis: Long? = null
    val effectiveEndMillis: Long get() = stopAtMillis ?: endedAt
    val samples = mutableListOf<GpsFix>()

    fun status(now: Long, finishing: Boolean = false): AcquisitionStatus {
        val recent = samples.takeLast(8).filter { now - it.elapsedMillis in 0..10_000 }
        val spread = recent.lastOrNull()?.takeIf { recent.size >= 3 }?.let { latest ->
            val offsets = recent.map { distanceMeters(latest.coordinate, it.coordinate) }.sorted()
            offsets[offsets.size / 2]
        }
        return AcquisitionStatus(duration, (now - startedAt).coerceIn(0L, duration.millis), samples.size, spread, finishing)
    }
}

private fun GpsFix.signal(): GpsSignal = when {
    accuracyMeters <= 10.0 -> GpsSignal.GOOD
    accuracyMeters <= 35.0 -> GpsSignal.LIMITED
    accuracyMeters <= MAX_PARCEL_GPS_ACCURACY_METERS -> GpsSignal.WEAK
    else -> GpsSignal.INSUFFICIENT
}

private fun PositionAssessment.certainty(): PositionCertainty = when (status) {
    Reliability.RELIABLE -> PositionCertainty.RELIABLE
    Reliability.CAUTION -> if (nearBoundary) PositionCertainty.BORDER else PositionCertainty.CAUTION_GENERIC
    Reliability.AMBIGUOUS -> PositionCertainty.AMBIGUOUS
}

private fun DownloadTarget.offline() = OfflineTarget(region, area, municipality, catalog)
private fun InstalledMunicipality.database() = CadastreDatabase(gpkg, id.code, version)
private fun Bounds.map() = MapBounds(west, south, east, north)
private fun Coordinate.point() = MapPoint(longitude, latitude)

internal fun MapPoint.cadastralCoordinate(): Coordinate? {
    if (!longitude.isFinite() || latitude !in -90.0..90.0) return null
    val wrappedLongitude = Math.IEEEremainder(longitude, 360.0)
    return Coordinate(wrappedLongitude, latitude)
}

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
