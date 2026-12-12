package it.catastoitalia.photo

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class PhotoArtifact(
    val original: File,
    val stamped: File,
    val capturedAtMillis: Long,
    val shotLatitude: Double?,
    val shotLongitude: Double?,
    val shotAccuracyMetres: Double?,
)

data class PhotoStamp(
    val municipality: String,
    val province: String,
    val section: String?,
    val sheet: String,
    val parcel: String,
    val longitude: Double?,
    val latitude: Double?,
    val accuracyMetres: Double?,
    val captureStartedAtMillis: Long,
    val zone: String? = null,
    val captureCompletedAtMillis: Long = System.currentTimeMillis(),
    val isParcelPoint: Boolean = false,
    val showOperatorPosition: Boolean = false,
    val operatorPosition: PhotoOperatorPosition? = null,
)

data class PhotoOperatorPosition(
    val latitude: Double,
    val longitude: Double,
    val accuracyMetres: Double?,
    val boundaryAssessment: String?,
)

class SurveyPhotoFileProvider : FileProvider()

class PhotoCaptureContract : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent =
        super.createIntent(context, input).apply {
            clipData = ClipData.newRawUri("Fotografia del rilievo", input)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
}

class SurveyPhotoStore(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "survey/photos")
    private val authority = "${appContext.packageName}.photo-files"

    fun cameraUri(original: File): Uri = contentUri(original)

    fun contentUri(file: File): Uri =
        FileProvider.getUriForFile(appContext, authority, file)

    suspend fun completeCapture(original: File, stamped: File, stamp: PhotoStamp): PhotoArtifact =
        withContext(Dispatchers.IO) {
            require(insidePhotoRoot(original) && insidePhotoRoot(stamped) &&
                original.canonicalFile != stamped.canonicalFile
            ) { "Percorsi della fotografia non validi." }
            if (!original.isFile || original.length() == 0L) {
                throw IOException("La fotocamera non ha salvato una fotografia.")
            }
            // The camera is the only writer of the original. Read its metadata and pixels in place.
            val exif = ExifInterface(original)
            val capturedAt = cameraCaptureTime(
                rawDate = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
                rawOffset = exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL),
                startedMillis = stamp.captureStartedAtMillis,
                completedMillis = stamp.captureCompletedAtMillis,
            )
            val destinationDirectory = checkNotNull(stamped.parentFile)
            if (!destinationDirectory.mkdirs() && !destinationDirectory.isDirectory) {
                throw IOException("Cartella della fotografia con stampa catastale non disponibile.")
            }
            val pending = File.createTempFile("stampa-", ".tmp", destinationDirectory)
            try {
                writeStampedJpeg(original, exif, pending, stamp, capturedAt)
                currentCoroutineContext().ensureActive()
                Files.move(
                    pending.toPath(), stamped.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                )
            } finally {
                pending.delete()
            }
            val coordinates = exif.latLong?.takeIf { (latitude, longitude) ->
                latitude in -90.0..90.0 && longitude in -180.0..180.0
            }
            val accuracy = exif.getAttributeDouble(ExifInterface.TAG_GPS_H_POSITIONING_ERROR, Double.NaN)
                .takeIf { it.isFinite() && it >= 0.0 && coordinates != null }
            PhotoArtifact(original, stamped, capturedAt, coordinates?.get(0), coordinates?.get(1), accuracy)
        }

    private fun insidePhotoRoot(file: File): Boolean =
        file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())
}
