package it.catastoitalia.app.updates

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

internal data class ApkIdentity(val packageName: String, val versionName: String?, val code: Long, val signers: List<String>) {
    val trustedSigner: Boolean get() = signers.singleOrNull() == CERTIFICATE_SHA256
}

internal fun verifyIdentity(apk: ApkIdentity, release: UpdateRelease, installed: InstalledVersion) {
    if (apk.packageName != APP_ID) throw InvalidUpdate("Identificativo dell’APK non autorizzato.")
    if (apk.versionName != release.versionName || apk.code != release.code || !installed.canUpgradeTo(release)) {
        throw InvalidUpdate("Versione dell’APK incompatibile o precedente a quella installata.")
    }
    if (!apk.trustedSigner || !installed.usesReleaseCertificate) throw InvalidUpdate("Certificato di firma dell’APK incompatibile.")
}

@Suppress("DEPRECATION")
internal fun Context.installedVersion(): InstalledVersion {
    val current = packageManager.getPackageInfo(packageName, certificateFlags()).apkIdentity()
    return InstalledVersion(current.versionName.orEmpty(), current.code, current.packageName == APP_ID && current.trustedSigner)
}

@Suppress("DEPRECATION")
internal fun Context.verifyApk(file: File, release: UpdateRelease, digest: String, verifyDigest: Boolean = true) {
    if (file.length() != release.apkBytes || verifyDigest && file.sha256() != digest) {
        throw InvalidUpdate("Integrità dell’APK non verificata.")
    }
    verifyIdentity(readApkIdentity(file), release, installedVersion())
}

@Suppress("DEPRECATION")
internal fun Context.readApkIdentity(file: File): ApkIdentity {
    // Android 9 and 10 only verify archive signatures when GET_SIGNATURES is present.
    val archive = packageManager.getPackageArchiveInfo(file.absolutePath, certificateFlags() or PackageManager.GET_SIGNATURES)
        ?: throw InvalidUpdate("Struttura dell’APK non riconosciuta da Android.")
    return archive.apkIdentity()
}

@Suppress("DEPRECATION")
private fun certificateFlags() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES
else PackageManager.GET_SIGNATURES

@Suppress("DEPRECATION")
private fun PackageInfo.apkIdentity(): ApkIdentity {
    val certificates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) signingInfo?.apkContentsSigners else signatures
    return ApkIdentity(packageName, versionName, PackageInfoCompat.getLongVersionCode(this),
        certificates.orEmpty().map { it.toByteArray().sha256() })
}
