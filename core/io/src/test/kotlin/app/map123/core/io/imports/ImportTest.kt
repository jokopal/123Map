package app.map123.core.io.imports

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

/** Shared helpers of the reader tests. */
@RunWith(RobolectricTestRunner::class)
abstract class ImportTest {
    protected lateinit var dir: File

    @Before fun createDir() {
        dir = Files.createTempDirectory("import").toFile()
    }

    @After fun deleteDir() {
        dir.deleteRecursively()
    }

    internal fun fixture(name: String, asName: String = name.substringAfterLast('/')) = Fixtures.copy(name, dir, asName)

    internal fun file(name: String, text: String) = File(dir, name).apply { writeText(text) }

    internal fun file(name: String, bytes: ByteArray) = File(dir, name).apply { writeBytes(bytes) }

    internal fun read(f: File, options: ImportOptions = ImportOptions()) = Importer.read(f, f.name, options)

    internal fun readFixture(name: String, options: ImportOptions = ImportOptions()) = read(fixture(name), options)

    internal fun error(f: File, options: ImportOptions = ImportOptions()): ImportException =
        assertThrows(ImportException::class.java) { read(f, options) }

    internal fun ImportResult.warned(kind: ImportWarningKind): Int = warnings.filter { it.kind == kind }.sumOf { it.count }

    internal fun ImportResult.layer(name: String) = layers.single { it.name == name }

    internal fun assertPoint(lat: Double, lon: Double, p: ImportedPoint, eps: Double = 1e-9) {
        assertEquals(lat, p.lat, eps)
        assertEquals(lon, p.lon, eps)
    }

    /**
     * Every prefix and many single-byte corruptions of a valid file must either import or give an ImportException:
     * never another exception. Returns the errors the truncated files gave.
     */
    internal fun fuzz(bytes: ByteArray, name: String, steps: Int = 60): List<ImportError?> {
        val results = ArrayList<ImportError?>()
        fun attempt(b: ByteArray, what: String): ImportError? {
            val f = file(name, b)
            return try {
                read(f)
                null
            } catch (e: ImportException) {
                assertTrue("$what: ${e.error}", e.error != ImportError.TOO_LARGE)
                e.error
            } catch (t: Throwable) {
                throw AssertionError("$what gave $t", t)
            }
        }
        for (i in 0 until steps) {
            val cut = (bytes.size.toLong() * i / steps).toInt()
            results += attempt(bytes.copyOf(cut), "cut at $cut")
        }
        val random = java.util.Random(7)
        repeat(steps * 3) {
            val b = bytes.copyOf()
            repeat(1 + random.nextInt(4)) { b[random.nextInt(b.size)] = random.nextInt(256).toByte() }
            try {
                attempt(b, "random change $it")
            } catch (e: AssertionError) {
                // A flipped length field may claim a size over the limits; anything but an ImportException is a bug.
                if (e.cause != null) throw e
            }
        }
        return results
    }
}
