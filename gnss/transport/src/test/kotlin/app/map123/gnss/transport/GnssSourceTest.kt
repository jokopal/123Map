package app.map123.gnss.transport

import android.location.Location
import android.location.LocationManager
import app.map123.core.model.FixQuality
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.withTimeout
import app.map123.gnss.ntrip.NtripConfig
import app.map123.gnss.ntrip.NtripFailure
import app.map123.gnss.ntrip.NtripStatus
import java.net.ServerSocket
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GnssSourceTest {
    @Test fun simulatorStartsWithoutFixThenFixes() = runBlocking {
        val states = SimulatorSource(periodMs = 0).states.take(40).toList()
        assertTrue(states.take(5).all { it.fix == FixQuality.NONE })
        assertEquals(FixQuality.SINGLE, states[5].fix)
        assertEquals(FixQuality.RTK_FLOAT, states[15].fix)
        assertEquals(FixQuality.RTK_FIX, states[39].fix)
        assertTrue(SimulatorSource().isExternalReceiver)
    }

    @Test fun locationMapsToSingleFix() {
        val loc = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = -6.9; longitude = 107.6; altitude = 700.0
            accuracy = 3.5f; verticalAccuracyMeters = 5.0f; speed = 1.2f; bearing = 45f
        }
        val s = PositionState().withLocation(loc)
        assertEquals(FixQuality.SINGLE, s.fix)
        assertTrue(s.hasPosition)
        assertEquals(3.5, s.accuracyH!!, 1e-6)
        assertEquals(5.0, s.accuracyV!!, 1e-6)
        assertEquals(700.0, s.ellipsoidHeight!!, 0.0)
        assertEquals(1.2, s.speedMps!!, 1e-6)
    }

    @Test fun locationWithoutOptionalFieldsLeavesThemNull() {
        val loc = Location(LocationManager.GPS_PROVIDER).apply { latitude = 1.0; longitude = 2.0 }
        val s = PositionState().withLocation(loc)
        assertNull(s.accuracyH); assertNull(s.accuracyV); assertNull(s.ellipsoidHeight)
    }

    @Test fun withoutFixClearsPositionKeepsSatellites() {
        val s = PositionState(FixQuality.SINGLE, 1.0, 2.0, accuracyH = 3.0, satellitesInView = 12).withoutFix()
        assertFalse(s.hasPosition)
        assertEquals(12, s.satellitesInView)
        assertNull(s.accuracyH)
    }

    @Test fun sessionWithoutSourceIsEmpty() = runBlocking {
        assertEquals(GnssSessionState(), gnssSession(null, null).first())
    }

    @Test fun simulatorSessionReportsReceiverConnected() = runBlocking {
        val s = withTimeout(15_000) { gnssSession(SimulatorSource(periodMs = 1), null).first { it.position.fix == FixQuality.RTK_FIX } }
        assertTrue(s.receiverConnected)
        assertEquals(NtripStatus.Idle, s.ntrip)
    }

    @Test fun ntripRunsAlongsideAndReportsErrors() = runBlocking {
        val port = ServerSocket(0).use { it.localPort } // nothing listens: network error expected
        val cfg = NtripConfig("127.0.0.1", port, "M")
        val s = withTimeout(10_000) { gnssSession(SimulatorSource(periodMs = 50), cfg).first { it.ntrip is NtripStatus.Error } }
        assertEquals(NtripFailure.NETWORK, (s.ntrip as NtripStatus.Error).reason)
    }

    @Test fun ntripIgnoredForPhoneGps() = runBlocking {
        val phone = object : GnssSource {
            override val states = kotlinx.coroutines.flow.flowOf(PositionState(FixQuality.SINGLE, 1.0, 2.0))
            override val isExternalReceiver = false
        }
        val s = withTimeout(5000) { gnssSession(phone, NtripConfig("127.0.0.1", 1, "M")).first { it.position.hasPosition } }
        assertEquals(NtripStatus.Idle, s.ntrip)
        assertFalse(s.receiverConnected)
    }
}
