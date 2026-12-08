package it.catastoitalia.app.updates

import org.json.JSONObject
import java.net.URI

internal const val APP_ID = "it.catastoitalia.app"
internal const val CERTIFICATE_SHA256 = "7f99420ffb4ebfde4c5ded9836b33803f7583a31afc2de1f64bc7f90facfdde9"
internal const val CHECKSUM_ASSET = "SHA256SUMS.txt"
internal const val MAX_APK_BYTES = 250L * 1024 * 1024
private const val REPOSITORY = "petto10/catasto-android"
private val versionCodeLine = Regex("""(?m)^<!-- catasto-version-code: ([1-9][0-9]*) -->[ \t]*\r?$""")
private val sha256 = Regex("[a-fA-F0-9]{64}")

internal enum class ReleaseChannel { ALPHA, BETA, STABLE }

internal data class ReleaseVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val channel: ReleaseChannel,
    val sequence: Int,
) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int = compareValuesBy(this, other,
        ReleaseVersion::major, ReleaseVersion::minor, ReleaseVersion::patch, ReleaseVersion::channel, ReleaseVersion::sequence)

    companion object {
        private val pattern = Regex("""^v?(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(?:-(alpha|beta)\.?([0-9]+))?$""")

        fun parse(input: String): ReleaseVersion? {
            val parts = pattern.matchEntire(input)?.groupValues ?: return null
            val major = parts[1].toIntOrNull() ?: return null
            val minor = parts[2].toIntOrNull() ?: return null
            val patch = parts[3].toIntOrNull() ?: return null
            val channel = when (parts[4]) {
                "alpha" -> ReleaseChannel.ALPHA
                "beta" -> ReleaseChannel.BETA
                else -> ReleaseChannel.STABLE
            }
            val sequence = if (channel == ReleaseChannel.STABLE) 0 else parts[5].toIntOrNull() ?: return null
            return ReleaseVersion(major, minor, patch, channel, sequence)
        }
    }
}

internal data class InstalledVersion(val name: String, val code: Long, val usesReleaseCertificate: Boolean) {
    fun canUpgradeTo(release: UpdateRelease): Boolean = canUpgradeTo(release.tag, release.code)

    fun canUpgradeTo(tag: String, code: Long): Boolean {
        val current = ReleaseVersion.parse(name) ?: return false
        val next = ReleaseVersion.parse(tag) ?: return false
        return code > this.code && next > current
    }
}

internal data class UpdateRelease(
    val tag: String,
    val code: Long,
    val apkBytes: Long,
    val notes: String,
    val assetDigest: String?,
) {
    val versionName: String get() = tag.removePrefix("v")
    val apkName: String get() = "Catasto-Italia-$tag.apk"
    val version: ReleaseVersion get() = requireNotNull(ReleaseVersion.parse(tag))

    fun assetUrl(name: String): URI {
        require(name == CHECKSUM_ASSET || name == apkName)
        require(tag.startsWith('v') && ReleaseVersion.parse(tag) != null)
        return URI("https://github.com/$REPOSITORY/releases/download/$tag/$name")
    }

    fun encode(): String = JSONObject().put("tag", tag).put("code", code).put("bytes", apkBytes)
        .put("notes", notes).put("digest", assetDigest).toString()

    companion object {
        fun decode(raw: String): UpdateRelease? = runCatching {
            val json = JSONObject(raw)
            valid(json.getString("tag"), json.getLong("code"), json.getLong("bytes"), json.optString("notes"),
                json.optString("digest").takeIf(String::isNotBlank))
        }.getOrNull()

        fun fromGitHub(json: JSONObject): UpdateRelease? {
            if (json.optBoolean("draft", true)) return null
            val tag = json.optString("tag_name")
            val version = ReleaseVersion.parse(tag) ?: return null
            if (json.optBoolean("prerelease") != (version.channel != ReleaseChannel.STABLE)) return null
            val body = json.optString("body")
            val markers = versionCodeLine.findAll(body).take(2).toList()
            if (markers.size > 1) return null
            val marker = markers.singleOrNull()?.groupValues?.get(1)
            val code = (if (marker != null) marker.toLongOrNull() else when (tag) {
                "v0.2.1-alpha01" -> 3L
                "v0.2.2-alpha01" -> 4L
                else -> null
            }) ?: return null
            val assets = json.optJSONArray("assets") ?: return null
            val items = (0 until assets.length()).mapNotNull(assets::optJSONObject)
            val apk = items.singleOrNull { it.optString("name") == "Catasto-Italia-$tag.apk" && it.optString("state") == "uploaded" }
                ?: return null
            if (items.count { it.optString("name") == CHECKSUM_ASSET && it.optString("state") == "uploaded" } != 1) return null
            val suppliedDigest = apk.optString("digest").takeIf { it.isNotBlank() && it != "null" }
            if (suppliedDigest != null && !suppliedDigest.startsWith("sha256:")) return null
            return valid(tag, code, apk.optLong("size"), body.replace(versionCodeLine, "").trim(), suppliedDigest?.removePrefix("sha256:"))
        }

        private fun valid(tag: String, code: Long, bytes: Long, notes: String, digest: String?): UpdateRelease? {
            if (!tag.startsWith('v') || ReleaseVersion.parse(tag) == null || code <= 0L || bytes !in 1..MAX_APK_BYTES) return null
            if (digest != null && !sha256.matches(digest)) return null
            return UpdateRelease(tag, code, bytes, notes.take(16_000), digest?.lowercase())
        }
    }
}

internal fun chooseRelease(installed: InstalledVersion, available: Iterable<UpdateRelease>): UpdateRelease? =
    available.filter(installed::canUpgradeTo).maxWithOrNull(compareBy(UpdateRelease::version, UpdateRelease::code))

internal fun checksumFor(body: String, name: String): String? {
    val line = Regex("([a-fA-F0-9]{64}) [ *]${Regex.escape(name)}")
    return body.lineSequence().mapNotNull { line.matchEntire(it.trimEnd('\r'))?.groupValues?.get(1) }
        .toList().singleOrNull()?.lowercase()
}

internal fun releasesUrl(page: Int) = URI("https://api.github.com/repos/$REPOSITORY/releases?per_page=100&page=$page")

private val githubHosts = setOf("api.github.com", "github.com", "release-assets.githubusercontent.com",
    "objects.githubusercontent.com", "github-releases.githubusercontent.com", "github-production-release-asset-2e65be.s3.amazonaws.com")

internal fun authorizedGithubHost(uri: URI): Boolean = uri.scheme == "https" && uri.userInfo == null &&
    uri.fragment == null && (uri.port == -1 || uri.port == 443) && uri.host?.lowercase() in githubHosts
