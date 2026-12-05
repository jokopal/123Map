package app.map123.core.io.imports

import app.map123.core.io.imports.swmaps.SwMapsFiles
import app.map123.core.io.imports.swmaps.SwMapsFiles.feature2
import app.map123.core.io.imports.swmaps.SwMapsFiles.field2
import app.map123.core.io.imports.swmaps.SwMapsFiles.layer2
import app.map123.core.io.imports.swmaps.SwMapsFiles.point
import app.map123.core.io.imports.swmaps.SwMapsFiles.value2
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import app.map123.core.storage.MEDIA_DIR
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.ProjectStore
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** The photos, audio and video of a `.swmz` come into the project's media/ folder (I-05); the archive is untrusted. */
class SwMapsMediaTest : ImportTest() {
    private lateinit var db: ProjectDb
    private lateinit var media: File
    private val color = 0xFF123456.toInt()
    private val foto = ByteArray(5000) { (it % 251).toByte() }
    private val suara = byteArrayOf(1, 2, 3)
    private val video = ByteArray(800) { 7 }

    @Before fun openProject() {
        db = ProjectStore(File(dir, "projects"), "dev").create("P")
        media = File(db.file.parentFile, MEDIA_DIR)
    }

    @After fun closeProject() = db.close()

    private var n = 0

    private fun swm(): File = SwMapsFiles.db(File(dir, "a${n++}.swm2"), 115, SwMapsFiles.V2) {
        layer2("l", "Patok", "POINT")
        field2("f", "l", "Foto", "PHOTO")
        field2("s", "l", "Suara", "AUDIO")
        field2("v", "l", "Video", "VIDEO")
        feature2("a", "l", "P1")
        point("a", 0, -6.9, 107.6)
        value2("a", "f", "/storage/emulated/0/SW Maps/Photos/foto 1.jpg", "PHOTO")
        value2("a", "s", "rekaman.m4a", "AUDIO")
        value2("a", "v", "..\\video.mp4", "VIDEO")
        feature2("b", "l", "P2")
        point("b", 0, -6.91, 107.6)
        value2("b", "f", "hilang.jpg", "PHOTO")
        feature2("c", "l", "P3")
        point("c", 0, -6.92, 107.6)
        value2("c", "f", "foto 1.jpg", "PHOTO") // the same file again
        layer2("m", "Lain", "POINT")
        field2("g", "m", "Foto", "PHOTO")
        feature2("d", "m", "X")
        point("d", 0, -6.9, 107.6)
        value2("d", "g", "lain.jpg", "PHOTO")
    }

    private fun swmz(vararg extra: Pair<String, ByteArray>) = SwMapsFiles.zip(
        File(dir, "Desa.swmz"), "Projects/Desa.swm2" to swm().readBytes(),
        "Photos/foto 1.jpg" to foto, "Photos/rekaman.m4a" to suara, "Photos/video.mp4" to video, "Photos/lain.jpg" to byteArrayOf(9), *extra,
    )

    private fun values(layer: Int = 0): List<Map<String, String>> {
        val l = db.layers()[layer]
        val fields = db.fields(l.meta.uuid).associate { it.meta.uuid to it.name }
        return db.features(l.meta.uuid).map { f -> f.attributes.associate { fields.getValue(it.fieldUuid) to it.value } - ProjectImporter.ELEVATION_FIELD }
    }

    private fun files() = media.walkTopDown().filter { it.isFile }.map { it.relativeTo(media).invariantSeparatorsPath }.sorted().toList()

    private fun List<ImportWarning>.missing() = filter { it.kind == ImportWarningKind.MEDIA_MISSING }.sumOf { it.count }

    @Test fun mediaComeIntoTheProject() {
        val file = swmz()
        val r = read(file)
        assertEquals("only the file the archive lacks", 1, r.warned(ImportWarningKind.MEDIA_MISSING))
        assertTrue(r.mediaNames.containsAll(listOf("foto 1.jpg", "rekaman.m4a", "video.mp4")))
        val warnings = ProjectImporter.import(db, r, setOf(0), color, media = file)
        assertEquals(0, warnings.missing())
        val (p1, p2, p3) = values()
        assertEquals(mapOf("Foto" to "swmaps/foto 1.jpg", "Suara" to "swmaps/rekaman.m4a", "Video" to "swmaps/video.mp4"), p1)
        assertEquals(mapOf("Foto" to "hilang.jpg"), p2)
        assertEquals(mapOf("Foto" to "swmaps/foto 1.jpg"), p3)
        assertEquals("one copy each, none of the layer left out", listOf("swmaps/foto 1.jpg", "swmaps/rekaman.m4a", "swmaps/video.mp4"), files())
        assertArrayEquals(foto, File(media, "swmaps/foto 1.jpg").readBytes())
        assertArrayEquals(video, File(media, "swmaps/video.mp4").readBytes())
    }

