package app.map123.gnss.ntrip

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Minimal fake caster: one connection per script, records the request and lines sent by the client. */
class FakeCaster(private val script: (Socket, List<String>) -> Unit) : AutoCloseable {
    private val server = ServerSocket(0)
    val port get() = server.localPort
    val requests = LinkedBlockingQueue<List<String>>()
    val received = LinkedBlockingQueue<String>()

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    s.use {
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                        val head = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                        requests.add(head)
                        thread(isDaemon = true) { runCatching { generateSequence { reader.readLine() }.forEach { received.add(it) } } }
                        runCatching { script(s, head) }
                    }
                }
            }
        }
    }

    override fun close() = server.close()
}

class NtripClientTest {
    private val casters = mutableListOf<FakeCaster>()
    private fun caster(script: (Socket, List<String>) -> Unit) = FakeCaster(script).also { casters += it }
    private val rtcm = byteArrayOf(0xD3.toByte(), 0x00, 0x04, 0x4C, 0xE0.toByte(), 0x00, 0x80.toByte())

    @After fun tearDown() = casters.forEach { it.close() }

    private fun cfg(port: Int, version: NtripVersion, mount: String = "MOUNT1") =
        NtripConfig("127.0.0.1", port, mount, "user", "pass", version, ggaIntervalS = 1)

    @Test fun v1IcyStreamsBytesAndSendsGga() = runBlocking {
        val c = caster { s, _ ->
            val out = s.getOutputStream()
            out.write("ICY 200 OK\r\n".toByteArray()); out.write(rtcm); out.flush()
            Thread.sleep(1500)
        }
        val got = withTimeout(5000) { NtripClient(cfg(c.port, NtripVersion.V1)).corrections { "\$GPGGA,TEST" }.first() }
        assertArrayEquals(rtcm, got)
        val head = c.requests.poll(2, TimeUnit.SECONDS)!!
        assertEquals("GET /MOUNT1 HTTP/1.0", head[0])
        val token = Base64.getEncoder().encodeToString("user:pass".toByteArray())
        assertTrue(head.contains("Authorization: Basic $token"))
        assertEquals("\$GPGGA,TEST", c.received.poll(3, TimeUnit.SECONDS))
    }

    @Test fun v2ChunkedIsDecoded() = runBlocking {
        val c = caster { s, _ ->
            val out = s.getOutputStream()
            out.write("HTTP/1.1 200 OK\r\nNtrip-Version: Ntrip/2.0\r\nTransfer-Encoding: chunked\r\n\r\n".toByteArray())
            out.write("3\r\n".toByteArray()); out.write(rtcm, 0, 3); out.write("\r\n".toByteArray())
            out.write("4\r\n".toByteArray()); out.write(rtcm, 3, 4); out.write("\r\n0\r\n\r\n".toByteArray())
            out.flush(); Thread.sleep(500)
        }
        val client = NtripClient(cfg(c.port, NtripVersion.V2))
        val chunks = mutableListOf<Byte>()
        try {
            withTimeout(5000) { client.corrections { null }.collect { chunks.addAll(it.toList()) } }
            fail("stream end must raise")
        } catch (e: NtripException) {
            assertEquals(NtripFailure.STREAM_ENDED, e.reason)
        }
        assertArrayEquals(rtcm, chunks.toByteArray())
        val head = c.requests.poll(2, TimeUnit.SECONDS)!!
        assertEquals("GET /MOUNT1 HTTP/1.1", head[0])
        assertTrue(head.contains("Ntrip-Version: Ntrip/2.0"))
    }

    @Test fun unauthorizedIsRecognised() = runBlocking {
        val c = caster { s, _ -> s.getOutputStream().write("HTTP/1.1 401 Unauthorized\r\n\r\n".toByteArray()) }
        val e = runCatching { NtripClient(cfg(c.port, NtripVersion.V2)).corrections { null }.first() }.exceptionOrNull()
        assertEquals(NtripFailure.UNAUTHORIZED, (e as NtripException).reason)
    }

