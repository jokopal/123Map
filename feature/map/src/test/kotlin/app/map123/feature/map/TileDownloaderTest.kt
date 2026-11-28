package app.map123.feature.map

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.Deflater

/** A real 256x256 PNG, so GDAL can read the sample MBTiles. */
internal fun solidPng(r: Int, g: Int, b: Int): ByteArray {
    fun chunk(out: DataOutputStream, type: String, data: ByteArray) {
        out.writeInt(data.size)
        val t = type.toByteArray(Charsets.US_ASCII)
        out.write(t); out.write(data)
        out.writeInt(CRC32().apply { update(t); update(data) }.value.toInt())
    }
    val raw = ByteArrayOutputStream()
    repeat(256) { raw.write(0); repeat(256) { raw.write(r); raw.write(g); raw.write(b) } }
    val deflater = Deflater().apply { setInput(raw.toByteArray()); finish() }
    val z = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (!deflater.finished()) z.write(buf, 0, deflater.deflate(buf))
    val png = ByteArrayOutputStream()
    DataOutputStream(png).use { out ->
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        chunk(out, "IHDR", ByteBuffer.allocate(13).putInt(256).putInt(256).put(8).put(2).put(0).put(0).put(0).array())
        chunk(out, "IDAT", z.toByteArray())
        chunk(out, "IEND", ByteArray(0))
    }
    return png.toByteArray()
}

