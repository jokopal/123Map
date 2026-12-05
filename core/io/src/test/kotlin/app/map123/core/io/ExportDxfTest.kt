package app.map123.core.io

import app.map123.core.geo.Crs
import app.map123.core.model.GeometryType
import app.map123.core.storage.ProjectStore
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
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.file.Files

/** E-01: DXF R12, checked here by its group codes and in scripts/verify-export.sh by GDAL. */
@RunWith(RobolectricTestRunner::class)
class ExportDxfTest {
    private lateinit var root: File
    private lateinit var out: File
    private lateinit var sample: SampleProject

    @Before fun setUp() {
        root = Files.createTempDirectory("export").toFile()
        out = File(root, "out")
        var now = 1_764_300_000_000L
        sample = SampleProject(ProjectStore(File(root, "projects"), "dev") { now++ })
    }

    @After fun tearDown() {
        sample.db.close()
        root.deleteRecursively()
    }

    private fun export(options: ExportOptions = ExportOptions(epsg = 32748)) = Exporter.export(sample.db, ExportFormat.DXF, options, out)

    /** Group code and value pairs. */
    private fun pairs(f: File): List<Pair<Int, String>> {
        val lines = f.readText(Charsets.ISO_8859_1).split("\r\n")
        return (0 until lines.size - 1 step 2).map { lines[it].trim().toInt() to lines[it + 1] }
    }

    /** Entities as lists of pairs, each starting with its 0 pair. */
    private fun entities(p: List<Pair<Int, String>>): List<List<Pair<Int, String>>> {
        val start = p.indexOf(2 to "ENTITIES")
        val end = p.subList(start, p.size).indexOf(0 to "ENDSEC") + start
        val out = ArrayList<MutableList<Pair<Int, String>>>()
        for (pair in p.subList(start + 1, end)) if (pair.first == 0) out += mutableListOf(pair) else out.last() += pair
        return out
    }

    private fun List<Pair<Int, String>>.value(code: Int) = first { it.first == code }.second

    private fun fixed(d: Double) = BigDecimal(d).setScale(4, RoundingMode.HALF_EVEN).toPlainString()

    @Test fun oneR12FileWithLayersPointsPolylinesAndTexts() {
        val files = export()
        assertEquals(listOf("Contoh_Ekspor.dxf", "Contoh_Ekspor_crs.txt"), files.map { it.name })
        val p = pairs(files[0])
        assertEquals(0 to "SECTION", p.first())
        assertEquals(0 to "EOF", p.last())
        assertEquals("AC1009", p[p.indexOf(9 to "\$ACADVER") + 1].second)
        val layerTable = p.subList(p.indexOf(2 to "LAYER"), p.size)
        val layers = layerTable.subList(0, layerTable.indexOf(0 to "ENDTAB")).filter { it.first == 2 }.map { it.second }.drop(1)
        assertEquals(listOf("0", "PATOK_BATAS", "JALAN", "BIDANG_TANAH", "TRACKS"), layers)

        val e = entities(p)
        assertEquals(mapOf("POINT" to 3, "POLYLINE" to 3, "VERTEX" to 3 + 4 + 4, "SEQEND" to 3, "TEXT" to 6), e.groupingBy { it[0].second }.eachCount())
        val p1 = e.first { it[0].second == "POINT" }
        val xy = Crs.fromWgs84(32748, -6.9148, 107.6099)!!
        assertEquals("PATOK_BATAS", p1.value(8))
        assertEquals(fixed(xy.x), p1.value(10))
        assertEquals(fixed(xy.y), p1.value(20))
        assertEquals("687.245", p1.value(30)) // orthometric height
        val polylines = e.filter { it[0].second == "POLYLINE" }
        assertEquals(listOf("JALAN" to "0", "BIDANG_TANAH" to "1", "TRACKS" to "0"), polylines.map { it.value(8) to it.value(70) }) // 1: closed
        val texts = e.filter { it[0].second == "TEXT" }
        assertEquals(listOf("P1", "P2", "P3", "Ruas 1", "Bidang 1", "Track pagi"), texts.map { it.value(1) })
        assertTrue(texts.all { it.value(40).toDouble() > 0 })
        assertTrue(files[1].readText().startsWith("EPSG:32748"))
    }

    @Test fun textCodesAndLayerNames() {
        val id = sample.db.addLayer("Patok-batas é", GeometryType.POINT, 0xFF2E7D32.toInt()).meta.uuid
        val f = sample.db.newFeature(id, "Tugu é – 50%%d ^J \\P").meta.uuid
        sample.db.appendVertex(id, f, sample.db.features(sample.patok.meta.uuid)[0].vertices[0])
        val file = export().first()
        assertTrue(file.readBytes().none { (it.toInt() and 0xFF) in 128..159 })
        val e = entities(pairs(file))
        val text = e.single { it[0].second == "TEXT" && it.value(8) == "PATOK-BATAS__" }
        assertEquals("Tugu é \\U+2013 50%%%%%%d ^ J \\P", text.value(1))
        assertEquals("PATOK-BATAS__", text.value(8))
    }

    @Test fun layerNamesAreUniqueAndColoursNearest() {
        sample.db.addLayer("patok batas", GeometryType.POINT, 0xFFFF0000.toInt())
        val p = pairs(export().first())
        val layerTable = p.subList(p.indexOf(2 to "LAYER"), p.size)
        val names = layerTable.filter { it.first == 2 }.map { it.second }
        assertTrue(names.containsAll(listOf("PATOK_BATAS", "PATOK_BATAS_2")))
        val colours = layerTable.zipWithNext().filter { it.first.first == 2 }.associate { it.first.second to layerTable[layerTable.indexOf(it.first) + 2].second }
        assertEquals("1", colours["PATOK_BATAS_2"]) // pure red
        assertEquals("2", colours["JALAN"]) // 0xE5A50A, an orange: nearer yellow than red in hue
        assertEquals("3", colours["BIDANG_TANAH"]) // a dull green stays green
        assertEquals("6", colours["PATOK_BATAS"]) // 0x4A1F5E, a purple
    }

    @Test fun degreesAreRefused() {
        val e = assertThrows(ExportException::class.java) { export(ExportOptions()) }
        assertEquals(ExportError.CRS_NOT_PROJECTED, e.error)
        assertFalse(out.exists())
    }

    @Test fun aciOfTheNineStandardColours() {
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9), listOf(0xFF0000, 0xFFFF00, 0x00FF00, 0x00FFFF, 0x0000FF, 0xFF00FF, 0xFFFFFF, 0x808080, 0xC0C0C0).map { DxfWriter.aci(it) })
        assertEquals(7, DxfWriter.aci(0x000000)) // black and white are one colour in CAD
    }
}
