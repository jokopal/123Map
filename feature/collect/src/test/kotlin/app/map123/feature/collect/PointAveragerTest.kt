package app.map123.feature.collect

import app.map123.core.model.FixQuality
import app.map123.gnss.nmea.PositionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PointAveragerTest {
    private fun epoch(lat: Double, lon: Double, h: Double, fix: FixQuality = FixQuality.RTK_FIX, sats: Int = 20) = PositionState(
        fix = fix, lat = lat, lon = lon, ellipsoidHeight = h, altitudeMsl = h - 25.0, geoidSeparation = 25.0,
        accuracyH = 0.01, accuracyV = 0.02, satellitesUsed = sats, hdop = 0.6, pdop = 1.0,
    )

    @Test fun averagesByEpochCountWithMinimumFix() {
        val avg = PointAverager(AveragingTarget.Epochs(4), GnssContext(antennaHeight = 2.0), minFix = FixQuality.RTK_FIX)
        assertTrue(avg.add(epoch(-6.0, 107.0, 100.0), 0))
        assertFalse(avg.add(epoch(-7.0, 108.0, 500.0, FixQuality.RTK_FLOAT), 1000)) // filtered
        assertFalse(avg.add(PositionState(), 1500)) // no fix
        assertTrue(avg.add(epoch(-6.00002, 107.00002, 102.0, sats = 18), 2000))
        assertTrue(avg.add(epoch(-6.00001, 107.00001, 101.0), 3000))
        assertFalse(avg.progress().done)
        assertEquals(0.75f, avg.progress().fraction, 1e-6f)
        assertTrue(avg.add(epoch(-6.00001, 107.00001, 101.0), 4000))
        val p = avg.progress()
        assertTrue(p.done)
        assertEquals(4, p.accepted)
        assertEquals(2, p.rejected)
        assertEquals(-6.00001, p.meanLat!!, 1e-12)
        assertEquals(107.00001, p.meanLon!!, 1e-12)
        assertEquals(99.0, p.meanEllipsoidHeight!!, 1e-9) // 101 - 2.0 antenna
        assertEquals(74.0, p.meanOrthoHeight!!, 1e-9)
        // latitude sd 0.00000816 deg ~ 0.91 m; longitude a bit less (cos 6 deg)
        assertEquals(0.908, p.sdNorth!!, 0.01)
        assertEquals(0.903, p.sdEast!!, 0.01)
        assertEquals(0.816, p.sdUp!!, 0.001)
        assertFalse(avg.add(epoch(0.0, 0.0, 0.0), 5000)) // ignored once done

        val v = avg.result()!!
        assertEquals(4, v.averagedEpochs)
        assertEquals(0L, v.startTime)
        assertEquals(4000L, v.time)
        assertEquals(-6.00001, v.lat, 1e-12)
        assertEquals(99.0, v.ellipsoidHeight!!, 1e-9)
        assertEquals(18, v.satellites)
        assertEquals(FixQuality.RTK_FIX, v.fixQuality)
        assertNull(v.speed)
    }

    @Test fun averagesByDurationFromFirstAcceptedEpoch() {
        val avg = PointAverager(AveragingTarget.Duration(10_000), GnssContext())
        avg.add(epoch(-6.0, 107.0, 100.0, FixQuality.SINGLE), 5_000)
        avg.add(epoch(-6.0, 107.0, 100.0, FixQuality.RTK_FLOAT), 10_000)
        assertEquals(0.5f, avg.progress().fraction, 1e-6f)
        assertFalse(avg.progress().done)
        avg.add(epoch(-6.0, 107.0, 100.0), 15_000)
        assertTrue(avg.progress().done)
        assertEquals(FixQuality.SINGLE, avg.result()!!.fixQuality) // worst accepted fix
        assertEquals(3, avg.result()!!.averagedEpochs)
    }

    /** A receiver epoch arrives as several state updates (GGA, GST, GSV...); only the first one counts. */
    @Test fun updatesWithinOneReceiverEpochCountOnce() {
        val avg = PointAverager(AveragingTarget.Epochs(2), GnssContext())
        assertTrue(avg.add(epoch(-6.0, 107.0, 100.0).copy(epoch = 7), 0))
        assertFalse(avg.add(epoch(-6.0, 107.0, 100.0, sats = 19).copy(epoch = 7), 100))
        assertEquals(1, avg.progress().accepted)
        assertEquals(0, avg.progress().rejected)
        assertFalse(avg.progress().done)
        assertFalse(avg.add(epoch(-6.0, 107.0, 100.0, FixQuality.NONE).copy(epoch = 8), 1000))
        assertFalse(avg.add(epoch(-6.0, 107.0, 100.0, FixQuality.NONE).copy(epoch = 8, pdop = 2.0), 1100))
        assertEquals(1, avg.progress().rejected)
        assertTrue(avg.add(epoch(-6.0, 107.0, 100.0).copy(epoch = 9), 2000))
        assertTrue(avg.progress().done)
    }

    @Test fun noEpochsNoResult() {
        val avg = PointAverager(AveragingTarget.Epochs(3), GnssContext(), minFix = FixQuality.RTK_FIX)
        avg.add(epoch(-6.0, 107.0, 100.0, FixQuality.SINGLE), 0)
        assertNull(avg.result())
        assertEquals(0f, avg.progress().fraction, 0f)
        assertNull(avg.progress().meanLat)
        assertNull(avg.progress().sdHorizontal)
    }

    @Test fun singleEpochHasZeroSpread() {
        val avg = PointAverager(AveragingTarget.Epochs(5), GnssContext())
        avg.add(epoch(-6.0, 107.0, 100.0), 0)
        assertEquals(0.0, avg.progress().sdHorizontal!!, 0.0)
        assertEquals(1, avg.result()!!.averagedEpochs)
    }
}
