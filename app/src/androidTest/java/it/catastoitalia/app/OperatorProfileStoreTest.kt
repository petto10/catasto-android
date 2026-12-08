package it.catastoitalia.app

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.survey.OperatorProfile
import it.catastoitalia.survey.defaultInspectionCategories
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OperatorProfileStoreTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "operator-test-${UUID.randomUUID()}"
    private val context = object : ContextWrapper(app) {
        override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("$prefix-$name", mode)
    }

    @After
    fun cleanup() {
        app.deleteSharedPreferences("$prefix-operator-profile")
        app.deleteSharedPreferences("$prefix-inspection-categories")
    }

    @Test
    fun profileIsOptionalAndChangesRequireADeclaration() {
        val store = OperatorProfileStore(context)
        assertTrue(store.offerSetup)
        store.skip()
        assertFalse(OperatorProfileStore(context).offerSetup)
        assertNull(store.effective())

        val draft = OperatorProfile(" Operatore esempio ", " Geometra ", " Studio ", " Ufficio ", " M1 ", " A1 ", " Contatto ")
        assertThrows(IllegalArgumentException::class.java) { store.save(draft, declared = false) }
        assertNull(store.read())
        store.save(draft, declared = true)

        val reopened = OperatorProfileStore(context)
        assertEquals(draft.normalized(), reopened.effective())
        assertThrows(IllegalArgumentException::class.java) { reopened.save(draft.copy(office = "Altro ufficio"), declared = false) }
        assertEquals(draft.normalized(), reopened.effective())
        reopened.save(OperatorProfile(), declared = false)
        assertNull(OperatorProfileStore(context).read())
    }

    @Test
    fun restoredProfileRequiresLocalDeclarationAndDoesNotReplaceExistingProfile() {
        val store = OperatorProfileStore(context)
        val restored = OperatorProfile(fullName = "Operatore ripristinato", qualification = "Agronomo")
        val other = restored.copy(fullName = "Altro operatore")
        store.restoreDraft(restored)

        val reopened = OperatorProfileStore(context)
        assertEquals(restored, reopened.read())
        assertNull(reopened.effective())
        reopened.save(restored, declared = true)
        store.restoreDraft(other)
        assertEquals(restored, OperatorProfileStore(context).effective())
    }

    @Test
    fun preservesCustomCategoryIdAcrossRenamesAndProtectsBuiltInCategories() {
        val store = CustomCategoryStore(context)
        assertEquals(defaultInspectionCategories, store.categories())
        assertThrows(IllegalArgumentException::class.java) { store.save(null, " protezione civile ") }
        store.save(null, " Verifica sentieri ")
        val custom = store.categories().last()
        assertEquals("Verifica sentieri", custom.name)
        assertThrows(IllegalArgumentException::class.java) { store.save(null, "verifica sentieri") }

        val reopened = CustomCategoryStore(context)
        assertEquals(custom, reopened.categories().last())
        reopened.save(custom.id, "Percorsi pedonali")
        assertEquals(custom.copy(name = "Percorsi pedonali"), store.categories().last())
        reopened.remove(custom.id)
        reopened.remove(defaultInspectionCategories.first().id)
        assertEquals(defaultInspectionCategories, store.categories())
    }
}