    @Test fun aSecondImportOverwritesNothing() {
        val file = swmz()
        val r = read(file)
        ProjectImporter.import(db, r, setOf(0), color, media = file)
        File(media, "swmaps/foto 1.jpg").writeBytes(byteArrayOf(42)) // edited meanwhile
        ProjectImporter.import(db, r, setOf(0), color, media = file)
        assertEquals("swmaps/foto 1_2.jpg", values(1)[0]["Foto"])
        assertArrayEquals(byteArrayOf(42), File(media, "swmaps/foto 1.jpg").readBytes())
        assertArrayEquals(foto, File(media, "swmaps/foto 1_2.jpg").readBytes())
    }

    @Test fun withoutTheArchiveTheMediaAreCounted() {
        val file = swmz()
        val warnings = ProjectImporter.import(db, read(file), setOf(0), color)
        assertEquals("values whose file the archive has", 4, warnings.missing())
        assertEquals("foto 1.jpg", values()[0]["Foto"])
        assertTrue(files().isEmpty())
        // Not an archive at all: the same, no exception.
        assertEquals(4, ProjectImporter.import(db, read(file), setOf(0), color, media = swm()).missing())
        // Other formats bring no media.
        val other = ImportResult(ImportFormat.GEOJSON, read(file).layers, "", emptyList(), mediaNames = setOf("foto 1.jpg"))
        assertEquals(0, ProjectImporter.import(db, other, setOf(0), color, media = file).missing())
        assertTrue(files().isEmpty())
    }

    @Test fun namesFromTheArchiveStayInsideMedia() {
        val layer = ImportedLayer(
            "L", GeometryType.POINT, listOf(ImportedField("Foto", AttributeType.PHOTO)),
            listOf("evil.jpg", "a\u0001b:c?.jpg", "..", "x".repeat(300) + ".jpg").map { ImportedFeature("", "", null, mapOf("Foto" to it)) },
        )
        val file = SwMapsFiles.zip(
            File(dir, "x.swmz"), "Photos/../../../evil.jpg" to byteArrayOf(1), "Photos/a\u0001b:c?.jpg" to byteArrayOf(2),
            "Photos/.." to byteArrayOf(3), "Photos/" + "x".repeat(300) + ".jpg" to byteArrayOf(4), "evil.jpg" to byteArrayOf(5),
        )
        val names = setOf("evil.jpg", "a\u0001b:c?.jpg", "..", "x".repeat(300) + ".jpg")
        val warnings = ProjectImporter.import(db, ImportResult(ImportFormat.SWMAPS, listOf(layer), "", emptyList(), mediaNames = names), defaultColor = color, media = file)
        val v = values().map { it["Foto"] }
        assertEquals("only direct entries of Photos/ count", "evil.jpg", v[0])
        assertEquals("swmaps/a_b_c_.jpg", v[1])
        assertEquals("..", v[2])
        assertTrue(v[3]!!.startsWith("swmaps/xxx") && v[3]!!.endsWith(".jpg") && v[3]!!.toByteArray().size <= 220)
        assertEquals(2, warnings.missing())
        assertEquals(2, files().size)
        assertFalse(dir.walkTopDown().any { it.name == "evil.jpg" })
    }

    @Test fun sizesAreLimitedWhileCopying() {
        val big = ByteArray(3_000_000) // packs to a few kilobytes
        val file = SwMapsFiles.zip(File(dir, "bom.swmz"), "Photos/a.jpg" to big, "Photos/b.jpg" to ByteArray(600_000), "Photos/c.jpg" to ByteArray(600_000))
        val layer = ImportedLayer(
            "L", GeometryType.POINT, listOf(ImportedField("Foto", AttributeType.PHOTO)),
            listOf("a.jpg", "b.jpg", "c.jpg").map { ImportedFeature("", "", null, mapOf("Foto" to it)) },
        )
        val r = ImportResult(ImportFormat.SWMAPS, listOf(layer), "", emptyList(), mediaNames = setOf("a.jpg", "b.jpg", "c.jpg"))
        val warnings = ProjectImporter.import(db, r, setOf(0), color, file, MediaLimits(fileBytes = 1_000_000, totalBytes = 1_000_000))
        assertEquals(listOf("a.jpg", "swmaps/b.jpg", "c.jpg"), values().map { it["Foto"] })
        assertEquals(listOf("swmaps/b.jpg"), files())
        assertEquals(2, warnings.missing())
        val few = ProjectImporter.import(db, r, setOf(0), color, file, MediaLimits(files = 1))
        assertEquals(2, few.missing())
    }

    @Test fun aFailedImportTakesItsMediaAlong() {
        val file = swmz()
        val good = read(file).layers[0]
        // Read once whole (the media are copied then), it fails when the features are written.
        var reads = 0
        val bad = good.copy(
            features = object : AbstractList<ImportedFeature>() {
                override val size = 2
                override fun get(index: Int) = if (++reads <= size) good.features[0] else throw IllegalStateException("stop")
            },
        )
        val r = ImportResult(ImportFormat.SWMAPS, listOf(good, bad), "", emptyList(), mediaNames = setOf("foto 1.jpg", "rekaman.m4a", "video.mp4"))
        assertThrows(IllegalStateException::class.java) { ProjectImporter.import(db, r, defaultColor = color, media = file) }
        assertTrue(db.layers().isEmpty())
        assertTrue(files().isEmpty())
    }
}
