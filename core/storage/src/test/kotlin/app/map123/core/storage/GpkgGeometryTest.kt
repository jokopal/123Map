package app.map123.core.storage

import app.map123.core.model.GeometryType
import app.map123.core.model.LatLon
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GpkgGeometryTest {
    private val a = LatLon(-6.9147, 107.6098)
    private val b = LatLon(-6.9150, 107.6102)
    private val c = LatLon(-6.9155, 107.6095)

    @Test fun pointLayout() {
        val g = GpkgGeometry.encode(GeometryType.POINT, listOf(a))!!
        assertEquals(8 + 21, g.size)
        assertArrayEquals(byteArrayOf('G'.code.toByte(), 'P'.code.toByte(), 0, 1), g.copyOf(4)) // LE, no envelope
        val bb = ByteBuffer.wrap(g).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(WGS84_SRS_ID, bb.getInt(4))
        assertEquals(1, g[8].toInt()) // WKB little-endian
        assertEquals(1, bb.getInt(9)) // wkbPoint
        assertEquals(a.lon, bb.getDouble(13), 0.0) // x = lon
        assertEquals(a.lat, bb.getDouble(21), 0.0)
    }

    @Test fun lineHasEnvelope() {
        val g = GpkgGeometry.encode(GeometryType.LINE, listOf(a, b, c))!!
        assertEquals(3, g[3].toInt()) // LE + envelope type 1
        val bb = ByteBuffer.wrap(g).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(107.6095, bb.getDouble(8), 0.0) // minx
        assertEquals(107.6102, bb.getDouble(16), 0.0) // maxx
        assertEquals(-6.9155, bb.getDouble(24), 0.0) // miny
        assertEquals(-6.9147, bb.getDouble(32), 0.0) // maxy
    }

    @Test fun polygonIsClosedOnWriteAndOpenOnRead() {
        val g = GpkgGeometry.encode(GeometryType.POLYGON, listOf(a, b, c))!!
        val ring = ByteBuffer.wrap(g).order(ByteOrder.LITTLE_ENDIAN).getInt(8 + 32 + 1 + 4 + 4)
        assertEquals(4, ring)
        assertEquals(GeometryType.POLYGON to listOf(a, b, c), GpkgGeometry.decode(g))
    }

    @Test fun roundTrips() {
        for ((type, pts) in listOf(GeometryType.POINT to listOf(a), GeometryType.LINE to listOf(a, b))) {
            assertEquals(type to pts, GpkgGeometry.decode(GpkgGeometry.encode(type, pts)))
        }
    }

    @Test fun tooFewVerticesGiveNull() {
        assertNull(GpkgGeometry.encode(GeometryType.POINT, emptyList()))
        assertNull(GpkgGeometry.encode(GeometryType.LINE, listOf(a)))
        assertNull(GpkgGeometry.encode(GeometryType.POLYGON, listOf(a, b)))
    }

    @Test fun pointUsesLastVertex() {
        assertEquals(GeometryType.POINT to listOf(b), GpkgGeometry.decode(GpkgGeometry.encode(GeometryType.POINT, listOf(a, b))))
    }

    @Test fun decodeRejectsGarbage() {
        assertNull(GpkgGeometry.decode(null))
        assertNull(GpkgGeometry.decode(byteArrayOf(1, 2, 3)))
        assertNull(GpkgGeometry.decode("GP\u0000\u0001\u0000\u0000\u0000\u0000".toByteArray()))
    }

    @Test fun identifiers() {
        assertEquals("Patok_Batas", sanitizeIdentifier(" Patok  Batas! ", "layer"))
        assertEquals("layer_123", sanitizeIdentifier("123", "layer"))
        assertEquals("layer", sanitizeIdentifier("!!!", "layer"))
        assertEquals("Jalan_2", uniqueName("Jalan", setOf("jalan")))
        assertEquals("tracks_2", uniqueName("tracks", emptySet(), ::isReservedTableName))
        assertEquals("gpkg_x_2", uniqueName("gpkg_x", emptySet()) { it == "gpkg_x" })
    }
}
