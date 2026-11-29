package app.map123

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ImportIntentTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val uri = Uri.parse("content://com.whatsapp.provider.media/item/12")

    private fun offers(intent: Intent) =
        app.packageManager.queryIntentActivities(intent.addCategory(Intent.CATEGORY_DEFAULT), 0).any { it.activityInfo.name == MainActivity::class.java.name }

    private fun view(type: String, data: Uri = uri) = offers(Intent(Intent.ACTION_VIEW).setDataAndType(data, type))
    private fun send(type: String, action: String = Intent.ACTION_SEND) = offers(Intent(action).setType(type))

    @Test fun openWithCoversTheSupportedTypes() {
        listOf(
            "application/vnd.google-earth.kml+xml", "application/vnd.google-earth.kmz", "application/gpx+xml", "application/geo+json",
            "application/geopackage+sqlite3", "text/csv", "text/comma-separated-values", "application/zip", "application/octet-stream",
        ).forEach { assertTrue(it, view(it)) }
    }

    @Test fun openWithRecognisesExtensionsUnderAnyType() {
        listOf("kml", "kmz", "gpx", "geojson", "gpkg", "swmz", "swmaps", "swmt", "mbtiles", "pmtiles", "shp").forEach {
            assertTrue(it, view("text/x-unknown", Uri.parse("content://files/downloads/peta%20desa.v2.$it")))
        }
    }

    @Test fun unrelatedFilesAndWebLinksAreLeftAlone() {
        assertFalse(view("application/pdf")) // most PDFs are not maps; sharing one to 123Map works
        assertTrue(send("application/pdf"))
        assertTrue(view("image/tiff") && send("image/tiff"))
        listOf("image/jpeg", "text/plain", "text/html", "video/mp4").forEach {
            assertFalse(it, view(it))
            assertFalse(it, send(it))
        }
        assertFalse(offers(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/a.kml"))))
    }

    @Test fun shareToCoversTheSupportedTypes() {
        listOf("application/vnd.google-earth.kmz", "application/octet-stream", "application/zip", "text/csv", "application/json", "text/xml")
            .forEach { assertTrue(it, send(it)) }
        assertTrue(send("application/octet-stream", Intent.ACTION_SEND_MULTIPLE))
    }

    /** A second instance in the sending app's task would compete for the collection events. */
    @Test fun onlyOneMainActivity() {
        val info = app.packageManager.getActivityInfo(android.content.ComponentName(app, MainActivity::class.java), 0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, info.launchMode)
    }

    @Test fun urisComeFromTheIntent() {
        assertEquals(listOf(uri), importUris(Intent(Intent.ACTION_VIEW, uri)))
        assertEquals(listOf(uri), importUris(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uri)))
        val two = arrayListOf(uri, Uri.parse("content://b/2"))
        assertEquals(two, importUris(Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, two)))
        assertNull(importUris(Intent(Intent.ACTION_MAIN)))
        assertNull(importUris(null))
    }

    @Test fun hostileOrOldIntentsAreHarmless() {
        assertEquals(emptyList<Uri>(), importUris(Intent(Intent.ACTION_SEND)))
        assertEquals(emptyList<Uri>(), importUris(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, Intent("x"))))
        // Reopened from Recents: the same document must not be imported again.
        assertNull(importUris(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
    }

    @Test fun namesAreMadeSafe() {
        fun name(n: String, mime: String? = null) = safeName(DocumentInfo(n, null, mime))
        assertEquals("passwd", name("../../etc/passwd"))
        assertEquals("a.kml", name("C:\\x\\a.kml"))
        assertEquals("file", name("\u0000"))
        assertEquals("bashrc", name(".bashrc"))
        assertEquals("DOC-1.geojson", name("DOC-1", "application/geo+json; charset=utf-8"))
        assertTrue(name("x".repeat(500) + ".gpkg").let { it.length <= 80 && it.endsWith(".gpkg") })
    }

    @Test fun providersMayAnswerNothing() {
        val docs = ContentDocuments(app.contentResolver)
        assertEquals("12", docs.info(uri).name)
        assertNull(docs.info(uri).size)
        shadowOf(app.contentResolver).registerInputStream(uri, "isi".byteInputStream())
        assertEquals("isi", docs.open(uri).reader().readText())
        runCatching { docs.open(Uri.parse("content://none/1")) }.exceptionOrNull()?.let { assertTrue(it is FileNotFoundException || it is UnsupportedOperationException) }
    }
}
