package app.map123.feature.map

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import app.map123.core.model.GeometryType
import app.map123.core.model.Layer
import app.map123.core.model.PointShape
import app.map123.core.model.SyncMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PointIconTest {
    private val red = 0xFFE53935.toInt()

    private fun layer(shape: PointShape, png: ByteArray? = null, color: Int = red, type: GeometryType = GeometryType.POINT, id: String = "l") =
        Layer(SyncMeta(id, 0, 0, "d"), "L", geometryType = type, color = color, fillColor = color, pointShape = shape, pngSymbol = png)

    private fun png(w: Int, h: Int, color: Int) = ByteArrayOutputStream().also {
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    private fun draw(shape: PointShape) = PointIcon.of(layer(shape)).bitmap(3f)

    @Test fun shapesDiffer() {
        val c = 30
        for (shape in PointShape.entries) assertEquals("$shape centre", red, draw(shape).getPixel(c, c))
        // Between centre and outline: hollow or filled.
        assertEquals(0, Color.alpha(draw(PointShape.CIRCLE).getPixel(c + 10, c)))
        assertEquals(red, draw(PointShape.CIRCLE_FILL).getPixel(c + 10, c))
        // Upper corner: inside the square only.
        assertTrue(Color.alpha(draw(PointShape.SQUARE).getPixel(c - 18, c - 18)) > 0)
        assertEquals(0, Color.alpha(draw(PointShape.TRIANGLE).getPixel(c - 18, c - 18)))
    }

    @Test fun keysFollowTheLook() {
        val a = PointIcon.of(layer(PointShape.CIRCLE))
        assertEquals(a.key, PointIcon.of(layer(PointShape.CIRCLE, id = "other")).key)
        assertNotEquals(a.key, PointIcon.of(layer(PointShape.SQUARE)).key)
        assertNotEquals(a.key, PointIcon.of(layer(PointShape.CIRCLE, color = 1)).key)
        assertNotEquals(PointIcon.of(layer(PointShape.CIRCLE, byteArrayOf(1))).key, PointIcon.of(layer(PointShape.CIRCLE, byteArrayOf(2))).key)
        assertEquals(1, PointIcon.of(listOf(layer(PointShape.CIRCLE), layer(PointShape.CIRCLE, id = "o"), layer(PointShape.CIRCLE, color = 1, type = GeometryType.LINE))).size)
    }

    @Test fun imagesKeepTheirShapeAndBrokenOnesFallBack() {
        val wide = PointIcon.of(layer(PointShape.CIRCLE, png(200, 100, Color.GREEN))).bitmap(2f)
        assertEquals(56 to 28, wide.width to wide.height)
        assertEquals(Color.GREEN, wide.getPixel(20, 10))
        assertEquals(red, PointIcon.of(layer(PointShape.CIRCLE_FILL, byteArrayOf(1, 2, 3))).bitmap(3f).getPixel(30, 30))
    }

    @Test fun storedSymbolsAreSmall() {
        val s = PointIcon.symbolFrom(png(1000, 400, Color.BLUE))!!
        val b = BitmapFactory.decodeByteArray(s, 0, s.size)
        assertEquals(PointIcon.MAX_PNG_PX, b.width)
        assertEquals(38, b.height)
        assertNull(PointIcon.symbolFrom(byteArrayOf(1, 2, 3)))
        assertNull(PointIcon.symbolFrom(ByteArray(0)))
    }
}
