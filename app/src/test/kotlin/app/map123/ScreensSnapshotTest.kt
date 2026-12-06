package app.map123

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import app.map123.core.model.FixQuality
import androidx.compose.ui.Modifier
import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import app.map123.core.designsystem.MapTheme
import app.map123.core.storage.ProjectSummary
import app.map123.feature.map.Bounds
import app.map123.feature.map.MapLayers
import app.map123.feature.map.MapSource
import app.map123.feature.map.OverlayLayer
import app.map123.feature.map.SourceKind
import app.map123.gnss.nmea.NmeaAggregator
import app.map123.gnss.nmea.SimulatedReceiver
import app.map123.gnss.ntrip.NtripStatus
import app.map123.gnss.transport.GnssSessionState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders the full-screen dialogs to build/snapshots/ for the design review (no golden comparison). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class ScreensSnapshotTest {
    @get:Rule val rule = createComposeRule()

    private fun render(name: String, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent { MapTheme { content() } }
        rule.mainClock.advanceTimeBy(1500)
        // The dialog has its own window: draw the newest root view, as the main-screen snapshots draw the activity's.
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val views = global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<android.view.View>
        val view = views.last()
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        val out = File("build/snapshots").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(qualifiers = "w411dp-h1900dp-xxhdpi") fun settings() = render("settings") { SettingsDialog(AppPrefs(), {}) {} }

    @Test @Config(qualifiers = "w411dp-h1400dp-xxhdpi") fun about() = render("about") { LicensesDialog {} }

    @Test fun gnss() = render("gnss-detail") {
        val agg = NmeaAggregator()
        val sim = SimulatedReceiver()
        (39..40).forEach { t -> sim.epoch(t).forEach(agg::feed) }
        GnssDetailScreen(GnssSessionState(agg.state, receiverConnected = true, ntrip = NtripStatus.Connected(4096)), "Bluetooth · F9P") {}
    }

    @Test fun projects() = render("projects") {
        ProjectsScreen(
            listOf(ProjectSummary("1", "Desa Cibiru", 0, File("."), 128, 6), ProjectSummary("2", "Batas Kebun Teh", 0, File("."), 42, 3)),
            "1", {}, { _, _ -> }, {}, {}, {},
        )
    }

    @Test fun layers() = render("layers") {
        LayerPanel(
            MapLayers(
                listOf(MapSource("c", "Citra Desa", SourceKind.XYZ, "https://x/{z}/{x}/{y}.jpg"), MapSource("m", "Offline Cibiru", SourceKind.MBTILES, "/maps/m.mbtiles", bounds = Bounds(107.0, -7.0, 107.1, -6.9))),
                basemapId = "m",
                overlays = listOf(OverlayLayer(MapSource("a", "Peta bidang", SourceKind.MBTILES, "/maps/a.mbtiles"), 0.6f)),
            ),
            null, LayerPanelActions(),
        )
    }


    /** Camera facing north, tipped [down] degrees toward the ground, as a phone is held while walking. */
    private fun tipped(down: Double) = object : PoseSource {
        override fun poses(context: android.content.Context, rotation: () -> Int): kotlinx.coroutines.flow.Flow<ArPose> {
            val s = Math.sin(Math.toRadians(down)).toFloat()
            val c = Math.cos(Math.toRadians(down)).toFloat()
            return kotlinx.coroutines.flow.flowOf(ArPose(floatArrayOf(1f, 0f, 0f, 0f, s, -c, 0f, c, s), false))
        }
    }

    private val arState = app.map123.feature.collect.CollectState(
        "u", "Desa Cibiru",
        listOf(ArFixtures.layer("pt", app.map123.core.model.GeometryType.POINT), ArFixtures.layer("pg", app.map123.core.model.GeometryType.POLYGON)),
        features = mapOf(
            "pt" to listOf(
                ArFixtures.feature("a", "pt", "BM 12", app.map123.core.model.GeometryType.POINT, offset(38.0, 6.0)),
                ArFixtures.feature("b", "pt", "Patok 7", app.map123.core.model.GeometryType.POINT, offset(85.0, -30.0)),
                ArFixtures.feature("c", "pt", "Pohon jati", app.map123.core.model.GeometryType.POINT, offset(160.0, 45.0)),
            ),
            "pg" to listOf(
                ArFixtures.feature("d", "pg", "Kebun", app.map123.core.model.GeometryType.POLYGON, offset(12.0, -14.0), offset(12.0, 14.0), offset(70.0, 20.0), offset(70.0, -16.0)),
            ),
        ),
    )

    @Composable
    private fun Ar(request: ArRequest) {
        val here = app.map123.gnss.nmea.PositionState(FixQuality.RTK_FIX, ArSceneTest.HERE.lat, ArSceneTest.HERE.lon, accuracyH = 0.02, altitudeMsl = 712.0)
        ArContent(
            ArSources(arState), here, request, {}, {}, pose = tipped(14.0), fov = 63f to 49f, needsCamera = false,
            camera = { m ->
                // Stand-in for the camera image: sky over a field.
                Box(m.background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF9CC3DD), Color(0xFFD9E4E8), Color(0xFF8B9A6B), Color(0xFF5F6B45)))))
            },
        )
    }

    @Test fun arTarget() = render("ar-target") { Ar(ArRequest(StakeTarget("BM 12", offset(38.0, 6.0).lat, offset(38.0, 6.0).lon, 713.4))) }

    @Test fun arFollow() = render("ar-follow") { Ar(ArRequest(null, "f:d")) }

    @Test fun arPick() = render("ar-pick") { Ar(ArRequest()) }

    @Test fun findCoordinate() = render("find-coordinate") { FindCoordinateDialog({ _, _ -> }) {} }

    @Test fun navigateTo() = render("navigate-to") { NavigateToDialog(arState, ArSceneTest.HERE, null, {}, {}) {} }
}
