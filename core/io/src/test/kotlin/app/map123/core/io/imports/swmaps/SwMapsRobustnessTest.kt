package app.map123.core.io.imports.swmaps

import android.database.sqlite.SQLiteDatabase
import app.map123.core.io.imports.ImportError
import app.map123.core.io.imports.ImportException
import app.map123.core.io.imports.ImportWarningKind
import app.map123.core.io.imports.ImportedGeometry
import app.map123.core.io.imports.swmaps.SwMapsFiles.feature2
import app.map123.core.io.imports.swmaps.SwMapsFiles.field2
import app.map123.core.io.imports.swmaps.SwMapsFiles.layer2
import app.map123.core.io.imports.swmaps.SwMapsFiles.point
import app.map123.core.io.imports.swmaps.SwMapsFiles.row
import app.map123.core.io.imports.swmaps.SwMapsFiles.value2
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.Random

@RunWith(RobolectricTestRunner::class)
class SwMapsRobustnessTest {
    private lateinit var root: File

    @Before fun setUp() { root = Files.createTempDirectory("swr").toFile() }

    @After fun tearDown() {
        root.deleteRecursively()
        val left = File(System.getProperty("java.io.tmpdir")!!).listFiles { f -> f.name.startsWith("swmaps") && ".db" in f.name }.orEmpty()
        assertEquals("temporary copies left behind", emptyList<File>(), left.toList())
    }

    private var n = 0

    private fun db(version: Int = 115, schema: List<String> = SwMapsFiles.V2, fill: SQLiteDatabase.() -> Unit = {}) =
        SwMapsFiles.db(File(root, "${n++}.swmaps"), version, schema, fill)

    private fun small() = db {
        layer2("l", "L", "LINE"); field2("f", "l", "X", "TEXT")
        repeat(20) { i ->
            feature2("a$i", "l", "nama $i")
            repeat(20) { point("a$i", it, it * 0.1, i * 0.1) }
            value2("a$i", "f", "nilai $i")
        }
    }

    private fun swmz(vararg entries: Pair<String, ByteArray>) = SwMapsFiles.zip(File(root, "${n++}.swmz"), *entries)

    private fun errorOf(file: File, name: String = file.name, limits: SwLimits = SwLimits()): ImportError =
        assertThrows(ImportException::class.java) { SwMapsReader.read(file, name, limits) }.error

    /** Only a result or an ImportException may come out, and canRead never throws. */
    private fun survives(file: File) {
        SwMapsReader.canRead(file)
        try { SwMapsReader.read(file, file.name) } catch (_: ImportException) { }
    }

    @Test fun versions() {
        val layer: SQLiteDatabase.() -> Unit = { layer2("l", "L", "POINT") }
        SwMapsReader.read(db(115, fill = layer), "a.swmaps")
        // Newer than anything documented: a readable layout is imported, and the user is told.
        val newer = SwMapsReader.read(db(116, fill = layer), "a.swmaps")
        assertEquals(listOf("L"), newer.layers.map { it.name })
        assertTrue(newer.warnings.any { it.kind == ImportWarningKind.UNSUPPORTED_CONTENT && "116" in it.detail })
        assertTrue(SwMapsReader.read(db(115, fill = layer), "a.swmaps").warnings.none { "115" in it.detail })
        assertEquals(ImportError.VERSION_UNSUPPORTED, errorOf(db(100, SwMapsFiles.V1)))
        assertEquals(ImportError.VERSION_UNSUPPORTED, errorOf(db(300, listOf("CREATE TABLE other(a)"))))
        assertEquals(ImportError.UNKNOWN_FORMAT, errorOf(db(300, listOf("CREATE TABLE other(a)")), "x.sqlite"))
        assertEquals(ImportError.VERSION_UNSUPPORTED, errorOf(swmz("Projects/a.swm3" to byteArrayOf(1))))
        assertTrue("so that the user gets the version message", SwMapsReader.canRead(swmz("Projects/a.swm3" to byteArrayOf(1))))
        assertTrue(SwMapsReader.canRead(db(116, fill = layer)))
    }

