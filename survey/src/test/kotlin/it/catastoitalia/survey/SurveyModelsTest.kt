package it.catastoitalia.survey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SurveyModelsTest {
    @Test
    fun parcelSnapshotAndSelectionFixRetainSourceMetadataAndGeometry() {
        val parcel = sampleParcel()
        val fix = SurveyFix(45.8, 8.9, 4.5, 8000, "BORDER", 1.1)
        val exifFix = SurveyFix(45.81, 8.92, null, 9000)

        assertEquals(parcel, decodeParcel(parcel.encode()))
        assertEquals(fix, decodeFix(fix.encode()))
        assertEquals(exifFix, decodeFix(exifFix.encode()))
        val summaryOnly = parcel.copy(latitude = null, longitude = null, geometryGeoJson = null)
        assertEquals(summaryOnly, decodeParcel(summaryOnly.encode()))
        assertThrows(IllegalArgumentException::class.java) { parcel.copy(longitude = null) }
    }

    @Test
    fun findsByAccentsAndLiteralTokensAndCombinesCadastralFilters() {
        val parcel = sampleParcel()
        val entry = SurveyEntry(
            id = "first", title = "Sopralluogo Città", notes = "Accesso Ovest", parcel = parcel,
            origin = SurveyOrigin.MANUAL, fix = null, createdAtMillis = 100,
            inspectionIds = setOf("inspection"), photos = emptyList(),
        )
        val another = entry.copy(id = "other", title = "Bilancio", notes = "", parcel = parcel.copy(sheet = 7))
        val archive = SurveyArchive(listOf(entry, another))

        assertEquals(listOf(entry), archive.search(SurveyFilter(text = "citta ovest", municipality = "BIZZ", provinceCode = "co",
            sheet = 4, parcel = "0001", hasPhotos = false, fromMillis = 100, toMillis = 100, inspectionId = "inspection")))
        assertTrue(archive.search(SurveyFilter(text = "%")).isEmpty())
        assertTrue(archive.search(SurveyFilter(origin = SurveyOrigin.GPS)).isEmpty())
        assertTrue(archive.search(SurveyFilter(fromMillis = 101)).isEmpty())
    }

    @Test
    fun scopedSearchUsesOnlyNotesFromTheSelectedInspection() {
        val entry = SurveyEntry("first", "Mappale", "Nota archivio", sampleParcel(), SurveyOrigin.MANUAL, null, 100,
            setOf("a", "b"), emptyList())
        val firstEntry = entry.copy(inspectionNotes = "Sentiero")
        val otherEntry = entry.copy(inspectionNotes = "Cantiere")
        val first = SurveyInspection("a", "Primo", "", 100, "", 100, listOf(firstEntry), emptyList())
        val other = SurveyInspection("b", "Secondo", "", 100, "", 100, listOf(otherEntry), emptyList())
        val archive = SurveyArchive(listOf(entry), listOf(first, other))

        assertEquals(listOf(firstEntry), archive.search(SurveyFilter(text = "sentiero", inspectionId = "a")))
        assertTrue(archive.search(SurveyFilter(text = "cantiere", inspectionId = "a")).isEmpty())
        assertTrue(archive.search(SurveyFilter(text = "sentiero")).isEmpty())
        assertTrue(archive.search(SurveyFilter(inspectionId = "missing")).isEmpty())
    }

    private fun sampleParcel() = SurveyParcel(
        cadastralCode = "A898", municipality = "Bizzarone", provinceCode = "CO", section = "", sheet = 4,
        parcel = "1", annex = "", development = "", reference = "A898_000400.1", sourceVersion = "edizione1", sourceFid = 1,
        latitude = 45.8, longitude = 8.9,
        geometryGeoJson = """{"type":"Polygon","coordinates":[[[8.9,45.8],[8.91,45.8],[8.91,45.81],[8.9,45.8]]]}""",
        areaSquareMetres = 400.0, perimeterMetres = 75.0,
        sourceDate = "Wed, 23 Sep 2026 19:39:56 GMT", sourceBuiltAt = "2026-12-03T22:44:46+00:00",
    )
}
