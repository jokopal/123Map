package app.map123

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.map123.core.designsystem.MapTheme
import app.map123.feature.map.Bounds
import app.map123.feature.map.DownloadProgress
import app.map123.feature.map.DownloadRequest
import app.map123.feature.map.DownloadState
import app.map123.feature.map.DownloadStatus
import app.map123.feature.map.MapLayers
import app.map123.feature.map.MapSource
import app.map123.feature.map.OverlayLayer
import app.map123.feature.map.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LayerPanelTest {
    @get:Rule val rule = createComposeRule()

    private val citra = MapSource("c", "Citra Desa", SourceKind.XYZ, "https://x/{z}/{x}/{y}.jpg")
    private val offline = MapSource("m", "Offline Cibiru", SourceKind.MBTILES, "/maps/m.mbtiles", bounds = Bounds(107.0, -7.0, 107.1, -6.9))
    private val ovA = OverlayLayer(MapSource("a", "Peta bidang", SourceKind.MBTILES, "/maps/a.mbtiles"), 0.6f)
    private val ovB = OverlayLayer(MapSource("b", "Foto udara", SourceKind.PMTILES, "/maps/b.pmtiles"))

    @Test fun urlValidation() {
        assertEquals(R.string.url_bad_scheme, onlineUrlProblem(SourceKind.XYZ, "ftp://x/{z}/{x}/{y}"))
        assertNull(onlineUrlProblem(SourceKind.XYZ, "https://{s}.x/{z}/{x}/{-y}.png"))
        assertEquals(R.string.url_missing_xyz, onlineUrlProblem(SourceKind.XYZ, "https://x/{z}/{x}.png"))
        assertNull(onlineUrlProblem(SourceKind.WMS, "https://x/wms?service=WMS&layers=batas"))
        assertEquals(R.string.url_missing_layers, onlineUrlProblem(SourceKind.WMS, "https://x/wms?layers="))
        assertNull(onlineUrlProblem(SourceKind.WMTS, "https://x/{TileMatrix}/{TileRow}/{TileCol}.png"))
        assertEquals(R.string.url_missing_wmts, onlineUrlProblem(SourceKind.WMTS, "https://x/{z}/{y}/{x}.png"))
        assertEquals("25 MB", formatBytes(25_000_000))
    }

    @Test fun panelListsBasemapsAndOverlaysTopFirst() {
        var picked: String? = null
        var moved: Pair<String, Int>? = null
        var visible: Pair<String, Boolean>? = null
        var download: MapSource? = null
        rule.setContent {
            MapTheme {
                LayerPanel(
                    MapLayers(listOf(citra, offline), basemapId = "m", overlays = listOf(ovA, ovB)),
                    null,
                    LayerPanelActions(
                        onSelectBasemap = { picked = it },
                        onMoveOverlay = { id, d -> moved = id to d },
                        onOverlayVisible = { id, v -> visible = id to v },
                        onDownload = { download = it },
                    ),
                )
            }
        }
        rule.onNodeWithText("Foto udara").assertIsDisplayed()
        rule.onNodeWithText("Opacity 60%").assertIsDisplayed()
        // b is drawn on top, so it is listed first and cannot go further up.
        rule.onNodeWithTag("overlay_up_b").assertIsNotEnabled()
        rule.onNodeWithTag("overlay_down_a").assertIsNotEnabled()
        rule.onNodeWithTag("overlay_up_a").assertIsEnabled().performClick()
        assertEquals("a" to 1, moved)
        rule.onNodeWithTag("overlay_visible_b").performClick()
        assertEquals("b" to false, visible)
        rule.onNodeWithTag("basemap_c").performScrollTo().performClick()
        assertEquals("c", picked)
        // Only user online sources may be downloaded; OSM never offers it (tile policy).
        rule.onNodeWithTag("download_c").performScrollTo().performClick()
        assertEquals(citra, download)
        rule.onNodeWithTag("download_osm").assertDoesNotExist()
        rule.onNodeWithTag("download_m").assertDoesNotExist()
        rule.onNodeWithTag("remove_osm").assertDoesNotExist()
        rule.onNodeWithText("No basemap (blank)").performScrollTo().assertIsDisplayed()
    }

    @Test fun downloadCardOffersResumeAfterCancel() {
        var resumed = false
        val req = DownloadRequest(citra, Bounds(107.0, -7.0, 107.1, -6.9), 12, 14, "Cibiru")
        rule.setContent {
            MapTheme {
                LayerPanel(
                    MapLayers(listOf(citra)),
                    DownloadState(req, File("x"), DownloadProgress(120, 400, failed = 3), DownloadStatus.CANCELLED),
                    LayerPanelActions(onResumeDownload = { resumed = true }),
                )
            }
        }
        rule.onNodeWithTag("download_card").assertIsDisplayed()
        rule.onNodeWithText("120 / 400 tiles · 3 tiles failed").assertIsDisplayed()
        rule.onNodeWithText("Resume").performClick()
        assertEquals(true, resumed)
    }

    @Test fun onlineDialogValidatesBeforeAdding() {
        var added: Pair<MapSource, Boolean>? = null
        rule.setContent { MapTheme { OnlineSourceDialog(onAdd = { s, o -> added = s to o }, onDismiss = {}) } }
        rule.onNodeWithTag("online_add").assertIsNotEnabled()
        rule.onNodeWithTag("online_name").performTextInput("Batas desa")
        rule.onNodeWithTag("kind_WMS").performClick()
        rule.onNodeWithTag("online_url").performTextInput("https://geo.example/wms?format=image/png")
        rule.onNodeWithText("Needs LAYERS=… (the WMS layer name)").assertIsDisplayed()
        rule.onNodeWithTag("online_add").assertIsNotEnabled()
        rule.onNodeWithTag("online_url").performTextInput("&LAYERS=batas")
        rule.onNodeWithTag("online_add").assertIsEnabled().performClick()
        assertEquals(SourceKind.WMS, added!!.first.kind)
        assertEquals("Batas desa", added!!.first.name)
        assertEquals(false, added!!.second)
    }

    @Test fun downloadDialogBlocksHugeAreas() {
        var started: DownloadRequest? = null
        rule.setContent {
            MapTheme {
                DownloadAreaDialog(citra.copy(maxZoom = 19), Bounds(106.0, -7.0, 108.0, -6.0), currentZoom = 14, onStart = { started = it }, onDismiss = {})
            }
        }
        rule.onNodeWithText("Too many tiles (max 30,000). Zoom in or lower the max zoom.").assertIsDisplayed()
        rule.onNodeWithTag("download_start").assertIsNotEnabled()
        repeat(3) { rule.onNodeWithTag("To zoom-").performClick() } // max 17 -> 14
        repeat(5) { rule.onNodeWithTag("From zoom-").performClick() } // min 14 -> 9
        repeat(4) { rule.onNodeWithTag("To zoom-").performClick() } // max 14 -> 10
        rule.onNodeWithTag("download_start").assertIsEnabled().performClick()
        assertEquals(9, started!!.minZoom)
        assertEquals(10, started!!.maxZoom)
    }
}
