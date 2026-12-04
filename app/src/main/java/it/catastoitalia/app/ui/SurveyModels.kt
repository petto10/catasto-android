package it.catastoitalia.app.ui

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
)

data class InspectionParcelInfo(val id: String, val reference: RecordedParcel)

data class InspectionPhotoInfo(
    val id: String,
    val capturedAtMillis: Long,
    val reference: RecordedParcel,
    val notes: String = "",
    val thumbnailPath: String? = null,
    val captureFix: RecordedFix? = null,
)

data class InspectionInfo(
    val id: String,
    val details: InspectionDraft,
    val parcels: List<InspectionParcelInfo> = emptyList(),
    val photos: List<InspectionPhotoInfo> = emptyList(),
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
)

data class CapturePrompt(
    val token: String,
    val references: List<CaptureReferenceOption>,
    val suggestedReferenceId: String? = null,
    val inspectionId: String? = null,
    val savedParcelId: String? = null,
)

data class CaptureConfirmation(
    val token: String,
    val referenceId: String,
    val inspectionId: String? = null,
    val newInspectionTitle: String? = null,
    val acknowledgeUncertainty: Boolean = false,
    val savedParcelId: String? = null,
)

sealed interface ReportTarget {
    data class Inspection(val id: String) : ReportTarget
    data class InspectionParcel(val inspectionId: String, val parcelId: String) : ReportTarget
    data class SavedParcel(val id: String) : ReportTarget
    data class CurrentParcel(val parcel: ParcelInfo, val origin: ParcelOrigin) : ReportTarget
}

enum class ReportSection { CARTOGRAPHY, COORDINATES, GPS, MEASUREMENTS, NOTES, PHOTOS, QR, SIGNATURE }

data class ReportOptions(
    val title: String = "Relazione catastale",
    val header: String = "",
    val studio: String = "",
    val surveyor: String = "",
    val identifier: String = "",
    val date: LocalDate = LocalDate.now(),
    val sections: Set<ReportSection> = ReportSection.entries.toSet(),
    val share: Boolean = true,
)

data class SurveyState(
    val savedParcels: List<SavedParcelInfo> = emptyList(),
    val inspections: List<InspectionInfo> = emptyList(),
    val capturePrompt: CapturePrompt? = null,
    val captureInProgress: Boolean = false,
    val lockedReference: RecordedParcel? = null,
    val canFinalizeInterruptedCapture: Boolean = false,
    val reportLogoName: String? = null,
    val reportInProgress: Boolean = false,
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
    val onDeletePhoto: (String, String) -> Unit = { _, _ -> },
    val onSharePhoto: (String, String) -> Unit = { _, _ -> },
    val onShareOriginalPhoto: (String) -> Unit = {},
    val onPickReportLogo: () -> Unit = {},
    val onClearReportLogo: () -> Unit = {},
    val onCreateReport: (ReportTarget, ReportOptions) -> Unit = { _, _ -> },
)
