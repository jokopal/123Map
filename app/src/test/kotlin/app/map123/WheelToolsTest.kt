package app.map123

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.MapTheme
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.LatLon
import app.map123.feature.collect.CollectState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class WheelToolsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun findPreviewsAndGoes() {
        var got: LatLon? = null
        rule.setContent { MapTheme { FindCoordinateDialog({ at, _ -> got = at }) {} } }
        rule.onNodeWithTag("find_go").assertIsNotEnabled()
        rule.onNodeWithTag("find_query").performTextInput("-6.9147 107.6098")
        rule.onNodeWithTag("find_preview").assertIsDisplayed()
        rule.onNodeWithTag("find_go").assertIsEnabled().performClick()
        assertEquals(-6.9147, got!!.lat, 1e-9)
        assertEquals(107.6098, got!!.lon, 1e-9)
        rule.onNodeWithTag("find_query").performTextClearance()
        rule.onNodeWithTag("find_query").performTextInput("kebun")
        rule.onNodeWithTag("find_go").assertIsNotEnabled()
        rule.onNodeWithText("Not a coordinate", substring = true).assertIsDisplayed()
    }

    @Test fun saveNeedsPointLayer() {
        rule.setContent { MapTheme { PinCard(LatLon(-6.9, 107.6), "-6.9 107.6", false, {}, {}, {}, {}, {}) } }
        rule.onNodeWithTag("pin_save").assertIsNotEnabled()
        rule.onNodeWithTag("pin_save_hint").assertIsDisplayed()
        rule.onNodeWithTag("pin_stake").assertIsEnabled()
    }

    private val state = CollectState(
        "u", "Desa", listOf(ArFixtures.layer("pt", GeometryType.POINT), ArFixtures.layer("ln", GeometryType.LINE)),
        features = mapOf(
            "pt" to listOf(
                ArFixtures.feature("a", "pt", "Jauh", GeometryType.POINT, offset(500.0)),
                ArFixtures.feature("b", "pt", "Dekat", GeometryType.POINT, offset(20.0)),
            ),
            "ln" to listOf(ArFixtures.feature("c", "ln", "Batas", GeometryType.LINE, offset(100.0), offset(300.0))),
        ),
    )

    private val items = SemanticsMatcher("nav item") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("nav_item_") == true }

    @Test fun navigateListsNearestFirst() {
        var got: StakeTarget? = null
        rule.setContent { MapTheme { NavigateToDialog(state, ArSceneTest.HERE, null, { got = it }, {}) {} } }
        val tags = rule.onAllNodes(items).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
        assertEquals(listOf("nav_item_Dekat", "nav_item_Batas", "nav_item_Jauh"), tags)
        rule.onNodeWithTag("nav_stake").assertIsNotEnabled()
        rule.onNodeWithTag("nav_item_Dekat").performClick()
        rule.onNodeWithTag("nav_follow").assertDoesNotExist()
        rule.onNodeWithTag("nav_stake").performClick()
        assertEquals("Dekat", got?.name)
    }

    @Test fun navigateLineOffersFollow() {
        var got: ArRequest? = null
        rule.setContent { MapTheme { NavigateToDialog(state, ArSceneTest.HERE, null, {}, { got = it }) {} } }
        rule.onNodeWithTag("nav_item_Batas").performClick()
        rule.onNodeWithTag("nav_follow").performClick()
        assertEquals("f:c", got?.lineId)
    }

    @Test fun navigateToTypedCoordinate() {
        var got: StakeTarget? = null
        rule.setContent { MapTheme { NavigateToDialog(state, null, LatLon(-6.9, 107.6), { got = it }, {}) {} } }
        rule.onNodeWithTag("nav_tab_coord").performClick()
        rule.onNodeWithTag("nav_coord").performTextInput("-6.95 107.65")
        rule.onNodeWithTag("nav_stake").performClick()
        assertEquals(-6.95, got!!.lat, 1e-9)
        rule.onNodeWithTag("nav_tab_centre").performClick()
        rule.onNodeWithTag("nav_centre").assertIsDisplayed()
    }

    @Test fun wheelHasTheNewTools() {
        rule.setContent { MapTheme { MainScreen(GnssBadgeState(FixQuality.SINGLE, 3.0, 4.0, 9), null, MapActions()) {} } }
        val labels = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNodes()
            .flatMap { it.config[SemanticsActions.CustomActions].map { a -> a.label } }
        assertTrue(labels.toString(), "Find coordinate" in labels && "Navigate to" in labels)
    }
}
