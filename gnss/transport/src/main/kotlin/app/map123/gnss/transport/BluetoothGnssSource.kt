package app.map123.gnss.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import java.io.IOException
import java.util.UUID

/** Receives RTK corrections (RTCM bytes) and forwards them to the receiver. */
interface CorrectionSink {
    fun sendCorrections(bytes: ByteArray)
}

/** A paired Bluetooth device the user can pick as a receiver. */
data class PairedDevice(val name: String, val address: String)

private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

/** External receiver over Bluetooth Classic SPP. */
class BluetoothGnssSource(private val context: Context, private val address: String) : StreamGnssSource() {

    @SuppressLint("MissingPermission") // built only after BLUETOOTH_CONNECT is granted; SecurityException is retried
    override fun open(): ReceiverLink {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw IOException("no Bluetooth adapter")
        val socket = adapter.getRemoteDevice(address).createRfcommSocketToServiceRecord(SPP_UUID)
        runCatching { adapter.cancelDiscovery() } // discovery slows down RFCOMM connects
        try {
            socket.connect()
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw e
        }
        return ReceiverLink(socket.inputStream, socket.outputStream, socket)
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
