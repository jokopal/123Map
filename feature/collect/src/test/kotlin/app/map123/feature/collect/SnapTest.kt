package app.map123.feature.collect

import app.map123.core.model.CoordinateSource
import app.map123.core.model.Feature
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.HeightSource
import app.map123.core.model.LatLon
import app.map123.core.model.Layer
import app.map123.core.model.SyncMeta
import app.map123.core.model.Vertex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SnapTest {
    private fun meta(id: String, deleted: Boolean = false) = SyncMeta(id, 0, 0, "d", deleted)

    private fun vertex(id: String, lat: Double, lon: Double, deleted: Boolean = false) = Vertex(
        meta(id, deleted), "f", 0, lat, lon, null, null, null, HeightSource.NONE, null, null, 0, null, null, null,
        FixQuality.MANUAL, 0.0, null, null, null, CoordinateSource.MANUAL,
    )

    private fun parcel(id: String, vararg v: Vertex) = Feature(meta(id), "l", id, "", GeometryType.POLYGON, v.toList(), emptyList())

    private fun state(visible: Boolean = true, open: Feature? = null, vararg f: Feature) = CollectState(
        layers = listOf(Layer(meta("l"), "L", geometryType = GeometryType.POLYGON, color = 0, fillColor = 0, visible = visible)),
        features = mapOf("l" to f.toList()),
        open = open,
    )

    // 0.00001° of latitude is about 1.1 m.
    private val a = parcel("a", vertex("a1", -6.0, 107.0), vertex("a2", -6.0, 107.001), vertex("gone", -6.00002, 107.0, deleted = true))

    @Test fun snapsToTheNearestVertexInReach() =
        assertEquals(LatLon(-6.0, 107.0), Snap.target(state(f = arrayOf(a)), -6.00001, 107.0, toleranceM = 2.0))

    @Test fun ignoresVerticesOutOfReachDeletedOrHidden() {
        assertNull(Snap.target(state(f = arrayOf(a)), -6.00003, 107.0, toleranceM = 2.0)) // 3.3 m away; the deleted vertex is nearer
        assertNull(Snap.target(state(visible = false, f = arrayOf(a)), -6.00001, 107.0, toleranceM = 2.0))
    }

    @Test fun neverSnapsAFeatureOntoItself() {
        assertNull(Snap.target(state(f = arrayOf(a)), -6.00001, 107.0, toleranceM = 2.0, exclude = "a"))
        assertNull(Snap.target(state(open = a, f = arrayOf(a)), -6.00001, 107.0, toleranceM = 2.0))
    }
}
