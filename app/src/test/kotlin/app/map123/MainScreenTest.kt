package app.map123

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.MapTheme
import app.map123.core.geo.ScaleBarSpec
import app.map123.core.model.FixQuality
import app.map123.gnss.nmea.PositionState
import app.map123.gnss.transport.GnssSourceKind
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MainScreenTest {
    @get:Rule val rule = createComposeRule()

    private fun set(actions: MapActions = MapActions()) = rule.setContent {
        MapTheme {
            MainScreen(GnssBadgeState(FixQuality.NONE, null, null, null), ScaleBarSpec(1000.0, 120, "1 km"), actions) {
                Box(Modifier.testTag("map_slot"))
            }
        }
    }

    private val allButtons = listOf(
        "My location", "Search", "Geotagged photo", "Measure distance", "Measure area", "Record / edit",
        "Zoom in", "Zoom out", "Reset north", "Zoom to data",
    )

    @Test fun layoutHasAllRegions() {
        set()
        rule.onNodeWithTag("map_top_bar").assertIsDisplayed()
        rule.onNodeWithText("No project").assertIsDisplayed()
        rule.onNodeWithTag("gnss_status_bar").assertIsDisplayed()
        rule.onNodeWithTag("map_slot").assertExists()
        rule.onNodeWithText("1 km").assertIsDisplayed()
        allButtons.forEach { rule.onNodeWithContentDescription(it).assertHasClickAction() }
        rule.onNodeWithText("+ POINT").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w640dp-h360dp-land") fun landscapeStillShowsEveryButton() {
        set()
        allButtons.forEach { rule.onNodeWithContentDescription(it).assertIsDisplayed() }
    }

    @Test fun workingButtonsCallActions() {
        var zin = 0; var zout = 0; var north = 0; var data = 0
        set(MapActions({ zin++ }, { zout++ }, { north++ }, { data++ }))
        rule.onNodeWithContentDescription("Zoom in").performClick()
        rule.onNodeWithContentDescription("Zoom out").performClick()
        rule.onNodeWithContentDescription("Reset north").performClick()
        rule.onNodeWithContentDescription("Zoom to data").performClick()
        assertEquals(listOf(1, 1, 1, 1), listOf(zin, zout, north, data))
    }

    @Test fun unfinishedButtonShowsComingSoonOnce() {
        set()
        rule.onNodeWithContentDescription("Search").performClick()
        rule.onNodeWithContentDescription("Search").performClick()
        rule.onAllNodesWithText("Coming in a later stage").assertCountEquals(1)
    }

    @Test fun defaultActionsDoNotCrash() {
        set()
        rule.onNodeWithContentDescription("Zoom in").performClick()
    }

    @Test @Config(qualifiers = "in") fun indonesianLabels() {
        set()
        rule.onNodeWithText("Belum ada proyek").assertIsDisplayed()
        rule.onNodeWithContentDescription("Perbesar").assertHasClickAction()
    }

    @Test fun myLocationCallsAction() {
        var n = 0
        set(MapActions(myLocation = { n++ }))
        rule.onNodeWithContentDescription("My location").performClick()
        assertEquals(1, n)
    }

    @Test fun menuSelectsSimulator() {
        var picked: GnssSourceKind? = null
        rule.setContent {
            MapTheme {
                MainScreen(
                    GnssBadgeState(FixQuality.NONE, null, null, null), null, MapActions(),
                    gnssSource = GnssSourceKind.INTERNAL, onGnssSourceChange = { picked = it },
                ) { Box(Modifier.testTag("map_slot")) }
            }
        }
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("GNSS source").assertIsDisplayed()
        rule.onNodeWithText("Simulator (RTK demo)").performClick()
        assertEquals(GnssSourceKind.SIMULATOR, picked)
        rule.onNodeWithText("GNSS source").assertDoesNotExist()
    }

    @Test fun positionMapsToBadge() {
        val badge = PositionState(FixQuality.RTK_FIX, 1.0, 2.0, accuracyH = 0.01, accuracyV = 0.02, satellitesUsed = 22, satellitesInView = 23)
            .toBadge(external = true)
        assertEquals(GnssBadgeState(FixQuality.RTK_FIX, 0.01, 0.02, 22, 23, receiverConnected = true, ntripConnected = false), badge)
    }
}
