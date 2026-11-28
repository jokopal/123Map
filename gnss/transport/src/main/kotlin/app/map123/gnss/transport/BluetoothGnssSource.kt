package app.map123.gnss.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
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
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

/** Receives RTK corrections (RTCM bytes) and forwards them to the receiver. */
interface CorrectionSink {
    fun sendCorrections(bytes: ByteArray)
}

/** A paired Bluetooth device the user can pick as a receiver. */
data class PairedDevice(val name: String, val address: String)

private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

/**
 * External receiver over Bluetooth Classic SPP: reads NMEA, writes RTCM corrections back.
 * Reconnects with backoff when the link drops, emitting an empty state meanwhile.
 */
class BluetoothGnssSource(private val context: Context, private val address: String) : GnssSource, CorrectionSink {
    override val isExternalReceiver = true

    @Volatile private var output: OutputStream? = null
    private val writeLock = Any()

    @SuppressLint("MissingPermission") // built only after BLUETOOTH_CONNECT is granted; SecurityException is retried
    override val states: Flow<PositionState> = channelFlow {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw IOException("no Bluetooth adapter")
        val socket: BluetoothSocket = adapter.getRemoteDevice(address).createRfcommSocketToServiceRecord(SPP_UUID)
        runCatching { adapter.cancelDiscovery() } // discovery slows down RFCOMM connects
        try {
            socket.connect()
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw e
        }
        output = socket.outputStream
        launch {
            val aggregator = NmeaAggregator()
            val splitter = NmeaLineSplitter()
            val buf = ByteArray(1024)
            val input = socket.inputStream
            try {
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) { channel.close(IOException("receiver disconnected")); break }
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
            runCatching { socket.close() }
        }
    }.retryWhen { _, attempt ->
        output = null
        emit(PositionState())
        delay(NtripClient.backoffSeconds(attempt.toInt().coerceAtMost(3)) * 1000L) // receivers come back fast: cap at 16 s
        true
    }.flowOn(Dispatchers.IO)

    override fun sendCorrections(bytes: ByteArray) {
        synchronized(writeLock) {
            runCatching { output?.write(bytes) } // a broken link is noticed and retried by the read side
        }
    }

    companion object {
        @SuppressLint("MissingPermission")
        fun pairedDevices(context: Context): List<PairedDevice> = try {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
                .map { PairedDevice(it.name ?: it.address, it.address) }
                .sortedBy { it.name.lowercase() }
        } catch (_: SecurityException) {
            emptyList()
        }
    }
}
