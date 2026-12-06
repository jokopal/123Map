package app.map123.core.designsystem

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import app.map123.core.model.FixQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class FieldBookHeaderTest {
    @get:Rule val rule = createComposeRule()

    private fun set(state: GnssBadgeState, onClick: () -> Unit = {}) =
        rule.setContent { MapTheme { FieldBookHeader(state, onClick, {}) } }

    @Test fun correctionAgeShownWhenKnown() {
        set(GnssBadgeState(FixQuality.RTK_FIX, 0.01, 0.02, 20, ntripConnected = true, correctionAgeS = 2.4))
        rule.onNodeWithTag("gnss_correction_age", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("2 s").assertIsDisplayed()
    }

    @Test fun livePositionShownAndOpensTheDetails() {
        var n = 0
        set(GnssBadgeState(FixQuality.RTK_FIX, 0.01, 0.02, 20, position = PositionPlate("WGS84", listOf(PositionRow("S", "6.91470000"), PositionRow("E", "107.60980000"), PositionRow("Z", "730.123 MSL"))))) { n++ }
        rule.onNodeWithTag("gnss_position").assertIsDisplayed().performClick()
        rule.onNodeWithText("107.60980000", substring = true).assertIsDisplayed()
        rule.onNodeWithText("WGS84").assertIsDisplayed()
        assertEquals(1, n)
    }

    @Test fun tappingThePositionCopiesInsteadOfOpeningTheDetails() {
        var details = 0
        var copies = 0
        rule.setContent {
            MapTheme { FieldBookHeader(GnssBadgeState(FixQuality.SINGLE, 3.0, 4.0, 9, position = PositionPlate("WGS84", listOf(PositionRow("S", "3.26360161"), PositionRow("E", "122.28605150")))), { details++ }, {}, onPosition = { copies++ }) }
        }
        rule.onNodeWithTag("gnss_position").performClick()
        assertEquals(1, copies)
        assertEquals(0, details)
    }

    @Test fun noPositionLineWithoutAPosition() {
        set(GnssBadgeState(FixQuality.NONE, null, null, null))
        rule.onNodeWithTag("gnss_position").assertDoesNotExist()
    }

    @Test fun correctionAgeHiddenWhenUnknown() {
        set(GnssBadgeState(FixQuality.SINGLE, 3.0, 5.0, 8))
        rule.onNodeWithTag("gnss_correction_age", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun ageFormat() {
        assertEquals(null, formatAge(null))
        assertEquals(null, formatAge(-1.0))
        assertEquals("0 s", formatAge(0.2))
        assertEquals("45 s", formatAge(45.0))
        assertEquals("99+ s", formatAge(250.0))
    }

    @Test fun noGnssShowsDashes() {
        set(GnssBadgeState(FixQuality.NONE, null, null, null))
        rule.onNodeWithText("No GNSS").assertIsDisplayed()
        rule.onNodeWithText("H —").assertIsDisplayed()
        rule.onNodeWithText("V —").assertIsDisplayed()
        rule.onNodeWithContentDescription("No receiver").assertExists()
        rule.onNodeWithContentDescription("NTRIP off").assertExists()
    }

    @Test fun rtkFixShowsCentimetres() {
        set(GnssBadgeState(FixQuality.RTK_FIX, 0.012, 0.02, 28, 33, receiverConnected = true, ntripConnected = true))
        rule.onNodeWithText("RTK FIX").assertIsDisplayed()
        rule.onNodeWithText("28/33").assertIsDisplayed()
        rule.onNodeWithText("H 0.012 m").assertIsDisplayed()
        rule.onNodeWithText("V 0.020 m").assertIsDisplayed()
        rule.onNodeWithContentDescription("Receiver connected").assertExists()
        rule.onNodeWithContentDescription("NTRIP connected").assertExists()
    }

    @Test fun singleShowsDecimetres() {
        set(GnssBadgeState(FixQuality.SINGLE, 3.84, 1.0, null, null))
        rule.onNodeWithText("H 3.8 m").assertIsDisplayed()
        rule.onNodeWithText("V 1.0 m").assertIsDisplayed()
        rule.onNodeWithText("—").assertIsDisplayed()
    }

    @Test fun rulerIsLogarithmicAndClamped() {
        assertEquals(0f, rulerFraction(0.001)!!, 1e-6f)
        assertEquals(0f, rulerFraction(0.005)!!, 1e-6f)
        assertEquals(0.25f, rulerFraction(0.05)!!, 1e-6f)
        assertEquals(0.5f, rulerFraction(0.5)!!, 1e-6f)
        assertEquals(1f, rulerFraction(50.0)!!, 1e-6f)
        assertEquals(1f, rulerFraction(900.0)!!, 1e-6f)
        listOf(null, Double.NaN, -1.0).forEach { assertEquals(null, rulerFraction(it)) }
    }

    // NATIVE: real font metrics.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w320dp-h640dp") fun narrowPhoneShowsEveryReading() {
        set(GnssBadgeState(FixQuality.RTK_FLOAT, 12.345, 10.02, 28, 33, receiverConnected = true, ntripConnected = true, correctionAgeS = 99.0))
        listOf("RTK FLOAT", "H 12.3 m", "V 10.0 m", "28/33", "99 s").forEach {
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(it, useUnmergedTree = true).assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get -> get(layouts) }
            val l = layouts.single()
            assertTrue("$it: line ${l.getLineRight(0)} in ${l.size}", l.getLineEnd(0) == it.length && l.getLineRight(0) <= l.size.width + 1f)
        }
        rule.onNodeWithContentDescription("Menu").assertIsDisplayed()
    }

    @Test fun menuButtonAndProjectTab() {
        val hits = mutableListOf<String>()
        rule.setContent {
            MapTheme {
                Column {
                    FieldBookHeader(GnssBadgeState(FixQuality.NONE, null, null, null), {}, { hits += "menu" })
                    ProjectTab("Desa Cibiru", recording = false, { hits += "tab" })
                }
            }
        }
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Desa Cibiru").performClick()
        assertEquals(listOf("menu", "tab"), hits)
    }

    @Test fun clickIsForwarded() {
        var n = 0
        set(GnssBadgeState(FixQuality.NONE, null, null, null)) { n++ }
        rule.onNodeWithTag("gnss_status_bar").performClick()
        assertEquals(1, n)
    }

    @Test @Config(qualifiers = "in") fun indonesianLabels() {
        set(GnssBadgeState(FixQuality.NONE, null, null, null))
        rule.onNodeWithText("Tanpa GNSS").assertIsDisplayed()
        rule.onNodeWithContentDescription("Receiver tidak tersambung").assertExists()
    }

    @Test fun accuracyFormatEdges() {
        assertEquals("0.999 m", formatAccuracy(0.999))
        assertEquals("1.0 m", formatAccuracy(1.0))
        assertEquals("—", formatAccuracy(null))
        assertEquals("—", formatAccuracy(Double.NaN))
        assertEquals("—", formatAccuracy(-0.5))
        assertEquals("12", formatSatellites(null, 12))
        assertEquals("—", formatSatellites(null, null))
    }

    @Test fun fixColorMapping() {
        assertEquals(Color(Tokens.fixRtk), fixColor(FixQuality.RTK_FIX))
        assertEquals(Color(Tokens.fixFloat), fixColor(FixQuality.RTK_FLOAT))
        assertEquals(Color(Tokens.fixNone), fixColor(FixQuality.SIMULATION))
    }

    @Test fun labelContrastMeetsWcagAa() {
        for (fix in FixQuality.values()) {
            val a = fixColor(fix).luminance() + 0.05f
            val b = onFixColor(fix).luminance() + 0.05f
            val ratio = maxOf(a, b) / minOf(a, b)
            assertTrue("$fix contrast $ratio", ratio >= 4.5f)
        }
    }
}
