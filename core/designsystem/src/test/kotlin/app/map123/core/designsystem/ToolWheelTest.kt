package app.map123.core.designsystem

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SquareFoot
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ToolWheelTest {
    @get:Rule val rule = createComposeRule()

    @Test fun anglesSpreadOverTheHalfCircle() {
        assertEquals(listOf(157.5, 112.5, 67.5, 22.5), wheelAngles(4))
        assertEquals(listOf(90.0), wheelAngles(1))
    }

    @Test fun toolsSitOnTheArcAndHubWorks() {
        val hits = mutableListOf<String>()
        rule.setContent {
            MapTheme {
                ToolWheel(
                    items = listOf(
                        WheelItem(Icons.Outlined.Straighten, "Distance") { hits += "d" },
                        WheelItem(Icons.Outlined.SquareFoot, "Area") { hits += "a" },
                        WheelItem(Icons.Outlined.Search, "Search") { hits += "s" },
                    ),
                    hubIcon = Icons.Outlined.Edit,
                    hubContentDescription = "Record",
                    onHub = { hits += "hub" },
                    radius = 112.dp,
                )
            }
        }
        val wheel = rule.onNodeWithTag("tool_wheel").getBoundsInRoot()
        assertEquals(224f, (wheel.right - wheel.left).value, 0.5f)
        assertEquals(112f, (wheel.bottom - wheel.top).value, 0.5f)
        listOf("Distance", "Area", "Search").forEach { cd ->
            val b = rule.onNodeWithContentDescription(cd).assertIsDisplayed().getBoundsInRoot()
            assertTrue("$cd inside the wheel", b.left >= wheel.left && b.right <= wheel.right && b.top >= wheel.top && b.bottom <= wheel.bottom)
        }
        // Left to right: distance, area, search.
        val xs = listOf("Distance", "Area", "Search").map { rule.onNodeWithContentDescription(it).getBoundsInRoot().left.value }
        assertEquals(xs.sorted(), xs)
        rule.onNodeWithContentDescription("Area").performClick()
        rule.onNodeWithTag("tool_wheel_hub").performClick()
        assertEquals(listOf("a", "hub"), hits)
    }
}
