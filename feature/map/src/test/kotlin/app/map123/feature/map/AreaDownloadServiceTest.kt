package app.map123.feature.map

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

class HostApp : Application(), AreaDownloadHost {
    override val mapLayers by lazy {
        MapLayersRepository(MapLayersStore(File(filesDir, "maps")), TileDownloader(OkHttpClient()), CoroutineScope(Dispatchers.IO + Job()))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = HostApp::class)
class AreaDownloadServiceTest {
    private val server = MockWebServer()

    @After fun tearDown() = server.shutdown()

    @Test fun stopsAtOnceWithoutADownload() {
        val c = Robolectric.buildService(AreaDownloadService::class.java, Intent()).create().startCommand(0, 1)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
    }

    @Test fun showsTheDownloadAndCancelsIt() {
        repeat(20) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)) }
        server.start()
        val c = Robolectric.buildService(AreaDownloadService::class.java, Intent()).create()
        val repo = (c.get().application as HostApp).mapLayers
        val source = MapSource("s", "Uji", SourceKind.XYZ, server.url("/").toString() + "{z}/{x}/{y}.png")
        repo.startDownload(DownloadRequest(source, Bounds(106.0, -6.1, 106.1, -6.0), 10, 11, "Blok A"))
        c.startCommand(0, 1)
        val shadow = shadowOf(c.get())
        assertNotNull(shadow.lastForegroundNotification)
        assertEquals("Downloading Blok A", shadow.lastForegroundNotification.extras.getString("android.title"))
        assertNotNull(shadowOf(c.get().getSystemService(NotificationManager::class.java)).getNotification(AreaDownloadService.NOTIFICATION_ID))
        c.withIntent(Intent(AreaDownloadService.ACTION_CANCEL)).startCommand(0, 2)
        val deadline = System.currentTimeMillis() + 10_000
        while (!shadow.isStoppedBySelf && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        }
        assertTrue(shadow.isStoppedBySelf)
        assertEquals(DownloadStatus.CANCELLED, repo.download.value!!.status)
    }
}
