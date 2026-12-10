package app.map123

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import app.map123.core.designsystem.MapTheme
import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.HeightSource
import app.map123.core.model.PhotoPoint
import app.map123.core.model.SyncMeta
import app.map123.core.model.Vertex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class Photo360Test {
    @get:Rule val rule = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val at = Vertex(
        SyncMeta("v", 0, 0, "d"), "f", 0, -6.9147, 107.6098, 712.5, null, 730.1234, HeightSource.RECEIVER, null, null, 0, null, 0.012, 0.021,
        FixQuality.RTK_FIX, 2.0, 22, 0.6, 1.0, CoordinateSource.GNSS,
    )

    @Test fun equirectangularIsTwoToOne() {
        assertTrue(looksEquirectangular(5760, 2880))
        assertTrue(looksEquirectangular(6080, 3040))
        assertFalse(looksEquirectangular(4032, 3024))
        assertFalse(looksEquirectangular(100, 0))
    }

    @Test fun panningWrapsAroundOneTurn() {
        assertEquals(0f, wrapOffset(0f, 1000f))
        assertEquals(250f, wrapOffset(1250f, 1000f))
        assertEquals(750f, wrapOffset(-250f, 1000f))
        assertTrue(isPhoto360("foto360/1.jpg"))
        assertFalse(isPhoto360("foto/1.jpg"))
    }

    @Test fun photoPointDialogShowsThePanoramaViewer() {
        val media = tmp.newFolder("media")
        File(media, "foto360").mkdirs()
        Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, File(media, "foto360/1.jpg").outputStream())
        val photo = PhotoPoint(SyncMeta("p", 0, 0, "d"), "foto360/1.jpg", "", at)
        rule.setContent { MapTheme { PhotoPointDialog(photo, media, {}, {}, {}, {}) } }
        rule.waitUntil(5_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("photo_360")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("photo_360").assertIsDisplayed()
        rule.onNodeWithText("360° photo point").assertIsDisplayed()
    }
}
