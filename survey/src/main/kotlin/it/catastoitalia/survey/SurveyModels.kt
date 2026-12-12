package it.catastoitalia.survey

import java.text.Normalizer
import java.util.Locale

enum class SurveyOrigin { MANUAL, GPS }

data class SurveyFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMetres: Double?,
    val timestampMillis: Long,
    val assessment: String? = null,
    val boundaryDistanceMetres: Double? = null,
) {
    init {
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
        require(accuracyMetres == null || (accuracyMetres.isFinite() && accuracyMetres >= 0))
        require(boundaryDistanceMetres == null || (boundaryDistanceMetres.isFinite() && boundaryDistanceMetres >= 0))
    }
}

/** Snapshot of one cadastral feature. GeoJSON, when available, uses WGS 84 longitude/latitude. */
data class SurveyParcel(
    val cadastralCode: String,
    val municipality: String,
    val provinceCode: String?,
    val section: String,
    val sheet: Int?,
    val parcel: String,
    val annex: String,
    val development: String,
    val reference: String,
    val sourceVersion: String,
    val sourceFid: Long,
    val latitude: Double?,
    val longitude: Double?,
    val geometryGeoJson: String?,
    val areaSquareMetres: Double? = null,
    val perimeterMetres: Double? = null,
    val sourceDate: String? = null,
    val sourceBuiltAt: String? = null,
) {
    init {
        require(municipality.isNotBlank() && cadastralCode.isNotBlank())
        require((latitude == null && longitude == null) || (latitude != null && longitude != null && latitude in -90.0..90.0 && longitude in -180.0..180.0))
        require(areaSquareMetres == null || (areaSquareMetres.isFinite() && areaSquareMetres >= 0))
        require(perimeterMetres == null || (perimeterMetres.isFinite() && perimeterMetres >= 0))
    }
}

data class SurveyEntry(
    val id: String,
    val title: String,
    val notes: String,
    val parcel: SurveyParcel,
    val origin: SurveyOrigin,
    val fix: SurveyFix?,
    val createdAtMillis: Long,
    val inspectionIds: Set<String>,
    val photos: List<SurveyPhoto>,
    val inspectionNotes: String? = null,
)

data class SurveyInspection(
    val id: String,
    val title: String,
    val description: String,
    val dateMillis: Long,
    val notes: String,
    val createdAtMillis: Long,
    val entries: List<SurveyEntry>,
    val photos: List<SurveyPhoto>,
    val category: InspectionCategory? = null,
    val operator: OperatorProfile? = null,
    val suggestedInterventions: String = "",
)

/** Values captured at the time of the survey. Editing the current profile does not modify them. */
data class OperatorProfile(
    val fullName: String = "",
    val qualification: String = "",
    val organization: String = "",
    val office: String = "",
    val employeeId: String = "",
    val registration: String = "",
    val contact: String = "",
) {
    val isBlank: Boolean
        get() = listOf(fullName, qualification, organization, office, employeeId, registration, contact).all(String::isBlank)

    fun normalized() = OperatorProfile(fullName.trim(), qualification.trim(), organization.trim(), office.trim(),
        employeeId.trim(), registration.trim(), contact.trim())
}

data class InspectionCategory(val id: String, val name: String) {
    init {
        require(id.isNotBlank() && name.isNotBlank())
    }
}

val defaultInspectionCategories: List<InspectionCategory> = listOf(
    InspectionCategory("technical", "Sopralluogo tecnico"),
    InspectionCategory("environment", "Segnalazione ambientale"),
    InspectionCategory("waste", "Abbandono di rifiuti"),
    InspectionCategory("instability", "Dissesto idrogeologico"),
    InspectionCategory("municipal-assets", "Verifica del patrimonio comunale"),
    InspectionCategory("trees", "Alberi caduti o pericolanti"),
    InspectionCategory("planning", "Verifica urbanistica ed edilizia"),
    InspectionCategory("roads", "Manutenzione stradale"),
    InspectionCategory("territory", "Verifica del territorio"),
    InspectionCategory("civil-protection", "Protezione Civile"),
    InspectionCategory("forestry", "Sopralluogo forestale"),
    InspectionCategory("property", "Verifica di proprietà"),
    InspectionCategory("general", "Sopralluogo generico"),
)

val generalInspectionCategory: InspectionCategory = defaultInspectionCategories.last()

