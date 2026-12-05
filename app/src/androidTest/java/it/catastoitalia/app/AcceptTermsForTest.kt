package it.catastoitalia.app

import androidx.test.platform.app.InstrumentationRegistry

// Functional tests start with accepted terms. The separate legal UI tests exercise consent itself.
internal fun acceptTermsForTest() {
    TermsAcceptanceStore(InstrumentationRegistry.getInstrumentation().targetContext).accept()
}
