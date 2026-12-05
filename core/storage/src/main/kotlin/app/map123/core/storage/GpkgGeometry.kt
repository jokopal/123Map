package app.map123.core.storage

import app.map123.core.geo.XY
import app.map123.core.model.GeometryType
import app.map123.core.model.LatLon
import java.nio.ByteBuffer
import java.nio.ByteOrder

const val WGS84_SRS_ID = 4326

/**
 * GeoPackage binary geometry (GPKG 1.4 §2.1.3): "GP" header + envelope + little-endian WKB, 2D.
 * Points carry no envelope (allowed by the spec); lines and polygons carry an XY envelope.
 */
object GpkgGeometry {
    private const val WKB_POINT = 1
    private const val WKB_LINESTRING = 2
    private const val WKB_POLYGON = 3

    /** Minimum vertices for a valid geometry; below that the column stays NULL. */
    fun minVertices(type: GeometryType) = when (type) {
        GeometryType.POINT -> 1
        GeometryType.LINE -> 2
        GeometryType.POLYGON -> 3
    }

    /** GPKG geometry type name for gpkg_geometry_columns. */
    fun typeName(type: GeometryType) = when (type) {
        GeometryType.POINT -> "POINT"
        GeometryType.LINE -> "LINESTRING"
        GeometryType.POLYGON -> "POLYGON"
    }

    /** Encodes ordered vertices; null when there are too few. A point uses the last vertex. Polygons are closed here. */
    fun encode(type: GeometryType, points: List<LatLon>): ByteArray? = encodeXY(type, points.map { XY(it.lon, it.lat) }, WGS84_SRS_ID)

    /** As [encode], for coordinates of any CRS. */
    internal fun encodeXY(type: GeometryType, points: List<XY>, srsId: Int): ByteArray? {
        if (points.size < minVertices(type)) return null
        val coords = when (type) {
            GeometryType.POINT -> listOf(points.last())
            GeometryType.LINE -> points
            GeometryType.POLYGON -> if (points.first() == points.last()) points else points + points.first()
        }
        val envelope = type != GeometryType.POINT
        val wkbSize = when (type) {
            GeometryType.POINT -> 1 + 4 + 16
            GeometryType.LINE -> 1 + 4 + 4 + 16 * coords.size
            GeometryType.POLYGON -> 1 + 4 + 4 + 4 + 16 * coords.size
        }
        val buf = ByteBuffer.allocate(8 + (if (envelope) 32 else 0) + wkbSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('G'.code.toByte()).put('P'.code.toByte()).put(0) // magic, version 0
        // flags: bit0 = little-endian, bits1-3 = envelope type (1 = minx,maxx,miny,maxy)
        buf.put((1 or ((if (envelope) 1 else 0) shl 1)).toByte())
        buf.putInt(srsId)
        if (envelope) {
            buf.putDouble(coords.minOf { it.x }).putDouble(coords.maxOf { it.x })
            buf.putDouble(coords.minOf { it.y }).putDouble(coords.maxOf { it.y })
        }
        buf.put(1) // WKB little-endian
        when (type) {
            GeometryType.POINT -> buf.putInt(WKB_POINT).putDouble(coords[0].x).putDouble(coords[0].y)
            GeometryType.LINE -> {
                buf.putInt(WKB_LINESTRING).putInt(coords.size)
                coords.forEach { buf.putDouble(it.x).putDouble(it.y) }
            }
            GeometryType.POLYGON -> {
                buf.putInt(WKB_POLYGON).putInt(1).putInt(coords.size)
                coords.forEach { buf.putDouble(it.x).putDouble(it.y) }
            }
        }
        return buf.array()
    }

    /** Decodes what [encode] writes (and any 2D GPKG point/line/single-ring polygon); null for unsupported input. */
    fun decode(blob: ByteArray?): Pair<GeometryType, List<LatLon>>? {
        if (blob == null || blob.size < 8 || blob[0] != 'G'.code.toByte() || blob[1] != 'P'.code.toByte()) return null
        val flags = blob[3].toInt()
        val headerOrder = if (flags and 1 == 1) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        val envelopeDoubles = when ((flags shr 1) and 0x7) {
            0 -> 0
            1 -> 4
            2, 3 -> 6
            4 -> 8
            else -> return null
        }
        if (flags and 0x10 != 0) return null // empty geometry flag
        val start = 8 + envelopeDoubles * 8
        if (blob.size < start + 5) return null
        val wkb = ByteBuffer.wrap(blob, start, blob.size - start).order(headerOrder)
        wkb.order(if (wkb.get().toInt() == 1) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        return runCatching {
            when (wkb.int) {
                WKB_POINT -> GeometryType.POINT to listOf(wkb.latLon())
                WKB_LINESTRING -> GeometryType.LINE to List(wkb.int) { wkb.latLon() }
                WKB_POLYGON -> {
                    if (wkb.int < 1) return null
                    GeometryType.POLYGON to List(wkb.int) { wkb.latLon() }.dropLast(1)
                }
                else -> null
            }
        }.getOrNull()
    }

    private fun ByteBuffer.latLon(): LatLon {
        val lon = double
        return LatLon(double, lon)
    }
}