    @Test fun notSwMaps() {
        assertEquals(ImportError.UNKNOWN_FORMAT, errorOf(db(1, listOf("CREATE TABLE other(a)"))))
        assertEquals(ImportError.UNKNOWN_FORMAT, errorOf(File(root, "a.swmz").apply { writeBytes(ByteArray(0)) }))
        assertEquals(ImportError.UNKNOWN_FORMAT, errorOf(File(root, "b.swmz").apply { writeText("x".repeat(500)) }))
        assertEquals(ImportError.UNKNOWN_FORMAT, errorOf(swmz("doc.kml" to byteArrayOf(1))))
        assertFalse(SwMapsReader.canRead(db(1, listOf("CREATE TABLE other(a)"))))
        val gpkg = db { layer2("l", "L", "POINT") }
        RandomAccessFile(gpkg, "rw").use { it.seek(68); it.write("GPKG".toByteArray()) }
        assertFalse(SwMapsReader.canRead(gpkg))
    }

    @Test fun damaged() {
        assertEquals(ImportError.CORRUPT, errorOf(File(root, "absent.swmz")))
        assertEquals(ImportError.CORRUPT, errorOf(swmz("Projects/a.swm2" to "not a database".toByteArray())))
        assertEquals(ImportError.CORRUPT, errorOf(swmz("Projects/a.swm2" to ByteArray(0))))
        assertEquals(ImportError.CORRUPT, errorOf(File(root, "c.swmz").apply { writeBytes(swmz("Projects/a.swm2" to ByteArray(100)).readBytes().copyOf(60)) }))
        assertEquals("content tables are missing", ImportError.CORRUPT, errorOf(db(115, SwMapsFiles.V2.filter { "points(" !in it }) { layer2("l", "L", "POINT") }))
        assertEquals("a column is missing", ImportError.CORRUPT, errorOf(db(115, SwMapsFiles.V2.filter { "points" !in it } + "CREATE TABLE points(fid TEXT, seq, lat)") { layer2("l", "L", "POINT") }))
        val z = swmz("Projects/a.swm2" to small().readBytes())
        RandomAccessFile(z, "rw").use { it.seek(6); it.write(1) }
        assertEquals(ImportError.ENCRYPTED, errorOf(z))
    }

    @Test(timeout = 120_000) fun truncatedDatabase() {
        val bytes = small().readBytes()
        for (length in (0 until bytes.size step 512) + (bytes.size - 1)) {
            val f = File(root, "t.swmaps").apply { writeBytes(bytes.copyOf(length)) }
            assertTrue("length $length", errorOf(f) in setOf(ImportError.CORRUPT, ImportError.UNKNOWN_FORMAT))
        }
    }

    @Test(timeout = 300_000) fun flippedBytes() {
        val random = Random(123)
        val bytes = small().readBytes()
        val zipped = swmz("Projects/a.swm2" to bytes).readBytes()
        for (source in listOf(bytes, zipped)) repeat(250) {
            val b = source.clone()
            repeat(1 + random.nextInt(8)) { b[random.nextInt(b.size)] = random.nextInt(256).toByte() }
            survives(File(root, "f.swmaps").apply { writeBytes(b) })
        }
        repeat(250) { // the schema and the page headers
            val b = bytes.clone()
            repeat(4) { b[16 + random.nextInt(4080)] = random.nextInt(256).toByte() }
            survives(File(root, "f.swmaps").apply { writeBytes(b) })
        }
    }

