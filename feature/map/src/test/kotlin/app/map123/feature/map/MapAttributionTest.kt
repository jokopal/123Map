package app.map123.feature.map

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class MapAttributionTest {
    @get:Rule val rule = createComposeRule()

    @Test fun showsOsmAttribution() {
        rule.setContent { MapAttribution() }
        rule.onNodeWithText("\u00A9 OpenStreetMap contributors").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "in") fun showsOsmAttributionInIndonesian() {
        rule.setContent { MapAttribution() }
        rule.onNodeWithText("\u00A9 OpenStreetMap contributors").assertIsDisplayed()
    }
}
