package app.map123.gnss.nmea

import app.map123.core.model.FixQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot

class NmeaAggregatorTest {
    private val sim = SimulatedReceiver()

    private fun stateAfter(vararg epochs: Int): PositionState {
        val agg = NmeaAggregator()
        epochs.forEach { t -> sim.epoch(t).forEach(agg::feed) }
        return agg.state
    }

    @Test fun rtkFixEpoch() {
        val s = stateAfter(39, 40)
        assertEquals(FixQuality.RTK_FIX, s.fix)
        assertEquals(hypot(0.008, 0.009), s.accuracyH!!, 1e-9)
        assertEquals(0.020, s.accuracyV!!, 1e-9)
        assertEquals(22, s.satellitesUsed)
        assertEquals(23, s.satellitesInView)
        assertEquals(0.6 * 1.6, s.pdop!!, 1e-9)
        assertEquals(1.0, s.correctionAgeS!!, 0.0)
        assertEquals(712.345 - 0.512, s.ellipsoidHeight!!, 1e-9)
        assertEquals(0.85 * 0.514444, s.speedMps!!, 1e-9)
    }

    @Test fun epochCountsGgaSentencesOnly() {
        val agg = NmeaAggregator()
        val seen = (40..42).flatMap { t -> sim.epoch(t).map { agg.feed(it).epoch } }
        assertEquals(listOf(1L, 2L, 3L), seen.filter { it > 0 }.distinct())
    }

    @Test fun phases() {
        assertFalse(stateAfter(2).hasPosition)
        assertEquals(FixQuality.NONE, stateAfter(2).fix)
        assertEquals(FixQuality.SINGLE, stateAfter(10).fix)
        assertEquals(FixQuality.RTK_FLOAT, stateAfter(20).fix)
        val dropout = stateAfter(40, SimulatedReceiver.CYCLE_S + 2)
        assertEquals(FixQuality.NONE, dropout.fix)
        assertNull(dropout.lat)
        assertNull(dropout.accuracyH)
    }

    @Test fun positionStaysNearCentre() {
        for (t in 5 until SimulatedReceiver.CYCLE_S) {
            val s = stateAfter(t)
            val dy = (s.lat!! - -6.914744) * 111_320.0
            val dx = (s.lon!! - 107.609810) * 111_320.0 * cos(Math.toRadians(-6.914744))
            assertTrue("t=$t off by ${hypot(dx, dy)} m", hypot(dx, dy) <= 20.0)
        }
    }

    @Test fun everySimulatedLineHasValidChecksum() {
        for (t in 0 until SimulatedReceiver.CYCLE_S) sim.epoch(t).forEach {
            assertTrue("rejected: $it", NmeaParser.parse(it) != null)
        }
    }
}
