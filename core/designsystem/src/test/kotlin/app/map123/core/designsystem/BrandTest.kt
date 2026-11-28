package app.map123.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@RunWith(RobolectricTestRunner::class)
class BrandTest {
    @get:Rule val rule = createComposeRule()

    private fun contrast(fg: Long, bg: Long): Float {
        val a = Color(fg).luminance() + 0.05f
        val b = Color(bg).luminance() + 0.05f
        return max(a, b) / min(a, b)
    }

    private fun hue(c: Long): Float {
        val r = ((c shr 16) and 0xFF) / 255f
        val g = ((c shr 8) and 0xFF) / 255f
        val b = (c and 0xFF) / 255f
        val mx = maxOf(r, g, b)
        val d = mx - minOf(r, g, b)
        val h = when (mx) {
            r -> 60 * (((g - b) / d) % 6)
            g -> 60 * ((b - r) / d + 2)
            else -> 60 * ((r - g) / d + 4)
        }
        return (h + 360) % 360
    }

    private fun hueDistance(a: Long, b: Long) = abs(hue(a) - hue(b)).let { min(it, 360 - it) }

    @Test fun sunlightContrast() {
        assertTrue(contrast(Tokens.onTopBar, Tokens.topBar) >= 7f) // AAA for the title
        assertTrue(contrast(Tokens.onSurface, Tokens.stripSurface) >= 7f)
        assertTrue(contrast(Tokens.onSurfaceVariant, Tokens.surface) >= 4.5f)
        assertTrue(contrast(Tokens.outline, Tokens.surface) >= 3f)
        assertTrue(contrast(Tokens.onPrimaryContainer, Tokens.primaryContainer) >= 7f)
    }

    @Test fun floatBadgeOutlineIsVisibleOnStrip() {
        assertTrue(contrast(Tokens.fixFloatOutline, Tokens.stripSurface) >= 3f)
    }

    @Test fun brandHueStaysAwayFromFixColours() {
        val fix = listOf(Tokens.fixRtk, Tokens.fixFloat, Tokens.fixDgps, Tokens.fixSingle)
        for (brand in listOf(Tokens.primary, Tokens.secondary, Tokens.topBar)) {
            for (f in fix) assertTrue("brand %08x too close to fix %08x".format(brand, f), hueDistance(brand, f) >= 40f)
        }
    }

    @Test fun traverseWalksLegsInOrder() {
        assertEquals(0f, walkedLegs(0f))
        assertEquals(0.5f, walkedLegs(0.5f))
        assertEquals(2f, walkedLegs(2.5f)) // finished traverse holds
        assertEquals(2f, walkedLegs(3f))
    }

    @Test fun loaderIsAccessible() {
        rule.setContent { MapTheme { PolygonLoader("Waiting for satellites") } }
        rule.onNodeWithContentDescription("Waiting for satellites").assertIsDisplayed()
    }
}