    @Test(timeout = 60_000) fun selfReferencingPages() {
        val f = db {
            layer2("l", "L", "LINE"); feature2("a", "l")
            repeat(3000) { point("a", it, 1.0, 1.0) }
        }
        val rootPage = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            d.rawQuery("SELECT rootpage FROM sqlite_master WHERE name = 'points'", null).use { it.moveToFirst(); it.getInt(0) }
        }
        val bytes = f.readBytes()
        val pageSize = ByteBuffer.wrap(bytes, 16, 2).short.toInt() and 0xFFFF
        val page = (rootPage - 1) * pageSize
        assertEquals("an interior table page", 5, bytes[page].toInt())
        val b = ByteBuffer.wrap(bytes)
        val cells = b.getShort(page + 3).toInt() and 0xFFFF
        assertTrue(cells > 2)
        for (i in 0 until cells) b.putInt(page + (b.getShort(page + 12 + 2 * i).toInt() and 0xFFFF), rootPage)
        f.writeBytes(bytes)
        assertEquals(ImportError.CORRUPT, errorOf(f))
    }

    @Test(timeout = 60_000) fun viewsAreNeverRead() {
        val endless = "CREATE VIEW points AS WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c) " +
            "SELECT x AS rowid, 'a' AS fid, x AS seq, 1 AS lat, 1 AS lon, 0 AS elv FROM c WHERE x < 0"
        assertEquals(ImportError.CORRUPT, errorOf(db(115, SwMapsFiles.V2.filter { "points" !in it } + endless) { layer2("l", "L", "POINT") }))
    }

    @Test fun limits() {
        val f = small()
        assertEquals(ImportError.TOO_LARGE, errorOf(f, limits = SwLimits(bytes = f.length() - 1)))
        assertEquals(ImportError.TOO_LARGE, errorOf(f, limits = SwLimits(features = 19)))
        assertEquals(ImportError.TOO_LARGE, errorOf(f, limits = SwLimits(vertices = 399)))
        assertEquals(ImportError.TOO_LARGE, errorOf(f, limits = SwLimits(values = 19)))
        assertEquals(ImportError.TOO_LARGE, errorOf(f, limits = SwLimits(definitions = 0)))
        SwMapsReader.read(f, "x", SwLimits(bytes = f.length(), features = 20, vertices = 400, values = 20, definitions = 1))
        val many = db { layer2("l", "L", "POINT"); feature2("a", "l"); feature2("b", "l"); row("tracks", "uuid" to "t", "name" to "T") }
        assertEquals("features and tracks count together", ImportError.TOO_LARGE, errorOf(many, limits = SwLimits(features = 2)))
    }

    @Test fun zipLimits() {
        val bomb = swmz("Projects/a.swm2" to ByteArray(3_000_000))
        assertTrue(bomb.length() < 10_000)
        assertEquals(ImportError.TOO_LARGE, errorOf(bomb, limits = SwLimits(bytes = 1_000_000)))
        val entries = swmz("Projects/a.swm2" to small().readBytes(), "Photos/1" to ByteArray(0), "Photos/2" to ByteArray(0))
        assertEquals(ImportError.TOO_LARGE, errorOf(entries, limits = SwLimits(zipEntries = 2)))
        assertFalse(SwMapsReader.canRead(entries, SwLimits(zipEntries = 2)))
        // Photos may be as large as they like: they are not unpacked.
        val photo = swmz("Projects/a.swm2" to small().readBytes(), "Photos/1" to ByteArray(3_000_000))
        SwMapsReader.read(photo, "p.swmz", SwLimits(bytes = 1_000_000))
        // Not even when they barely compress; only the database counts against the size limit.
        val noise = swmz("Projects/a.swm2" to small().readBytes(), "Photos/1" to java.util.Random(1).let { r -> ByteArray(3_000_000).also(r::nextBytes) })
        assertTrue(noise.length() > 2_900_000)
        SwMapsReader.read(noise, "p.swmz", SwLimits(bytes = 1_000_000))
        assertEquals(ImportError.TOO_LARGE, errorOf(noise, limits = SwLimits(archiveBytes = noise.length() - 1)))
    }

    @Test fun entryNamesAreNotPaths() {
        val before = root.walk().toSet()
        val z = swmz("../../Projects/../a.swm2" to small().readBytes())
        survives(z)
        assertEquals(before.map { it.name }.toSet() + z.name + "0.swmaps", root.walk().map { it.name }.toSet())
    }

    @Test fun sourceIsUntouchedEvenInWalMode() {
        val f = small()
        RandomAccessFile(f, "rw").use { it.seek(18); it.write(2); it.write(2) }
        val before = f.readBytes()
        assertTrue(SwMapsReader.canRead(f))
        assertEquals(20, SwMapsReader.read(f, "x.swmaps").layers.single().features.size)
        assertArrayEquals(before, f.readBytes())
        assertEquals(listOf(f.name), root.list()!!.toList())
    }

    @Test fun manyRowsStayCompleteAndInOrder() {
        val f = db {
            layer2("l", "L", "LINE"); feature2("a", "l")
            repeat(5001) { point("a", 5000 - it, (5000 - it) / 100.0, 1.0) }
        }
        val line = (SwMapsReader.read(f, "x").layers.single().features.single().geometry as ImportedGeometry.Lines).lines.single()
        assertEquals(List(5001) { it / 100.0 }, line.map { it.lat })
    }

    @Test fun hugeTextDoesNotCrash() = survives(db { layer2("l", "L", "POINT"); feature2("a", "l", "x".repeat(6_000_000)) })
}
