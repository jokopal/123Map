package app.map123.core.geo

import org.junit.After
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeoidGridTest {
    private val dir = Files.createTempDirectory("geoid").toFile()

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    private fun file(name: String, bytes: ByteArray) = File(dir, name).apply { writeBytes(bytes) }

    /** Values row by row from the south-west, as in the format. */
    private fun gtx(lat0: Double, lon0: Double, dLat: Double, dLon: Double, rows: Int, cols: Int, values: List<Float>): ByteArray =
        ByteArrayOutputStream().also { b ->
            DataOutputStream(b).apply {
                for (d in listOf(lat0, lon0, dLat, dLon)) writeDouble(d)
                writeInt(rows); writeInt(cols)
                values.forEach { writeFloat(it) }
            }
        }.toByteArray()

    /** Rows from the north, starting at 0°E. */
    private fun pgm(
        width: Int, height: Int, values: List<Int>, offset: String? = "-100", scale: String? = "0.01", origin: String? = "90N 0E",
        max: String = "65535", magic: String = "P5",
    ): ByteArray {
        val header = buildString {
            append("$magic\n# Description Uji\n")
            offset?.let { append("# Offset $it\n") }
            scale?.let { append("# Scale $it\n") }
            origin?.let { append("# Origin $it\n") }
            append("$width  $height\n$max\n")
        }
        return header.toByteArray() + values.flatMap { listOf((it shr 8).toByte(), it.toByte()) }.toByteArray()
    }

    private fun near(expected: Double, actual: Double?, tolerance: Double = 1e-9) {
        assertNotNull(actual)
        assertTrue(abs(expected - actual) <= tolerance, "$expected != $actual")
    }

    // ---- the bundled grid ----

    /** Test points of NGA's INTPT.F for this grid. NGA interpolates with splines, we bilinearly (0.04 m RMS, worse in steep places). */
    @Test fun egm96MatchesPublishedCheckValues() = GeoidGrid.egm96().use { g ->
        assertTrue("EGM96" in g.name, g.name)
        near(-31.628, g.undulation(38.6281550, 269.7791550), 0.1)
        near(-2.969, g.undulation(-14.6212170, 305.0211140), 0.1)
        near(-43.575, g.undulation(46.8743190, 102.4487290), 0.1)
        near(15.871, g.undulation(-23.6174460, 133.8747120), 0.1)
        near(50.066, g.undulation(38.6254730, 359.9995000), 0.1)
        near(17.329, g.undulation(-0.4667440, 0.0023000), 0.1)
        near(13.606, g.undulation(90.0, 0.0), 0.005)
        near(-29.534, g.undulation(-90.0, 0.0), 0.005)
    }

    /** Written by PROJ's vgridshift from the original grid (scripts/make-egm96.sh); ours is rounded to 3 mm. */
    private val reference = javaClass.getResource("/geoid/egm96_bilinear.csv")!!.readText().lines().drop(1).filter { it.isNotBlank() }
        .map { l -> l.split(',').map { it.toDouble() } }

    @Test fun egm96MatchesProjEverywhere() = GeoidGrid.egm96().use { g ->
        assertTrue(reference.size > 300)
        for ((lat, lon, n) in reference) near(n, g.undulation(lat, lon), 0.0016)
    }

    @Test fun regionalGtxWrittenByGdalMatchesProj() {
        val f = file("jabar.gtx", javaClass.getResource("/geoid/jabar.gtx")!!.readBytes())
        GeoidGrid.read(f).use { g ->
            assertEquals("jabar", g.name)
            var inside = 0
            for ((lat, lon, n) in reference) {
                if (lat in -8.0..-5.25 && lon in 106.0..109.0) { near(n, g.undulation(lat, lon), 2e-6); inside++ } else assertNull(g.undulation(lat, lon))
            }
            assertTrue(inside > 40)
        }
    }

    // ---- interpolation ----

    @Test fun gtxIsBilinearAndBounded() {
        val f = file("a.gtx", gtx(-8.0, 106.0, 0.5, 1.0, 2, 3, listOf(0f, 10f, 20f, 100f, 110f, 120f)))
        GeoidGrid.read(f).use { g ->
            near(0.0, g.undulation(-8.0, 106.0))
            near(120.0, g.undulation(-7.5, 108.0)) // the far corner is inside
            near(55.0, g.undulation(-7.75, 106.5))
            near(55.0, g.undulation(-7.75, 106.5 - 360))
            near(55.0, g.undulation(-7.75, 106.5 + 360))
            for ((lat, lon) in listOf(-8.01 to 107.0, -7.49 to 107.0, -7.75 to 105.99, -7.75 to 108.01, -7.75 to -73.0)) assertNull(g.undulation(lat, lon))
            assertNull(g.undulation(Double.NaN, 107.0))
            assertNull(g.undulation(-7.75, Double.POSITIVE_INFINITY))
            assertNull(g.undulation(91.0, 107.0))
        }
    }

    @Test fun gtxNodataIsNullOnlyWhereItCounts() {
        val f = file("a.gtx", gtx(0.0, 0.0, 1.0, 1.0, 2, 3, listOf(1f, 2f, -88.8888f, 1f, 2f, Float.NaN)))
        GeoidGrid.read(f).use { g ->
            near(1.5, g.undulation(0.5, 0.5))
            near(2.0, g.undulation(0.5, 1.0)) // exactly on the last good column
            assertNull(g.undulation(0.5, 1.5))
            assertNull(g.undulation(1.0, 2.0))
        }
    }

    @Test fun globalGtxWrapsLongitude() {
        val f = file("w.gtx", gtx(-90.0, -180.0, 90.0, 90.0, 3, 4, List(3) { listOf(0f, 10f, 20f, 30f) }.flatten()))
        GeoidGrid.read(f).use { g ->
            near(15.0, g.undulation(0.0, 135.0)) // between 30 at 90°E and 0 at 180°
            near(0.0, g.undulation(0.0, 180.0))
            near(0.0, g.undulation(0.0, -180.0))
            near(0.0, g.undulation(0.0, 540.0))
            near(15.0, g.undulation(90.0, -45.0))
        }
        // The same with the first meridian repeated at the end.
        val closed = file("c.gtx", gtx(-90.0, -180.0, 90.0, 90.0, 3, 5, List(3) { listOf(0f, 10f, 20f, 30f, 0f) }.flatten()))
        GeoidGrid.read(closed).use { g ->
            near(15.0, g.undulation(0.0, 135.0))
            near(0.0, g.undulation(0.0, 180.0))
        }
    }

    @Test fun pgmRowsRunSouthFromThePoleAndWrap() {
        val f = file("p.pgm", pgm(4, 3, listOf(20000, 20000, 20000, 20000, 10000, 10100, 10200, 10300, 0, 0, 0, 0)))
        GeoidGrid.read(f).use { g ->
            assertEquals("Uji", g.name)
            near(100.0, g.undulation(90.0, 17.0))
            near(-100.0, g.undulation(-90.0, 17.0))
            near(0.0, g.undulation(0.0, 0.0))
            near(0.5, g.undulation(0.0, 45.0))
            near(1.5, g.undulation(0.0, -45.0)) // between 3 at 270°E and 0 at 0°
            near(1.5, g.undulation(0.0, 315.0))
            near(50.0, g.undulation(45.0, 0.0))
        }
    }

    // ---- broken files ----

    private fun refused(name: String, bytes: ByteArray) {
        assertFailsWith<IOException>(name) { GeoidGrid.read(file(name, bytes)).close() }
    }

    @Test fun brokenGtxIsRefused() {
        val good = gtx(0.0, 0.0, 1.0, 1.0, 2, 2, List(4) { 1f })
        GeoidGrid.read(file("good.gtx", good)).close()
        refused("empty.gtx", ByteArray(0))
        refused("short.gtx", good.copyOf(39))
        refused("truncated.gtx", good.copyOf(good.size - 1))
        refused("longer.gtx", good + 0)
        refused("huge.gtx", gtx(0.0, 0.0, 1e-7, 1e-7, Int.MAX_VALUE, Int.MAX_VALUE, List(4) { 1f }))
        refused("negative.gtx", gtx(0.0, 0.0, 1.0, 1.0, -2, -2, List(4) { 1f }))
        refused("one.gtx", gtx(0.0, 0.0, 1.0, 1.0, 1, 4, List(4) { 1f }))
        refused("step.gtx", gtx(0.0, 0.0, 0.0, 1.0, 2, 2, List(4) { 1f }))
        refused("nan.gtx", gtx(Double.NaN, 0.0, 1.0, 1.0, 2, 2, List(4) { 1f }))
        refused("pole.gtx", gtx(89.5, 0.0, 1.0, 1.0, 2, 2, List(4) { 1f }))
        refused("wide.gtx", gtx(0.0, 0.0, 1.0, 180.0, 2, 4, List(8) { 1f }))
        refused("text.gtx", "bukan grid geoid, hanya teks yang cukup panjang untuk header".toByteArray())
        assertFailsWith<IOException> { GeoidGrid.read(File(dir, "missing.gtx")) }
        assertFailsWith<IOException> { GeoidGrid.read(dir) }
    }

    @Test fun brokenPgmIsRefused() {
        val v = List(12) { 1 }
        val good = pgm(4, 3, v)
        GeoidGrid.read(file("good.pgm", good)).close()
        refused("truncated.pgm", good.copyOf(good.size - 2))
        refused("longer.pgm", good + byteArrayOf(0, 0))
        refused("huge.pgm", pgm(Int.MAX_VALUE - 1, Int.MAX_VALUE, v))
        refused("overflow.pgm", pgm(4, 3, v).decodeToString().replace("4  3", "99999999999999999999  3").toByteArray())
        refused("nooffset.pgm", pgm(4, 3, v, offset = null))
        refused("noscale.pgm", pgm(4, 3, v, scale = null))
        refused("zeroscale.pgm", pgm(4, 3, v, scale = "0"))
        refused("nanscale.pgm", pgm(4, 3, v, scale = "NaN"))
        refused("noorigin.pgm", pgm(4, 3, v, origin = null))
        refused("origin.pgm", pgm(4, 3, v, origin = "90S 0E"))
        refused("8bit.pgm", pgm(4, 3, v, max = "255"))
        refused("ascii.pgm", pgm(4, 3, v, magic = "P2"))
        refused("even.pgm", pgm(4, 4, List(16) { 1 }))
        refused("odd.pgm", pgm(3, 3, List(9) { 1 }))
        refused("endless.pgm", "P5\n#".toByteArray() + ByteArray(200_000) { 'x'.code.toByte() })
        refused("nothing.pgm", "P5".toByteArray())
    }

    // ---- size ----

    /** The size of EGM2008 1' (467 MB), sparse on disk: only blocks that are asked for are read and few are kept. */
    @Test fun hugeGridIsReadInPieces() {
        val f = File(dir, "egm2008-1.pgm")
        val header = pgm(21600, 10801, emptyList())
        f.writeBytes(header)
        RandomAccessFile(f, "rw").use {
            it.setLength(header.size + 2L * 21600 * 10801)
            it.seek(header.size + 2L * (21600L * 10800 + 21599)) // last value
            it.writeShort(20000)
        }
        GeoidGrid.read(f).use { g ->
            near(100.0, g.undulation(-90.0, -1.0 / 60), 1e-6)
            for (i in 0 until 5000) near(-100.0, g.undulation(i * 0.0171 - 85, i * 0.07 - 180), 1e-6)
            assertTrue(g.cachedBytes <= 1_000_000, "${g.cachedBytes}")
        }
    }

    @Test fun lookupAfterTheFileIsGoneIsNullNotACrash() {
        val f = file("a.gtx", gtx(0.0, 0.0, 1.0, 1.0, 2, 2, List(4) { 1f }))
        val g = GeoidGrid.read(f)
        g.close()
        assertNull(g.undulation(0.5, 0.5))
    }

    @Test fun lookupsFromManyThreads() {
        val f = file("e.gtx", javaClass.getResource("/geoid/jabar.gtx")!!.readBytes())
        GeoidGrid.read(f).use { g ->
            val inside = reference.filter { (lat, lon) -> lat in -8.0..-5.25 && lon in 106.0..109.0 }
            val bad = java.util.concurrent.atomic.AtomicInteger()
            List(8) { Thread { repeat(200) { for ((la, lo, n) in inside) if (abs(g.undulation(la, lo)!! - n) > 2e-6) bad.incrementAndGet() } } }
                .onEach { it.start() }.forEach { it.join() }
            assertEquals(0, bad.get())
        }
    }
}
