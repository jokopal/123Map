package app.map123.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class RotaryWheelTest {
    @get:Rule val rule = createComposeRule()

    private val hits = mutableListOf<String>()
    private val names = listOf("a", "b", "c", "d", "e", "f", "g", "h")
    private val tools = names.map { WheelTool(Icons.Outlined.Add, it) { hits += it } }

    private fun set(side: WheelSide = WheelSide.RIGHT) = rule.setContent {
        MapTheme {
            Box(Modifier.fillMaxSize()) {
                RotaryWheel(tools, side, Modifier.align(if (side == WheelSide.RIGHT) AbsoluteAlignment.BottomRight else AbsoluteAlignment.BottomLeft))
            }
        }
    }

    private fun selected(name: String) = rule.onNodeWithTag("tool_wheel_label").assertTextEquals(name)

    @Test fun offsetsTakeTheShorterWayRound() {
        assertEquals(0f, wheelOffset(0, 0f, 8), 0f)
        assertEquals(3f, wheelOffset(3, 0f, 8), 0f)
        assertEquals(-1f, wheelOffset(7, 0f, 8), 0f)
        assertEquals(1f, wheelOffset(0, 7f, 8), 0f)
        assertEquals(0f, wheelOffset(1, -15f, 8), 0f)
    }

    @Test fun sidesMirror() {
        assertEquals(135f, wheelAngle(0f, 30f, WheelSide.RIGHT), 0f)
        assertEquals(45f, wheelAngle(0f, 30f, WheelSide.LEFT), 0f)
        assertEquals(105f, wheelAngle(1f, 30f, WheelSide.RIGHT), 0f)
        assertEquals(75f, wheelAngle(1f, 30f, WheelSide.LEFT), 0f)
    }

    @Test fun flingIsLimited() {
        assertEquals(1, wheelTarget(1.2f, 0f))
        assertEquals(2, wheelTarget(1.2f, 4f))
        assertEquals(4, wheelTarget(1.2f, 1000f))
        assertEquals(-2, wheelTarget(1.2f, -1000f))
    }

    @Test fun tappingAToolTurnsTheWheelToItAndTheHubRunsIt() {
        set()
        selected("a")
        rule.onNodeWithContentDescription("b").performClick()
        selected("b")
        assertEquals(emptyList<String>(), hits)
        rule.onNodeWithTag("tool_wheel_hub").performClick()
        rule.onNodeWithContentDescription("b").performClick() // at the index now: runs too
        assertEquals(listOf("b", "b"), hits)
    }

    @Test fun laterToolsAreHigherOnBothSides() {
        set(WheelSide.LEFT)
        val a = rule.onNodeWithContentDescription("a").getBoundsInRoot()
        val b = rule.onNodeWithContentDescription("b").getBoundsInRoot()
        val h = rule.onNodeWithContentDescription("h").getBoundsInRoot()
        assertTrue(b.top < a.top && a.top < h.top)
        assertTrue(b.left < a.left && a.left < h.left)
        val wheel = rule.onNodeWithTag("tool_wheel").getBoundsInRoot()
        assertEquals(0f, wheel.left.value, 0.5f)
        listOf(a, b, h).forEach { assertTrue(it.left >= 0.dp && it.right <= wheel.right && it.top >= wheel.top && it.bottom <= wheel.bottom) }
    }

    @Test fun draggingTurnsAndSnaps() {
        set()
        // From the index down to the left end of the rim: the wheel follows the finger, so the next tool comes to the index.
        val away = with(rule.density) { (214 * 0.715f).dp.toPx() }
        rule.onNodeWithTag("tool_wheel").performTouchInput {
            fun at(deg: Double) = Offset(right - away * Math.cos(Math.toRadians(deg)).toFloat(), bottom - away * Math.sin(Math.toRadians(deg)).toFloat())
            down(at(50.0))
            for (d in 49 downTo 22) { advanceEventTime(30); moveTo(at(d.toDouble())) }
            repeat(10) { advanceEventTime(30); moveTo(at(22.0)) } // rest before lifting: no fling
            up()
        }
        rule.waitForIdle()
        selected("b")
        val lens = rule.onNodeWithContentDescription("b").getBoundsInRoot()
        val wheel = rule.onNodeWithTag("tool_wheel").getBoundsInRoot()
        assertEquals(wheel.right.value - 153f * 0.7071f, (lens.left.value + lens.right.value) / 2, 2f)
        assertEquals(emptyList<String>(), hits)
    }

    @Test fun selectionSurvivesRecreation() {
        val restore = StateRestorationTester(rule)
        restore.setContent { MapTheme { Box(Modifier.fillMaxSize()) { RotaryWheel(tools, WheelSide.RIGHT, Modifier.align(AbsoluteAlignment.BottomRight)) } } }
        rule.onNodeWithContentDescription("b").performClick()
        selected("b")
        restore.emulateSavedInstanceStateRestore()
        selected("b")
    }
}
