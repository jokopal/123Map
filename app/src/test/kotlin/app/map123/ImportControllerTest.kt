package app.map123

import android.app.Application
import android.net.Uri
import app.map123.core.io.imports.CsvColumns
import app.map123.core.io.imports.ImportError
import app.map123.core.io.imports.ImportException
import app.map123.core.io.imports.ImportOptions
import app.map123.core.io.imports.ImportWarning
import app.map123.core.io.imports.ImportWarningKind
import app.map123.core.raster.RasterError
import app.map123.core.raster.RasterException
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.ProjectStore
import app.map123.feature.collect.CollectMessage
import app.map123.feature.collect.ImportOutcome
import app.map123.feature.map.Bounds
import app.map123.feature.map.MapLayersRepository
import app.map123.feature.map.MapLayersStore
import app.map123.feature.map.MbtilesWriter
import app.map123.feature.map.Tile
import app.map123.feature.map.TileDownloader
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ImportControllerTest {
    private lateinit var root: File
    private lateinit var db: ProjectDb
    private lateinit var scope: CoroutineScope
    private lateinit var maps: MapLayersRepository
    private val docs = FakeDocuments()
    private val engine = FakeEngine { _, _, _ -> result(patok, jalan) }
    private var refusal: ImportOutcome<Nothing>? = null
    private val cache get() = File(root, "cache")

    @Before fun setUp() {
        root = Files.createTempDirectory("import").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        maps = MapLayersRepository(MapLayersStore(File(root, "maps")), TileDownloader(OkHttpClient()), scope)
        db = ProjectStore(File(root, "projects"), "d").create("P")
    }

    @After fun tearDown() {
        scope.cancel()
        db.close()
        root.deleteRecursively()
    }

    private fun controller(limit: Long = 1_000_000, dispatcher: CoroutineDispatcher = Dispatchers.Unconfined) =
        ImportController(engine, docs, { maps }, { write -> refusal ?: ImportOutcome.Done(write(db)) }, cache, scope, dispatcher, { limit })

    private fun leftovers() = cache.walkTopDown().filter { it.isFile }.map { it.name }.toList()

    private fun failure(c: ImportController) = (c.state.value as ImportState.Failed).problem

    @Test fun readsAPrivateCopyAndAsksWhatToDo() {
        val c = controller()
        c.start(listOf(docs.add("desa.kml", "<kml/>")))
        val review = c.state.value as ImportState.Review
        assertEquals("desa.kml", review.name)
        assertEquals(listOf(patok, jalan), review.result.layers)
        assertEquals(Triple("<kml/>", "desa.kml", ImportOptions()), engine.reads.single())
    }

    @Test fun hostileNamesNeverBecomePaths() {
        var seen: File? = null
        engine.reader = { f, _, _ -> seen = f; result(patok) }
        val c = controller()
        c.start(listOf(docs.add("../../shared_prefs/evil‮\n.kml", "x")))
        assertEquals("evil.kml", (c.state.value as ImportState.Review).name)
        assertTrue(seen!!.canonicalPath.startsWith(cache.canonicalPath + File.separator))
        assertEquals("document", seen!!.name)
    }

    @Test fun mimeTypeGivesTheMissingExtension() {
        val c = controller()
        c.start(listOf(docs.add("1234", "x", mime = "application/vnd.google-earth.kml+xml")))
        assertEquals("1234.kml", engine.reads.single().second)
    }

    @Test fun tooLargeByDeclaredOrRealSize() {
        val c = controller(limit = 10)
        c.start(listOf(docs.add("a.kml", "x", size = 11)))
        assertEquals(ImportProblem.Read(ImportError.TOO_LARGE), failure(c))
        c.start(listOf(docs.add("b.kml", "0123456789A")))
        assertEquals(ImportProblem.Read(ImportError.TOO_LARGE), failure(c))
        assertTrue(engine.reads.isEmpty())
        c.dismiss()
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun limitsAre200MbAndTwoGigabytesForSwmz() {
        assertEquals(200L * 1024 * 1024, ImportController.maxBytesFor("a.kmz"))
        assertEquals(200L * 1024 * 1024, ImportController.maxBytesFor("a.swmaps"))
        assertEquals(2_000_000_000L, ImportController.maxBytesFor("proyek.SWMZ"))
    }

    private fun limited() = ImportController(
        engine, docs, { maps }, { write -> ImportOutcome.Done(write(db)) }, cache, scope, Dispatchers.Unconfined,
        limit = { if (it.endsWith(".swmz")) 100L else 10L },
    )

    @Test fun swmzMayBeLargerThanTheOtherFormats() {
        val c = limited()
        c.start(listOf(docs.add("a.swmz", "x".repeat(60), size = 60)))
        assertTrue(c.state.value is ImportState.Review)
        c.dismiss()
        c.start(listOf(docs.add("a.kmz", "x".repeat(60))))
        assertEquals(ImportProblem.Read(ImportError.TOO_LARGE), failure(c))
        c.start(listOf(docs.add("a.swmz", "x".repeat(101))))
        assertEquals(ImportProblem.Read(ImportError.TOO_LARGE), failure(c))
    }

    /** Declared size is checked before anything is written; an undeclared one while copying. */
    @Test fun freeSpaceIsCheckedAndSomeIsLeft() {
        var opened = 0
        docs.stream = { uri -> opened++; docs.docs.getValue(uri).bytes.inputStream() }
        val c = ImportController(
            engine, docs, { maps }, { write -> ImportOutcome.Done(write(db)) }, cache, scope, Dispatchers.Unconfined,
            limit = { 1000L }, freeBytes = { ImportController.RESERVE_BYTES + 50 },
        )
        c.start(listOf(docs.add("a.swmz", "x".repeat(51), size = 51)))
        assertEquals(ImportProblem.Host.NO_SPACE, failure(c))
        assertEquals(0, opened)
        c.start(listOf(docs.add("a.swmz", "x".repeat(51))))
        assertEquals(ImportProblem.Host.NO_SPACE, failure(c))
        assertEquals(emptyList<String>(), leftovers())
        c.start(listOf(docs.add("a.swmz", "x".repeat(50), size = 50)))
        assertTrue(c.state.value is ImportState.Review)
    }

    @Test fun theCopyIsGoneAsSoonAsTheImportEnds() {
        engine.importer = { _, _, _ -> listOf(ImportWarning(ImportWarningKind.PARTS_SPLIT, 1)) }
        val c = controller()
        c.start(listOf(docs.add("a.swmz", "x")))
        assertEquals(listOf("document"), leftovers())
        c.addToProject(setOf(0))
        assertTrue(c.state.value is ImportState.Done) // its warnings are still on screen
        assertEquals(emptyList<String>(), leftovers())
        c.start(listOf(docs.add("a.swmz", "x")))
        c.dismiss()
        assertEquals(emptyList<String>(), leftovers())
        engine.reader = { _, _, _ -> throw ImportException(ImportError.CORRUPT) }
        c.start(listOf(docs.add("a.swmz", "x")))
        assertTrue(c.state.value is ImportState.Failed)
        assertEquals(emptyList<String>(), leftovers())
    }

    /** Only the CRS and version details are written for users; others are technical. */
    @Test fun technicalDetailsAreNotShown() {
        val c = controller()
        engine.reader = { _, _, _ -> throw ImportException(ImportError.CORRUPT, "java.lang.Foo") }
        c.start(listOf(docs.add("a.kml", "x")))
        assertEquals("", (c.state.value as ImportState.Failed).detail)
        engine.reader = { _, _, _ -> throw ImportException(ImportError.CRS_UNSUPPORTED, "ED50") }
        c.start(listOf(docs.add("a.kml", "x")))
        assertEquals("ED50", (c.state.value as ImportState.Failed).detail)
    }

    @Test fun unreadableDocument() {
        val c = controller()
        c.start(listOf(Uri.parse("content://test/nothing")))
        assertEquals(ImportProblem.Host.UNREADABLE, failure(c))
    }

    @Test fun onlyContentUrisAreOpened() {
        val c = controller()
        val file = Uri.parse("file:///data/data/app.map123/files/projects/x/project.gpkg")
        docs.docs[file] = FakeDocuments.Doc("x.gpkg", byteArrayOf(1))
        c.start(listOf(file))
        assertEquals(ImportProblem.Host.UNREADABLE, failure(c))
        assertTrue(engine.reads.isEmpty())
    }

    @Test fun engineErrorsAndCrashesBecomeMessages() {
        val c = controller()
        val uri = docs.add("a.kml", "x")
        val cases = listOf(
            ImportException(ImportError.ENCRYPTED) to ImportProblem.Read(ImportError.ENCRYPTED),
            ImportException(ImportError.CRS_UNSUPPORTED, "ED50") to ImportProblem.Read(ImportError.CRS_UNSUPPORTED),
            IllegalStateException("bug") to ImportProblem.Read(ImportError.CORRUPT),
            StackOverflowError() to ImportProblem.Read(ImportError.CORRUPT),
            OutOfMemoryError() to ImportProblem.Read(ImportError.TOO_LARGE),
        )
        for ((thrown, expected) in cases) {
            engine.reader = { _, _, _ -> throw thrown }
            c.start(listOf(uri))
            assertEquals(expected, failure(c))
        }
        engine.reader = { _, _, _ -> result() }
        c.start(listOf(uri))
        assertEquals(ImportProblem.Read(ImportError.EMPTY), failure(c))
    }

    @Test fun crsIsAskedThenTheFileIsReadAgainWithIt() {
        engine.reader = { _, _, o -> if (o.epsg == null) throw ImportException(ImportError.CRS_NEEDED, "", 787_000.0, 9_237_000.0) else result(patok) }
        val c = controller()
        c.start(listOf(docs.add("a.csv", "x")))
        val ask = c.state.value as ImportState.NeedCrs
        assertEquals(787_000.0, ask.x!!, 0.0)
        c.chooseCrs(32748)
        assertTrue(c.state.value is ImportState.Review)
        assertEquals(listOf(null, 32748), engine.reads.map { it.third.epsg })
    }

    @Test fun columnsThenCrsKeepBothAnswers() {
        engine.reader = { _, _, o ->
            when {
                o.csvColumns == null -> throw ImportException(ImportError.CSV_COLUMNS_NEEDED, "kode\ntimur\nutara\n")
                o.epsg == null -> throw ImportException(ImportError.CRS_NEEDED, "", 1.0, 2.0)
                else -> result(patok)
            }
        }
        val c = controller()
        c.start(listOf(docs.add("a.csv", "x")))
        assertEquals(listOf("kode", "timur", "utara"), (c.state.value as ImportState.NeedColumns).columns)
        c.chooseColumns(CsvColumns(1, 2))
        assertTrue(c.state.value is ImportState.NeedCrs)
        c.chooseCrs(32748)
        assertEquals(ImportOptions(32748, CsvColumns(1, 2)), engine.reads.last().third)
        assertTrue(c.state.value is ImportState.Review)
    }

    @Test fun wrongChoiceCanBeRetried() {
        engine.reader = { _, _, o -> if (o.epsg == null) throw ImportException(ImportError.CRS_NEEDED) else throw ImportException(ImportError.EMPTY) }
        val c = controller()
        c.start(listOf(docs.add("a.csv", "x")))
        val ask = c.state.value
        c.chooseCrs(23834)
        assertTrue((c.state.value as ImportState.Failed).canGoBack)
        c.back()
        assertEquals(ask, c.state.value)
    }

    @Test fun overlayTakesTheChosenLayersAndCleansUp() {
        val c = controller()
        c.start(listOf(docs.add("desa.kml", "x")))
        c.addOverlay(setOf(0, 1))
        val done = c.state.value as ImportState.Done
        assertEquals(ImportTarget.OVERLAY, done.target)
        assertEquals(Bounds(107.5, -7.0, 107.7, -6.8), done.bounds)
        val (a, b) = maps.layers.value.vectors
        assertEquals("Patok", File(a.path).readText())
        assertEquals(Bounds(107.6, -6.9, 107.7, -6.8), a.bounds)
        assertEquals(0xFFE53935.toInt(), a.color) // the file's colour, made opaque
        assertEquals(listOf("nib"), a.fields)
        assertTrue(b.color in LAYER_COLORS)
        c.dismiss()
        assertEquals(ImportState.Idle, c.state.value)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun failedOverlayWriteGoesBackToTheChoice() {
        engine.writer = { _, _ -> throw java.io.IOException("full") }
        val c = controller()
        c.start(listOf(docs.add("desa.kml", "x")))
        c.addOverlay(setOf(0))
        assertEquals(ImportProblem.Host.SAVE_FAILED, failure(c))
        c.back()
        assertTrue(c.state.value is ImportState.Review)
        assertTrue(maps.layers.value.vectors.isEmpty())
    }

    @Test fun projectImportPassesLayersAndShowsItsWarnings() {
        var chosen: Set<Int>? = null
        engine.importer = { _, _, set -> chosen = set; listOf(ImportWarning(ImportWarningKind.PARTS_SPLIT, 4)) }
        val c = controller()
        c.start(listOf(docs.add("desa.kml", "x")))
        c.addToProject(setOf(1))
        assertEquals(setOf(1), chosen)
        val done = c.state.value as ImportState.Done
        assertEquals(ImportTarget.PROJECT, done.target)
        assertEquals(listOf(ImportWarning(ImportWarningKind.PARTS_SPLIT, 4)), done.warnings)
        assertEquals(Bounds(107.5, -7.0, 107.65, -6.95), done.bounds)
    }

    @Test fun refusedProjectImportStaysOnTheChoice() {
        refusal = ImportOutcome.Refused(CollectMessage.FINISH_FIRST)
        val c = controller()
        c.start(listOf(docs.add("desa.kml", "x")))
        c.addToProject(setOf(0))
        assertEquals(CollectMessage.FINISH_FIRST, (c.state.value as ImportState.Review).refused)
        refusal = null
        c.addToProject(setOf(0))
        assertEquals(listOf("Patok"), db.layers().map { it.name })
    }

    private fun mbtiles(): ByteArray {
        val f = File(root, "t.mbtiles")
        MbtilesWriter(f).use {
            it.setMetadata(mapOf("name" to "Peta Desa", "format" to "png", "bounds" to "106.7,-6.3,106.9,-6.1"))
            it.put(listOf(Tile(10, 815, 529) to byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0, 0, 0, 0)))
        }
        return f.readBytes()
    }

    @Test fun mbtilesGoToTheRasterImportWithoutTheSizeLimit() {
        val c = controller(limit = 100)
        c.start(listOf(docs.add("desa.mbtiles", mbtiles())))
        assertEquals(ImportState.Raster("desa.mbtiles"), c.state.value)
        c.addRaster(asOverlay = true)
        assertEquals(ImportTarget.RASTER, (c.state.value as ImportState.Done).target)
        assertEquals("Peta Desa", maps.layers.value.overlays.single().source.name)
        assertTrue(engine.reads.isEmpty())
    }

    @Test fun mbtilesIsRecognisedByContentUnderAnotherName() {
        val c = controller()
        c.start(listOf(docs.add("12345", mbtiles())))
        assertEquals(ImportState.Raster("12345"), c.state.value)
        c.addRaster(asOverlay = false)
        assertEquals("Peta Desa", maps.layers.value.basemap.name)
    }

    @Test fun badRasterIsReported() {
        val c = controller()
        c.start(listOf(docs.add("x.pmtiles", "PMTiles".toByteArray() + ByteArray(200))))
        c.addRaster(true)
        assertEquals(ImportProblem.Host.NOT_ARCHIVE, failure(c))
    }

    @Test fun otherSqliteFilesGoToTheEngine() {
        val c = controller()
        engine.reader = { _, _, _ -> throw ImportException(ImportError.UNKNOWN_FORMAT) }
        c.start(listOf(docs.add("a.gpkg", "SQLite format 3\u0000 broken")))
        assertTrue(failure(c) is ImportProblem.Read)
    }

    @Test fun partsOfOneShapefileAreZippedTogether() {
        var entries: Map<String, String>? = null
        engine.reader = { f, _, _ ->
            entries = ZipInputStream(f.inputStream()).use { z -> generateSequence { z.nextEntry }.associate { it.name to z.readBytes().decodeToString() } }
            result(patok)
        }
        val c = controller()
        c.start(listOf(docs.add("bidang.dbf", "D"), docs.add("bidang.SHP", "S"), docs.add("bidang.prj", "P")))
        assertEquals(mapOf("bidang.dbf" to "D", "bidang.shp" to "S", "bidang.prj" to "P"), entries)
        assertEquals("bidang.zip", engine.reads.single().second)
    }

    @Test fun severalOtherFilesAreRefused() {
        val c = controller()
        c.start(listOf(docs.add("a.kml", "x"), docs.add("b.kml", "y")))
        assertEquals(ImportProblem.Host.SEVERAL_FILES, failure(c))
        c.start(listOf(docs.add("a.shp", "x"), docs.add("b.dbf", "y")))
        assertEquals(ImportProblem.Host.SEVERAL_FILES, failure(c))
        c.start(listOf(docs.add("a.shp", "x"), docs.add("a.shp", "y")))
        assertEquals(ImportProblem.Host.SEVERAL_FILES, failure(c))
    }

    @Test fun oneImportAtATime() = runBlocking {
        val c = controller()
        var busy = 0
        val job = scope.launch { c.busy.collect { busy++ } }
        c.start(listOf(docs.add("a.kml", "x")))
        c.start(listOf(docs.add("b.kml", "y")))
        assertEquals("a.kml", (c.state.value as ImportState.Review).name)
        assertEquals(1, busy)
        c.dismiss()
        c.start(listOf(docs.add("b.kml", "y")))
        assertEquals("b.kml", (c.state.value as ImportState.Review).name)
        job.cancel()
    }

    @Test fun cancelWhileReadingDropsTheLateResult() = runBlocking {
        val entered = CountDownLatch(1)
        val gate = CountDownLatch(1)
        engine.reader = { _, name, _ ->
            if (name == "a.kml") { entered.countDown(); gate.await(10, TimeUnit.SECONDS) }
            result(patok)
        }
        val c = controller(dispatcher = Dispatchers.IO)
        c.start(listOf(docs.add("a.kml", "x")))
        assertTrue(entered.await(10, TimeUnit.SECONDS))
        c.dismiss()
        assertEquals(ImportState.Idle, c.state.value)
        c.start(listOf(docs.add("b.kml", "y"))) // waits for the old read, then runs
        gate.countDown()
        val review = withTimeout(10_000) { c.state.first { it is ImportState.Review } } as ImportState.Review
        assertEquals("b.kml", review.name)
        c.dismiss()
        withTimeout(10_000) { while (leftovers().isNotEmpty()) kotlinx.coroutines.delay(10) }
    }

    @Test fun copyReportsProgressAndCancelUnblocksAStalledSource() = runBlocking {
        val closed = CountDownLatch(1)
        docs.stream = {
            object : InputStream() {
                var first = true
                override fun read() = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (first) { first = false; return minOf(len, 1000) }
                    closed.await(10, TimeUnit.SECONDS)
                    throw java.io.IOException("closed")
                }
                override fun close() = closed.countDown()
            }
        }
        val c = controller(dispatcher = Dispatchers.IO)
        c.start(listOf(docs.add("a.kml", "x", size = 5000)))
        val copying = withTimeout(10_000) { c.state.first { it is ImportState.Copying && it.done > 0 } } as ImportState.Copying
        assertEquals(5000L, copying.total)
        c.dismiss()
        assertTrue(closed.await(5, TimeUnit.SECONDS))
        assertEquals(ImportState.Idle, c.state.value)
    }

    @Test fun staleCacheOfAKilledImportIsRemoved() {
        File(cache, "old").apply { mkdirs() }.resolve("document").writeText("x")
        val c = controller()
        c.start(listOf(docs.add("a.kml", "x")))
        c.dismiss()
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun nothingSharedIsReported() {
        val c = controller()
        c.start(emptyList())
        assertEquals(ImportProblem.Host.UNREADABLE, failure(c))
        assertFalse((c.state.value as ImportState.Failed).canGoBack)
        c.back()
        assertEquals(ImportState.Idle, c.state.value)
        assertNull(maps.layers.value.vectors.firstOrNull())
    }


    // ---- GeoTIFF and GeoPDF ----

    private fun tiles(dest: File) = dest.writeBytes(mbtiles())

    @Test fun geoRasterAsksForItsCrsAndBecomesTiles() {
        val asked = mutableListOf<Int?>()
        val seen = mutableListOf<Float>()
        val c = controller()
        engine.converter = { epsg, dest, progress, _ ->
            asked += epsg
            if (epsg == null) throw RasterException(RasterError.CRS_NEEDED)
            progress(0.5f)
            seen += (c.state.value as ImportState.Converting).fraction
            tiles(dest)
            listOf("note")
        }
        c.start(listOf(docs.add("orto.tif", "RASTER")))
        assertEquals(ImportState.NeedCrs("orto.tif", null, null), c.state.value)
        c.chooseCrs(32748)
        assertEquals(ImportState.Raster("orto.tif"), c.state.value)
        assertEquals(listOf(null, 32748), asked)
        assertEquals(listOf(0.5f), seen)
        c.addRaster(asOverlay = true)
        assertEquals(listOf("note"), (c.state.value as ImportState.Done).notes)
        assertEquals(1, maps.layers.value.overlays.size)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun geoRasterFailuresAndCancel() {
        val c = controller()
        engine.converter = { _, _, _, _ -> throw RasterException(RasterError.NO_GEOREF) }
        c.start(listOf(docs.add("foto.tif", "RASTER")))
        assertEquals(ImportProblem.GeoRaster(RasterError.NO_GEOREF), failure(c))
        assertEquals(emptyList<String>(), leftovers())

        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val started = CountDownLatch(1)
            val stopped = CountDownLatch(1)
            engine.converter = { _, _, _, cancelled ->
                started.countDown()
                while (!cancelled()) Thread.sleep(5)
                stopped.countDown()
                throw RasterException(RasterError.CANCELLED)
            }
            val slow = controller(dispatcher = pool.asCoroutineDispatcher())
            slow.start(listOf(docs.add("besar.tif", "RASTER")))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            slow.dismiss()
            assertTrue(stopped.await(5, TimeUnit.SECONDS))
            assertEquals(ImportState.Idle, slow.state.value)
        } finally {
            pool.shutdown()
        }
    }

    @Test fun theRealEngineKnowsRasters() {
        val tif = File(root, "x").apply { writeBytes(byteArrayOf(0x49, 0x49, 42, 0, 8, 0, 0, 0)) }
        assertTrue(CoreImportEngine.isGeoRaster(tif))
        assertFalse(CoreImportEngine.isGeoRaster(File(root, "y").apply { writeText("lat,lon") }))
        assertTrue(GeoRasterCrs.knows(32748) && !GeoRasterCrs.knows(1))
        val xy = GeoRasterCrs.fromWgs84(32748, -6.9, 107.6)!!
        assertEquals(-6.9, GeoRasterCrs.toWgs84(32748, xy[0], xy[1])!!.lat, 1e-9)
    }
}
