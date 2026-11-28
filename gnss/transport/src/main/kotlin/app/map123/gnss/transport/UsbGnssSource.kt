package app.map123.gnss.transport

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A USB serial receiver, identified by vendor/product ID because the device path changes on every replug. */
data class UsbReceiver(val label: String, val vendorId: Int, val productId: Int) {
    val key: String get() = "%04x:%04x".format(vendorId, productId)

    companion object {
        fun fromKey(key: String, label: String? = null): UsbReceiver? {
            val parts = key.split(':')
            if (parts.size != 2) return null
            val v = parts[0].toIntOrNull(16) ?: return null
            val p = parts[1].toIntOrNull(16) ?: return null
            return UsbReceiver(label ?: key, v, p)
        }
    }
}

val USB_BAUD_RATES = listOf(9600, 19200, 38400, 57600, 115200, 230400, 460800)
const val USB_DEFAULT_BAUD = 115200

private const val READ_TIMEOUT_MS = 2_000
private const val WRITE_TIMEOUT_MS = 1_000

/** External receiver over USB-OTG serial (CP210x, FTDI, CH34x, PL2303, CDC-ACM such as u-blox). */
class UsbGnssSource(private val context: Context, private val receiver: UsbReceiver, private val baud: Int) : StreamGnssSource() {

    override fun open(): ReceiverLink {
        val manager = context.getSystemService(UsbManager::class.java) ?: throw IOException("no USB host support")
        val device = findDevice(manager, receiver) ?: throw IOException("receiver not plugged in")
        if (!manager.hasPermission(device)) throw SecurityException("no USB permission")
        val driver = UsbSerialProber.getDefaultProber().probeDevice(device) ?: throw IOException("unsupported USB device")
        val connection = manager.openDevice(device) ?: throw IOException("cannot open USB device")
        val port = driver.ports.first()
        try {
            port.open(connection)
            port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            // Some CDC receivers only stream once the host asserts DTR/RTS.
            runCatching { port.dtr = true; port.rts = true }
        } catch (e: IOException) {
            runCatching { port.close() }
            throw e
        }
        return ReceiverLink(PortInputStream(port), PortOutputStream(port), Closeable { runCatching { port.close() } })
    }

    private class PortInputStream(private val port: UsbSerialPort) : InputStream() {
        override fun read(): Int {
            val b = ByteArray(1)
            return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xFF
        }

        /** Returns 0 on a read timeout (receiver silent this instant); throws when unplugged. */
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!port.isOpen) throw IOException("port closed")
            val buf = if (off == 0) b else ByteArray(len)
            val n = port.read(buf, READ_TIMEOUT_MS)
            if (off != 0 && n > 0) System.arraycopy(buf, 0, b, off, n)
            return n
        }
    }

    private class PortOutputStream(private val port: UsbSerialPort) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()))
        override fun write(b: ByteArray, off: Int, len: Int) {
            port.write(if (off == 0 && len == b.size) b else b.copyOfRange(off, off + len), WRITE_TIMEOUT_MS)
        }
    }

    companion object {
        fun findDevice(manager: UsbManager, r: UsbReceiver): UsbDevice? =
            manager.deviceList.values.firstOrNull { it.vendorId == r.vendorId && it.productId == r.productId }

        /** Plugged-in devices the serial prober can drive. */
        fun pluggedReceivers(context: Context): List<UsbReceiver> {
            val manager = context.getSystemService(UsbManager::class.java) ?: return emptyList()
            return UsbSerialProber.getDefaultProber().findAllDrivers(manager).map { d -> d.device.toReceiver(d.javaClass.simpleName) }
        }

        fun UsbDevice.toReceiver(driverName: String? = null): UsbReceiver {
            val name = listOfNotNull(manufacturerNameOrNull(), productNameOrNull()).joinToString(" ").ifBlank { driverName ?: deviceName }
            return UsbReceiver(name, vendorId, productId)
        }

        private fun UsbDevice.manufacturerNameOrNull() = runCatching { manufacturerName }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        private fun UsbDevice.productNameOrNull() = runCatching { productName }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }
}
