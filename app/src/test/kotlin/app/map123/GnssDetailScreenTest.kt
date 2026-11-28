package app.map123

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.map123.core.designsystem.MapTheme
import app.map123.gnss.nmea.Constellation
import app.map123.gnss.nmea.NmeaAggregator
import app.map123.gnss.nmea.SimulatedReceiver
import app.map123.gnss.ntrip.NtripStatus
import app.map123.gnss.transport.GnssSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GnssDetailScreenTest {
    @get:Rule val rule = createComposeRule()

    private fun simulatedFix(): GnssSessionState {
        val agg = NmeaAggregator()
        val sim = SimulatedReceiver()
        (39..40).forEach { t -> sim.epoch(t).forEach(agg::feed) }
        return GnssSessionState(agg.state, receiverConnected = true, ntrip = NtripStatus.Connected(4096))
    }

    @Test fun skyMath() {
        val (zx, zy) = skyOffset(90, 0)
        assertEquals(0f, zx, 1e-6f); assertEquals(0f, zy, 1e-6f) // zenith = centre
        val (nx, ny) = skyOffset(0, 0)
        assertEquals(0f, nx, 1e-6f); assertEquals(-1f, ny, 1e-6f) // north horizon = top
        val (ex, ey) = skyOffset(0, 90)
        assertEquals(1f, ex, 1e-6f); assertEquals(0f, ey, 1e-6f) // east = right
        val (hx, _) = skyOffset(45, 90)
        assertEquals(0.5f, hx, 1e-6f)
    }

    @Test fun constellationColoursAvoidFixColours() {
        val reserved = setOf(0xFF1B873F, 0xFFE0A100, 0xFF1F6FEB, 0xFFD1242F).map { androidx.compose.ui.graphics.Color(it) }
        assertTrue(Constellation.entries.none { constellationColor(it) in reserved })
    }

    @Test fun showsFixPositionAndSky() {
        var closed = false
        rule.setContent { MapTheme { GnssDetailScreen(simulatedFix(), "Simulator") { closed = true } } }
        rule.onNodeWithText("RTK FIX").assertIsDisplayed()
        rule.onNodeWithText("22 / 23").assertIsDisplayed()
        rule.onNodeWithText("Connected, 4 KB received").assertIsDisplayed()
        rule.onNodeWithText("1 s").assertIsDisplayed()
        rule.onNodeWithTag("skyplot").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("signal_bars").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()
        assertTrue(closed)
    }

    @Test fun emptySessionShowsDashesAndNoSky() {
        rule.setContent { MapTheme { GnssDetailScreen(GnssSessionState(), "Phone GPS") {} } }
        rule.onNodeWithText("No fix").assertIsDisplayed()
        rule.onNodeWithText("No satellite data yet.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("skyplot").assertDoesNotExist()
    }
}
