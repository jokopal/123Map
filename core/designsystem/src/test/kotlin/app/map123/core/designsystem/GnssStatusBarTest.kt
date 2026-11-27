package app.map123.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.map123.core.model.FixQuality
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class GnssStatusBarTest {
    @get:Rule val rule = createComposeRule()

    @Test fun showsNoGnssWhenNoFix() {
        rule.setContent { MapTheme { GnssStatusBar(GnssBadgeState(FixQuality.NONE, null, null, null), {}) } }
        rule.onNodeWithText("No GNSS").assertIsDisplayed()
    }

    @Test fun showsRtkFixWithAccuracyAndSats() {
        rule.setContent { MapTheme { GnssStatusBar(GnssBadgeState(FixQuality.RTK_FIX, 0.012, 0.02, 28), {}) } }
        rule.onNodeWithText("RTK FIX").assertIsDisplayed()
        rule.onNodeWithText("H 0.012 m").assertIsDisplayed()
        rule.onNodeWithText("V 0.020 m").assertIsDisplayed()
        rule.onNodeWithText("Sat 28").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "in") fun indonesianLabels() {
        rule.setContent { MapTheme { GnssStatusBar(GnssBadgeState(FixQuality.NONE, null, null, null), {}) } }
        rule.onNodeWithText("Tanpa GNSS").assertIsDisplayed()
    }

    @Test fun fixColorMapping() {
        assertEquals(Color(Tokens.fixRtk), fixColor(FixQuality.RTK_FIX))
        assertEquals(Color(Tokens.fixFloat), fixColor(FixQuality.RTK_FLOAT))
        assertEquals(Color(Tokens.fixNone), fixColor(FixQuality.SIMULATION))
    }

    @Test fun labelContrastMeetsWcagAa() {
        for (fix in FixQuality.values()) {
            val a = fixColor(fix).luminance() + 0.05f
            val b = onFixColor(fix).luminance() + 0.05f
            val ratio = maxOf(a, b) / minOf(a, b)
            assertTrue("$fix contrast $ratio", ratio >= 4.5f)
        }
    }
}
