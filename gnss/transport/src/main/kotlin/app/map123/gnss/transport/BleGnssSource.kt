package app.map123.gnss.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Nordic UART Service: what BLE GNSS receivers and bridges (SparkFun RTK, ESP32 BLE bridges) expose for NMEA/RTCM. */
internal val NUS_SERVICE: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
private val NUS_RX: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E") // phone → receiver
private val NUS_TX: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E") // receiver → phone
private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

private const val BLE_CONNECT_TIMEOUT_S = 20L
private const val BLE_READ_TIMEOUT_MS = 15_000L

/** Prefix of [PairedDevice.address] for a Bluetooth LE receiver; classic SPP addresses have none. */
const val BLE_PREFIX = "ble:"

/**
 * External receiver over Bluetooth LE (G-01), Nordic UART Service: NMEA comes as notifications of the TX
 * characteristic, RTCM corrections are written to RX in MTU-sized pieces.
 */
class BleGnssSource(private val context: Context, private val address: String) : StreamGnssSource() {

    @SuppressLint("MissingPermission") // built only after BLUETOOTH_CONNECT is granted; SecurityException is retried
    override fun open(): ReceiverLink {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: throw IOException("no Bluetooth adapter")
        val incoming = ChunkInputStream(BLE_READ_TIMEOUT_MS)
        val ready = CountDownLatch(1)
        var rx: BluetoothGattCharacteristic? = null
        var mtu = 23
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> if (!g.requestMtu(247)) g.discoverServices()
                    BluetoothProfile.STATE_DISCONNECTED -> incoming.end()
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, value: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) mtu = value
                g.discoverServices()
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val service = g.getService(NUS_SERVICE) ?: return incoming.end()
                val tx = service.getCharacteristic(NUS_TX) ?: return incoming.end()
                rx = service.getCharacteristic(NUS_RX)
                g.setCharacteristicNotification(tx, true)
                val cccd = tx.getDescriptor(CCCD) ?: return ready.countDown()
                val enable = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(cccd, enable)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = enable
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(cccd)
                }
            }

            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = ready.countDown()

            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                if (c.uuid == NUS_TX) incoming.offer(value)
            }

            @Deprecated("Android 12 and older")
            @Suppress("DEPRECATION")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                if (c.uuid == NUS_TX) c.value?.let { incoming.offer(it.copyOf()) }
            }
        }
        val gatt = adapter.getRemoteDevice(address.removePrefix(BLE_PREFIX))
            .connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) ?: throw IOException("GATT refused")
        val close = Closeable {
            incoming.end()
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
        if (!ready.await(BLE_CONNECT_TIMEOUT_S, TimeUnit.SECONDS) || incoming.ended) {
            close.close()
            throw IOException("no Nordic UART service")
        }
        val output = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                val c = rx ?: return
                val piece = (mtu - 3).coerceAtLeast(20)
                var o = off
                while (o < off + len) {
                    val chunk = b.copyOfRange(o, minOf(o + piece, off + len))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeCharacteristic(c, chunk, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
                    } else {
                        @Suppress("DEPRECATION")
                        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                        @Suppress("DEPRECATION")
                        c.value = chunk
                        @Suppress("DEPRECATION")
                        gatt.writeCharacteristic(c)
                    }
                    o += chunk.size
                    Thread.sleep(WRITE_GAP_MS) // without responses, the stack drops writes sent back to back
                }
            }
        }
        return ReceiverLink(incoming, output, close)
    }

    companion object {
        private const val WRITE_GAP_MS = 8L

        /** Named Bluetooth LE devices nearby, as they are found; collect for a few seconds while the picker is open. */
        @SuppressLint("MissingPermission") // the picker asks for BLUETOOTH_SCAN (or location before Android 12) first
        fun scan(context: Context): Flow<PairedDevice> = callbackFlow {
            val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
            if (scanner == null) {
                close()
                return@callbackFlow
            }
            val cb = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    val name = runCatching { result.scanRecord?.deviceName ?: result.device.name }.getOrNull() ?: return
                    trySend(PairedDevice(name, BLE_PREFIX + result.device.address))
                }

                override fun onScanFailed(errorCode: Int) {
                    close()
                }
            }
            try {
                scanner.startScan(cb)
            } catch (e: SecurityException) {
                close(e)
            }
            awaitClose { runCatching { scanner.stopScan(cb) } }
        }
    }
}

/** Bytes that arrive in pieces from callbacks, read as a stream; a silent [timeoutMs] is a dead link. */
internal class ChunkInputStream(private val timeoutMs: Long) : InputStream() {
    private val queue = LinkedBlockingQueue<ByteArray>()
    private var current = ByteArray(0)
    private var pos = 0

    @Volatile var ended = false
        private set

    fun offer(bytes: ByteArray) {
        if (!ended && bytes.isNotEmpty()) queue.offer(bytes)
    }

    fun end() {
        ended = true
        queue.offer(ByteArray(0))
    }

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        while (pos >= current.size) {
            val next = queue.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: throw IOException("receiver silent")
            if (next.isEmpty()) return -1
            current = next
            pos = 0
        }
        val n = minOf(len, current.size - pos)
        System.arraycopy(current, pos, b, off, n)
        pos += n
        return n
    }
}
