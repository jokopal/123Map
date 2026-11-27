package app.map123

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.MapTheme
import app.map123.core.model.FixQuality
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MainScreenTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun showsStatusBarMapSlotAndDisabledActions() {
        rule.setContent {
            MapTheme {
                MainScreen(GnssBadgeState(FixQuality.NONE, null, null, null)) { Box(Modifier.testTag("map_slot")) }
            }
        }
        rule.onNodeWithTag("gnss_status_bar").assertIsDisplayed()
        rule.onNodeWithTag("map_slot").assertExists()
        rule.onNodeWithText("+ POINT").assertIsNotEnabled()
        rule.onNodeWithText("AVERAGE").assertIsNotEnabled()
        rule.onNodeWithText("TRACK").assertIsNotEnabled()
        rule.onNodeWithText("No active layer").assertIsDisplayed()
    }
}
