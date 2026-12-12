package it.catastoitalia.app.ui

import it.catastoitalia.report.ReportPhotoLayout
import it.catastoitalia.survey.InspectionCategory
import it.catastoitalia.survey.OperatorProfile
import it.catastoitalia.survey.defaultInspectionCategories
import java.time.LocalDate

enum class ParcelOrigin { MANUAL, GPS }

data class RecordedFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMetres: Double?,
    val observedAtMillis: Long,
    val certainty: PositionCertainty? = null,
    val boundaryDistanceMetres: Double? = null,
)

data class SurveyGpsObservation(
    val reading: RecordedFix,
    val elapsedMillis: Long,
    val quality: GpsSignal,
    val parcelMatches: Map<String, SurveyGpsMatch>? = null,
)

data class SurveyGpsMatch(val certainty: PositionCertainty, val boundaryDistanceMetres: Double)

data class RecordedParcel(
    val parcel: ParcelInfo,
    val origin: ParcelOrigin,
    val recordedAtMillis: Long,
    val mapVersion: String,
    val fix: RecordedFix? = null,
)

data class SavedParcelInfo(
    val id: String,
    val title: String,
    val notes: String,
    val reference: RecordedParcel,
    val photos: List<InspectionPhotoInfo> = emptyList(),
)

data class InspectionDraft(
    val title: String = "",
    val description: String = "",
    val date: LocalDate = LocalDate.now(),
    val notes: String = "",
    val category: InspectionCategory? = null,
    val suggestedInterventions: String = "",
)

data class InspectionParcelInfo(
    val id: String,
    val reference: RecordedParcel,
    val geometryGeoJson: String? = null,
    val notes: String = "",
)

data class InspectionPhotoInfo(
    val id: String,
    val capturedAtMillis: Long,
    val reference: RecordedParcel?,
    val notes: String = "",
    val thumbnailPath: String? = null,
    val captureFix: RecordedFix? = null,
    val operatorFix: RecordedFix? = null,
    val description: String = "",
    val sortOrder: Long = 0,
    val associationCorrections: List<PhotoCorrectionInfo> = emptyList(),
    val originalPath: String? = null,
    val stampedPath: String? = null,
    val currentParcel: ParcelInfo? = null,
    val inspectionParcelId: String? = null,
    val lockedFix: RecordedFix? = reference?.fix,
)

data class PhotoCorrectionInfo(
    val id: String,
    val previousParcel: ParcelInfo?,
    val newParcel: ParcelInfo,
    val changedAtMillis: Long,
)

data class InspectionInfo(
    val id: String,
    val details: InspectionDraft,
    val parcels: List<InspectionParcelInfo> = emptyList(),
    val photos: List<InspectionPhotoInfo> = emptyList(),
    val operator: OperatorProfile? = null,
    val hasArchivedGeometry: Boolean = false,
    val hasArchivedCoordinates: Boolean = false,
)

data class CaptureStart(
    val parcel: ParcelInfo? = null,
    val origin: ParcelOrigin = ParcelOrigin.MANUAL,
    val inspectionId: String? = null,
    val inspectionParcelId: String? = null,
    val savedParcelId: String? = null,
)

data class CaptureReferenceOption(
    val id: String,
    val reference: RecordedParcel,
    val requiresManualConfirmation: Boolean = false,
    val usesLiveGps: Boolean = false,
)

enum class SurveySavePurpose { ARCHIVE, INSPECTION, PHOTO }

data class CapturePrompt(
    val token: String,
    val references: List<CaptureReferenceOption>,
    val suggestedReferenceId: String? = null,
    val inspectionId: String? = null,
    val savedParcelId: String? = null,
    val purpose: SurveySavePurpose = SurveySavePurpose.PHOTO,
)

data class CaptureConfirmation(
    val token: String,
    val referenceId: String,
    val inspectionId: String? = null,
    val newInspectionTitle: String? = null,
    val acknowledgeUncertainty: Boolean = false,
    val savedParcelId: String? = null,
    val observation: SurveyGpsObservation? = null,
    val withoutGps: Boolean = false,
)

sealed interface ReportTarget {
    data class Inspection(val id: String) : ReportTarget
    data class InspectionParcel(val inspectionId: String, val parcelId: String) : ReportTarget
    data class SavedParcel(val id: String) : ReportTarget
    data class CurrentParcel(val parcel: ParcelInfo, val origin: ParcelOrigin) : ReportTarget
}

enum class ReportSection { CARTOGRAPHY, COORDINATES, GPS, MEASUREMENTS, NOTES, PHOTOS, QR, SIGNATURE }

enum class ReportFormat(val label: String) { PDF("PDF"), DOCX("Word (DOCX)"), ZIP("archivio ZIP") }

data class ReportDefaults(
    val title: String = "Relazione catastale",
    val header: String = "",
    val studio: String = "",
    val office: String = "",
    val surveyor: String = "",
    val sections: Set<ReportSection> = ReportSection.entries.toSet(),
) {
    fun options(
        date: LocalDate = LocalDate.now(),
        identifier: String = "",
        share: Boolean = true,
        logo: ReportLogo = ReportLogo.Default,
    ) = ReportOptions(
        title = title.trim(), header = header.trim(), studio = studio.trim(), office = office.trim(),
        surveyor = surveyor.trim(), sections = sections, date = date, identifier = identifier.trim(), share = share,
        logo = logo,
    )
}

