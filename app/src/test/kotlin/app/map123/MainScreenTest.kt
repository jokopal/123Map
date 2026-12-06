package app.map123

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.robolectric.RuntimeEnvironment
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.MapTheme
import app.map123.core.designsystem.WheelSide
import app.map123.core.geo.ScaleBarSpec
import app.map123.core.model.FixQuality
import app.map123.gnss.nmea.PositionState
import app.map123.gnss.transport.GnssSourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MainScreenTest {
    @get:Rule val rule = createComposeRule()

    private fun set(actions: MapActions = MapActions(), side: WheelSide = WheelSide.RIGHT) = rule.setContent {
        MapTheme {
            MainScreen(GnssBadgeState(FixQuality.NONE, null, null, null), ScaleBarSpec(1000.0, 120, "1 km"), actions, wheelSide = side) {
                Box(Modifier.testTag("map_slot"))
            }
        }
    }

    private val allButtons = listOf(
        "My location", "Record", "Track", "Distance", "Zoom in", "Zoom out", "Reset north", "Zoom to data",
    )

    @Test fun layoutHasAllRegions() {
        set()
        rule.onNodeWithTag("field_book_header").assertIsDisplayed()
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

    @Test fun leftHandedMirrorsWheelAndButtons() {
        set(side = WheelSide.LEFT)
        val root = rule.onRoot().getBoundsInRoot()
        assertEquals(0f, rule.onNodeWithTag("tool_wheel").getBoundsInRoot().left.value, 0.5f)
        assertEquals(root.right.value - 12f, rule.onNodeWithContentDescription("My location").getBoundsInRoot().right.value, 1f)
        allButtons.forEach { rule.onNodeWithContentDescription(it).assertIsDisplayed() }
    }

    @Test @Config(qualifiers = "w640dp-h360dp-land") fun landscapeRegionsDoNotOverlap() {
        set()
        val wheel = rule.onNodeWithTag("tool_wheel").getBoundsInRoot()
        val label = rule.onNodeWithTag("tool_wheel_label").getBoundsInRoot()
        val zoom = rule.onNodeWithContentDescription("Reset north").getBoundsInRoot()
        assertTrue(zoom.right < label.left && zoom.right < wheel.left)
        assertTrue(rule.onNodeWithTag("project_tab").getBoundsInRoot().bottom < zoom.top)
    }

    @Test @Config(qualifiers = "w320dp-h568dp") fun smallPhoneRegionsDoNotOverlap() {
        set()
        val wheel = rule.onNodeWithTag("tool_wheel").getBoundsInRoot()
        val here = rule.onNodeWithContentDescription("My location").getBoundsInRoot()
        val north = rule.onNodeWithContentDescription("Reset north").getBoundsInRoot()
        assertTrue(here.right < wheel.left)
        assertTrue(rule.onNodeWithTag("project_tab").getBoundsInRoot().bottom < north.top)
        allButtons.forEach { rule.onNodeWithContentDescription(it).assertIsDisplayed() }
    }

    @Test fun measureAndSearchToolsAreWired() {
        val hits = mutableListOf<String>()
        rule.setContent {
            MapTheme {
                MainScreen(
                    GnssBadgeState(FixQuality.NONE, null, null, null), null, MapActions(),
                    onSearch = { hits += "search" }, onMeasure = { hits += if (it) "area" else "distance" },
                    onFindCoordinate = { hits += "find" }, onNavigateTo = { hits += "navigate" },
                ) {}
            }
        }
        fun use(vararg path: String) {
            path.forEach { rule.onNodeWithContentDescription(it).performClick() }
            rule.onNodeWithTag("tool_wheel_hub").performClick()
        }
        use("Distance")
        use("Area")
        use("Photo", "Import / export", "Navigate to")
        use("Find coordinate")
        use("Search")
        assertEquals(listOf("distance", "area", "navigate", "find", "search"), hits)
    }

    @Test fun transferToolOffersImportAndExport() {
        val hits = mutableListOf<String>()
        rule.setContent {
            MapTheme {
                CompositionLocalProvider(LocalImport provides { hits += "import" }) {
                    MainScreen(GnssBadgeState(FixQuality.NONE, null, null, null), null, MapActions(), onExport = { hits += "export" }) {}
                }
            }
        }
        fun open() = rule.onNodeWithTag("tool_wheel_hub").performClick()
        for (tool in listOf("Track", "Layers", "Search", "Find coordinate", "Navigate to", "Import / export")) rule.onNodeWithContentDescription(tool).performClick()
        open()
        rule.onNodeWithText("Import…").performClick()
        open()
        rule.onNodeWithText("Export…").performClick()
        assertEquals(listOf("import", "export"), hits)
    }

    @Test fun settingsSwitchTheSide() {
        var prefs by mutableStateOf(AppPrefs())
        rule.setContent { MapTheme { SettingsDialog(prefs, { prefs = it }) {} } }
        rule.onNodeWithTag("set_side_LEFT").performClick()
        assertEquals(WheelSide.LEFT, prefs.wheelSide)
        rule.onNodeWithTag("set_side_LEFT").assertIsSelected()
    }

    @Test fun settingsSurviveAndDefaultToTheRight() {
        val store = RuntimeEnvironment.getApplication().getSharedPreferences("t", Context.MODE_PRIVATE)
        assertEquals(WheelSide.RIGHT, AppSettings(store).prefs.value.wheelSide)
        AppSettings(store).save(AppPrefs(WheelSide.LEFT))
        assertEquals(WheelSide.LEFT, AppSettings(store).prefs.value.wheelSide)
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
        for (tool in listOf("Distance", "Area", "Photo")) rule.onNodeWithContentDescription(tool).performClick()
        repeat(2) { rule.onNodeWithTag("tool_wheel_hub").performClick() }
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
        rule.onNodeWithText("Simulator (RTK demo)").performScrollTo().performClick()
        assertEquals(GnssSourceKind.SIMULATOR, picked)
        rule.onNodeWithText("GNSS source").assertDoesNotExist()
    }

    @Test fun positionMapsToBadge() {
        val badge = PositionState(FixQuality.RTK_FIX, 1.0, 2.0, accuracyH = 0.01, accuracyV = 0.02, satellitesUsed = 22, satellitesInView = 23)
            .toBadge(external = true)
        assertEquals(GnssBadgeState(FixQuality.RTK_FIX, 0.01, 0.02, 22, 23, receiverConnected = true, ntripConnected = false), badge)
    }
}
