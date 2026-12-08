package it.catastoitalia.app

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import it.catastoitalia.app.ui.ReportDefaults
import it.catastoitalia.app.ui.ReportLogoInfo
import it.catastoitalia.app.ui.ReportOptions
import it.catastoitalia.app.ui.ReportSection
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray

internal class ReportDefaultsStore(context: Context) {
    private val preferences = context.getSharedPreferences("report-pdf-defaults", Context.MODE_PRIVATE)

    // The alpha releases before these settings already used this private file.
    val logo = File(context.filesDir, "survey/report-logo")

    fun read(): ReportDefaults {
        val default = ReportDefaults()
        val enabled = preferences.getStringSet("sections", null)
        return ReportDefaults(
            title = preferences.getString("title", null).orEmpty().ifBlank { default.title },
            header = preferences.getString("header", null).orEmpty(),
            studio = preferences.getString("studio", null).orEmpty(),
            office = preferences.getString("office", null).orEmpty(),
            surveyor = preferences.getString("surveyor", null).orEmpty(),
            sections = enabled?.let { names -> ReportSection.entries.filter { it.name in names }.toSet() } ?: default.sections,
        )
    }

    fun save(defaults: ReportDefaults, authorizedIdentity: String? = null) {
        val clean = defaults.options()
        require(clean.title.isNotBlank())
        check(preferences.edit()
            .putString("title", clean.title)
            .putString("header", clean.header)
            .putString("studio", clean.studio)
            .putString("office", clean.office)
            .putString("surveyor", clean.surveyor)
            .putStringSet("sections", clean.sections.map(ReportSection::name).toSet())
            .recordRights(DEFAULT_RIGHTS_KEY, authorizedIdentity)
            .commit())
    }

    fun requiresRights(identity: String?, singleReport: Boolean = false): Boolean = identity != null &&
        preferences.getString(DEFAULT_RIGHTS_KEY, null) != identity &&
        (!singleReport || preferences.getString(SINGLE_REPORT_RIGHTS_KEY, null) != identity)

    fun rememberRights(identity: String?, singleReport: Boolean = false) {
        val key = if (singleReport) SINGLE_REPORT_RIGHTS_KEY else DEFAULT_RIGHTS_KEY
        check(preferences.edit().recordRights(key, identity).commit())
    }

    fun clearImportedLogoRights() {
        check(preferences.edit().recordRights(DEFAULT_RIGHTS_KEY, null)
            .recordRights(SINGLE_REPORT_RIGHTS_KEY, null).commit())
    }

    private fun SharedPreferences.Editor.recordRights(key: String, identity: String?): SharedPreferences.Editor =
        if (identity == null) remove(key).remove("$key-time")
        else if (preferences.getString(key, null) == identity) this
        else putString(key, identity).putLong("$key-time", System.currentTimeMillis())

    fun logoInfo(revision: Long = logo.lastModified()): ReportLogoInfo? = logo.takeIf(File::isFile)?.let {
        ReportLogoInfo(Uri.fromFile(it).toString(), revision)
    }
}

// The receipt stores an imprint of the specific elements, with no second copy of the identifying text.
internal fun ReportOptions.rightsIdentity(logoFile: File?): String? {
    val elements = listOf(title.trim().takeUnless { it == standardReportTitle }.orEmpty(),
        header.trim(), studio.trim(), office.trim(), surveyor.trim(),
        logoFile?.sha256().orEmpty())
    if (elements.all(String::isEmpty)) return null
    return MessageDigest.getInstance("SHA-256").digest(JSONArray(elements).toString().toByteArray()).hex()
}

private fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().buffered().use { stream ->
        val buffer = ByteArray(32 * 1024)
        var count = stream.read(buffer)
        while (count != -1) {
            digest.update(buffer, 0, count)
            count = stream.read(buffer)
        }
    }
    return digest.digest().hex()
}

private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
private val standardReportTitle = ReportDefaults().title
private const val DEFAULT_RIGHTS_KEY = "default-rights-v1"
private const val SINGLE_REPORT_RIGHTS_KEY = "single-report-rights-v1"

/** Copy a validated image into app storage before changing a logo or rendering a one-off export. */
internal fun stageReportLogo(context: Context, uri: Uri, directory: File): File {
    directory.mkdirs()
    val staged = File.createTempFile("logo-", ".tmp", directory)
    var valid = false
    try {
        requireNotNull(context.contentResolver.openInputStream(uri)).use { source ->
            staged.outputStream().use { destination ->
                val buffer = ByteArray(32 * 1024)
                var size = 0L
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    size += count
                    require(size <= 8_000_000L)
                    destination.write(buffer, 0, count)
                }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(staged.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0)
        valid = true
        return staged
    } finally {
        if (!valid) staged.delete()
    }
}

internal fun reportLogoThumbnail(context: Context, asset: ReportLogoInfo): Bitmap? {
    val uri = Uri.parse(asset.uri)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val extent = maxOf(bounds.outWidth, bounds.outHeight)
    if (extent <= 0) return null
    val sample = Integer.highestOneBit((extent / 160).coerceAtLeast(1))
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
}
