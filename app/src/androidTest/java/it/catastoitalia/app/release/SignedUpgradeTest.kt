package it.catastoitalia.app.release

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import it.catastoitalia.cadastre.CadastreDatabase
import it.catastoitalia.cadastre.Parcel
import it.catastoitalia.cadastre.ParcelQuery
import it.catastoitalia.packages.DownloadTarget
import it.catastoitalia.packages.MunicipalityId
import it.catastoitalia.packages.OfflinePackages
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SignedUpgradeTest {
    private val bizzarone = MunicipalityId("lombardia", "CO", "A898")
    private val gpsTarget = DownloadTarget("lombardia", gpsCatalog = true)
    private val parcelReference = "A898_000400.1"

    @Test
    fun previouslyDownloadedGeodataAndSettingsSurviveReplacement() = runBlocking(Dispatchers.IO) {
        val phase = InstrumentationRegistry.getArguments().getString("upgradePhase")
        assumeTrue(phase == "prepare" || phase == "verify")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val offline = OfflinePackages(context)
        val marker = context.filesDir.resolve("upgrade-check.json")
        val preferences = context.getSharedPreferences("catasto", Context.MODE_PRIVATE)

        if (phase == "prepare") {
            assertEquals(1L, versionCode(context))
            val manifest = offline.refreshManifest()
            val region = manifest.regions.single { it.key == "lombardia" }
            val published = region.areas.single { it.code == "CO" }.municipalities.single { it.id == bizzarone }
            offline.downloadGpsCatalog("lombardia")
            val gps = awaitDownload(offline, gpsTarget, offline.gpsCatalogs) { it.region == "lombardia" }
            val target = DownloadTarget(bizzarone)
            offline.download(target)
            val municipality = awaitDownload(offline, target, offline.installed) { it.id == bizzarone }
            assertEquals(published.packageVersion, municipality.version)
            assertEquals(published.geopackageBytes, municipality.gpkg.length())
            assertEquals(published.pmtilesBytes, municipality.pmtiles.length())
            val parcel = realParcel(municipality.gpkg, municipality.version)
            val favorite = previousFavorite(parcel)
            assertTrue(preferences.edit().putString("tema", "DARK").putBoolean("basi_online", false)
                .putString("preferiti", JSONArray().put(favorite).toString()).commit())
            marker.writeText(
                JSONObject().put("version", municipality.version).put("gpsVersion", gps.version)
                    .put("gpkgSha256", municipality.gpkg.sha256()).put("pmtilesSha256", municipality.pmtiles.sha256())
                    .put("gpsSha256", gps.database.sha256()).put("favoriteJson", favorite.toString()).toString(),
            )
        } else {
            assertTrue(versionCode(context) > 1)
            assertNull(context.getSystemService(ConnectivityManager::class.java).activeNetwork)
            assertTrue("Marker del confronto assente dopo l’aggiornamento", marker.isFile)
            val previous = JSONObject(marker.readText())
            val municipality = withTimeout(30_000) { offline.installed.first { rows -> rows.any { it.id == bizzarone } } }
                .single { it.id == bizzarone }
            val gps = withTimeout(30_000) { offline.gpsCatalogs.first { rows -> rows.any { it.region == "lombardia" } } }
                .single { it.region == "lombardia" }
            assertEquals(previous.getString("version"), municipality.version)
            assertEquals(previous.getString("gpsVersion"), gps.version)
            assertEquals(previous.getString("gpkgSha256"), municipality.gpkg.sha256())
            assertEquals(previous.getString("pmtilesSha256"), municipality.pmtiles.sha256())
            assertEquals(previous.getString("gpsSha256"), gps.database.sha256())
            assertEquals("DARK", preferences.getString("tema", null))
            assertTrue(preferences.contains("basi_online") && !preferences.getBoolean("basi_online", true))
            val parcel = realParcel(municipality.gpkg, municipality.version)
            val favorites = JSONArray(preferences.getString("preferiti", "[]"))
            assertEquals(1, favorites.length())
            assertEquals(previous.getString("favoriteJson"), favorites.getJSONObject(0).toString())
            assertEquals(parcel.reference, favorites.getJSONObject(0).getString("reference"))
        }
    }

    private fun realParcel(database: File, version: String): Parcel =
        CadastreDatabase(database, bizzarone.code, version).use { cadastre ->
            cadastre.search(ParcelQuery(bizzarone.code, "", 4, "1")).first { it.reference == parcelReference }
        }

    private fun previousFavorite(parcel: Parcel) = JSONObject()
        .put("id", "${parcel.key.municipalityCode}|${parcel.key.version}|${parcel.key.fid}")
        .put("municipality", "Bizzarone").put("code", bizzarone.code)
        .put("sheet", parcel.sheet.toString()).put("parcel", parcel.number)
        .put("reference", parcel.reference).put("lat", parcel.coordinate.latitude).put("lon", parcel.coordinate.longitude)

    private suspend fun <T> awaitDownload(
        offline: OfflinePackages,
        target: DownloadTarget,
        installed: StateFlow<List<T>>,
        matches: (T) -> Boolean,
    ): T = withTimeout(180_000) {
        combine(installed, offline.jobs) { items, jobs ->
            val job = jobs.firstOrNull { it.target == target }
            check(job?.state != WorkInfo.State.FAILED && job?.state != WorkInfo.State.CANCELLED) {
                "Installazione $target fallita: ${job?.message}"
            }
            items.firstOrNull(matches)
        }.first { it != null }!!
    }

    @Suppress("DEPRECATION")
    private fun versionCode(context: Context): Long {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode else packageInfo.versionCode.toLong()
    }

    private fun File.sha256(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val bytes = input.read(buffer)
                if (bytes < 0) break
                digest.update(buffer, 0, bytes)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
