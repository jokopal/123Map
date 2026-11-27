package app.map123.core.designsystem

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.map123.core.geo.ScaleBarSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MapComponentsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun topBarShowsTitleSubtitleAndActions() {
        var layers = 0; var rec = 0; var menu = 0
        rule.setContent { MapTheme { MapTopBar("123Map", "No project", { layers++ }, { rec++ }, { menu++ }) } }
        rule.onNodeWithText("123Map").assertIsDisplayed()
        rule.onNodeWithText("No project").assertIsDisplayed()
        rule.onNodeWithContentDescription("Layers").assertHasClickAction().performClick()
        rule.onNodeWithContentDescription("Record track").assertHasClickAction().performClick()
        rule.onNodeWithContentDescription("Menu").assertHasClickAction().performClick()
        assertEquals(listOf(1, 1, 1), listOf(layers, rec, menu))
    }

    @Test fun controlButtonClicks() {
        var n = 0
        rule.setContent { MapTheme { MapControlButton(Icons.Outlined.Add, "Zoom in", { n++ }) } }
        rule.onNodeWithContentDescription("Zoom in").performClick()
        assertEquals(1, n)
    }

    @Test fun scaleBarShowsLabel() {
        rule.setContent { MapTheme { ScaleBarView(ScaleBarSpec(1000.0, 120, "1 km")) } }
        rule.onNodeWithText("1 km").assertIsDisplayed()
    }

    @Test fun scaleBarHiddenWhenNull() {
        rule.setContent { MapTheme { ScaleBarView(null) } }
        rule.onNodeWithTag("scale_bar").assertDoesNotExist()
    }

    @Test fun topBarTextContrast() {
        val a = Color(Tokens.primary).luminance() + 0.05f
        val b = Color(Tokens.onPrimary).luminance() + 0.05f
        assertTrue(maxOf(a, b) / minOf(a, b) >= 4.5f)
    }
}