data class SurveyPhoto(
    val id: String,
    val originalRelativePath: String,
    val stampedRelativePath: String,
    val capturedAtMillis: Long,
    val notes: String,
    val parcel: SurveyParcel?,
    val origin: SurveyOrigin,
    val selectionFix: SurveyFix?,
    val shotFix: SurveyFix?,
    val entryId: String?,
    val inspectionId: String?,
    val operatorFix: SurveyFix? = null,
    val description: String = "",
    val sortOrder: Long = 0,
    val associationCorrections: List<PhotoAssociationCorrection> = emptyList(),
) {
    /** The parcel documented in the latest association. The original snapshot remains in [parcel]. */
    val currentParcel: SurveyParcel? get() = associationCorrections.lastOrNull()?.newParcel ?: parcel
}

/** An association correction is appended without changing the source parcel, fixes or media. */
data class PhotoAssociationCorrection(
    val id: String,
    val previousParcel: SurveyParcel?,
    val newParcel: SurveyParcel,
    val changedAtMillis: Long,
)

@ConsistentCopyVisibility
data class PendingCapture internal constructor(
    val id: String,
    val originalRelativePath: String,
    val stampedRelativePath: String,
    val parcel: SurveyParcel?,
    val origin: SurveyOrigin,
    val selectionFix: SurveyFix?,
    val entryId: String?,
    val inspectionId: String?,
    val startedAtMillis: Long,
    val operatorFix: SurveyFix? = null,
)

data class SurveyFilter(
    val text: String = "",
    val municipality: String? = null,
    val cadastralCode: String? = null,
    val provinceCode: String? = null,
    val sheet: Int? = null,
    val parcel: String? = null,
    val origin: SurveyOrigin? = null,
    val hasPhotos: Boolean? = null,
    val fromMillis: Long? = null,
    val toMillis: Long? = null,
    val inspectionId: String? = null,
)

data class SurveyArchive(
    val entries: List<SurveyEntry> = emptyList(),
    val inspections: List<SurveyInspection> = emptyList(),
) {
    fun search(filter: SurveyFilter): List<SurveyEntry> {
        val terms = filter.text.searchable().split(WHITESPACE).filter(String::isNotEmpty)
        val candidates = filter.inspectionId?.let { id -> inspections.firstOrNull { it.id == id }?.entries } ?: entries
        return candidates.filter { entry ->
            val parcel = entry.parcel
            if (filter.municipality?.isNotBlank() == true && !parcel.municipality.searchable().contains(filter.municipality.searchable())) return@filter false
            if (filter.cadastralCode?.isNotBlank() == true && !parcel.cadastralCode.equals(filter.cadastralCode.trim(), ignoreCase = true)) return@filter false
            if (filter.provinceCode?.isNotBlank() == true && !parcel.provinceCode.equals(filter.provinceCode.trim(), ignoreCase = true)) return@filter false
            if (filter.sheet != null && parcel.sheet != filter.sheet) return@filter false
            if (filter.parcel?.isNotBlank() == true && parcel.parcel.normalizedNumber() != filter.parcel.normalizedNumber()) return@filter false
            if (filter.origin != null && filter.origin != entry.origin) return@filter false
            if (filter.hasPhotos != null && filter.hasPhotos != entry.photos.isNotEmpty()) return@filter false
            if (filter.fromMillis != null && entry.createdAtMillis < filter.fromMillis) return@filter false
            if (filter.toMillis != null && entry.createdAtMillis > filter.toMillis) return@filter false
            if (filter.inspectionId != null && filter.inspectionId !in entry.inspectionIds) return@filter false
            if (terms.isEmpty()) return@filter true
            val searchable = buildList {
                addAll(listOf(entry.title, entry.notes, parcel.municipality, parcel.cadastralCode, parcel.provinceCode.orEmpty()))
                addAll(listOf(parcel.section, parcel.sheet?.toString().orEmpty(), parcel.parcel, parcel.annex, parcel.development, parcel.reference))
                add(entry.inspectionNotes.orEmpty())
                entry.photos.forEach { add(it.description); add(it.notes) }
            }.joinToString(" ").searchable()
            terms.all(searchable::contains)
        }
    }
}

private val WHITESPACE = Regex("\\s+")
private val COMBINING_MARKS = Regex("\\p{M}+")

private fun String.searchable(): String = Normalizer.normalize(trim(), Normalizer.Form.NFD)
    .replace(COMBINING_MARKS, "")
    .lowercase(Locale.ROOT)

private fun String.normalizedNumber(): String {
    val value = trim().uppercase(Locale.ROOT)
    return if (value.isNotEmpty() && value.all { it in '0'..'9' }) value.trimStart('0').ifEmpty { "0" } else value
}
