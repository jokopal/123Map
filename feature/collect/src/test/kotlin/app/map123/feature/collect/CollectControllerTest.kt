package app.map123.feature.collect

import android.app.Application
import android.content.Context
import app.map123.core.model.AttributeType
import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.ProjectAttribute
import app.map123.core.model.ProjectAttributeType
import app.map123.core.model.SyncMeta
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.ProjectStore
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CollectControllerTest {
    private lateinit var root: File
    private lateinit var scope: CoroutineScope
    private lateinit var c: CollectController
    private val gnss = MutableStateFlow(PositionState())
    private val events = mutableListOf<CollectEvent>()
    private var now = 1_764_300_000_000L
    private var epoch = 0L

    private val prefs get() = RuntimeEnvironment.getApplication().getSharedPreferences("collect", Context.MODE_PRIVATE)

    private fun controller() = CollectController(ProjectStore(root, "dev") { now++ }, gnss, { gnss.value }, prefs, scope, Dispatchers.Unconfined) { now }

    @Before fun setUp() {
        root = Files.createTempDirectory("collect").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        c = controller()
        scope.launch { c.events.collect { events += it } }
    }

    @After fun tearDown() {
        c.currentDb()?.close()
        scope.cancel()
        root.deleteRecursively()
    }

    private fun fix(northM: Double, quality: FixQuality = FixQuality.RTK_FIX) {
        now += 1000
        gnss.value = PositionState(fix = quality, lat = -6.9 + northM / 110_574.0, lon = 107.6, ellipsoidHeight = 702.0, epoch = ++epoch)
    }

    private fun project() = c.createProject(
        "Desa",
        listOf(
            NewLayer("Patok", GeometryType.POINT, 0xFFFF0000.toInt(), listOf(NewField("Kode", AttributeType.TEXT))),
            NewLayer("Jalan", GeometryType.LINE, 0xFF0000FF.toInt()),
        ),
    )

    private fun use(name: String) = c.setActiveLayer(c.state.value.layers.first { it.name == name }.meta.uuid)
    private fun messages() = events.filterIsInstance<CollectEvent.Message>().map { it.message }
    private fun forms() = events.filterIsInstance<CollectEvent.OpenForm>().map { it.ref }

    @Test fun pointFromGnssOpensTheForm() {
        project()
        assertEquals("Desa", c.state.value.projectName)
        assertEquals("Patok", c.state.value.activeLayer!!.name)
        c.addGnss()
        assertEquals(listOf(CollectMessage.NO_POSITION), messages())
        c.updateSettings(CollectSettings(antennaHeight = 2.0, minFix = FixQuality.RTK_FIX))
        fix(0.0, FixQuality.RTK_FLOAT)
        c.addGnss()
        assertEquals(CollectMessage.FIX_TOO_LOW, messages().last())
        fix(0.0)
        c.addGnss()
        val ref = forms().single()
        val f = c.state.value.feature(ref)!!
        assertEquals(700.0, f.vertices.single().ellipsoidHeight!!, 1e-9)
        val field = c.state.value.fields[ref.layer]!!.single().meta.uuid
        c.saveForm(ref, "P1", "dekat pagar", mapOf(field to "BPN-01"))
        val saved = c.state.value.feature(ref)!!
        assertEquals("P1", saved.name)
        assertEquals("BPN-01", saved.attributes.single().value)
        assertTrue(c.state.value.canUndo)
    }

    @Test fun layersMoveInDrawingOrder() {
        project()
        fun names() = c.state.value.layers.map { it.name }
        assertEquals(listOf("Patok", "Jalan"), names())
        val patok = c.state.value.layers.first().meta.uuid
        c.moveLayer(patok, up = false) // already at the bottom
        assertEquals(listOf("Patok", "Jalan"), names())
        c.moveLayer(patok, up = true)
        assertEquals(listOf("Jalan", "Patok"), names())
        c.moveLayer("nothing", up = true)
        c.addLayer(NewLayer("Baru", GeometryType.POINT, 1))
        c.moveLayer(patok, up = true)
        assertEquals("Patok", names().last())
        assertTrue(messages().isEmpty())
    }

    @Test fun fieldsAndProjectAttributes() {
        project()
        val layer = c.state.value.layers.first()
        val kode = c.state.value.fields[layer.meta.uuid]!!.single()
        c.updateLayer(layer.copy(name = "Pilar"), FieldEdits(listOf(NewField("Baru", AttributeType.TEXT)), listOf(kode.copy(name = "Nomor"))))
        assertEquals(listOf("Nomor", "Baru"), c.state.value.fields[layer.meta.uuid]!!.map { it.name })
        // All or nothing.
        c.updateLayer(layer.copy(name = "Salah"), FieldEdits(deleted = listOf("no such field")))
        assertEquals("Pilar", c.state.value.layers.first().name)
        c.updateLayer(c.state.value.layers.first(), FieldEdits(deleted = listOf(kode.meta.uuid)))
        assertEquals(listOf("Baru"), c.state.value.fields[layer.meta.uuid]!!.map { it.name })
        c.saveAttributes(listOf(ProjectAttribute(SyncMeta("", 0, 0, ""), "Surveyor", "Budi", ProjectAttributeType.TEXT, emptyList(), true, 0)))
        assertEquals("Budi", c.state.value.attributes.single().value)
    }

    @Test fun storedProjectsAreDuplicatedAndTemplatesOpened() = kotlinx.coroutines.runBlocking {
        project()
        val uuid = c.state.value.projectUuid!!
        val copy = c.onStore { s, _ -> s.duplicate(uuid, "Salinan") }.getOrThrow()
        assertEquals(setOf("Desa", "Salinan"), c.state.value.projects.map { it.name }.toSet())
        assertEquals(uuid, c.state.value.projectUuid) // still the one that was open
        assertTrue(c.onStore { _, _ -> error("x") }.isFailure)
        c.createProject { s -> s.create("Dari template") }
        assertEquals("Dari template", c.state.value.projectName)
        c.openProject(copy.uuid)
        assertEquals(listOf("Patok", "Jalan"), c.state.value.layers.map { it.name })
    }

    @Test fun averagingPlacesTheMeanOnce() {
        project()
        c.updateSettings(CollectSettings(averageEpochs = 3))
        c.startAveraging()
        assertEquals(0, c.state.value.averaging!!.accepted)
        fix(0.0)
        gnss.value = gnss.value.copy(pdop = 1.5)
        fix(2.0)
        assertEquals(2, c.state.value.averaging!!.accepted)
        fix(4.0)
        fix(6.0)
        assertNull(c.state.value.averaging)
        val v = c.state.value.features.values.flatten().single().vertices.single()
        assertEquals(3, v.averagedEpochs)
        assertEquals(-6.9 + 2.0 / 110_574.0, v.lat, 1e-12)
    }

    @Test fun averagingCanBeCutShortOrDropped() {
        project()
        c.startAveraging()
        c.endAveraging(keep = true)
        assertEquals(CollectMessage.NO_POSITION, messages().last())
        c.startAveraging()
        fix(0.0)
        c.endAveraging(keep = false)
        assertTrue(c.state.value.features.values.flatten().isEmpty())
        c.startAveraging()
        fix(1.0)
        c.endAveraging(keep = true)
        assertNotNull(forms().singleOrNull())
    }

    @Test fun lineWithManualVerticesFinishAndUndo() {
        project()
        use("Jalan")
        c.addManual(-6.9, 107.6)
        assertEquals(1, c.state.value.open!!.vertices.size)
        assertEquals(CoordinateSource.MANUAL, c.state.value.open!!.vertices.single().source)
        c.finish()
        assertEquals(CollectMessage.INCOMPLETE_GEOMETRY, messages().last())
        use("Patok")
        assertEquals(CollectMessage.FINISH_FIRST, messages().last())
        c.addManual(-6.9, 107.601)
        c.finish()
        assertNull(c.state.value.open)
        val ref = forms().single()
        assertEquals(2, c.state.value.feature(ref)!!.vertices.size)
        c.undo() // reopens
        assertEquals(2, c.state.value.open!!.vertices.size)
        c.undo()
        assertEquals(1, c.state.value.open!!.vertices.size)
        c.cancelOpen()
        assertNull(c.state.value.open)
        assertNull(c.state.value.feature(ref))
    }

    @Test fun cancelledLineIsGoneFromTheLayer() {
        project()
        use("Jalan")
        c.addManual(-6.9, 107.6)
        c.cancelOpen()
        val layer = c.state.value.activeLayerUuid!!
        assertTrue(c.state.value.features[layer].orEmpty().isEmpty())
        assertTrue(c.currentDb()!!.features(layer).isEmpty())
    }

    @Test fun undoneLineLeavesNoGhostInTheLayerAfterCancel() {
        project()
        use("Jalan")
        c.addManual(-6.9, 107.6)
        c.addManual(-6.9, 107.601)
        c.finish()
        c.undo()
        c.cancelOpen()
        assertTrue(c.state.value.features[c.state.value.activeLayerUuid!!].orEmpty().isEmpty())
    }

    @Test fun streamingAddsVerticesUntilFinished() {
        project()
        use("Jalan")
        c.updateSettings(CollectSettings(streamDistanceM = 5.0))
        c.startStreaming()
        assertTrue(c.state.value.streaming)
        listOf(0.0, 2.0, 6.0, 8.0, 12.0).forEach { fix(it) }
        assertEquals(3, c.state.value.open!!.vertices.size)
        c.stopStreaming()
        fix(50.0)
        assertEquals(3, c.state.value.open!!.vertices.size)
        c.startStreaming()
        c.finish()
        assertFalse(c.state.value.streaming)
        fix(90.0)
        assertNull(c.state.value.open)
    }

    @Test fun vertexEditing() {
        project()
        use("Jalan")
        listOf(107.6, 107.601, 107.602).forEach { c.addManual(-6.9, it) }
        c.finish()
        val ref = forms().single()
        fun lons() = c.state.value.feature(ref)!!.orderedVertices().map { it.lon }
        fun uuid(i: Int) = c.state.value.feature(ref)!!.orderedVertices()[i].meta.uuid
        c.insertVertexAfter(ref, uuid(0), -6.9, 107.6005)
        assertEquals(listOf(107.6, 107.6005, 107.601, 107.602), lons())
        c.moveVertex(ref, uuid(3), -6.9, 107.603)
        assertEquals(107.603, lons()[3], 0.0)
        c.deleteVertex(ref, uuid(1))
        c.deleteVertex(ref, uuid(1))
        assertEquals(listOf(107.6, 107.603), lons())
        c.deleteVertex(ref, uuid(0))
        assertEquals(CollectMessage.INCOMPLETE_GEOMETRY, messages().last())
        assertEquals(2, lons().size)
        c.deleteFeature(ref)
        assertNull(c.state.value.feature(ref))
        c.undo()
        assertEquals(2, lons().size)
    }

    @Test fun lastProjectIsReopenedAndProjectsAreManaged() {
        project()
        c.addManual(-6.9, 107.6)
        val uuid = c.state.value.projectUuid!!
        c.currentDb()!!.close()
        val again = controller()
        again.restore()
        assertEquals(uuid, again.state.value.projectUuid)
        assertEquals(1, again.state.value.features.values.flatten().size)
        again.renameProject("Desa Baru")
        again.refreshProjects()
        assertEquals(listOf("Desa Baru"), again.state.value.projects.map { it.name })
        again.createProject("Kedua")
        assertTrue(again.state.value.layers.isEmpty())
        again.addLayer(NewLayer("Bidang", GeometryType.POLYGON, 0xFF00AA00.toInt()))
        assertEquals("Bidang", again.state.value.activeLayer!!.name)
        again.openProject(uuid)
        assertEquals("Desa Baru", again.state.value.projectName)
        again.deleteProject(uuid)
        assertNull(again.state.value.projectUuid)
        assertEquals(listOf("Kedua"), again.state.value.projects.map { it.name })
    }

    private fun import(write: (ProjectDb) -> Unit = { it.addLayer("Impor", GeometryType.LINE, 1) }) = runBlocking { c.importLayers(write) }

    @Test fun importedLayersAppearAndTheActiveLayerStays() {
        project()
        val before = c.state.value.activeLayerUuid
        assertEquals(ImportOutcome.Done(3), runBlocking { c.importLayers { db -> db.addLayer("Impor", GeometryType.LINE, 1); db.layers().size } })
        assertEquals(listOf("Patok", "Jalan", "Impor"), c.state.value.layers.map { it.name })
        assertEquals(before, c.state.value.activeLayerUuid)
    }

    @Test fun importNeedsAProjectAndNoOpenFeature() {
        assertEquals(ImportOutcome.NoProject, import())
        project()
        use("Jalan")
        c.addManual(-6.9, 107.6)
        assertEquals(ImportOutcome.Refused(CollectMessage.FINISH_FIRST), import())
        assertEquals(2, c.currentDb()!!.layers().size)
        c.cancelOpen()
        assertEquals(ImportOutcome.Done(Unit), import { it.addLayer("Impor", GeometryType.LINE, 1) })
    }

    @Test fun failedImportIsReportedNotThrown() {
        project()
        assertEquals(ImportOutcome.Refused(CollectMessage.SAVE_FAILED), import { throw IllegalStateException("disk") })
        assertEquals(2, c.state.value.layers.size)
    }

    @Test fun settingsSurviveRestart() {
        val s = CollectSettings(1.8, FixQuality.RTK_FIX, 60, null, 2000)
        c.updateSettings(s)
        assertEquals(s, controller().settings.value)
    }

    @Test fun photoPointsAtThePosition() {
        project()
        assertNull(c.photoVertex())
        assertEquals(CollectMessage.NO_POSITION, messages().last())
        fix(0.0)
        val at = c.photoVertex()!!
        gnss.value = PositionState() // receiver gone while the camera is open
        c.addPhoto("foto/1.jpg", at)
        c.addPhoto("foto/2.jpg", at)
        c.discardPhoto("foto/2.jpg") // cancelled
        val p = c.state.value.photos.single()
        assertEquals("foto/1.jpg", p.fileName)
        assertEquals(-6.9, p.location.lat, 1e-9)
        c.updatePhoto(p.meta.uuid, "pagar timur")
        assertEquals("pagar timur", c.state.value.photos.single().remarks)
        val again = controller() // reopened: the photo is read back
        again.restore()
        assertEquals(1, again.state.value.photos.size)
        again.currentDb()?.close()
        c.deletePhoto(p.meta.uuid)
        assertTrue(c.state.value.photos.isEmpty())
    }
}
