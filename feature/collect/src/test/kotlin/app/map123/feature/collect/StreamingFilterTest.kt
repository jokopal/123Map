package app.map123.feature.collect

import app.map123.core.model.FixQuality
import app.map123.gnss.nmea.PositionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StreamingFilterTest {
    /** ~1.1 m per 1e-5 degree of latitude. */
    private fun at(northM: Double, fix: FixQuality = FixQuality.RTK_FIX) =
        PositionState(fix = fix, lat = -6.9 + northM / 110_574.0, lon = 107.6)

    @Test fun byDistance() {
        val f = StreamingFilter(minDistanceM = 5.0)
        val accepted = listOf(0.0, 2.0, 4.9, 5.1, 7.0, 10.2, 10.2).mapIndexed { i, m -> f.offer(at(m), i * 1000L) }
        assertEquals(listOf(true, false, false, true, false, true, false), accepted)
    }

    @Test fun byTime() {
        val f = StreamingFilter(minIntervalMs = 3000)
        val accepted = listOf(0L, 1000L, 2999L, 3000L, 5000L, 6000L).map { f.offer(at(0.0), it) }
        assertEquals(listOf(true, false, false, true, false, true), accepted)
    }

    @Test fun distanceOrTimeWhicheverFirst() {
        val f = StreamingFilter(minDistanceM = 10.0, minIntervalMs = 5000)
        assertEquals(true, f.offer(at(0.0), 0))
        assertEquals(true, f.offer(at(11.0), 1000)) // distance
        assertEquals(false, f.offer(at(12.0), 2000))
        assertEquals(true, f.offer(at(12.0), 6000)) // time
    }

    @Test fun minimumFixSkipsWeakEpochs() {
        val f = StreamingFilter(minDistanceM = 1.0, minFix = FixQuality.RTK_FIX)
        assertEquals(false, f.offer(at(0.0, FixQuality.RTK_FLOAT), 0))
        assertEquals(false, f.offer(PositionState(), 0))
        assertEquals(true, f.offer(at(0.0), 1))
        assertEquals(false, f.offer(at(5.0, FixQuality.SINGLE), 2))
        assertEquals(true, f.offer(at(5.0), 3))
    }

    @Test fun sameReceiverEpochIsNotOfferedTwice() {
        val f = StreamingFilter(minIntervalMs = 0)
        assertEquals(true, f.offer(at(0.0).copy(epoch = 3), 0))
        assertEquals(false, f.offer(at(0.0).copy(epoch = 3, pdop = 1.5), 50))
        assertEquals(true, f.offer(at(0.0).copy(epoch = 4), 1000))
    }

    @Test fun needsARule() {
        assertThrows(IllegalArgumentException::class.java) { StreamingFilter() }
    }
}
