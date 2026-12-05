package app.map123

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.map123.core.designsystem.MapTheme
import app.map123.core.model.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MeasureTest {
    @get:Rule val rule = createComposeRule()

    // 0.001° along the equator: 111.3195 m east, 110.5743 m north (WGS84).
    private val a = LatLon(0.0, 0.0)
    private val b = LatLon(0.0, 0.001)
    private val c = LatLon(0.001, 0.001)

    @Test fun lengthsAndAreasInBothUnits() {
        assertEquals("999.00 m", formatLength(999.0))
        assertEquals("1.500 km", formatLength(1500.0))
        assertEquals("100.00 ft", formatLength(30.48, Units.IMPERIAL))
        assertEquals("1.000 mi", formatLength(1609.344, Units.IMPERIAL))
        assertEquals("1.0000 ha", formatArea(10_000.0))
        assertEquals("1.0000 ac", formatArea(4046.86, Units.IMPERIAL))
        assertEquals("10.8 ft²", formatArea(1.0, Units.IMPERIAL))
    }

    @Test fun summaryNeedsTwoPointsAndAreaNeedsThree() {
        assertNull(MeasureState(false, listOf(a)).summary(Units.METRIC))
        assertEquals("111.32 m", MeasureState(false, listOf(a, b)).summary(Units.METRIC))
        assertEquals("221.89 m", MeasureState(false, listOf(a, b, c)).summary(Units.METRIC))
        assertEquals("111.32 m", MeasureState(true, listOf(a, b)).summary(Units.METRIC))
        // Half of the rectangle.
        assertEquals(111.3195 * 110.5743 / 2, MeasureState(true, listOf(a, b, c)).summary(Units.METRIC)!!.substringBefore(" m²").toDouble(), 0.1)
        assertEquals("110.57 m · 0.00°", MeasureState(false, listOf(a, b, c)).lastLeg(Units.METRIC))
    }

    @Test fun stateSurvivesSaving() {
        for (s in listOf(MeasureState(true), MeasureState(false, listOf(a, LatLon(-6.123456789, 107.1))))) assertEquals(s, MeasureState.decode(s.encode()))
        assertNull(MeasureState.decode(""))
    }

    @Test fun panelUndoesAndClears() {
        var state by mutableStateOf(MeasureState(false, listOf(a, b, c)))
        val hits = mutableListOf<String>()
        rule.setContent {
            CompositionLocalProvider(LocalPrefs provides AppPrefs(units = Units.IMPERIAL)) {
                MapTheme { MeasurePanel(state, { state = it }, { hits += "here" }, { hits += "close" }) }
            }
        }
        rule.onNodeWithTag("measure_value").assertTextEquals("728.00 ft")
        rule.onNodeWithTag("measure_undo").performClick()
        rule.onNodeWithTag("measure_value").assertTextEquals("365.22 ft")
        rule.onNodeWithTag("measure_clear").performClick()
        rule.onNodeWithTag("measure_value").assertTextEquals("Tap the map")
        rule.onNodeWithTag("measure_undo").assertIsNotEnabled()
        rule.onNodeWithTag("measure_here").performClick()
        rule.onNodeWithTag("measure_close").performClick()
        assertEquals(listOf("here", "close"), hits)
    }
}
