package app.map123

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.ProjectStore
import app.map123.core.storage.TemplateStore
import app.map123.feature.collect.CollectController
import app.map123.feature.collect.GnssContext
import app.map123.feature.collect.TrackRecordingHost
import app.map123.feature.map.AreaDownloadHost
import app.map123.feature.map.MapLayersRepository
import app.map123.feature.map.MapLibreSetup
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.util.UUID

class App : Application(), TrackRecordingHost, AreaDownloadHost {
    /** Process scope: an area download keeps going when the layer panel closes. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override val mapLayers: MapLayersRepository by lazy {
        MapLayersRepository.create(File(filesDir, "maps"), appScope)
    }

    val settings: AppSettings by lazy { AppSettings(getSharedPreferences("app", Context.MODE_PRIVATE)) }

    val crashReports: CrashReports by lazy { CrashReports(File(filesDir, "crash")) { settings.prefs.value.crashReports } }

    val receiverProfiles: ReceiverProfiles by lazy { ReceiverProfiles(getSharedPreferences("receivers", Context.MODE_PRIVATE)) }

    /** Lives with the process, so a recording track keeps its receiver when the screen is gone. */
    val gnss: GnssController by lazy { GnssController(this, mainScope, geoid = geoids.grid) }

    val geoids: Geoids by lazy { Geoids(File(filesDir, "geoid"), settings.prefs, appScope, Dispatchers.IO) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val collect: CollectController by lazy {
        val prefs = getSharedPreferences("collect", Context.MODE_PRIVATE)
        val device = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also { prefs.edit { putString("device_id", it) } }
        CollectController(
            store = ProjectStore(File(filesDir, "projects"), device),
            positions = trackPositions,
            latest = { gnss.session.value.position },
            prefs = prefs,
            scope = mainScope,
            dispatcher = Dispatchers.IO.limitedParallelism(1),
        )
    }

    /** Offline team (R3): lives with the process like the receiver, so members stay linked across screens. */
    val team: TeamController by lazy {
        val prefs = getSharedPreferences("collect", Context.MODE_PRIVATE)
        val device = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also { prefs.edit { putString("device_id", it) } }
        val hub = TeamHub(device)
        TeamController(getSharedPreferences("team", Context.MODE_PRIVATE), hub, TeamNsd(this, hub, device), gnss.session, mainScope)
    }

    val templates: TemplateStore by lazy { TemplateStore(File(filesDir, "templates")) }

    internal val mock: MockBridge by lazy {
        MockBridge(
            MockLocationPublisher(this), mainScope, settings.prefs.map { it.mockLocation }, gnss.source, gnss.session.map { it.position },
            foreground = { MockLocationService.run(this, it) },
        )
    }

    internal val projectWork: ProjectWork by lazy {
        val documents = ContentDocuments(contentResolver)
        ProjectWork(collect, templates, cacheDir, mainScope, Dispatchers.IO) { uri -> documents.open(uri) to safeName(documents.info(uri)) }
    }

    /** The import in progress; keeps going when the screen rotates. */
    internal val imports: ImportController by lazy {
        ImportController(
            engine = CoreImportEngine,
            documents = ContentDocuments(contentResolver),
            maps = { mapLayers },
            project = { write -> collect.importLayers(write) },
            cacheDir = File(cacheDir, "import"),
            scope = appScope,
            dispatcher = Dispatchers.IO,
        )
    }

    override val trackPositions: Flow<PositionState> by lazy { gnss.session.map { it.position } }

    override fun trackProject(): ProjectDb? = collect.currentDb()

    override fun trackGnssContext(): GnssContext = collect.settings.value.gnssContext()

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLocale.wrap(base))

    override fun onCreate() {
        super.onCreate()
        crashReports.install()
        MapLibreSetup.init(this, BuildConfig.VERSION_NAME)
        // Before anything can share again: a killed 123Map may have left the phone GPS on a frozen position.
        MockLocationPublisher(this).clearStale()
    }
}