@RunWith(RobolectricTestRunner::class)
class TileDownloaderTest {
    private val server = MockWebServer()
    private val png = solidPng(74, 31, 94)
    private val requests = ConcurrentHashMap<String, AtomicInteger>()
    private var handler: (String, Int) -> MockResponse = { _, _ -> MockResponse().setBody(Buffer().write(png)) }
    private lateinit var dir: File
    private val area = Bounds(106.80, -6.22, 106.83, -6.19) // small area in Jakarta
    private lateinit var source: MapSource

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!
                val n = requests.computeIfAbsent(path) { AtomicInteger() }.incrementAndGet()
                return handler(path, n)
            }
        }
        server.start()
        source = MapSource("u", "Uji", SourceKind.XYZ, server.url("/t/").toString() + "{z}/{x}/{y}.png", "© Uji")
        dir = Files.createTempDirectory("dl").toFile()
    }

    @After fun tearDown() {
        server.shutdown()
        dir.deleteRecursively()
    }

    private fun downloader(maxTiles: Long = TileDownloader.MAX_TILES) =
        TileDownloader(OkHttpClient(), maxTiles = maxTiles, retryDelayMs = 10)

    private fun request(maxZoom: Int = 14) = DownloadRequest(source, area, 12, maxZoom, "Jakarta uji")

    @Test fun downloadsEveryTileIntoValidMbtiles() = runBlocking {
        val out = File(dir, "a.mbtiles")
        val total = downloader().check(request())
        val progress = mutableListOf<DownloadProgress>()
        val result = withTimeout(60_000) { downloader().download(request(), out) { progress += it } }
        assertEquals(total, result.done)
        assertEquals(0L, result.failed)
        assertEquals(total, result.total)
        assertTrue(progress.first().done <= progress.last().done)
        val (kind, info) = TileArchives.inspect(out)
        assertEquals(SourceKind.MBTILES, kind)
        assertEquals(TileFormat.PNG, info.format)
        assertEquals(12, info.minZoom)
        assertEquals(14, info.maxZoom)
        assertEquals(area, info.bounds)
        assertEquals("© Uji", info.attribution)
        MbtilesWriter(out).use { w ->
            assertEquals(total, w.tileCount())
            // stored in TMS rows
            val t = TileMath.ranges(area, 12, 12).first().tiles().first()
            assertTrue(w.existingTiles().contains(t))
        }
    }

    @Test fun resumeSkipsTilesAlreadyStored() = runBlocking {
        val out = File(dir, "a.mbtiles")
        downloader().download(request(), out)
        val before = requests.values.sumOf { it.get() }
        val again = downloader().download(request(), out)
        assertEquals(before, requests.values.sumOf { it.get() })
        assertEquals(again.total, again.done)
    }

    @Test fun retriesServerErrorsAndSkipsMissingTiles() = runBlocking {
        val z12 = TileMath.ranges(area, 12, 12).first().tiles().toList()
        val flaky = "/t/12/${z12[0].x}/${z12[0].y}.png"
        val missing = "/t/13/${TileMath.lonToX(106.8, 13)}/${TileMath.latToY(-6.2, 13)}.png"
        handler = { path, n ->
            when {
                path == flaky && n < 3 -> MockResponse().setResponseCode(503)
                path == missing -> MockResponse().setResponseCode(404)
                path.startsWith("/t/14/") -> MockResponse().setBody("<ServiceException>no</ServiceException>")
                else -> MockResponse().setBody(Buffer().write(png))
            }
        }
        val out = File(dir, "a.mbtiles")
        val r = downloader().download(request(), out)
        val z14 = TileMath.count(TileMath.ranges(area, 14, 14))
        assertEquals(z14, r.failed) // XML instead of an image is a failure, never stored
        assertEquals(3, requests[flaky]!!.get())
        MbtilesWriter(out).use { assertEquals(r.total - z14 - 1, it.tileCount()) }
    }

    @Test fun refusesOsmAndHugeAreas() {
        assertThrows(DownloadForbiddenException::class.java) { downloader().check(request().copy(source = MapLayers.OSM)) }
        assertThrows(DownloadForbiddenException::class.java) {
            downloader().check(request().copy(source = source.copy(url = "https://tile.openstreetmap.org/{z}/{x}/{y}.png")))
        }
        val e = assertThrows(TooManyTilesException::class.java) { downloader(maxTiles = 5).check(request()) }
        assertTrue(e.count > 5)
    }

    @Test fun cancelKeepsPartialFileThatResumes() = runBlocking {
        val gate = CountDownLatch(1)
        val started = CompletableDeferred<Unit>()
        handler = { path, _ ->
            if (path.startsWith("/t/14/")) { started.complete(Unit); gate.await(10, TimeUnit.SECONDS) }
            MockResponse().setBody(Buffer().write(png))
        }
        val out = File(dir, "a.mbtiles")
        val job = launch(Dispatchers.IO) { downloader().download(request(), out) }
        withTimeout(30_000) { started.await() }
        job.cancelAndJoin()
        gate.countDown()
        val partial = MbtilesWriter(out).use { it.tileCount() }
        val total = downloader().check(request())
        assertTrue("partial $partial of $total", partial < total)
        handler = { _, _ -> MockResponse().setBody(Buffer().write(png)) }
        val r = downloader().download(request(), out)
        assertEquals(total, r.done)
        MbtilesWriter(out).use { assertEquals(total, it.tileCount()) }
    }

    /** Writes build/mbtiles-sample/sample.mbtiles for checking with gdalinfo. */
    @Test fun writeSampleForGdal() = runBlocking {
        val outDir = File("build/mbtiles-sample").apply { mkdirs() }
        val out = File(outDir, "sample.mbtiles").apply { delete() }
        downloader().download(request(maxZoom = 13), out)
        assertTrue(out.length() > 0)
    }

    @Test fun pmtilesHeaderIsParsed() {
        val h = ByteBuffer.allocate(TileArchives.PMTILES_HEADER).order(ByteOrder.LITTLE_ENDIAN)
        h.put("PMTiles".toByteArray()).put(3)
        h.position(99); h.put(3).put(5).put(16) // jpeg, z5..16
        h.putInt((106.7 * 1e7).toInt()).putInt((-6.3 * 1e7).toInt()).putInt((106.9 * 1e7).toInt()).putInt((-6.1 * 1e7).toInt())
        val info = TileArchives.pmtilesHeader(h.array())
        assertEquals(TileFormat.JPEG, info.format)
        assertEquals(5, info.minZoom)
        assertEquals(16, info.maxZoom)
        assertEquals(106.7, info.bounds!!.west, 1e-6)
        assertEquals(-6.1, info.bounds!!.north, 1e-6)
        val f = File(dir, "x.pmtiles").apply { writeBytes(h.array()) }
        assertEquals(SourceKind.PMTILES, TileArchives.inspect(f).first)
        h.put(7, 2)
        assertThrows(UnsupportedArchiveException::class.java) { TileArchives.pmtilesHeader(h.array()) }
        assertThrows(UnsupportedArchiveException::class.java) { TileArchives.inspect(File(dir, "y.bin").apply { writeText("hello world, not tiles") }) }
    }

    @Test fun vectorMbtilesIsRecognised() {
        val f = File(dir, "v.mbtiles")
        MbtilesWriter(f).use {
            it.setMetadata(mapOf("format" to "pbf"))
            it.put(listOf(Tile(0, 0, 0) to byteArrayOf(0x1F, 0x8B.toByte(), 8, 0)))
        }
        assertEquals(TileFormat.PBF, TileArchives.mbtiles(f).format)
        assertTrue(!TileArchives.mbtiles(f).format.isRaster)
    }

    @Test fun storeRoundTripsAndOnlyDeletesItsOwnFiles() {
        val store = MapLayersStore(File(dir, "maps"))
        assertEquals(MapLayers(), store.load())
        val own = store.newArchiveFile("mbtiles").apply { writeText("x") }
        val outside = File(dir, "keep.mbtiles").apply { writeText("x") }
        val layers = MapLayers(listOf(MapSource("a", "A", SourceKind.MBTILES, own.path)), "a")
        store.save(layers)
        assertEquals(layers, MapLayersStore(File(dir, "maps")).load())
        store.deleteArchive(MapSource("b", "B", SourceKind.MBTILES, outside.path))
        assertTrue(outside.exists())
        store.deleteArchive(layers.userSources[0])
        assertTrue(!own.exists())
        File(dir, "maps/layers.json").writeText("{broken")
        assertEquals(MapLayers(), store.load())
    }
}
