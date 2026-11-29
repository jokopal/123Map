package app.map123.feature.collect

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import app.map123.core.model.FixQuality
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.ProjectStore
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

class TestHostApp : Application(), TrackRecordingHost {
    val channel = Channel<PositionState>(Channel.UNLIMITED)
    var db: ProjectDb? = null
    override val trackPositions: Flow<PositionState> = channel.receiveAsFlow()
    override fun trackProject(): ProjectDb? = db
    override fun trackGnssContext() = GnssContext(antennaHeight = 2.0)
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TestHostApp::class)
class TrackRecordingTest {
    private lateinit var root: File
    private lateinit var db: ProjectDb
    private var now = 1_764_300_000_000L

    @Before fun setUp() {
        root = Files.createTempDirectory("track").toFile()
        db = ProjectStore(root, "dev") { now++ }.create("P")
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private fun north(m: Double, fix: FixQuality = FixQuality.RTK_FIX) =
        PositionState(fix = fix, lat = -6.9 + m / 110_574.0, lon = 107.6, ellipsoidHeight = 702.0)

    @Test fun recorderFiltersAndMeasures() {
        var clock = 0L
        val rec = TrackRecorder(db, StreamingFilter(minDistanceM = 10.0), GnssContext(antennaHeight = 2.0)) { clock }
        val t = rec.start("Pagi", 0)
        for (m in 0..50 step 2) { clock += 1000; rec.offer(north(m.toDouble())) }
        rec.offer(PositionState()) // no fix: ignored
        assertEquals(6, rec.vertexCount) // 0, 10, 20, 30, 40, 50 m
        val stored = db.tracks().single { it.meta.uuid == t.meta.uuid }
        assertEquals(6, stored.vertices.size)
        assertEquals(700.0, stored.vertices.first().ellipsoidHeight!!, 1e-9)
        assertEquals(50.0, rec.lengthM, 0.2)
        rec.stop()
        assertEquals(null, rec.offer(north(100.0)))

        // resume continues the same track, measuring from its last vertex
        val again = TrackRecorder(db, StreamingFilter(minDistanceM = 10.0), GnssContext()) { clock }
        again.resume(t.meta.uuid)
        assertEquals(6, again.vertexCount)
        assertEquals(null, again.offer(north(55.0)))
        assertNotNull(again.offer(north(61.0)))
        assertEquals(7, db.tracks().single().vertices.size)
        assertEquals(61.0, again.lengthM, 0.2)
    }

    @Test fun serviceRecordsInForegroundAndStops() {
        val app = RuntimeEnvironment.getApplication() as TestHostApp
        app.db = db
        val intent = TrackRecordingService.startIntent(app, "Track uji", 0xFF00FF00.toInt(), minDistanceM = 5.0)
        val controller = Robolectric.buildService(TrackRecordingService::class.java, intent).create().startCommand(0, 1)
        val service = controller.get()
        assertNotNull(shadowOf(service).lastForegroundNotification)
        assertFalse(shadowOf(service).isForegroundStopped)
        assertNotNull(app.getSystemService(NotificationManager::class.java).getNotificationChannel("track_recording"))
        assertTrue(TrackRecordingService.state.value.recording)

        listOf(0.0, 1.0, 6.0, 7.0, 12.0).forEach { app.channel.trySend(north(it)) }
        val deadline = System.currentTimeMillis() + 5000
        while (TrackRecordingService.state.value.vertices < 3 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(3, TrackRecordingService.state.value.vertices)
        val track = db.tracks().single()
        assertEquals("Track uji", track.name)
        assertEquals(3, track.vertices.size)
        assertEquals(track.meta.uuid, TrackRecordingService.state.value.trackUuid)

        // While recording, an import into the project is refused.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val prefs = app.getSharedPreferences("import", Context.MODE_PRIVATE)
        val collect = CollectController(ProjectStore(root, "dev"), emptyFlow(), { PositionState() }, prefs, scope, Dispatchers.Unconfined)
        prefs.edit().putString("project", db.project.meta.uuid).commit()
        collect.restore()
        assertEquals(ImportOutcome.Refused(CollectMessage.TRACK_RECORDING), runBlocking { collect.importLayers { it.layers() } })
        collect.currentDb()?.close()
        scope.cancel()

        controller.destroy()
        assertFalse(TrackRecordingService.state.value.recording)
    }

    @Test fun serviceWithoutProjectStops() {
        val app = RuntimeEnvironment.getApplication() as TestHostApp
        app.db = null
        val controller = Robolectric.buildService(TrackRecordingService::class.java, Intent(app, TrackRecordingService::class.java))
            .create().startCommand(0, 1)
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        assertTrue(db.tracks().isEmpty())
    }
}
