package app.map123.gnss.transport

import app.map123.core.model.FixQuality
import app.map123.gnss.nmea.SimulatedReceiver
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class TcpGnssSourceTest {
    private val sim = SimulatedReceiver()

    /** Serves [epochs] of simulated NMEA per connection, recording what the client writes back. */
    private class FakeReceiver(private val sim: SimulatedReceiver, private val epochs: IntRange, private val connections: Int) {
        val server = ServerSocket(0)
        val received = ByteArrayOutputStream()
        val gotCorrections = CountDownLatch(1)
        @Volatile var accepted = 0

        init {
            thread(isDaemon = true) {
                repeat(connections) {
                    val s = runCatching { server.accept() }.getOrNull() ?: return@thread
                    accepted++
                    runCatching { s.use {
                        val out = it.getOutputStream()
                        val input = it.getInputStream()
                        for (t in epochs) {
                            out.write(sim.epoch(t).joinToString("") { l -> "$l\r\n" }.toByteArray())
                            out.flush()
                            Thread.sleep(20)
                            while (input.available() > 0) {
                                val b = ByteArray(input.available())
                                val n = input.read(b)
                                synchronized(received) { received.write(b, 0, n) }
                                gotCorrections.countDown()
                            }
                        }
                    } } // the client hanging up ends this connection
                }
                server.close()
            }
        }
    }

    @Test fun readsNmeaAndForwardsCorrections() = runBlocking(Dispatchers.Default) {
        val fake = FakeReceiver(sim, 25..1000, connections = 1)
        val src = TcpGnssSource("127.0.0.1", fake.server.localPort)
        val rtcm = byteArrayOf(0xD3.toByte(), 0x00, 0x13, 0x3E)
        val firstFix = CompletableDeferred<PositionState>()
        // Keep collecting (link open) until the receiver has the corrections.
        val job = launch { src.states.collect { if (it.fix == FixQuality.RTK_FIX) firstFix.complete(it) } }
        try {
            val fix = withTimeout(20_000) { firstFix.await() }
            assertTrue(fix.satellites.isNotEmpty())
            src.sendCorrections(rtcm)
            assertTrue(runInterruptible { fake.gotCorrections.await(5, TimeUnit.SECONDS) })
            assertArrayEquals(rtcm, synchronized(fake.received) { fake.received.toByteArray() })
        } finally {
            job.cancel()
        }
    }

    @Test fun reconnectsAfterReceiverDrops() = runBlocking(Dispatchers.Default) {
        val fake = FakeReceiver(sim, 30..32, connections = 2)
        val src = TcpGnssSource("127.0.0.1", fake.server.localPort)
        // fix → empty state on drop → fix again from the second connection
        var phase = 0 // 0 = waiting for fix, 1 = waiting for drop, 2 = waiting for fix again
        withTimeout(30_000) {
            src.states.first { s ->
                when {
                    phase == 0 && s.fix == FixQuality.RTK_FIX -> phase = 1
                    phase == 1 && !s.hasPosition -> phase = 2
                    phase == 2 && s.fix == FixQuality.RTK_FIX -> return@first true
                }
                false
            }
        }
        assertEquals(2, fake.accepted)
    }

    @Test fun refusedConnectionEmitsEmptyStateAndKeepsTrying() = runBlocking(Dispatchers.Default) {
        val port = ServerSocket(0).use { it.localPort }
        val s = withTimeout(20_000) { TcpGnssSource("127.0.0.1", port).states.first() }
        assertFalse(s.hasPosition)
    }

    @Test fun hostPortParsing() {
        assertEquals("192.168.4.1" to 8080, parseHostPort(" 192.168.4.1:8080 "))
        assertEquals("rover.local" to 2000, parseHostPort("rover.local:2000"))
        assertEquals("::1" to 9000, parseHostPort("[::1]:9000"))
        assertNull(parseHostPort("192.168.4.1"))
        assertNull(parseHostPort(":8080"))
        assertNull(parseHostPort("host:"))
        assertNull(parseHostPort("host:70000"))
        assertNull(parseHostPort("bad host:80"))
    }
}
