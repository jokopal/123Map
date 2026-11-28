package app.map123.gnss.transport

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

private const val CONNECT_TIMEOUT_MS = 8_000
/** NMEA arrives at least once per second; a silent link is dead. */
private const val READ_TIMEOUT_MS = 15_000

/** External receiver serving NMEA over TCP (Wi-Fi receivers, ESP32 bridges, NMEA-over-network apps). */
class TcpGnssSource(private val host: String, private val port: Int) : StreamGnssSource() {
    init {
        require(host.isNotBlank()) { "host must not be blank" }
        require(port in 1..65535) { "port out of range" }
    }

    override fun open(): ReceiverLink {
        val socket = Socket()
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = READ_TIMEOUT_MS
            socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw e
        }
        return ReceiverLink(socket.getInputStream(), socket.getOutputStream(), socket)
    }
}

/** "host:port" → pair; null when invalid. */
fun parseHostPort(text: String): Pair<String, Int>? {
    val t = text.trim()
    val i = t.lastIndexOf(':')
    if (i <= 0 || i == t.lastIndex) return null
    val host = t.substring(0, i).trim().removePrefix("[").removeSuffix("]")
    val port = t.substring(i + 1).trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    return if (host.isBlank() || host.any { it.isWhitespace() }) null else host to port
}
