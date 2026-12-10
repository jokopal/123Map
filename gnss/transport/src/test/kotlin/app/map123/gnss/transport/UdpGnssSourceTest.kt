package app.map123.gnss.transport

import app.map123.core.model.FixQuality
import app.map123.gnss.nmea.SimulatedReceiver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

class UdpGnssSourceTest {
    private fun freeUdpPort() = DatagramSocket(0).use { it.localPort }

    @Test fun readsNmeaDatagramsAndAnswersTheSender() = runBlocking {
        val port = freeUdpPort()
        val source = UdpGnssSource(port)
        val receiver = DatagramSocket(0)
        val sim = SimulatedReceiver()
        val sender = thread(isDaemon = true) {
            var t = 0
            while (!receiver.isClosed) {
                val bytes = sim.epoch(t++).joinToString("") { "$it\r\n" }.toByteArray()
                runCatching { receiver.send(DatagramPacket(bytes, bytes.size, InetAddress.getLoopbackAddress(), port)) }
                Thread.sleep(10)
            }
        }
        val rtcm = byteArrayOf(0xD3.toByte(), 0, 1, 2)
        try {
            // One collector, as in the app: each collection opens its own socket.
            val fixed = CompletableDeferred<Unit>()
            val collecting = launch(Dispatchers.IO) { source.states.collect { if (it.fix == FixQuality.RTK_FIX) fixed.complete(Unit) } }
            withTimeout(15_000) { fixed.await() }
            receiver.soTimeout = 5_000
            val got = runInterruptible(Dispatchers.IO) {
                // The source answers whoever sent the last datagram: our receiver.
                var packet: DatagramPacket
                do {
                    source.sendCorrections(rtcm)
                    packet = DatagramPacket(ByteArray(16), 16).also(receiver::receive)
                } while (packet.length != rtcm.size)
                packet.data.copyOf(packet.length)
            }
            assertArrayEquals(rtcm, got)
            collecting.cancel()
        } finally {
            receiver.close()
            sender.join(1_000)
        }
    }

    @Test fun udpPortIsParsedOnlyWithItsPrefix() {
        assertEquals(10110, parseUdpPort("udp:10110"))
        assertEquals(5000, parseUdpPort(" UDP: 5000 "))
        assertNull(parseUdpPort("192.168.4.1:10110"))
        assertNull(parseUdpPort("udp:70000"))
        assertNull(parseHostPort("udp:10110")?.takeIf { it.first != "udp" }) // never mistaken for a TCP host
    }

    @Test fun chunksReadAsOneStreamUntilTheLinkEnds() {
        val s = ChunkInputStream(timeoutMs = 1_000)
        s.offer("\$GNGGA,".toByteArray())
        s.offer("1*00\r\n".toByteArray())
        val buf = ByteArray(64)
        val first = s.read(buf, 0, 64)
        val second = s.read(buf, first, 64 - first)
        assertEquals("\$GNGGA,1*00\r\n", String(buf, 0, first + second))
        s.end()
        assertEquals(-1, s.read(buf, 0, 64))
    }

    @Test fun silentChunkStreamIsADeadLink() {
        assertThrows(IOException::class.java) { ChunkInputStream(timeoutMs = 50).read(ByteArray(4), 0, 4) }
    }

    @Test fun portOutOfRangeIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { UdpGnssSource(0) }
    }
}
