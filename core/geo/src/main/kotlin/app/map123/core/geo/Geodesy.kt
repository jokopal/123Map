package app.map123.core.geo

import app.map123.core.model.LatLon
import net.sf.geographiclib.Geodesic
import net.sf.geographiclib.GeodesicMask
import net.sf.geographiclib.PolygonArea

/** Geodesic calculations on the WGS84 ellipsoid. */
object Geodesy {
    private val wgs84 = Geodesic.WGS84

    /** Distance in meters. */
    fun distance(a: LatLon, b: LatLon): Double =
        wgs84.Inverse(a.lat, a.lon, b.lat, b.lon, GeodesicMask.DISTANCE).s12

    /** Initial azimuth in degrees, normalized to [0, 360). 0.0 when a == b. */
    fun azimuth(a: LatLon, b: LatLon): Double {
        if (a == b) return 0.0
        val az = wgs84.Inverse(a.lat, a.lon, b.lat, b.lon, GeodesicMask.AZIMUTH).azi1
        val n = ((az % 360.0) + 360.0) % 360.0
        return if (n >= 360.0) 0.0 else n
    }

    /** Path length in meters; [closed] adds the segment from last back to first. */
    fun length(points: List<LatLon>, closed: Boolean = false): Double {
        if (points.size < 2) return 0.0
        var total = 0.0
        for (i in 0 until points.size - 1) total += distance(points[i], points[i + 1])
        if (closed) total += distance(points.last(), points.first())
        return total
    }

    /** Absolute polygon area in square meters. */
    fun area(points: List<LatLon>): Double {
        if (points.size < 3) return 0.0
        val poly = PolygonArea(wgs84, false)
        points.forEach { poly.AddPoint(it.lat, it.lon) }
        return Math.abs(poly.Compute(false, true).area)
    }
}
