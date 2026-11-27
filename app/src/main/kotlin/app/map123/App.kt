package app.map123

import android.app.Application
import app.map123.feature.map.MapLibreSetup

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        MapLibreSetup.init(this, BuildConfig.VERSION_NAME)
    }
}
