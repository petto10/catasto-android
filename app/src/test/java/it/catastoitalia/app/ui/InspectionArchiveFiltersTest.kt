package it.catastoitalia.app.ui

import it.catastoitalia.survey.InspectionCategory
import it.catastoitalia.survey.OperatorProfile
import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InspectionArchiveFiltersTest {
    @Test
    fun combinesHistoricalCategoryMunicipalityOperatorAndInclusiveDate() {
        val date = LocalDate.of(2026, 8, 24)
        val entry = InspectionInfo(
            id = "test",
            details = InspectionDraft(title = "Verifica", date = date, category = InspectionCategory("accessi", "Vecchia categoria")),
            parcels = listOf(
                InspectionParcelInfo("near", reference("Bizzarone", "CO")),
                InspectionParcelInfo("other", reference("Milano", "MI")),
            ),
            operator = OperatorProfile(fullName = "Operatore storico", qualification = "Tecnico comunale"),
        )
        val filters = InspectionArchiveFilters("accessi", "Milano (MI)", "Operatore storico", date.toEpochDay())

        assertTrue(filters.matches(entry))
        assertTrue(filters.copy(municipality = "Bizzarone (CO)").matches(entry))
        assertFalse(filters.copy(categoryId = "nuova-categoria").matches(entry))
        assertFalse(filters.copy(municipality = "Milano (CO)").matches(entry))
        assertFalse(filters.copy(operator = "Operatore attuale").matches(entry))
        assertFalse(filters.copy(throughDay = date.minusDays(1).toEpochDay()).matches(entry))
    }

    @Test
    fun filtersLegacyInspectionWithNoCategoryOrOperatorAndUsesPhotoReferences() {
        val legacy = InspectionInfo(
            id = "legacy",
            details = InspectionDraft("Relazione precedente"),
            photos = listOf(InspectionPhotoInfo("photo", 1L, reference("Milano", "MI"))),
        )
        val filters = InspectionArchiveFilters(categoryId = "", municipality = "Milano (MI)", operator = "")

        assertTrue(filters.matches(legacy))
        assertFalse(filters.matches(legacy.copy(operator = OperatorProfile(organization = "Comune di Milano"))))
        assertFalse(filters.matches(legacy.copy(photos = emptyList())))
    }

    private fun reference(municipality: String, province: String) = RecordedParcel(
        ParcelInfo(municipality, municipality, sheet = "1", parcel = "1", provinceCode = province),
        ParcelOrigin.MANUAL, 1L, "fixture",
    )
}
