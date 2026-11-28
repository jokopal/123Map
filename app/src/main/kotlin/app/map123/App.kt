package app.map123

import android.app.Application
import app.map123.feature.map.MapLayersRepository
import app.map123.feature.map.MapLibreSetup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

class App : Application() {
    /** Process scope: an area download keeps going when the layer panel closes. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val mapLayers: MapLayersRepository by lazy {
        MapLayersRepository.create(File(filesDir, "maps"), appScope)
    }

    override fun onCreate() {
        super.onCreate()
        MapLibreSetup.init(this, BuildConfig.VERSION_NAME)
    }
}
