package app.map123

import android.app.Application
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import app.map123.core.model.FixQuality
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.MapTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class MapRulersTest {
    @get:Rule val rule = createComposeRule()

    @Test fun graduationFollowsTheZoomOnRoundValues() {
        // 200 m/dp: 64 dp is 12.8 km, so labels every 20 km in quarters.
        rulerScale(200.0, Units.METRIC)!!.let {
            assertEquals(20_000.0, it.stepM, 1e-6)
            assertEquals(4, it.subdivisions)
            assertEquals("0", it.label(0))
            assertEquals("20 km", it.label(1))
        }
        // 0.5 m/dp: 32 m, so 50 m in fifths.
        rulerScale(0.5, Units.METRIC)!!.let {
            assertEquals(50.0, it.stepM, 1e-6)
            assertEquals(5, it.subdivisions)
            assertEquals("100 m", it.label(2))
        }
        // 600 m rounds up to a whole kilometre and says so.
        assertEquals("1 km", rulerScale(600.0 / 64, Units.METRIC)!!.label(1))
        // Close in: decimals of a metre.
        assertEquals("0.2 m", rulerScale(0.002, Units.METRIC)!!.label(1))
        // Imperial: feet, then miles.
        assertEquals("50 ft", rulerScale(0.2, Units.IMPERIAL)!!.label(1))
        assertEquals("2 mi", rulerScale(40.0, Units.IMPERIAL)!!.label(1))
        assertNull(rulerScale(Double.NaN, Units.METRIC))
        assertNull(rulerScale(0.0, Units.METRIC))
    }

    @Test fun guidesSurviveSaving() {
        val g = Guides(listOf(0.25f, 0.5f), listOf(0.75f))
        assertEquals(g, GuidesSaver.restore(with(GuidesSaver) { androidx.compose.runtime.saveable.SaverScope { true }.save(g) }!!))
        assertEquals(Guides(), GuidesSaver.restore(";"))
    }

    private fun show(rulers: Boolean, guides: Boolean) = rule.setContent {
        MapTheme {
            MainScreen(GnssBadgeState(FixQuality.SINGLE, 3.0, 4.0, 9), null, MapActions(), metresPerDp = 200.0, rulers = rulers, guidesOn = guides) {}
        }
    }

    private fun guideCount(n: Int) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, if (n == 1) "1 guide line" else "$n guide lines")

    @Test fun rulersShowOnlyWhenSwitchedOn() {
        show(rulers = false, guides = false)
        rule.onNodeWithTag("ruler_top").assertDoesNotExist()
        rule.onNodeWithTag("ruler_side").assertDoesNotExist()
    }

    @Test fun draggingOnARulerDropsAGuide() {
        show(rulers = true, guides = true)
        rule.onNodeWithTag("ruler_side").assertIsDisplayed()
        rule.onNodeWithTag("ruler_top").assertIsDisplayed().assert(guideCount(0)).performTouchInput { swipe(Offset(100f, centerY), Offset(300f, centerY)) }
        rule.onNodeWithTag("ruler_top").assert(guideCount(1))
        rule.onNodeWithTag("ruler_side").performTouchInput { swipe(Offset(centerX, 100f), Offset(centerX, 400f)) }
        rule.onNodeWithTag("ruler_side").assert(guideCount(1))
    }

    @Test fun guidesSwitchNeedsTheRulers() {
        var prefs by mutableStateOf(AppPrefs())
        rule.setContent { MapTheme { SettingsDialog(prefs, { prefs = it }) {} } }
        rule.onNodeWithTag("set_guides").performScrollTo().assertIsEnabled()
        rule.onNodeWithTag("set_rulers").performScrollTo().performClick()
        assertEquals(false, prefs.rulers)
        rule.onNodeWithTag("set_guides").performScrollTo().assertIsNotEnabled()
    }
}