sealed interface ReportLogo {
    data object Default : ReportLogo
    data object Omit : ReportLogo
    data class Custom(val uri: String) : ReportLogo
}

data class ReportLogoInfo(val uri: String, val revision: Long = 0L)

data class ReportOptions(
    val title: String = "Relazione catastale",
    val header: String = "",
    val studio: String = "",
    val surveyor: String = "",
    val identifier: String = "",
    val date: LocalDate = LocalDate.now(),
    val sections: Set<ReportSection> = ReportSection.entries.toSet(),
    val share: Boolean = true,
    val office: String = "",
    val logo: ReportLogo = ReportLogo.Default,
    val format: ReportFormat = ReportFormat.PDF,
    val photoLayout: ReportPhotoLayout = ReportPhotoLayout.ONE_PER_ROW,
)

data class ReportConsentPrompt(
    val token: String,
    val requiresRights: Boolean,
    val format: ReportFormat?,
) {
    val generatesDocument: Boolean get() = format != null
    val generatesPdf: Boolean get() = format == ReportFormat.PDF
}

data class SurveyState(
    val savedParcels: List<SavedParcelInfo> = emptyList(),
    val inspections: List<InspectionInfo> = emptyList(),
    val capturePrompt: CapturePrompt? = null,
    val captureInProgress: Boolean = false,
    val lockedReference: RecordedParcel? = null,
    val lockedOperatorFix: RecordedFix? = null,
    val canFinalizeInterruptedCapture: Boolean = false,
    val reportDefaults: ReportDefaults = ReportDefaults(),
    val reportLogo: ReportLogoInfo? = null,
    val reportDefaultRightsRequired: Boolean = false,
    val reportConsent: ReportConsentPrompt? = null,
    val reportInProgress: Boolean = false,
    val operatorDraft: OperatorProfile? = null,
    val operatorProfile: OperatorProfile? = null,
    val offerOperatorSetup: Boolean = false,
    val inspectionCategories: List<InspectionCategory> = defaultInspectionCategories,
    val inspectionZip: InspectionZipState = InspectionZipState(),
    val activeInspectionId: String? = null,
    val activeInspectionPaused: Boolean = false,
)

data class SurveyActions(
    val onArchiveParcel: (ParcelInfo, ParcelOrigin) -> Unit = { _, _ -> },
    val onEditSavedParcel: (String, String, String) -> Unit = { _, _, _ -> },
    val onDeleteSavedParcel: (String) -> Unit = {},
    val onShareSavedParcel: (String) -> Unit = {},
    val onExportSavedParcel: (String, ExportFormat) -> Unit = { _, _ -> },
    val onSaveInspection: (String?, InspectionDraft) -> Unit = { _, _ -> },
    val onDeleteInspection: (String) -> Unit = {},
    val onAddInspectionParcel: (String, ParcelInfo, ParcelOrigin) -> Unit = { _, _, _ -> },
    val onRemoveInspectionParcel: (String, String) -> Unit = { _, _ -> },
    val onPrepareCapture: (CaptureStart) -> Unit = {},
    val onConfirmCapture: (CaptureConfirmation) -> Unit = {},
    val onCancelCapture: () -> Unit = {},
    val onFinalizeInterruptedCapture: () -> Unit = {},
    val onCancelInterruptedCapture: () -> Unit = onCancelCapture,
    val onEditPhoto: (String, String, String) -> Unit = { _, _, _ -> },
    val onSetPhotoDescription: (String, String) -> Unit = { _, _ -> },
    val onReorderPhotos: (String, String?, List<String>) -> Unit = { _, _, _ -> },
    val onReassociatePhoto: (String, String, String) -> Unit = { _, _, _ -> },
    val onDeletePhoto: (String, String) -> Unit = { _, _ -> },
    val onSharePhoto: (String, String) -> Unit = { _, _ -> },
    val onShareOriginalPhoto: (String) -> Unit = {},
    val onPickReportLogo: () -> Unit = {},
    val onClearReportLogo: () -> Unit = {},
    val onSaveReportDefaults: (ReportDefaults) -> Unit = {},
    val onAuthorizeReportDefaults: () -> Unit = {},
    val onCreateReport: (ReportTarget, ReportOptions) -> Unit = { _, _ -> },
    val onConfirmReportConsent: (String, Boolean, Boolean) -> Unit = { _, _, _ -> },
    val onDismissReportConsent: (String) -> Unit = {},
    val onSaveOperatorProfile: (OperatorProfile, Boolean) -> Unit = { _, _ -> },
    val onSkipOperatorSetup: () -> Unit = {},
    val onSaveInspectionCategory: (String?, String) -> Unit = { _, _ -> },
    val onDeleteInspectionCategory: (String) -> Unit = {},
    val onPrepareInspectionZip: (String, Set<InspectionZipPart>) -> Unit = { _, _ -> },
    val onSendInspectionZip: (String, Boolean) -> Unit = { _, _ -> },
    val onDismissInspectionZip: (String) -> Unit = {},
    val onStartActiveInspection: (String) -> Unit = {},
    val onPauseActiveInspection: () -> Unit = {},
    val onEndActiveInspection: () -> Unit = {},
    val onShowInspectionParcel: (InspectionParcelInfo) -> Unit = {},
    val onSetInspectionParcelNotes: (String, String, String) -> Unit = { _, _, _ -> },
)
