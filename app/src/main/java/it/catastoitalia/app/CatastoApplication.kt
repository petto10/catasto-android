package it.catastoitalia.app

import android.app.Application
import it.catastoitalia.app.diagnostics.Diagnostics

class CatastoApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
    }
}
