package app.map123.gnss.ntrip

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import java.util.Base64

enum class NtripVersion { V1, V2 }

/**
 * A caster connection profile. [frame] and [epoch] describe the correction datum (PRD K-05),
 * e.g. "ITRF2008" / 2012.0 for InaCORS; empty means "same as the receiver".
 */
data class NtripConfig(
    val host: String,
    val port: Int = 2101,
    val mountpoint: String,
    val username: String = "",
    val password: String = "",
    val version: NtripVersion = NtripVersion.V2,
    val ggaIntervalS: Int = 10,
    val frame: String = "",
    val epoch: Double? = null,
    /** Encrypt the connection (casters on 443 or 2102); without it the password and position travel in clear text. */
    val tls: Boolean = false,
)

sealed interface NtripStatus {
    data object Idle : NtripStatus
    data object Connecting : NtripStatus
    data class Connected(val bytesReceived: Long) : NtripStatus
    data class Error(val reason: NtripFailure, val detail: String, val retryInS: Int) : NtripStatus
}

enum class NtripFailure { UNAUTHORIZED, MOUNTPOINT_NOT_FOUND, NETWORK, STREAM_ENDED, PROTOCOL }

class NtripException(val reason: NtripFailure, message: String) : IOException(message)

private const val USER_AGENT = "NTRIP 123Map/0.1"
private const val CONNECT_TIMEOUT_MS = 10_000
private const val READ_TIMEOUT_MS = 30_000

class NtripClient(private val config: NtripConfig) {

    /** Mountpoint list from the caster's sourcetable (no login needed on most casters). */
    suspend fun fetchSourcetable(): List<SourcetableEntry> = withContext(Dispatchers.IO) {
        open().use { socket ->
            socket.getOutputStream().apply { write(request("").toByteArray(Charsets.US_ASCII)); flush() }
            val input = BufferedInputStream(socket.getInputStream())
            val head = readResponseHead(input)
            if (head.status.contains("401")) throw NtripException(NtripFailure.UNAUTHORIZED, head.status)
            val body = if (head.chunked) ChunkedInputStream(input) else input
            Sourcetable.parse(body.readBytes().toString(Charsets.ISO_8859_1))
        }
    }

