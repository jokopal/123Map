package app.map123

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.MapTheme
import app.map123.core.geo.ScaleBarSpec
import app.map123.core.io.ExportFormat
import app.map123.core.io.ExportOptions
import app.map123.core.model.AttributeField
import app.map123.core.model.AttributeType
import app.map123.core.model.AttributeValue
import app.map123.core.model.CoordinateSource
import app.map123.core.model.Feature
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.HeightSource
import app.map123.core.model.LatLon
import app.map123.core.model.Layer
import app.map123.core.model.SyncMeta
import app.map123.core.model.Vertex
import app.map123.core.storage.ProjectStore
import app.map123.feature.collect.AveragingProgress
import app.map123.feature.collect.CollectController
import app.map123.feature.collect.CollectSettings
import app.map123.feature.collect.CollectState
import app.map123.feature.collect.FeatureRef
import app.map123.feature.collect.NewLayer
import app.map123.feature.map.MapData
import app.map123.feature.map.MapHit
import app.map123.feature.map.OverlayHit
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class CollectUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun meta(id: String) = SyncMeta(id, 0, 0, "d")

    private fun vertex(i: Int, lat: Double, lon: Double, manual: Boolean = false) = Vertex(
        meta("v$i"), "f", i, lat, lon, 702.1, null, 701.5, HeightSource.RECEIVER, null, null, 0, null, 0.012, 0.02,
        if (manual) FixQuality.MANUAL else FixQuality.RTK_FIX, 2.0, 22, 0.6, 1.0, if (manual) CoordinateSource.MANUAL else CoordinateSource.GNSS,
        averagedEpochs = if (manual) null else 30,
    )

    private val points = Layer(meta("p"), "Patok Batas", geometryType = GeometryType.POINT, color = LAYER_COLORS[0], fillColor = fillOf(LAYER_COLORS[0]))
    private val areas = Layer(meta("a"), "Bidang Tanah", geometryType = GeometryType.POLYGON, color = LAYER_COLORS[3], fillColor = fillOf(LAYER_COLORS[3]))
    private val open = Feature(
        meta("o"), "a", "", "", GeometryType.POLYGON,
        listOf(vertex(0, -6.9, 107.6), vertex(1, -6.9, 107.601), vertex(2, -6.901, 107.601)), emptyList(),
    )
    private val state = CollectState("u", "Desa Cibiru", listOf(points, areas), activeLayerUuid = "p")

    private fun show(content: @Composable () -> Unit) = rule.setContent { MapTheme { content() } }

    private fun snapshot(name: String) {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        File("build/snapshots").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun main(state: CollectState, tapMode: Boolean = false, actions: CollectActions = CollectActions()) = show {
        MainScreen(
            GnssBadgeState(FixQuality.RTK_FIX, 0.012, 0.02, 22, 33, receiverConnected = true, ntripConnected = true, correctionAgeS = 1.0),
            ScaleBarSpec(50.0, 150, "50 m"), MapActions(), projectName = state.projectName,
            panel = { CollectPanel(state, tapMode, actions) },
        ) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFFEDEAE2), Color(0xFFB9D7E8), Color(0xFFCFE3C3))))) }
    }

    @Test fun pointPanelReplacesTheWheel() {
        val hits = mutableListOf<String>()
        main(state, actions = CollectActions(onGnss = { hits += "gnss" }, onAverage = { hits += "avg" }, onTapMode = { hits += "tap" }, onClose = { hits += "close" }))
        rule.onNodeWithTag("tool_wheel").assertDoesNotExist()
        rule.onNodeWithText("Desa Cibiru").assertIsDisplayed()
        rule.onNodeWithText("Patok Batas").assertIsDisplayed()
        rule.onNodeWithTag("collect_stream").assertDoesNotExist()
        rule.onNodeWithTag("collect_undo").assertIsNotEnabled()
        listOf("collect_gnss", "collect_average", "collect_tap", "collect_close").forEach { rule.onNodeWithTag(it).performClick() }
        assertEquals(listOf("gnss", "avg", "tap", "close"), hits)
        snapshot("collect-point")
    }

    @Test fun openPolygonShowsMeasureAndFinish() {
        var finished = 0
        main(state.copy(activeLayerUuid = "a", open = open, canUndo = true, streaming = true), tapMode = true, actions = CollectActions(onFinish = { finished++ }))
        rule.onNodeWithTag("collect_summary").assertTextContains("3 vertices", substring = true)
        rule.onNodeWithTag("collect_undo").assertIsEnabled()
        rule.onNodeWithTag("collect_finish").performClick()
        assertEquals(1, finished)
        snapshot("collect-polygon")
    }

    @Test fun incompletePolygonCannotFinish() {
        main(state.copy(activeLayerUuid = "a", open = open.copy(vertices = open.vertices.take(2))))
        rule.onNodeWithTag("collect_finish").assertIsNotEnabled()
        rule.onNodeWithTag("collect_discard").assertIsEnabled()
    }

    @Test @Config(qualifiers = "w640dp-h360dp-land") fun panelFitsLandscape() {
        main(state.copy(activeLayerUuid = "a", open = open))
        listOf("collect_gnss", "collect_finish", "collect_close").forEach { rule.onNodeWithTag(it).assertIsDisplayed() }
    }

    @Test fun averagingShowsProgressAndLocksOtherActions() {
        val p = AveragingProgress(12, 1, 12_000, 0.4f, false, -6.9, 107.6, 700.0, null, 0.003, 0.004, 0.01)
        main(state.copy(averaging = p))
        rule.onNodeWithTag("averaging_text").assertTextContains("12 epochs", substring = true).assertTextContains("σH 0.005 m", substring = true)
        rule.onNodeWithTag("collect_gnss").assertIsNotEnabled()
        snapshot("collect-averaging")
    }

    @Test fun hubAndRecordAreWired() {
        val hits = mutableListOf<String>()
        show {
            MainScreen(
                GnssBadgeState(FixQuality.NONE, null, null, null), null, MapActions(), recording = "REC · 5 points · 12.00 m",
                onRecord = { hits += "rec" }, onHub = { hits += "hub" }, onProjects = { hits += "projects" },
            ) { }
        }
        rule.onNodeWithText("REC · 5 points · 12.00 m").assertIsDisplayed()
        rule.onNodeWithTag("tool_wheel_hub").performClick()
        rule.onNodeWithContentDescription("Track").performClick() // turns the wheel
        rule.onNodeWithTag("tool_wheel_hub").performClick()
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Projects…").performClick()
        assertEquals(listOf("hub", "rec", "projects"), hits)
        rule.onNodeWithTag("project_tab").performClick()
        assertEquals("projects", hits.last())
        assertEquals(4, hits.size)
    }

    private fun field(id: String, name: String, type: AttributeType, vararg choices: String) = AttributeField(meta(id), "p", name, type, choices.toList(), 0)

    @Test fun formSavesEveryFieldType() {
        val fields = listOf(
            field("t", "Kode", AttributeType.TEXT), field("n", "Tinggi", AttributeType.NUMERIC),
            field("o", "Jenis", AttributeType.OPTIONS, "Beton", "Besi"), field("c", "Kondisi", AttributeType.CHECKLIST, "Utuh", "Retak", "Miring"),
            field("f", "Foto", AttributeType.PHOTO),
        )
        val f = Feature(meta("x"), "p", "P1", "", GeometryType.POINT, listOf(vertex(0, -6.9, 107.6)), listOf(AttributeValue(meta("av"), "x", "t", "BPN-01")))
        var saved: Triple<String, String, Map<String, String>>? = null
        var capture: String? = null
        show { FeatureForm(points, fields, f, null, FeatureFormActions(onSave = { n, r, v -> saved = Triple(n, r, v) }, onCapture = { capture = it.name })) }
        rule.onNodeWithTag("field_Kode").assertTextContains("BPN-01")
        rule.onNodeWithTag("form_name").performTextReplacement("P2")
        rule.onNodeWithTag("field_Tinggi").performTextInput("1,2,3")
        rule.onNodeWithText("Not a number").assertIsDisplayed()
        rule.onNodeWithTag("form_save").assertIsNotEnabled()
        rule.onNodeWithTag("field_Tinggi").performTextReplacement("1,25")
        rule.onNodeWithText("Besi").performScrollTo().performClick()
        rule.onNodeWithText("Miring").performScrollTo().performClick()
        rule.onNodeWithText("Utuh").performScrollTo().performClick()
        rule.onNodeWithText("Photo").performScrollTo().performClick()
        assertEquals("Foto", capture)
        rule.onNodeWithTag("form_geometry").performScrollTo().assertTextContains("RTK FIX", substring = true)
        rule.onNodeWithTag("form_save").performClick()
        assertEquals("P2", saved!!.first)
        assertEquals(mapOf("t" to "BPN-01", "n" to "1,25", "o" to "Besi", "c" to "Utuh, Miring"), saved!!.third)
    }

    @Test fun formDeleteAsksFirstAndVerticesCanBeEdited() {
        var deleted = 0
        var moved: String? = null
        var removed: String? = null
        show { FeatureForm(areas, emptyList(), open, null, FeatureFormActions(onDelete = { deleted++ }, onMoveVertex = { moved = it.meta.uuid }, onDeleteVertex = { removed = it.meta.uuid })) }
        rule.onNodeWithTag("form_delete").performClick()
        assertEquals(0, deleted)
        rule.onNodeWithTag("form_delete_ok").performClick()
        assertEquals(1, deleted)
        rule.onNodeWithTag("form_vertices").performScrollTo().performClick()
        rule.onNodeWithTag("vertex_move_0").performClick()
        rule.onNodeWithTag("vertex_delete_1").performClick()
        assertEquals("v0" to "v1", moved to removed)
    }

    @Test fun exportChoosesFormatAndLayers() {
        var got: Triple<ExportFormat, ExportOptions, Boolean>? = null
        show { ExportDialog(listOf(points, areas), hasTracks = true, onExport = { f, o, d -> got = Triple(f, o, d) }, onDismiss = {}) }
        rule.onNodeWithTag("export_SHAPEFILE").performClick()
        rule.onNodeWithText("Bidang Tanah").performScrollTo().performClick()
        rule.onNodeWithTag("export_share").performClick()
        assertEquals(Triple(ExportFormat.SHAPEFILE, ExportOptions(setOf("p"), includeTracks = true, includeMedia = true), false), got)
    }

    @Test fun settingsAreValidated() {
        assertEquals(CollectSettings(1.8, FixQuality.RTK_FIX, 60, null, 2500), parseSettings("1,8", FixQuality.RTK_FIX, "60", "", "2.5"))
        assertNull(parseSettings("x", FixQuality.SINGLE, "30", "5", ""))
        assertNull(parseSettings("1", FixQuality.SINGLE, "0", "5", ""))
        assertNull(parseSettings("1", FixQuality.SINGLE, "30", "", ""))
        assertNull(parseSettings("1", FixQuality.SINGLE, "30", "-5", "2"))
        assertEquals(listOf("a", "b"), parseChoices(" a ,b\n a"))
    }

    /** Map taps: vertex edit first, then tap mode, then the feature under the finger. */
    @Test fun mapTapsAreRouted() {
        val root = Files.createTempDirectory("ui").toFile()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("ui", Context.MODE_PRIVATE)
        val c = CollectController(ProjectStore(root, "d"), MutableStateFlow(PositionState()), { PositionState() }, prefs, scope, Dispatchers.Unconfined)
        val ui = CollectUi()
        ui.onHub(c.state.value)
        assertTrue(ui.projects)
        c.createProject("P", listOf(NewLayer("Patok", GeometryType.POINT, 1)))
        ui.onHub(c.state.value)
        assertTrue(ui.panel)
        ui.onMapClick(c, -6.9, 107.6, emptyList())
        assertEquals(0, c.state.value.features.values.flatten().size)
        ui.tapMode = true
        ui.onMapClick(c, -6.9, 107.6, emptyList())
        val f = c.state.value.features.values.flatten().single()
        ui.tapMode = false
        ui.onMapClick(c, -6.9, 107.6, listOf(MapHit(f.layerUuid, f.meta.uuid)))
        val ref = FeatureRef(f.layerUuid, f.meta.uuid)
        assertEquals(ref, ui.form)
        // Measuring takes the taps from collecting, and is kept when the screen is recreated.
        ui.form = null
        ui.tapMode = true
        ui.measure = MeasureState(area = true)
        ui.onMapClick(c, 1.0, 2.0, listOf(MapHit(f.layerUuid, f.meta.uuid)))
        assertEquals(listOf(LatLon(1.0, 2.0)), ui.measure!!.points)
        assertEquals(null, ui.form)
        val saved = with(CollectUi.Saver) { SaverScope { true }.save(ui) }!!
        assertEquals(ui.measure, CollectUi.Saver.restore(saved)!!.measure)
        ui.measure = null
        ui.tapMode = false
        // An overlay feature is only identified where no project feature is.
        val overlay = OverlayHit("v", "Bidang", listOf("nib" to "1"))
        ui.form = null
        ui.onMapClick(c, -6.9, 107.6, listOf(MapHit(f.layerUuid, f.meta.uuid)), listOf(overlay))
        assertEquals(ref, ui.form)
        assertTrue(ui.identify.isEmpty())
        ui.form = null
        ui.onMapClick(c, -6.9, 107.6, emptyList(), listOf(overlay))
        assertEquals(listOf(overlay), ui.identify)
        assertNull(ui.form)
        ui.identify = emptyList()
        ui.mapEdit = MapEdit(ref, f.vertices.single().meta.uuid, insert = false)
        ui.onMapClick(c, -6.8, 107.7, emptyList())
        assertEquals(-6.8, c.state.value.feature(ref)!!.vertices.single().lat, 0.0)
        assertNull(ui.mapEdit)
        assertEquals(ref, ui.form)
        // A photo point opens its own dialog.
        ui.form = null
        ui.onMapClick(c, -6.9, 107.6, listOf(MapHit(MapData.PHOTO_LAYER, "p1"), MapHit(f.layerUuid, f.meta.uuid)))
        assertEquals("p1", ui.photo)
        assertNull(ui.form)
        c.currentDb()?.close()
        scope.cancel()
        root.deleteRecursively()
    }
}
