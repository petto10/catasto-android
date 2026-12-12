package it.catastoitalia.app.ui

data class ActiveInspection(
    val id: String,
    val entryId: String? = null,
    val elapsedMillis: Long = 0,
    val runningSinceMillis: Long? = null,
    val tracking: Boolean = false,
) {
    val running: Boolean get() = runningSinceMillis != null

    fun elapsedAt(nowMillis: Long): Long = elapsedMillis + (runningSinceMillis?.let { since ->
        (nowMillis - since).coerceAtLeast(0)
    } ?: 0)
}

data class InspectionParcelOffer(
    val parcel: ParcelInfo,
    val fix: RecordedFix,
    val existingEntryId: String?,
    val firstParcel: Boolean,
)
