package app.map123.gnss.transport

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.util.concurrent.atomic.AtomicReference

/** NMEA arrives at least once per second; a silent port means the receiver is gone. */
private const val UDP_READ_TIMEOUT_MS = 15_000

/** The usual NMEA-over-UDP port (IEC 61162-450 / OpenCPN). */
const val UDP_DEFAULT_PORT = 10110

/**
 * External receiver that sends NMEA as UDP datagrams to this phone (G-01): Wi-Fi receivers and ESP32 bridges that
 * broadcast or unicast to [port]. Corrections go back to whoever sent the last datagram.
 */
class UdpGnssSource(private val port: Int) : StreamGnssSource() {
    init {
        require(port in 1..65535) { "port out of range" }
    }

    override fun open(): ReceiverLink {
        val socket = DatagramSocket(null)
        try {
            socket.reuseAddress = true
            socket.broadcast = true
            socket.soTimeout = UDP_READ_TIMEOUT_MS
            socket.bind(InetSocketAddress(port))
        } catch (e: IOException) {
            socket.close()
            throw e
        }
        val sender = AtomicReference<SocketAddress?>(null)
        val input = object : InputStream() {
            private val packet = DatagramPacket(ByteArray(MAX_DATAGRAM), MAX_DATAGRAM)
            private var pos = 0
            private var end = 0

            override fun read(): Int {
                val one = ByteArray(1)
                return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                while (pos >= end) {
                    packet.length = MAX_DATAGRAM
                    socket.receive(packet) // SocketTimeoutException is an IOException: the source reconnects
                    sender.set(packet.socketAddress)
                    pos = 0
                    end = packet.length
                }
                val n = minOf(len, end - pos)
                System.arraycopy(packet.data, pos, b, off, n)
                pos += n
                return n
            }
        }
        val output = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                val to = sender.get() ?: return // nobody to answer yet
                var o = off
                while (o < off + len) {
                    val n = minOf(MAX_DATAGRAM, off + len - o)
                    socket.send(DatagramPacket(b, o, n, to))
                    o += n
                }
            }
        }
        return ReceiverLink(input, output, socket)
    }

    private companion object {
        const val MAX_DATAGRAM = 1472 // one Ethernet frame without fragmentation
    }
}

/** Prefix of the stored Wi-Fi receiver address when it sends UDP to this phone: "udp:10110". */
const val UDP_PREFIX = "udp:"

/** "udp:port" → port; null for a TCP "host:port" or an invalid port. */
fun parseUdpPort(text: String): Int? =
    text.trim().takeIf { it.startsWith(UDP_PREFIX, ignoreCase = true) }?.substring(UDP_PREFIX.length)?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 }
