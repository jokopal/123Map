package app.map123.feature.collect

import app.map123.core.model.AttributeType
import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.ProjectStore
import app.map123.gnss.nmea.PositionState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class CollectionSessionTest {
    private lateinit var root: File
    private lateinit var db: ProjectDb
    private lateinit var session: CollectionSession
    private var now = 1_764_300_000_000L
    private val ctx = GnssContext(antennaHeight = 1.5)

    @Before fun setUp() {
        root = Files.createTempDirectory("collect").toFile()
        db = ProjectStore(root, "dev") { now++ }.create("P")
        session = CollectionSession(db) { now }
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private fun gnss(lat: Double, lon: Double) = Vertices.fromGnss(
        PositionState(fix = FixQuality.RTK_FIX, lat = lat, lon = lon, ellipsoidHeight = 700.0, altitudeMsl = 675.0), ctx, now,
    )

    @Test fun pointAndUndo() {
        val layer = db.addLayer("Patok", GeometryType.POINT, 0)
        val f = session.addPoint(layer.meta.uuid, gnss(-6.9, 107.6), "P1")
        assertEquals(1, f.vertices.size)
        assertEquals(698.5, db.features(layer.meta.uuid).single().vertices.single().ellipsoidHeight!!, 1e-9)
        assertTrue(session.undo())
        assertTrue(db.features(layer.meta.uuid).isEmpty())
        assertFalse(session.undo())
    }

    @Test fun pointNeedsPointLayer() {
        val line = db.addLayer("Jalan", GeometryType.LINE, 0)
        assertThrows(IllegalArgumentException::class.java) { session.addPoint(line.meta.uuid, gnss(0.0, 0.0)) }
        val point = db.addLayer("Patok", GeometryType.POINT, 0)
        assertThrows(IllegalArgumentException::class.java) { session.startFeature(point.meta.uuid) }
    }

    @Test fun lineCollectionFinishAndUndoChain() {
        val layer = db.addLayer("Jalan", GeometryType.LINE, 0)
        val f = session.startFeature(layer.meta.uuid, "Ruas")
        assertThrows(IllegalStateException::class.java) { session.startFeature(layer.meta.uuid) }
        session.addVertex(gnss(0.0, 0.0))
        session.addVertex(Vertices.manual(0.0, 1.0, now)) // tapped
        session.addVertex(gnss(0.0, 2.0))
        assertEquals(3, session.openFeature!!.vertices.size)
        assertEquals(CoordinateSource.MANUAL, session.openFeature!!.vertices[1].source)
        val done = session.finishFeature()
        assertTrue(done.isGeometryComplete())
        assertNull(session.openFeature)

        assertTrue(session.undo()) // reopen
        assertEquals(f.meta.uuid, session.openFeature!!.meta.uuid)
        assertTrue(session.undo()) // last vertex
        assertEquals(listOf(0.0, 1.0), session.openFeature!!.vertices.map { it.lon })
        session.undo(); session.undo() // remaining vertices
        assertTrue(session.undo()) // the feature itself
        assertNull(session.openFeature)
        assertTrue(db.features(layer.meta.uuid).isEmpty())
    }

    @Test fun cancelIsUndoable() {
        val layer = db.addLayer("Bidang", GeometryType.POLYGON, 0)
        val f = session.startFeature(layer.meta.uuid)
        session.addVertex(gnss(0.0, 0.0))
        session.cancelFeature()
        assertNull(session.openFeature)
        assertTrue(db.features(layer.meta.uuid).isEmpty())
        session.undo()
        assertEquals(f.meta.uuid, session.openFeature!!.meta.uuid)
        assertEquals(1, session.openFeature!!.vertices.size)
    }

    @Test fun editsAreUndoable() {
        val layer = db.addLayer("Jalan", GeometryType.LINE, 0)
        val kode = db.addField(layer.meta.uuid, "Kode", AttributeType.TEXT)
        val f = session.startFeature(layer.meta.uuid)
        val a = session.addVertex(gnss(0.0, 0.0))
        session.addVertex(gnss(0.0, 2.0))
        session.finishFeature()
        val id = f.meta.uuid
        val l = layer.meta.uuid

        val moved = session.moveVertex(l, id, a.meta.uuid, 0.5, 0.5)
        assertEquals(CoordinateSource.MANUAL, moved.source)
        session.undo()
        val back = db.vertices(id).first()
        assertEquals(CoordinateSource.GNSS, back.source)
        assertEquals(0.0, back.lon, 0.0)
        assertEquals(a.ellipsoidHeight, back.ellipsoidHeight)

        session.insertVertex(l, id, 1, Vertices.manual(0.0, 1.0, now))
        assertEquals(listOf(0.0, 1.0, 2.0), db.vertices(id).map { it.lon })
        session.undo()
        assertEquals(listOf(0.0, 2.0), db.vertices(id).map { it.lon })

        session.deleteVertex(l, id, a.meta.uuid)
        assertEquals(listOf(2.0), db.vertices(id).map { it.lon })
        session.undo()
        assertEquals(listOf(0.0, 2.0), db.vertices(id).map { it.lon })

        session.setAttribute(l, id, kode.meta.uuid, "A")
        session.setAttribute(l, id, kode.meta.uuid, "B")
        session.undo()
        assertEquals("A", db.feature(l, id)!!.attributes.single().value)

        session.deleteFeature(l, id)
        assertTrue(db.features(l).isEmpty())
        session.undo()
        assertEquals(1, db.features(l).size)
    }

    @Test fun streamingIntoOpenFeature() {
        val layer = db.addLayer("Jalan", GeometryType.LINE, 0)
        session.startFeature(layer.meta.uuid)
        val filter = StreamingFilter(minDistanceM = 5.0)
        for (i in 0..20) {
            val p = PositionState(fix = FixQuality.RTK_FIX, lat = -6.9 + i * 1e-5, lon = 107.6) // ~1.1 m steps
            if (filter.offer(p, i * 1000L)) session.addVertex(Vertices.fromGnss(p, ctx, i * 1000L))
        }
        assertEquals(5, session.openFeature!!.vertices.size)
    }
}