    @Test fun unknownMountpointReturnsSourcetable() = runBlocking {
        val c = caster { s, _ -> s.getOutputStream().write("SOURCETABLE 200 OK\r\n\r\nSTR;OTHER;;\r\nENDSOURCETABLE\r\n".toByteArray()) }
        val e = runCatching { NtripClient(cfg(c.port, NtripVersion.V1, "NOPE")).corrections { null }.first() }.exceptionOrNull()
        assertEquals(NtripFailure.MOUNTPOINT_NOT_FOUND, (e as NtripException).reason)
    }

    @Test fun tlsToAPlainCasterFailsWithoutSendingTheLogin() = runBlocking {
        // A caster that answers in clear text: the TLS handshake must fail before any request (with the password) goes out.
        val server = ServerSocket(0)
        val seen = java.io.ByteArrayOutputStream()
        thread(isDaemon = true) {
            runCatching { server.accept().use { s -> s.getOutputStream().write("ICY 200 OK\r\n\r\n".toByteArray()); s.getOutputStream().flush()
                s.soTimeout = 2_000; runCatching { val b = ByteArray(4096); while (true) { val n = s.getInputStream().read(b); if (n < 0) break; seen.write(b, 0, n) } } } }
        }
        try {
            val e = runCatching { NtripClient(cfg(server.localPort, NtripVersion.V2).copy(tls = true)).corrections { null }.first() }.exceptionOrNull()
            assertEquals(NtripFailure.NETWORK, (e as NtripException).reason)
            assertFalse(seen.toString(Charsets.ISO_8859_1.name()).contains("Authorization"))
        } finally {
            server.close()
        }
    }

    @Test fun unreachableCasterIsNetworkError() = runBlocking {
        val port = ServerSocket(0).use { it.localPort } // closed: nothing listens
        val e = runCatching { NtripClient(cfg(port, NtripVersion.V2)).corrections { null }.first() }.exceptionOrNull()
        assertEquals(NtripFailure.NETWORK, (e as NtripException).reason)
    }

    @Test fun retryReportsConnectedThenErrorThenReconnects() = runBlocking {
        val c = caster { s, _ -> s.getOutputStream().apply { write("ICY 200 OK\r\n".toByteArray()); write(rtcm); flush() } }
        val sunk = mutableListOf<Int>()
        val states = withTimeout(10_000) {
            NtripClient(cfg(c.port, NtripVersion.V1)).statusWithRetry({ null }) { sunk += it.size }.take(4).toList()
        }
        assertEquals(NtripStatus.Connecting, states[0])
        assertEquals(NtripStatus.Connected(rtcm.size.toLong()), states[1])
        val err = states[2] as NtripStatus.Error
        assertEquals(NtripFailure.STREAM_ENDED, err.reason)
        assertEquals(2, err.retryInS)
        assertEquals(NtripStatus.Connecting, states[3])
        assertEquals(listOf(rtcm.size), sunk)
    }

    @Test fun sourcetableFetchedAndParsed() = runBlocking {
        val table = "SOURCETABLE 200 OK\r\nContent-Type: text/plain\r\n\r\n" +
            "CAS;caster.example;2101;Example;;0;IDN;-6.9;107.6;;\r\n" +
            "STR;CBDG;Bandung;RTCM 3.2;1004(1),1012(1);2;GPS+GLO+GAL+BDS;InaCORS;IDN;-6.90;107.61;0;0;sNTRIP;none;B;N;9600;\r\n" +
            "STR;VRS32;Network;RTCM 3.2;;2;GPS+GLO;InaCORS;IDN;-2.50;118.00;1;1;sNTRIP;none;B;N;9600;\r\n" +
            "ENDSOURCETABLE\r\n"
        val c = caster { s, _ -> s.getOutputStream().write(table.toByteArray()) }
        val entries = NtripClient(cfg(c.port, NtripVersion.V1)).fetchSourcetable()
        assertEquals(listOf("CBDG", "VRS32"), entries.map { it.mountpoint })
        assertEquals("RTCM 3.2", entries[0].format)
        assertEquals(false, entries[0].needsGga)
        assertEquals(true, entries[1].needsGga)
        assertEquals(-6.90, entries[0].lat!!, 0.0)
    }

    @Test fun backoffIsCapped() = assertEquals(listOf(2, 4, 8, 16, 30, 60, 60), (0..6).map(NtripClient::backoffSeconds))
}
