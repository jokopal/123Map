package app.map123.gnss.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbReceiverTest {
    @Test fun keyRoundTrip() {
        val r = UsbReceiver("u-blox GNSS receiver", 0x1546, 0x01A9)
        assertEquals("1546:01a9", r.key)
        assertEquals(r, UsbReceiver.fromKey(r.key, r.label))
        assertEquals("1546:01a9", UsbReceiver.fromKey("1546:01a9")!!.label)
    }

    @Test fun badKeys() {
        assertNull(UsbReceiver.fromKey(""))
        assertNull(UsbReceiver.fromKey("1546"))
        assertNull(UsbReceiver.fromKey("zz:01"))
        assertNull(UsbReceiver.fromKey("1:2:3"))
    }

    @Test fun baudRates() {
        assertTrue(USB_DEFAULT_BAUD in USB_BAUD_RATES)
        assertEquals(USB_BAUD_RATES.sorted(), USB_BAUD_RATES)
    }
}
