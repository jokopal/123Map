package app.map123.gnss.transport

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RawLogTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun keepsBytesExactlyAndCountsThem() {
        val log = RawLog()
        val file = tmp.root.resolve("raw/a.log")
        log.start(file)
        val ubx = byteArrayOf(0xB5.toByte(), 0x62, 0x02, 0x15, 0, 0)
        log.write(ubx, ubx.size)
        log.write("\$GNGGA,1*00\r\n".toByteArray() + ByteArray(10), 13) // only the first n bytes
        assertTrue(log.state.value.recording)
        assertEquals(file, log.stop())
        assertArrayEquals(ubx + "\$GNGGA,1*00\r\n".toByteArray(), file.readBytes())
        assertEquals(19L, log.state.value.bytes)
        assertFalse(log.state.value.recording)
    }

    @Test fun writesWhileStoppedAreDropped() {
        val log = RawLog()
        log.write(byteArrayOf(1, 2), 2)
        assertNull(log.stop())
        val first = tmp.root.resolve("1.log")
        log.start(first)
        log.write(byteArrayOf(1), 1)
        val second = tmp.root.resolve("2.log")
        log.start(second) // a new recording closes the old one
        log.write(byteArrayOf(2, 3), 2)
        log.stop()
        log.write(byteArrayOf(4), 1)
        assertArrayEquals(byteArrayOf(1), first.readBytes())
        assertArrayEquals(byteArrayOf(2, 3), second.readBytes())
    }
}
