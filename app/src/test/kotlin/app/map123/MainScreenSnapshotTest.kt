package app.map123

import app.map123.core.designsystem.PositionPlate
import app.map123.core.designsystem.PositionRow
import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.MapTheme
import app.map123.core.designsystem.WheelSide
import app.map123.core.geo.ScaleBarSpec
import app.map123.core.model.FixQuality
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders the main screen to build/snapshots/ for visual review (no golden comparison). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class MainScreenSnapshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeEngine { _, _, _ -> result(patok) }

    private fun render(name: String, panel: (@Composable () -> Unit)? = null, side: WheelSide = WheelSide.RIGHT, recording: String? = null, before: () -> Unit = {}) {
        rule.setContent {
            MapTheme {
                MainScreen(
                    GnssBadgeState(
                        FixQuality.RTK_FLOAT, 0.021, 0.034, 18, 33, receiverConnected = true, ntripConnected = true, correctionAgeS = 2.0,
                        position = PositionPlate("WGS84", listOf(PositionRow("S", "6.91470000"), PositionRow("E", "107.60980000"), PositionRow("Z", "730.123 MSL"))),
                    ),
                    ScaleBarSpec(10_000.0, 150, "10 km"),
                    MapActions(),
                    panel = panel, projectName = "Desa Cibiru", wheelSide = side, recording = recording,
                    // 10 km = 150 px = 50 dp at xxhdpi, as the scale bar above.
                    metresPerDp = 200.0, rulers = true, guidesOn = true, initialGuides = Guides(listOf(0.42f), listOf(0.55f)),
                ) {
                    // Stand-in for map tiles: land/sea gradient so glass surfaces and hairlines can be judged.
                    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFFEDEAE2), Color(0xFFB9D7E8), Color(0xFFCFE3C3)))))
                }
            }
        }
        val out = File("build/snapshots").apply { mkdirs() }
        before()
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun crsPanel() = render(
        "import-crs",
        { CrsPanel(ImportState.NeedCrs("titik batas.csv", 787_000.0, 9_237_000.0), engine.crsChoices, engine::toWgs84, {}, {}, {}) },
    ) { rule.onNodeWithTag("crs_32748").performClick() }

    @Test fun portrait() = render("main-portrait")

    @Test fun leftHanded() = render("main-left", side = WheelSide.LEFT, recording = "REC · 128 points · 1.42 km") {
        rule.onNodeWithContentDescription("Distance").performClick()
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun smallPhone() = render("main-small")

    @Test @Config(qualifiers = "w360dp-h780dp-xxhdpi") fun commonPhone() = render("main-360")

    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi") fun landscape() = render("main-landscape")
}
