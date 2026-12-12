package it.catastoitalia.app.ui

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class BaseMap { ROAD, SATELLITE, CADASTRE }
enum class MeasureMode { NONE, DISTANCE, AREA }
enum class ExportFormat { KML, GPX, GEOJSON }
enum class PositionCertainty { RELIABLE, BORDER, CAUTION_GENERIC, AMBIGUOUS }

enum class GpsSignal {
    SEARCHING, GOOD, LIMITED, WEAK, INSUFFICIENT, UNSTABLE, NO_RECENT_FIX, PRECISE_PERMISSION_REQUIRED, UNAVAILABLE,
}

data class ParcelInfo(
    val id: String,
    val municipality: String,
    val sheet: String,
    val parcel: String,
    val cadastralCode: String? = null,
    val section: String? = null,
    val attachment: String? = null,
    val development: String? = null,
    val reference: String? = null,
    val areaSquareMetres: Double? = null,
    val perimeterMetres: Double? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val invalidGeometry: Boolean = false,
    val provinceCode: String? = null,
)

data class SearchQuery(
    val municipality: String = "",
    val section: String = "",
    val sheet: String = "",
    val parcel: String = "",
    val attachment: String = "",
    val development: String = "",
)

data class DownloadTarget(
    val region: String,
    val area: String? = null,
    val municipality: String? = null,
    val catalog: Boolean = false,
)

enum class DownloadPhase { IDLE, QUEUED, DOWNLOADING, PAUSED, INSTALLING, FAILED }

data class DownloadItem(
    val title: String,
    val target: DownloadTarget,
    val totalBytes: Long? = null,
    val installed: Int = 0,
    val total: Int = 1,
    val version: String? = null,
    val date: String? = null,
    val phase: DownloadPhase = DownloadPhase.IDLE,
    val progress: Float? = null,
    val error: String? = null,
    val updateAvailable: Boolean = false,
) {
    val isInstalled: Boolean get() = total > 0 && installed == total
}

data class DownloadArea(
    val item: DownloadItem,
    val municipalities: List<DownloadItem>,
)

data class DownloadRegion(
    val item: DownloadItem,
    val catalog: DownloadItem?,
    val areas: List<DownloadArea>,
)

data class LocationStatus(
    val active: Boolean = false,
    val message: String? = null,
    val municipality: String? = null,
    val precisionMetres: Double? = null,
    val borderMetres: Double? = null,
    val certainty: PositionCertainty? = null,
    val candidates: List<ParcelInfo> = emptyList(),
    val resampleProgress: Float? = null,
    val resampleResult: String? = null,
    val suggestion: DownloadItem? = null,
    val nearBoundary: Boolean = false,
    val signal: GpsSignal? = null,
    val surveyObservation: SurveyGpsObservation? = null,
    val resampleAccuracyMetres: Double? = null,
    val gnss: GnssSnapshot = GnssSnapshot(),
    val acquisition: AcquisitionStatus? = null,
    val compatibilityMetres: Double? = null,
)

data class MeasurementReading(
    val mode: MeasureMode = MeasureMode.NONE,
    val points: Int = 0,
    val distanceMetres: Double? = null,
    val areaSquareMetres: Double? = null,
)

data class MapPreferences(
    val baseMap: BaseMap = BaseMap.ROAD,
    val opacity: Float = 0.9f,
    val showParcels: Boolean = true,
    val showSheets: Boolean = true,
    val showLabels: Boolean = true,
    val headingUp: Boolean = false,
    val offlineRoadMapName: String? = null,
    val onlineBasemaps: Boolean = true,
    val orthoOpacity: Float = 1f,
)

data class ScreenState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val showWelcome: Boolean = false,
    val autoUpdates: Boolean = false,
    val vibrateOnParcelChange: Boolean = false,
    val mapPreferences: MapPreferences = MapPreferences(),
    val attribution: String? = null,
    val selectedParcel: ParcelInfo? = null,
    val selectedParcelChoices: List<ParcelInfo> = emptyList(),
    val selectedParcelOrigin: ParcelOrigin = ParcelOrigin.MANUAL,
    val searchResults: List<ParcelInfo> = emptyList(),
    val searchRunning: Boolean = false,
    val searchError: String? = null,
    val searchTruncated: Boolean = false,
    val favorites: List<ParcelInfo> = emptyList(),
    val location: LocationStatus = LocationStatus(),
    val measurement: MeasurementReading = MeasurementReading(),
    val downloads: List<DownloadRegion> = emptyList(),
    val catalogLoading: Boolean = false,
    val catalogError: String? = null,
    val roadMapDownloadProgress: Float? = null,
    val message: String? = null,
    val survey: SurveyState = SurveyState(),
    val activeInspection: ActiveInspection? = null,
    val inspectionOffer: InspectionParcelOffer? = null,
    val inspectionPhotoIds: List<String> = emptyList(),
)

data class ScreenActions(
    val onFinishWelcome: () -> Unit = {},
    val onSearch: (SearchQuery) -> Unit = {},
    val onSelectParcel: (ParcelInfo) -> Unit = {},
    val onSelectGpsParcel: (ParcelInfo) -> Unit = onSelectParcel,
    val onCloseParcel: () -> Unit = {},
    val onToggleFavorite: (ParcelInfo) -> Unit = {},
    val onShareCoordinates: (ParcelInfo) -> Unit = {},
    val onExport: (ParcelInfo, ExportFormat) -> Unit = { _, _ -> },
    val onNavigate: (ParcelInfo) -> Unit = {},
    val onLocate: () -> Unit = {},
    val onStopLocation: () -> Unit = {},
    val onNorth: () -> Unit = {},
    val onResample: () -> Unit = {},
    val onSampleSurveyGps: () -> Unit = {},
    val onStartGnssAcquisition: (GnssDuration) -> Unit = { onSampleSurveyGps() },
    val onFinishGnssAcquisition: () -> Unit = {},
    val onMonitorGnss: () -> Unit = {},
    val onMeasure: (MeasureMode) -> Unit = {},
    val onUndoMeasure: () -> Unit = {},
    val onClearMeasure: () -> Unit = {},
    val onMapPreferences: (MapPreferences) -> Unit = {},
    val onDownloadRoadMap: () -> Unit = {},
    val onRemoveRoadMap: () -> Unit = {},
    val onThemeMode: (ThemeMode) -> Unit = {},
    val onAutoUpdates: (Boolean) -> Unit = {},
    val onVibrate: (Boolean) -> Unit = {},
    val onRefreshCatalog: () -> Unit = {},
    val onDownload: (DownloadTarget) -> Unit = {},
    val onPauseDownload: (DownloadTarget) -> Unit = {},
    val onResumeDownload: (DownloadTarget) -> Unit = {},
    val onCancelDownload: (DownloadTarget) -> Unit = {},
    val onDeleteDownload: (DownloadTarget) -> Unit = {},
    val onMessageShown: () -> Unit = {},
    val survey: SurveyActions = SurveyActions(),
    val onInspectionMapVisible: (Boolean) -> Unit = {},
    val onInspectionTracking: (Boolean) -> Unit = {},
    val onUseActiveInspectionParcel: (ParcelInfo, ParcelOrigin) -> Unit = { _, _ -> },
    val onAcceptInspectionOffer: (Boolean) -> Unit = {},
    val onDismissInspectionOffer: () -> Unit = {},
    val onCloseInspectionPhoto: () -> Unit = {},
)
