package app.map123

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.map123.core.designsystem.MapTheme
import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.HeightSource
import app.map123.core.model.PhotoPoint
import app.map123.core.model.SyncMeta
import app.map123.core.model.Vertex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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
class UbstTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val at = Vertex(
        SyncMeta("v", 0, 0, "d"), "f", 0, -6.9147, 107.6098, 712.5, null, 730.1234, HeightSource.RECEIVER, null, null, 0, null, 0.012, 0.021,
        FixQuality.RTK_FIX, 2.0, 22, 0.6, 1.0, CoordinateSource.GNSS,
    )

    private fun jpeg(f: File, color: Int, w: Int = 400, h: Int = 300) {
        f.parentFile?.mkdirs()
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.JPEG, 90, f.outputStream())
    }

    @Test fun windsAreClockwiseAndTurnsShortest() {
        assertEquals(listOf("U", "T", "S", "B"), Wind.entries.map { it.file })
        assertEquals(10.0, ubstTurn(Wind.NORTH, 350f)!!, 1e-9)
        assertEquals(-20.0, ubstTurn(Wind.EAST, 110f)!!, 1e-9)
        assertNull(ubstTurn(Wind.SOUTH, null))
        assertTrue(ubstAligned(-15.0))
        assertFalse(ubstAligned(15.5))
        assertFalse(ubstAligned(null))
    }

    @Test fun pathsOfASet() {
        assertEquals("ubst/42/T.jpg", ubstPath(42, Wind.EAST))
        assertTrue(isUbst(ubstSheetPath(42)))
        assertFalse(isUbst("foto/1.jpg"))
        assertEquals(listOf("ubst/42/U.jpg", "ubst/42/T.jpg", "ubst/42/S.jpg", "ubst/42/B.jpg"), ubstPictures(ubstSheetPath(42)).map { it.second })
    }

    @Test fun sheetIsTwoByTwoInTakingOrder() {
        val colors = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
        val files = colors.mapIndexed { i, c -> tmp.root.resolve("$i.jpg").also { jpeg(it, c) } }
        val sheet = tmp.root.resolve("sheet.jpg")
        UbstSheet.write(files, sheet, tileWidth = 200)
        val b = BitmapFactory.decodeFile(sheet.path)
        assertEquals(2 * 200 + 2, b.width)
        assertEquals(2 * 150 + 2, b.height)
        fun near(px: Int, c: Int) = listOf(Color.red(px) - Color.red(c), Color.green(px) - Color.green(c), Color.blue(px) - Color.blue(c)).all { kotlin.math.abs(it) < 40 }
        assertTrue(near(b.getPixel(50, 50), Color.RED))
        assertTrue(near(b.getPixel(350, 50), Color.GREEN))
        assertTrue(near(b.getPixel(50, 250), Color.BLUE))
        assertTrue(near(b.getPixel(350, 250), Color.YELLOW))
    }

    @Test fun windTagDarkensTheTop() {
        val bmp = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        WindTagRenderer.draw(ApplicationProvider.getApplicationContext(), bmp, "UTARA", "Camera 2°")
        assertNotEquals(Color.WHITE, bmp.getPixel(390, 2)) // band along the top
        assertEquals(Color.WHITE, bmp.getPixel(200, 299)) // the rest untouched
    }

    @Test fun photoPointDialogShowsTheFourWinds() {
        val media = tmp.newFolder("media")
        Wind.entries.forEach { jpeg(File(media, ubstPath(7, it)), Color.GRAY) }
        jpeg(File(media, ubstSheetPath(7)), Color.GRAY, 802, 602)
        val photo = PhotoPoint(SyncMeta("p", 0, 0, "d"), ubstSheetPath(7), "", at)
        rule.setContent { MapTheme { PhotoPointDialog(photo, media, {}, {}, {}, {}) } }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("ubst_grid")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Four-direction photo point").assertIsDisplayed()
        listOf("NORTH", "EAST", "SOUTH", "WEST").forEach { rule.onNodeWithText(it).assertIsDisplayed() }
        rule.onNodeWithTag("ubst_S").performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("ubst_large")).fetchSemanticsNodes().isNotEmpty() }
    }
}
