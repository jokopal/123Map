package app.map123

import androidx.compose.ui.geometry.Offset
import app.map123.core.model.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

class ArMathTest {
    private val w = 1080f
    private val h = 1920f
    private val fx = focalPx(63f, w)
    private val fy = focalPx(49f, h)

    /** Phone upright, back camera facing north: device x = east, y = up, z = south. */
    private val north = ArCamera(floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f), fx, fy, w, h)

    @Test fun straightAheadIsCentre() {
        val p = north.project(Enu(0.0, 10.0, 0.0))!!
        assertEquals(w / 2, p.x, 0.5f)
        assertEquals(h / 2, p.y, 0.5f)
        assertEquals(0f, north.azimuth, 0.01f)
    }

    @Test fun tenDegreesRightLandsRight() {
        val a = Math.toRadians(10.0)
        val p = north.project(Enu(10 * sin(a), 10 * cos(a), 0.0))!!
        assertEquals(w / 2 + fx * tan(a).toFloat(), p.x, 0.5f)
    }

    @Test fun behindIsHidden() {
        assertNull(north.project(Enu(0.0, -10.0, 0.0)))
        assertNull(north.project(Enu(0.0, 0.1, 0.0)))
    }

    @Test fun groundAheadIsBelowTheHorizon() {
        val p = north.project(Enu(0.0, 10.0, -EYE_M))!!
        assertTrue(p.y > h / 2)
    }

    @Test fun segmentBehindIsClippedNotMirrored() {
        val (a, b) = north.projectSegment(Enu(0.0, 10.0, -EYE_M), Enu(0.0, -10.0, -EYE_M))!!
        assertEquals(w / 2, a.x, 0.5f)
        assertEquals(w / 2, b.x, 0.5f)
        assertTrue("clipped end is low on the screen, not above", b.y > a.y)
        assertNull(north.projectSegment(Enu(0.0, -5.0, 0.0), Enu(3.0, -10.0, 0.0)))
    }

    @Test fun enuMatchesGeodesy() {
        val o = LatLon(-6.9, 107.6)
        assertEquals(111.19, enu(o, LatLon(-6.899, 107.6)).n, 0.05)
        assertEquals(111.19 * cos(Math.toRadians(-6.9)), enu(o, LatLon(-6.9, 107.601)).e, 0.05)
        assertEquals(-EYE_M, enu(o, o).u, 0.0)
        // Across the antimeridian the short way.
        assertTrue(enu(LatLon(0.0, 179.9995), LatLon(0.0, -179.9995)).e in 100.0..120.0)
    }

    private fun line(vararg p: Pair<Double, Double>) = PathFollow(p.map { Enu(it.first, it.second, -EYE_M) })

    @Test fun pathFollowFindsNearestAndLooksAhead() {
        val s = line(0.0 to 0.0, 0.0 to 100.0).at(Enu(5.0, 30.0, 0.0))!!
        assertEquals(5.0, s.offset, 1e-6)
        assertEquals(30.0, s.nearest.n, 1e-6)
        assertEquals(40.0, s.ahead.n, 1e-6)
        assertEquals(0.0, s.ahead.e, 1e-6)
        assertEquals(70.0, s.remaining, 1e-6)
        assertFalse(s.atEnd)
        // The look-ahead turns the corner.
        val c = line(0.0 to 0.0, 0.0 to 50.0, 30.0 to 50.0).at(Enu(0.0, 45.0, 0.0))!!
        assertEquals(5.0, c.ahead.e, 1e-6)
        assertEquals(50.0, c.ahead.n, 1e-6)
        assertEquals(35.0, c.remaining, 1e-6)
    }

    @Test fun chevronsFollowTheLine() {
        val path = line(0.0 to 0.0, 0.0 to 12.0, 10.0 to 12.0)
        val s = path.at(Enu(0.0, 3.0, 0.0))!!
        assertEquals(3.0, s.chainage, 1e-6)
        val m = path.marks(s.chainage, 5.0, 60.0)
        assertEquals(listOf(5.0, 10.0, 15.0, 20.0), m.map { it.first.n + it.first.e })
        assertEquals(1.0, m[0].second.n, 1e-6)
        assertEquals(1.0, m[2].second.e, 1e-6)
    }

    @Test fun offRouteHysteresis() {
        assertFalse(offRoute(false, 9.0))
        assertTrue(offRoute(false, 11.0))
        assertTrue(offRoute(true, 8.0))
        assertFalse(offRoute(true, 6.0))
    }

    @Test fun endReached() {
        val s = line(0.0 to 0.0, 0.0 to 100.0).at(Enu(0.0, 96.0, 0.0))!!
        assertTrue(s.atEnd)
        assertEquals(100.0, s.ahead.n, 1e-6)
    }

    @Test fun degenerateLineIsSafe() {
        assertNull(line(1.0 to 1.0, 1.0 to 1.0).at())
        assertNull(PathFollow(emptyList()).at())
        assertNotNull(line(0.0 to 0.0, 0.0 to 10.0, 0.0 to 10.0, 0.0 to 20.0).at(Enu(0.0, 12.0, 0.0)))
    }

    @Test fun reversedStartsFromOtherEnd() {
        val s = line(0.0 to 0.0, 0.0 to 100.0).reversed().at(Enu(0.0, 30.0, 0.0))!!
        assertEquals(30.0, s.remaining, 1e-6)
        assertEquals(20.0, s.ahead.n, 1e-6)
        assertEquals(0.0, s.end.n, 1e-6)
    }

    @Test fun turnTextAround() {
        assertEquals(Turn.AROUND, turnOf(relativeTurn(180.0, 0f)))
        assertEquals(Turn.RIGHT, turnOf(relativeTurn(20.0, 0f)))
        assertEquals(Turn.LEFT, turnOf(relativeTurn(300.0, 0f)))
        assertEquals(Turn.AHEAD, turnOf(relativeTurn(350.0, 0f)))
        assertEquals(-20.0, relativeTurn(340.0, 0f), 1e-6)
        assertEquals(30.0, relativeTurn(10.0, 340f), 1e-4)
    }

    @Test fun declutterDropsOverlaps() {
        val at = listOf(Offset(0f, 0f), Offset(10f, 0f), Offset(100f, 0f))
        assertEquals(setOf(0, 2), declutter(listOf(0, 1, 2), { at[it] }, 40f))
    }

    @Test fun aheadAndSideFollowTheCamera() {
        val (a, r) = aheadSide(10.0, 90.0, 0f)
        assertEquals(0.0, a, 1e-9); assertEquals(10.0, r, 1e-9)
        val (b, l) = aheadSide(10.0, 0.0, 90f)
        assertEquals(0.0, b, 1e-9); assertEquals(-10.0, l, 1e-9)
        val (back, _) = aheadSide(10.0, 180.0, 0f)
        assertEquals(-10.0, back, 1e-9)
    }
}
