package app.map123.feature.map

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class MapLayersRepositoryTest {
    private lateinit var dir: File
    private lateinit var scope: CoroutineScope
    private val server = MockWebServer()
    private val png = solidPng(10, 20, 30)
    @Volatile private var gate: CountDownLatch? = null

    @Before fun setUp() {
        dir = Files.createTempDirectory("maps").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                gate?.await(10, TimeUnit.SECONDS)
                return MockResponse().setBody(Buffer().write(png))
            }
        }
        server.start()
    }

    @After fun tearDown() {
        gate?.countDown()
        scope.cancel()
        server.shutdown()
        dir.deleteRecursively()
    }

    private fun repo() = MapLayersRepository(MapLayersStore(dir), TileDownloader(OkHttpClient(), retryDelayMs = 10), scope)

    private fun rasterMbtiles(name: String, format: String = "png", tile: ByteArray = png): File {
        val f = File(Files.createTempDirectory("src").toFile(), name)
        MbtilesWriter(f).use {
            it.setMetadata(mapOf("name" to "Peta Desa", "format" to format, "bounds" to "106.7,-6.3,106.9,-6.1", "minzoom" to "10", "maxzoom" to "16", "attribution" to "© Desa"))
            it.put(listOf(Tile(10, 815, 529) to tile))
        }
        return f
    }

    @Test fun basemapSourcesAddSelectAndRemove() {
        val r = repo()
        val s = MapSource("a", "Citra", SourceKind.XYZ, "https://x/{z}/{x}/{y}.png")
        r.addSource(s, asOverlay = false)
        assertEquals("a", r.layers.value.basemapId)
        assertEquals(r.layers.value, repo().layers.value) // persisted
        r.removeSource("a")
        assertEquals(MapLayers.OSM_ID, r.layers.value.basemapId)
        assertTrue(r.layers.value.userSources.isEmpty())
    }

    @Test fun overlaysOrderOpacityVisibility() {
        val r = repo()
        val a = MapSource("a", "A", SourceKind.XYZ, "https://a/{z}/{x}/{y}.png")
        val b = MapSource("b", "B", SourceKind.XYZ, "https://b/{z}/{x}/{y}.png")
        r.addSource(a, true)
        r.addSource(b, true)
        r.moveOverlay("a", +1)
        assertEquals(listOf("b", "a"), r.layers.value.overlays.map { it.source.id })
        r.moveOverlay("a", +1) // already on top
        assertEquals(listOf("b", "a"), r.layers.value.overlays.map { it.source.id })
        r.setOpacity("a", 0.3f, persist = false)
        assertEquals(0.3f, r.layers.value.overlays[1].opacity)
        assertEquals(1f, repo().layers.value.overlays[1].opacity) // drag not written yet
        r.setOpacity("a", 0.35f, persist = true)
        assertEquals(0.35f, repo().layers.value.overlays[1].opacity)
        r.setVisible("b", false)
        assertFalse(repo().layers.value.overlays[0].visible)
        r.removeOverlay("b")
        assertEquals(listOf("a"), r.layers.value.overlays.map { it.source.id })
    }

    private fun vector(name: String, color: Int = 0xFF1E88E5.toInt()) =
        NewVector(name, color, Bounds(107.0, -7.0, 107.1, -6.9), listOf("nib")) { it.writeText("{$name}") }

    @Test fun vectorOverlaysAreStoredEditedAndRemoved() {
        val r = repo()
        val (a, b) = r.addVectors(listOf(vector("A"), vector("B")))
        assertEquals("{A}", File(a.path).readText())
        assertEquals(dir.canonicalFile, File(a.path).parentFile!!.canonicalFile)
        assertEquals(listOf(a, b), repo().layers.value.vectors)
        r.setColor(a.id, 0xFF00FF00.toInt())
        r.setOpacity(a.id, 0.4f, persist = true)
        r.setVisible(b.id, false)
        r.moveOverlay(a.id, +1)
        val saved = repo().layers.value.vectors
        assertEquals(listOf("B", "A"), saved.map { it.name })
        assertEquals(0xFF00FF00.toInt(), saved[1].color)
        assertEquals(0.4f, saved[1].opacity)
        assertFalse(saved[0].visible)
        r.removeOverlay(a.id)
        assertFalse(File(a.path).exists())
        assertEquals(listOf("B"), r.layers.value.vectors.map { it.name })
    }

    @Test fun rasterAndVectorOrderAreSeparate() {
        val r = repo()
        r.addSource(MapSource("x", "X", SourceKind.XYZ, "https://a/{z}/{x}/{y}.png"), true)
        val v = r.addVectors(listOf(vector("A"))).single()
        r.moveOverlay(v.id, -1)
        r.moveOverlay("x", +1)
        assertEquals(listOf("x"), r.layers.value.overlays.map { it.source.id })
        assertEquals(listOf(v), r.layers.value.vectors)
    }

    @Test fun failedVectorWriteLeavesNothing() {
        val r = repo()
        assertThrows(java.io.IOException::class.java) {
            r.addVectors(listOf(vector("A"), NewVector("B", 1, null) { it.writeText("half"); throw java.io.IOException("full") }))
        }
        assertEquals(emptyList<String>(), dir.list()!!.filter { it != "layers.json" })
        assertEquals(MapLayers(), r.layers.value)
    }

    @Test fun neverDeletesAFileOutsideTheStore() {
        val outside = File(Files.createTempDirectory("src").toFile(), "o.geojson").apply { writeText("{}") }
        val r = repo()
        r.update { it.copy(vectors = listOf(VectorOverlay("o", "O", outside.path, 1))) }
        r.removeOverlay("o")
        assertTrue(outside.exists())
        assertTrue(r.layers.value.vectors.isEmpty())
    }

    @Test fun importsRasterMbtilesIntoTheStore() {
        val r = repo()
        val src = rasterMbtiles("desa.mbtiles")
        val s = r.importArchive(src.inputStream(), "desa.mbtiles", asOverlay = true)
        assertEquals(SourceKind.MBTILES, s.kind)
        assertEquals("Peta Desa", s.name)
        assertEquals(Bounds(106.7, -6.3, 106.9, -6.1), s.bounds)
        assertEquals("© Desa", s.attribution)
        assertEquals(dir.canonicalFile, File(s.url).parentFile!!.canonicalFile)
        assertTrue(File(s.url).isFile)
        assertEquals(s, r.layers.value.overlays.single().source)
        r.removeOverlay(s.id)
        assertFalse("owned copy deleted", File(s.url).exists())
        assertTrue("original untouched", src.exists())
    }

    @Test fun refusesVectorAndGarbageWithoutLeftovers() {
        val r = repo()
        val vector = rasterMbtiles("v.mbtiles", format = "pbf", tile = byteArrayOf(0x1F, 0x8B.toByte(), 8, 0))
        val e = assertThrows(ImportException::class.java) { r.importArchive(vector.inputStream(), "v.mbtiles", false) }
        assertEquals(ImportError.VECTOR_TILES, e.reason)
        val g = assertThrows(ImportException::class.java) { r.importArchive("not a map".byteInputStream(), "x.mbtiles", false) }
        assertEquals(ImportError.NOT_AN_ARCHIVE, g.reason)
        assertEquals(emptyList<String>(), dir.list()!!.filter { it != "layers.json" })
        assertEquals(MapLayers(), r.layers.value)
    }

    /** A PMTiles file written by GDAL 3.11 (ogr2ogr -f PMTiles), so header offsets are checked against a real writer. */
    @Test fun realPmtilesFromGdal() {
        val f = File(dir, "g.pmtiles").apply { MapLayersRepositoryTest::class.java.getResourceAsStream("/gdal-vector.pmtiles")!!.use { inp -> outputStream().use { inp.copyTo(it) } } }
        val (kind, info) = TileArchives.inspect(f)
        assertEquals(SourceKind.PMTILES, kind)
        assertEquals(TileFormat.PBF, info.format)
        assertEquals(5, info.minZoom)
        assertEquals(9, info.maxZoom)
        assertEquals(Bounds(106.7, -6.3, 106.9, -6.1), info.bounds)
        val e = assertThrows(ImportException::class.java) { repo().importArchive(f.inputStream(), "g.pmtiles", true) }
        assertEquals(ImportError.VECTOR_TILES, e.reason)
    }

    @Test fun downloadBecomesOfflineBasemap() = runBlocking {
        val r = repo()
        val source = MapSource("u", "Uji", SourceKind.XYZ, server.url("/").toString() + "{z}/{x}/{y}.png", "© Uji")
        r.startDownload(DownloadRequest(source, Bounds(106.80, -6.21, 106.82, -6.19), 12, 13, "Offline uji"))
        val done = withTimeout(60_000) { r.download.first { it?.status == DownloadStatus.DONE } }!!
        val base = r.layers.value.basemap
        assertEquals(SourceKind.MBTILES, base.kind)
        assertEquals("Offline uji", base.name)
        assertEquals(done.file.absolutePath, base.url)
        assertEquals(done.progress.total, done.progress.done)
        r.dismissDownload()
        assertTrue(File(base.url).exists()) // finished maps stay
    }

    @Test fun cancelledDownloadResumesIntoSameFile() = runBlocking {
        val r = repo()
        val source = MapSource("u", "Uji", SourceKind.XYZ, server.url("/").toString() + "{z}/{x}/{y}.png")
        val request = DownloadRequest(source, Bounds(106.80, -6.21, 106.82, -6.19), 12, 13, "Offline uji")
        gate = CountDownLatch(1)
        r.startDownload(request)
        val file = r.download.value!!.file
        r.cancelDownload()
        withTimeout(30_000) { r.download.first { it?.status == DownloadStatus.CANCELLED } }
        gate!!.countDown()
        gate = null
        r.startDownload(request)
        assertEquals(file, r.download.value!!.file)
        withTimeout(60_000) { r.download.first { it?.status == DownloadStatus.DONE } }
        assertThrows(DownloadForbiddenException::class.java) { r.startDownload(request.copy(source = MapLayers.OSM)) }
        Unit
    }
}
