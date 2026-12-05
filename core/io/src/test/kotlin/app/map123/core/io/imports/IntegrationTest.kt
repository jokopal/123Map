package app.map123.core.io.imports

import app.map123.core.io.ExportFormat
import app.map123.core.io.ExportOptions
import app.map123.core.io.Exporter
import app.map123.core.io.imports.swmaps.SwMapsFiles
import app.map123.core.io.imports.swmaps.SwMapsFiles.feature2
import app.map123.core.io.imports.swmaps.SwMapsFiles.field2
import app.map123.core.io.imports.swmaps.SwMapsFiles.layer2
import app.map123.core.io.imports.swmaps.SwMapsFiles.point
import app.map123.core.io.imports.swmaps.SwMapsFiles.value2
import app.map123.core.model.GeometryType
import app.map123.core.storage.ProjectStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/** The SW Maps reader, Importer, OverlayWriter, ProjectImporter and Exporter together. */
class IntegrationTest : ImportTest() {
    private var n = 0

    private fun swm(): File = SwMapsFiles.db(File(dir, "src${n++}.db"), 115, SwMapsFiles.V2) {
        layer2("l", "Patok", "POINT")
        field2("f", "l", "Kode", "TEXT")
        field2("p", "l", "Foto", "PHOTO")
        feature2("a", "l", "P1", "batas")
        point("a", 0, -6.9, 107.6, 701.5)
        value2("a", "f", "BPN-01")
        value2("a", "p", "../../../rahasia.jpg", "PHOTO")
        layer2("g", "Bidang", "POLYGON")
        feature2("b", "g", "Belum selesai")
        point("b", 0, -6.9, 107.6)
        point("b", 1, -6.91, 107.6)
        feature2("c", "g", "Utuh")
        listOf(-6.9 to 107.6, -6.91 to 107.6, -6.91 to 107.61).forEachIndexed { i, (lat, lon) -> point("c", i, lat, lon) }
    }

    private fun swmz(name: String) = SwMapsFiles.zip(File(dir, name), "Projects/a.swm2" to swm().readBytes(), "Photos/rahasia.jpg" to byteArrayOf(1))

    @Test fun swMapsIsFoundByContentUnderAnyName() {
        assertEquals(ImportFormat.SWMAPS, Importer.detect(swmz("x.swmz"), "x.swmz"))
        assertEquals("WhatsApp and mail lose the extension", ImportFormat.SWMAPS, Importer.detect(swmz("y"), "document.zip"))
        assertEquals(ImportFormat.SWMAPS, Importer.detect(swm(), "tanpa ekstensi"))
    }

    @Test fun swMapsGoesAllTheWayThroughAProject() {
        val result = Importer.read(swmz("Desa.swmz"), "Desa.swmz")
        assertEquals(ImportFormat.SWMAPS, result.format)
        assertEquals(listOf("Patok", "Bidang"), result.layers.map { it.name })
        ProjectStore(File(dir, "projects"), "dev").create("P").use { db ->
            ProjectImporter.import(db, result, defaultColor = 0xFF123456.toInt())
            val (patok, bidang) = db.layers()
            val p1 = db.features(patok.meta.uuid).single()
            assertEquals(listOf(-6.9, 107.6), p1.vertices.single().let { listOf(it.lat, it.lon) })
            assertTrue(p1.attributes.any { it.value == "BPN-01" })
            assertTrue(db.features(bidang.meta.uuid).map { it.vertices.size }.sorted() == listOf(2, 3))
            // The photo was not imported: exporting must neither fail nor reach outside the project.
            File(dir, "rahasia.jpg").writeBytes(byteArrayOf(9))
            for (format in ExportFormat.entries) {
                val epsg = if (format == ExportFormat.DXF) 32748 else 4326 // DXF needs a projected CRS
                val files = Exporter.export(db, format, ExportOptions(epsg = epsg), File(dir, "out-$format"))
                assertTrue("$format", files.isNotEmpty())
                if (format == ExportFormat.KMZ) ZipFile(files.single()).use { z -> assertTrue(z.entries().asSequence().none { "rahasia" in it.name }) }
            }
        }
    }

    /** Overlays of every fixture and of the SW Maps file, for scripts/verify-import.sh (GDAL reads them). */
    @Test fun writeOverlaysForGdal() {
        val out = File("build/overlay-sample").apply { deleteRecursively(); mkdirs() }
        var written = 0
        fun write(prefix: String, result: ImportResult) = result.layers.forEachIndexed { i, l ->
            val file = File(out, "${prefix}_$i.geojson")
            OverlayWriter.write(l, file)
            File(out, "${prefix}_$i.expected").writeText("${l.features.size} ${l.features.count { it.geometry != null }} ${l.geometryType}")
            written++
        }
        for (f in File("src/test/resources/imports").walk().filter { it.isFile }.sorted()) {
            val result = try {
                Importer.read(f, f.name)
            } catch (_: ImportException) {
                continue // fixtures that need a choice or are broken on purpose
            }
            write(f.name.replace('.', '_'), result)
        }
        val sw = Importer.read(swmz("o.swmz"), "o.swmz")
        write("swmaps", sw)
        assertTrue(sw.layers.any { it.geometryType == GeometryType.POLYGON })
        assertTrue("$written", written > 15)
    }
}
