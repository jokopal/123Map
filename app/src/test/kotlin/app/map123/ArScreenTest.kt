package app.map123

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.MapTheme
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.feature.collect.CollectState
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The phone upright with the back camera facing north. */
internal object FacingNorth : PoseSource {
    override fun poses(context: android.content.Context, rotation: () -> Int) = flowOf(ArPose(floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f), true))
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class ArScreenTest {
    @get:Rule val rule = createComposeRule()

    private val here = PositionState(FixQuality.RTK_FIX, ArSceneTest.HERE.lat, ArSceneTest.HERE.lon, accuracyH = 0.02)

    private val state = CollectState(
        "u", "Desa", listOf(ArFixtures.layer("pt", GeometryType.POINT), ArFixtures.layer("ln", GeometryType.LINE)),
        features = mapOf(
            "pt" to listOf(ArFixtures.feature("a", "pt", "A", GeometryType.POINT, offset(50.0))),
            "ln" to listOf(ArFixtures.feature("b", "ln", "Batas", GeometryType.LINE, offset(-10.0), offset(90.0))),
        ),
    )

    private fun show(position: PositionState = here, request: ArRequest = ArRequest(), onStakeout: (StakeTarget) -> Unit = {}) = rule.setContent {
        MapTheme { ArContent(ArSources(state), position, request, onStakeout, {}, pose = FacingNorth, camera = {}, fov = 63f to 49f, needsCamera = false) }
    }

    @Test fun noPositionShowsWaiting() {
        show(PositionState())
        rule.onNodeWithTag("ar_waiting").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithTag("ar_pin_A").fetchSemanticsNodes().size)
    }

    @Test fun pinAheadIsShownAndTapSetsTarget() {
        show()
        rule.onNodeWithTag("ar_honest").assertIsDisplayed()
        rule.onNodeWithTag("ar_pin_A").assertIsDisplayed().performClick()
        rule.onNodeWithText("A").assertIsDisplayed()
        rule.onNodeWithTag("ar_distance").assertTextContains("49.7 m")
        rule.onNodeWithTag("ar_offsets").assertTextContains("49.7 m ahead · 0.0 m right")
        assertEquals(0, rule.onAllNodesWithTag("ar_inside").fetchSemanticsNodes().size)
    }

    @Test fun targetBehindAndLeftIsSplit() {
        val p = offset(-30.0, -40.0)
        show(request = ArRequest(StakeTarget("B", p.lat, p.lon)))
        rule.onNodeWithTag("ar_offsets").assertTextContains("behind", substring = true)
        rule.onNodeWithTag("ar_offsets").assertTextContains("left", substring = true)
    }

    @Test fun insideThreeMetresShowsTheBadge() {
        val near = offset(2.0, 1.0)
        show(request = ArRequest(StakeTarget("Patok 2", near.lat, near.lon)))
        rule.onNodeWithTag("ar_inside").assertIsDisplayed()
    }

    @Test fun nearTargetOffersStakeout() {
        var got: StakeTarget? = null
        val near = offset(3.0)
        show(request = ArRequest(StakeTarget("Patok 3", near.lat, near.lon))) { got = it }
        rule.onNodeWithTag("ar_handover").assertIsDisplayed().performClick()
        assertEquals("Patok 3", got?.name)
    }

    @Test fun followLineShowsRemaining() {
        show()
        rule.onNodeWithTag("ar_lines").performClick()
        rule.onNodeWithTag("ar_line_Batas").performClick()
        rule.onNodeWithTag("ar_remaining").assertTextContains("90.0 m", substring = true)
        rule.onNodeWithTag("ar_reverse").performClick()
        rule.onNodeWithTag("ar_remaining").assertTextContains("10.0 m", substring = true)
    }

    @Test fun opensWithNearbyList() {
        var got: StakeTarget? = null
        show { got = it }
        rule.onNodeWithTag("ar_list").assertIsDisplayed()
        rule.onNodeWithTag("ar_item_Batas").assertIsDisplayed()
        rule.onNodeWithTag("ar_item_A").assertIsDisplayed()
        rule.onNodeWithTag("ar_item_stake_A").performClick()
        assertEquals("A", got?.name)
    }

    @Test fun listGoesToPointOrFollowsLine() {
        show()
        rule.onNodeWithTag("ar_item_go_A").performClick()
        rule.onNodeWithTag("ar_distance").assertTextContains("49.7 m")
        rule.onNodeWithTag("ar_stop").performClick()
        rule.onNodeWithTag("ar_item_go_Batas").performClick()
        rule.onNodeWithTag("ar_remaining").assertTextContains("90.0 m", substring = true)
    }

    @Test fun listFoldsAway() {
        show()
        rule.onNodeWithTag("ar_list_toggle").performClick()
        assertEquals(0, rule.onAllNodesWithTag("ar_item_A").fetchSemanticsNodes().size)
        rule.onNodeWithTag("ar_list_toggle").performClick()
        rule.onNodeWithTag("ar_item_A").assertIsDisplayed()
    }

    @Test fun requestSurvivesSaving() {
        val r = ArRequest(StakeTarget("P|1", -6.9, 107.6, 700.0), "f:x")
        assertEquals(r, ArRequest.decode(r.encode()))
        assertEquals(ArRequest(null, "t:1"), ArRequest.decode(ArRequest(null, "t:1").encode()))
        assertEquals(null, ArRequest.decode(""))
    }

    @Test fun mapButtonOpensAr() {
        var opened = false
        rule.setContent { MapTheme { MainScreen(GnssBadgeState(FixQuality.SINGLE, 3.0, 4.0, 9), null, MapActions(ar = { opened = true })) {} } }
        rule.onNodeWithContentDescription("AR navigation").performClick()
        assertTrue(opened)
    }
}
