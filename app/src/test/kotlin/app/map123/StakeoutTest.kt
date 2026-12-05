package app.map123

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.map123.core.designsystem.MapTheme
import app.map123.core.model.FixQuality
import app.map123.gnss.nmea.PositionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class StakeoutTest {
    @get:Rule val rule = createComposeRule()

    private val target = StakeTarget("Patok; 1", -6.9, 107.6, ortho = 700.0, ellipsoid = 725.0)
    private val fix = PositionState(fix = FixQuality.RTK_FIX, lat = -6.9, lon = 107.6, altitudeMsl = 702.5, ellipsoidHeight = 727.5)

    @Test fun readings() {
        val south = fix.copy(lat = -6.9 - 10 / 110_574.0)
        val r = stakeReading(target, south, 2.0)!!
        assertEquals(10.0, r.distance, 0.05)
        assertEquals(0.0, r.azimuth, 1e-6)
        assertEquals(r.distance, r.north, 1e-9)
        assertEquals(0.0, r.east, 1e-6)
        assertEquals(-0.5, r.up!!, 1e-9) // the pole tip is at 700.5
        // Like with like only.
        assertEquals(-0.5, stakeReading(target.copy(ortho = null), south, 2.0)!!.up!!, 1e-9)
        assertEquals(-0.5, stakeReading(target, south.copy(altitudeMsl = null), 2.0)!!.up!!, 1e-9)
        assertNull(stakeReading(target.copy(ellipsoid = null), south.copy(altitudeMsl = null), 2.0)!!.up)
        assertNull(stakeReading(target, PositionState(), 2.0))
        val west = stakeReading(target, fix.copy(lon = 107.6 - 0.001), 0.0)!!
        assertEquals(90.0, west.azimuth, 0.01)
        assertEquals(west.distance, west.east, 1e-3)
    }

    @Test fun targetsSurviveRotation() {
        assertEquals(target, StakeTarget.decode(target.encode()))
        val plain = StakeTarget("x", 1.5, -2.25)
        assertEquals(plain, StakeTarget.decode(plain.encode()))
        assertNull(StakeTarget.decode(""))
        val ui = CollectUi(stake = target, capture = listOf("a", "b", "c", "d"))
        val saved = with(CollectUi.Saver) { androidx.compose.runtime.saveable.SaverScope { true }.save(ui) }!!
        val back = CollectUi.Saver.restore(saved)!!
        assertEquals(target, back.stake)
        assertEquals(ui.capture, back.capture)
    }

    @Test fun ringsOnceNearTheLimit() {
        assertFalse(isThere(false, 1.01, 1.0))
        assertTrue(isThere(false, 1.0, 1.0))
        assertTrue(isThere(true, 1.4, 1.0)) // noise
        assertFalse(isThere(true, 1.6, 1.0))
    }

    @Test fun headings() {
        assertEquals(359f, smoothAngle(350f, 8f, 0.5f), 0.01f)
        assertEquals(350f, smoothAngle(null, -10f, 0.25f), 0.01f)
        assertEquals(45f, heading(fix.copy(speedMps = 1.5, courseDeg = 45.0), Compass(10f, true))!!, 0f)
        // Declination near Bandung is about +0.6 degrees.
        assertEquals(10.6f, heading(fix.copy(speedMps = 0.1, courseDeg = 45.0), Compass(10f, true), 1_796_000_000_000)!!, 0.5f)
        assertNull(heading(fix, null))
        assertEquals(10f, heading(PositionState(), Compass(10f, true))!!, 0f)
    }

    @Test fun panel() {
        val log = mutableListOf<String>()
        var position by mutableStateOf(PositionState())
        rule.setContent {
            MapTheme {
                CompositionLocalProvider(LocalPrefs provides AppPrefs()) {
                    StakeoutPanel(target, position, 2.0, true, { log += "record" }, { log += "show" }, { log += "close" }, compass = null)
                }
            }
        }
        rule.onNodeWithTag("stake_distance").assertDoesNotExist()
        position = fix.copy(lat = -6.9 - 10 / 110_574.0)
        rule.onNodeWithTag("stake_distance").assertTextContains("m  0.0°", substring = true)
        rule.onNodeWithTag("stake_offsets").assertTextContains("Down 0.500 m", substring = true)
        position = fix
        rule.onNodeWithTag("stake_distance").assertTextEquals("0.000 m  0.0°")
        rule.onNodeWithTag("stake_record").performClick()
        rule.onNodeWithTag("stake_show").performClick()
        rule.onNodeWithTag("stake_close").performClick()
        assertEquals(listOf("record", "show", "close"), log)
    }
}
