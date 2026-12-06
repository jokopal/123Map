package app.map123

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

}
