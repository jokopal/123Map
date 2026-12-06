package app.map123

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.HeightSource
import app.map123.core.model.SyncMeta
import app.map123.core.model.Vertex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class FieldPhotoTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private val at = Vertex(
        SyncMeta("v", 0, 0, "d"), "f", 0, -6.9147, 107.6098, 712.5, null, 730.1234, HeightSource.RECEIVER, null, null, 0, null, 0.012, 0.021,
        FixQuality.RTK_FIX, 2.0, 22, 0.6, 1.0, CoordinateSource.GNSS,
    )
    private val texts = StampTexts("No GNSS position", "%1\$s m MSL", "%1\$s m ellipsoid", "Camera %1\$d°", "Project %1\$s") { if (it == FixQuality.RTK_FIX) "RTK FIX" else "SINGLE" }

    // 2026-12-06 16:20:31 in Jakarta.
    private val time = 1_796_548_831_000L
    private val jakarta = ZoneId.of("Asia/Jakarta")
    private val info = StampInfo(at, 123.4f, time, jakarta, "Desa Cibiru", mapOf("Klien" to "PT Tanah Air"), "Patok Batas / BM-12")

    @Test fun stampLinesInOrder() {
        assertEquals(
            listOf(
                "-6.91470000, 107.60980000",
                "730.123 m MSL  ·  RTK FIX  ·  H 0.012 m  ·  V 0.021 m",
                "06-12-2026 16:20:31 UTC+07:00  ·  Camera 123°",
                "Project Desa Cibiru  ·  Patok Batas / BM-12",
                "Klien: PT Tanah Air",
                "Surveyor: Budi",
            ),
            stampLines(info, AppPrefs(stampNote = " Surveyor: Budi "), texts),
        )
    }

    @Test fun stampFollowsTheFormatAndTheChosenFields() {
        val utm = stampLines(info, AppPrefs(coords = CoordFormat.UTM, stampFields = setOf(StampField.TIME)), texts)
        assertTrue(utm[0], utm[0].startsWith("48S  788"))
        assertEquals("-6.91470000, 107.60980000", utm[1])
        assertEquals("06-12-2026 16:20:31 UTC+07:00", utm[2])
        assertEquals(3, utm.size)
        // Ellipsoidal height without a geoid; no position at all.
        assertEquals("712.500 m ellipsoid", stampLines(info.copy(at = at.copy(orthoHeight = null)), AppPrefs(stampFields = setOf(StampField.HEIGHT)), texts)[1])
        assertEquals(listOf("No GNSS position"), stampLines(info.copy(at = null), AppPrefs(stampFields = emptySet()), texts))
        assertEquals("06-12-2026 09:20:31 UTC", stampLines(info.copy(zone = ZoneId.of("UTC")), AppPrefs(stampFields = setOf(StampField.TIME)), texts)[1])
    }

    @Test fun secondsToATenthOfAMillisecondOfArc() {
        assertEquals("6/1,54/1,529200/10000", FieldPhoto.dms(-6.9147))
        assertEquals("107/1,36/1,352800/10000", FieldPhoto.dms(107.6098))
    }

    private fun cameraJpeg(width: Int, height: Int, orientation: Int): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.rgb(90, 160, 210))
            // A red block in the raw top-left corner shows where the picture was turned to.
            drawRect(0f, 0f, width / 4f, height / 4f, Paint().apply { color = Color.RED })
        }
        val f = tmp.newFile("raw.jpg")
        f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        ExifInterface(f.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            setAttribute(ExifInterface.TAG_MAKE, "TestCam")
            saveAttributes()
        }
        return f
    }

    @Test fun uprightStampedAndGeotagged() {
        val raw = cameraJpeg(800, 600, ExifInterface.ORIENTATION_ROTATE_90)
        val out = File(tmp.root, "foto/1.jpg").apply { parentFile!!.mkdirs() }
        FieldPhoto.finish(context, raw, out, info, stampLines(info, AppPrefs(), texts))

        val picture = BitmapFactory.decodeFile(out.path)
        assertEquals(600, picture.width)
        assertEquals(800, picture.height)
        // Turned a quarter clockwise: the raw top-left is now top-right.
        assertTrue(Color.red(picture.getPixel(590, 10)) > 200)
        assertTrue(Color.red(picture.getPixel(10, 10)) < 150)
        // The band darkens the bottom; the sky above it is untouched.
        val band = StampRenderer.bandHeight(600, 800, 6)
        assertTrue(Color.blue(picture.getPixel(2, 800 - band / 3)) < 120)
        assertTrue(Color.blue(picture.getPixel(300, 800 - band - 20)) > 180)

        val exif = ExifInterface(out.path)
        val latLong = exif.latLong
        assertNotNull(latLong)
        assertEquals(-6.9147, latLong!![0], 1e-7)
        assertEquals(107.6098, latLong[1], 1e-7)
        assertEquals(730.123, exif.getAltitude(0.0), 1e-3)
        assertEquals(ExifInterface.ORIENTATION_NORMAL, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
        assertEquals("2026:12:06 16:20:31", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals("+07:00", exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL))
        assertEquals("2026:12:06", exif.getAttribute(ExifInterface.TAG_GPS_DATESTAMP))
        assertEquals(123.4, exif.getAttributeDouble(ExifInterface.TAG_GPS_IMG_DIRECTION, 0.0), 0.01)
        assertEquals("TestCam", exif.getAttribute(ExifInterface.TAG_MAKE))
        assertEquals("123Map", exif.getAttribute(ExifInterface.TAG_SOFTWARE))
        assertFalse(File(out.path + ".part").exists())
    }

    @Test fun inPlaceWithoutStampOrPosition() {
        val raw = cameraJpeg(400, 300, ExifInterface.ORIENTATION_NORMAL)
        FieldPhoto.finish(context, raw, raw, info.copy(at = null), null)
        val picture = BitmapFactory.decodeFile(raw.path)
        assertEquals(400, picture.width)
        assertTrue(Color.blue(picture.getPixel(200, 295)) > 180)
        val exif = ExifInterface(raw.path)
        assertEquals(null, exif.latLong)
        assertEquals("2026:12:06 16:20:31", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
    }

    /** For eyes, not asserts: build/snapshots/stamp.png. */
    @Test fun stampSnapshot() {
        val raw = cameraJpeg(1600, 1200, ExifInterface.ORIENTATION_NORMAL)
        val out = File("build/snapshots").apply { mkdirs() }.let { File(it, "stamp.jpg") }
        FieldPhoto.finish(context, raw, out, info, stampLines(info, AppPrefs(coords = CoordFormat.UTM, stampNote = "PT Survei Nusantara · Budi"), texts))
        assertTrue(out.length() > 0)
    }

    @Test fun galleryNames() {
        val name = galleryName("Desa Cibiru / Blok 3", time)
        assertTrue(name, name.matches(Regex("123Map_Desa_Cibiru_Blok_3_\\d{8}_\\d{6}\\.jpg")))
        assertTrue(galleryName(null, time).matches(Regex("123Map_\\d{8}_\\d{6}\\.jpg")))
    }

    @Test fun cameraLooksAlongItsBack() {
        // Upright, screen to the user: back camera (-Z) north, then east.
        assertEquals(0f, cameraAzimuth(floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f)), 0.01f)
        assertEquals(90f, cameraAzimuth(floatArrayOf(0f, 0f, -1f, -1f, 0f, 0f, 0f, 1f, 0f)), 0.01f)
        // Flat on the table, top to the west: the top of the phone decides.
        assertEquals(270f, cameraAzimuth(floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)), 0.01f)
    }

    @Test fun cameraSettingsAreKept() {
        val store = context.getSharedPreferences("camera", Context.MODE_PRIVATE)
        val p = AppPrefs(stamp = false, stampFields = setOf(StampField.TIME, StampField.PROJECT), stampNote = "PT X", galleryCopy = false, systemCamera = true)
        AppSettings(store).save(p)
        assertEquals(p, AppSettings(store).prefs.value)
        assertEquals(AppPrefs(), AppSettings(context.getSharedPreferences("fresh", Context.MODE_PRIVATE)).prefs.value)
    }
}
