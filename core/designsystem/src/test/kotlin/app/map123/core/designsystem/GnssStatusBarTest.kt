package app.map123.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.map123.core.model.FixQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class GnssStatusBarTest {
    @get:Rule val rule = createComposeRule()

    private fun set(state: GnssBadgeState, onClick: () -> Unit = {}) =
        rule.setContent { MapTheme { GnssStatusBar(state, onClick) } }

    @Test fun correctionAgeShownWhenKnown() {
        set(GnssBadgeState(FixQuality.RTK_FIX, 0.01, 0.02, 20, ntripConnected = true, correctionAgeS = 2.4))
        rule.onNodeWithTag("gnss_correction_age", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("2 s").assertIsDisplayed()
    }

    @Test fun correctionAgeHiddenWhenUnknown() {
        set(GnssBadgeState(FixQuality.SINGLE, 3.0, 5.0, 8))
        rule.onNodeWithTag("gnss_correction_age", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun ageFormat() {
        assertEquals(null, formatAge(null))
        assertEquals(null, formatAge(-1.0))
        assertEquals("0 s", formatAge(0.2))
        assertEquals("45 s", formatAge(45.0))
        assertEquals("99+ s", formatAge(250.0))
    }

    @Test fun noGnssShowsDashes() {
        set(GnssBadgeState(FixQuality.NONE, null, null, null))
        rule.onNodeWithText("No GNSS").assertIsDisplayed()
        rule.onNodeWithText("ΔH: —").assertIsDisplayed()
        rule.onNodeWithText("ΔV: —").assertIsDisplayed()
        rule.onNodeWithContentDescription("No receiver").assertExists()
        rule.onNodeWithContentDescription("NTRIP off").assertExists()
    }

    @Test fun rtkFixShowsCentimetres() {
        set(GnssBadgeState(FixQuality.RTK_FIX, 0.012, 0.02, 28, 33, receiverConnected = true, ntripConnected = true))
        rule.onNodeWithText("RTK FIX").assertIsDisplayed()
        rule.onNodeWithText("33(28)").assertIsDisplayed()
        rule.onNodeWithText("ΔH: 0.012 m").assertIsDisplayed()
        rule.onNodeWithText("ΔV: 0.020 m").assertIsDisplayed()
        rule.onNodeWithContentDescription("Receiver connected").assertExists()
        rule.onNodeWithContentDescription("NTRIP connected").assertExists()
    }

    @Test fun singleShowsDecimetres() {
        set(GnssBadgeState(FixQuality.SINGLE, 3.84, 1.0, null, null))
        rule.onNodeWithText("ΔH: 3.8 m").assertIsDisplayed()
        rule.onNodeWithText("ΔV: 1.0 m").assertIsDisplayed()
        rule.onNodeWithText("—").assertIsDisplayed()
    }

    @Test fun clickIsForwarded() {
        var n = 0
        set(GnssBadgeState(FixQuality.NONE, null, null, null)) { n++ }
        rule.onNodeWithTag("gnss_status_bar").performClick()
        assertEquals(1, n)
    }

    @Test @Config(qualifiers = "in") fun indonesianLabels() {
        set(GnssBadgeState(FixQuality.NONE, null, null, null))
        rule.onNodeWithText("Tanpa GNSS").assertIsDisplayed()
        rule.onNodeWithContentDescription("Receiver tidak tersambung").assertExists()
    }

    @Test fun accuracyFormatEdges() {
        assertEquals("0.999 m", formatAccuracy(0.999))
        assertEquals("1.0 m", formatAccuracy(1.0))
        assertEquals("—", formatAccuracy(null))
        assertEquals("—", formatAccuracy(Double.NaN))
        assertEquals("—", formatAccuracy(-0.5))
        assertEquals("12", formatSatellites(null, 12))
        assertEquals("—", formatSatellites(null, null))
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
