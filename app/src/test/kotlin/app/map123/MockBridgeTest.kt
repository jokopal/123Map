package app.map123

import android.app.Application

import app.map123.core.model.FixQuality
import app.map123.gnss.nmea.PositionState
import app.map123.gnss.transport.GnssSourceKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MockBridgeTest {
    private class Sink(var allowed: Boolean = true) : MockSink {
        val log = mutableListOf<String>()
        override fun start() = if (allowed) MockResult.OK.also { log += "start" } else MockResult.NOT_ALLOWED
        var refuse = false
        override fun publish(p: PositionState): Boolean { log += "at ${p.lat}"; return !refuse }
        override fun stop() { log += "stop" }
    }

    @Test fun onlyAnExternalReceiverIsShared() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sink = Sink()
        val on = MutableStateFlow(false)
        val source = MutableStateFlow(GnssSourceKind.BLUETOOTH)
        val positions = MutableSharedFlow<PositionState>(extraBufferCapacity = 8)
        val bridge = MockBridge(sink, scope, on, source, positions)
        assertEquals(MockStatus.OFF, bridge.status.value)
        on.value = true
        assertEquals(MockStatus.ACTIVE, bridge.status.value)
        positions.tryEmit(PositionState(fix = FixQuality.RTK_FIX, lat = -6.9, lon = 107.6))
        positions.tryEmit(PositionState()) // no position: nothing sent
        assertEquals(listOf("stop", "start", "at -6.9"), sink.log)
        source.value = GnssSourceKind.INTERNAL
        assertEquals(MockStatus.INTERNAL_SOURCE, bridge.status.value)
        positions.tryEmit(PositionState(fix = FixQuality.SINGLE, lat = -7.0, lon = 107.6))
        assertEquals("stop", sink.log.last())
        sink.allowed = false
        source.value = GnssSourceKind.USB
        assertEquals(MockStatus.NOT_ALLOWED, bridge.status.value)
        // Allowed in the developer options, then back in 123Map.
        sink.allowed = true
        bridge.retry()
        assertEquals(MockStatus.ACTIVE, bridge.status.value)
        // Taken back while sharing.
        sink.refuse = true
        positions.tryEmit(PositionState(fix = FixQuality.RTK_FIX, lat = -6.8, lon = 107.6))
        positions.tryEmit(PositionState(fix = FixQuality.RTK_FIX, lat = -6.7, lon = 107.6))
        assertEquals(MockStatus.NOT_ALLOWED, bridge.status.value)
        scope.cancel()
    }

    @Test fun locationCarriesHeightAndAccuracy() {
        val l = MockLocationPublisher.toLocation(PositionState(fix = FixQuality.RTK_FIX, lat = -6.9, lon = 107.6, ellipsoidHeight = 717.0, accuracyH = 0.02), 1000L, 5L)!!
        assertEquals(-6.9, l.latitude, 0.0)
        assertEquals(717.0, l.altitude, 0.0)
        assertEquals(0.02f, l.accuracy, 1e-6f)
        assertEquals(1000L, l.time)
    }
}
