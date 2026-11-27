package app.map123.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun vertex(seq: Int) = Vertex(
    meta = SyncMeta.new("dev", 0L), featureUuid = "f", seq = seq, lat = -6.2, lon = 106.8,
    ellipsoidHeight = null, geoidSeparation = null, orthoHeight = null,
    heightSource = HeightSource.NONE, speed = null, bearing = null, time = 0L, startTime = null,
    accuracyH = null, accuracyV = null, fixQuality = FixQuality.SINGLE, antennaHeight = 0.0,
    satellites = null, hdop = null, pdop = null, source = CoordinateSource.GNSS,
)

private fun featureWithSeqs(type: GeometryType, seqs: List<Int>) = Feature(
    meta = SyncMeta.new("dev", 0L), layerUuid = "l", name = "f", geometryType = type,
    vertices = seqs.map { vertex(it) }, attributes = emptyList(),
)

private fun feature(type: GeometryType, n: Int) = featureWithSeqs(type, (0 until n).toList())

class FeatureTest {
    @Test fun polygonNeedsThreeVertices() {
        assertFalse(feature(GeometryType.POLYGON, 2).isGeometryComplete())
        assertTrue(feature(GeometryType.POLYGON, 3).isGeometryComplete())
    }
    @Test fun lineNeedsTwoAndPointNeedsOne() {
        assertFalse(feature(GeometryType.LINE, 1).isGeometryComplete())
        assertTrue(feature(GeometryType.LINE, 2).isGeometryComplete())
        assertFalse(feature(GeometryType.POINT, 0).isGeometryComplete())
        assertTrue(feature(GeometryType.POINT, 1).isGeometryComplete())
    }
    @Test fun orderedVerticesSortsBySeq() {
        val f = featureWithSeqs(GeometryType.LINE, listOf(2, 0, 1))
        assertEquals(listOf(0, 1, 2), f.orderedVertices().map { it.seq })
    }
    @Test fun deletedVerticesAreIgnored() {
        val vs = (0..2).map { vertex(it) }
        val f = Feature(
            meta = SyncMeta.new("dev", 0L), layerUuid = "l", name = "f", geometryType = GeometryType.POLYGON,
            vertices = vs.mapIndexed { i, v -> if (i == 1) v.copy(meta = v.meta.copy(deleted = true)) else v },
            attributes = emptyList(),
        )
        assertFalse(f.isGeometryComplete())
        assertEquals(listOf(0, 2), f.orderedVertices().map { it.seq })
    }
    @Test fun vertexDefaultsToWgs84Frame() {
        assertEquals("WGS84", vertex(0).frame)
    }
    @Test fun mediaTypes() {
        assertTrue(AttributeType.PHOTO.isMedia); assertFalse(AttributeType.CHECKLIST.isMedia)
    }
}