    /**
     * Raw correction bytes (RTCM) from the mountpoint. While collected, sends [gga] to the caster every
     * [NtripConfig.ggaIntervalS] seconds. Fails with [NtripException]/[IOException]; cancel to disconnect.
     */
    fun corrections(gga: () -> String?): Flow<ByteArray> = channelFlow {
        val socket = open()
        val input: InputStream
        try {
            socket.soTimeout = READ_TIMEOUT_MS
            socket.getOutputStream().apply { write(request(config.mountpoint).toByteArray(Charsets.US_ASCII)); flush() }
            val raw = BufferedInputStream(socket.getInputStream())
            val head = readResponseHead(raw)
            when {
                head.status.startsWith("SOURCETABLE") ->
                    throw NtripException(NtripFailure.MOUNTPOINT_NOT_FOUND, "mountpoint '${config.mountpoint}' not found")
                head.status.contains(" 401") -> throw NtripException(NtripFailure.UNAUTHORIZED, head.status)
                !head.status.contains(" 200") -> throw NtripException(NtripFailure.PROTOCOL, head.status)
            }
            input = if (head.chunked) ChunkedInputStream(raw) else raw
        } catch (e: Throwable) {
            socket.close()
            throw e
        }
        // Failures close the channel with a cause, so bytes already received are still delivered first.
        // Closing the socket on cancel makes blocked IO throw; that is the normal way out, not a failure.
        val ggaJob = launch {
            val out = socket.getOutputStream()
            try {
                while (isActive) {
                    gga()?.let { out.write("$it\r\n".toByteArray(Charsets.US_ASCII)); out.flush() }
                    delay(config.ggaIntervalS.coerceAtLeast(1) * 1000L)
                }
            } catch (e: IOException) {
                if (isActive) channel.close(e)
            }
        }
        val readJob = launch {
            val buf = ByteArray(4096)
            try {
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) {
                        channel.close(NtripException(NtripFailure.STREAM_ENDED, "caster closed the stream"))
                        break
                    }
                    if (n > 0) send(buf.copyOf(n))
                }
            } catch (e: IOException) {
                if (isActive) channel.close(e)
            }
        }
        awaitClose { runCatching { socket.close() } }
        ggaJob.cancel()
        readJob.cancel()
    }.flowOn(Dispatchers.IO)

    /** [corrections] with automatic reconnect (backoff 2..60 s), reported as [NtripStatus]. */
    fun statusWithRetry(gga: () -> String?, sink: (ByteArray) -> Unit): Flow<NtripStatus> = channelFlow {
        var attempt = 0
        while (true) {
            send(NtripStatus.Connecting)
            var bytes = 0L
            try {
                corrections(gga).collect {
                    sink(it)
                    bytes += it.size
                    attempt = 0
                    send(NtripStatus.Connected(bytes))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val wait = backoffSeconds(attempt++)
                val reason = (e as? NtripException)?.reason ?: NtripFailure.NETWORK
                send(NtripStatus.Error(reason, e.message ?: e.javaClass.simpleName, wait))
                delay(wait * 1000L)
            }
        }
    }

    private fun open(): Socket {
        val plain = Socket()
        try {
            plain.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
        } catch (e: IOException) {
            plain.close()
            throw NtripException(NtripFailure.NETWORK, "cannot reach ${config.host}:${config.port} (${e.message})")
        }
        if (!config.tls) return plain
        try {
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, config.host, config.port, true) as SSLSocket
            tls.soTimeout = CONNECT_TIMEOUT_MS
            tls.startHandshake()
            // SSLSocket checks the chain, not the name: check that the certificate is the caster's.
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(config.host, tls.session)) {
                tls.close()
                throw SSLException("certificate is not for ${config.host}")
            }
            return tls
        } catch (e: IOException) {
            runCatching { plain.close() }
            throw NtripException(NtripFailure.NETWORK, "TLS with ${config.host}:${config.port} failed (${e.message})")
        }
    }

    internal fun request(mountpoint: String): String = buildString {
        val v2 = config.version == NtripVersion.V2
        append("GET /").append(mountpoint).append(if (v2) " HTTP/1.1\r\n" else " HTTP/1.0\r\n")
        if (v2) append("Host: ").append(config.host).append(':').append(config.port).append("\r\n")
        if (v2) append("Ntrip-Version: Ntrip/2.0\r\n")
        append("User-Agent: ").append(USER_AGENT).append("\r\n")
        if (config.username.isNotEmpty()) {
            val token = Base64.getEncoder().encodeToString("${config.username}:${config.password}".toByteArray(Charsets.UTF_8))
            append("Authorization: Basic ").append(token).append("\r\n")
        }
        if (v2) append("Connection: close\r\n")
        append("\r\n")
    }

    companion object {
        fun backoffSeconds(attempt: Int): Int = listOf(2, 4, 8, 16, 30, 60)[attempt.coerceIn(0, 5)]
    }
}

internal data class ResponseHead(val status: String, val chunked: Boolean)

/** Reads the status line and headers byte by byte so no binary body bytes are consumed. */
internal fun readResponseHead(input: InputStream): ResponseHead {
    val status = readLine(input) ?: throw NtripException(NtripFailure.PROTOCOL, "empty response")
    var chunked = false
    // ICY (NTRIP v1) responses have no headers: correction bytes follow the status line directly.
    if (status.startsWith("ICY")) return ResponseHead(status, false)
    while (true) {
        val line = readLine(input) ?: break
        if (line.isEmpty()) break
        if (line.lowercase().startsWith("transfer-encoding:") && line.lowercase().contains("chunked")) chunked = true
    }
    return ResponseHead(status, chunked)
}

private fun readLine(input: InputStream, max: Int = 8192): String? {
    val out = ByteArrayOutputStream()
    while (out.size() < max) {
        val b = input.read()
        if (b < 0) return if (out.size() == 0) null else out.toString(Charsets.ISO_8859_1.name())
        if (b == '\n'.code) return out.toString(Charsets.ISO_8859_1.name()).trimEnd('\r')
        out.write(b)
    }
    throw NtripException(NtripFailure.PROTOCOL, "header line too long")
}

/** HTTP/1.1 chunked transfer decoding (NTRIP v2). */
internal class ChunkedInputStream(private val input: InputStream) : InputStream() {
    private var remaining = 0
    private var done = false

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (done) return -1
        if (remaining == 0) {
            val sizeLine = readLine(input) ?: return -1.also { done = true }
            if (sizeLine.isEmpty()) return read(b, off, len) // CRLF after the previous chunk
            remaining = sizeLine.substringBefore(';').trim().toIntOrNull(16)
                ?: throw NtripException(NtripFailure.PROTOCOL, "bad chunk size '$sizeLine'")
            if (remaining == 0) { done = true; return -1 }
        }
        val n = input.read(b, off, minOf(len, remaining))
        if (n < 0) { done = true; return -1 }
        remaining -= n
        return n
    }
}
