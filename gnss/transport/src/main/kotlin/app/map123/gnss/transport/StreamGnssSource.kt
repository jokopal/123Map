package app.map123.gnss.transport

import app.map123.gnss.nmea.NmeaAggregator
import app.map123.gnss.nmea.NmeaLineSplitter
import app.map123.gnss.nmea.PositionState
import app.map123.gnss.ntrip.NtripClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** An open byte link to a receiver. */
class ReceiverLink(val input: InputStream, val output: OutputStream, private val closer: Closeable) : Closeable {
    override fun close() = closer.close()
}

/**
 * External receiver over any byte stream (Bluetooth, TCP, USB): reads NMEA, writes RTCM corrections back.
 * Reconnects with backoff when the link drops, emitting an empty state meanwhile.
 */
abstract class StreamGnssSource : GnssSource, CorrectionSink {
    override val isExternalReceiver = true

    @Volatile private var output: OutputStream? = null
    private val writeLock = Any()

    /** Receives every byte read from the receiver, untouched (G-08). */
    @Volatile var rawLog: RawLog? = null

    /** Opens the link, blocking; throws IOException (or SecurityException) on failure. */
    protected abstract fun open(): ReceiverLink

    /** Longest wait between reconnects: receivers usually come back fast. */
    protected open val maxBackoffAttempt = 3

    override val states: Flow<PositionState> = channelFlow {
        val link = open()
        output = link.output
        launch {
            val aggregator = NmeaAggregator()
            val splitter = NmeaLineSplitter()
            val buf = ByteArray(1024)
            try {
                while (true) {
                    val n = link.input.read(buf)
                    if (n < 0) { channel.close(IOException("receiver disconnected")); break }
                    rawLog?.write(buf, n)
                    val lines = splitter.feed(buf, n)
                    if (lines.isNotEmpty()) {
                        lines.forEach(aggregator::feed)
                        send(aggregator.state)
                    }
                }
            } catch (e: IOException) {
                if (isActive) channel.close(e)
            }
        }
        awaitClose {
            output = null
            runCatching { link.close() }
        }
    }.retryWhen { _, attempt ->
        // Any failure (I/O, revoked permission, bad address) means "no receiver right now": keep trying, never crash.
        output = null
        emit(PositionState())
        delay(NtripClient.backoffSeconds(attempt.toInt().coerceAtMost(maxBackoffAttempt)) * 1000L)
        true
    }.flowOn(Dispatchers.IO)

    override fun sendCorrections(bytes: ByteArray) {
        synchronized(writeLock) {
            runCatching { output?.write(bytes) } // a broken link is noticed and retried by the read side
        }
    }
}
