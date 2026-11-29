package app.map123.core.io.imports

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Format detection and limits across formats. */
class ImporterTest : ImportTest() {
    private fun detect(f: File, name: String = f.name) = Importer.detect(f, name)

    private fun zip(vararg names: String): ByteArray = ByteArrayOutputStream().also { b ->
        ZipOutputStream(b).use { z -> names.forEach { z.putNextEntry(ZipEntry(it)); z.write(1); z.closeEntry() } }
    }.toByteArray()

    private fun sqlite(name: String): File = File(dir, name).also { f ->
        SQLiteDatabase.openOrCreateDatabase(f, null).use { it.execSQL("CREATE TABLE a (b)") }
    }

    @Test fun contentWinsOverExtension() {
        for (name in listOf("salah.txt", "tanpa", "x.zip", "y.json")) {
            assertEquals(name, ImportFormat.KML, detect(fixture("patok.kml", "a"), name))
            assertEquals(name, ImportFormat.GPX, detect(fixture("patok.gpx", "a"), name))
            assertEquals(name, ImportFormat.GEOJSON, detect(fixture("patok_rfc7946.geojson", "a"), name))
            assertEquals(name, ImportFormat.GEOPACKAGE, detect(fixture("campur.gpkg", "a"), name))
            assertEquals(name, ImportFormat.SHAPEFILE, detect(fixture("shp_patok_utf8.zip", "a"), name))
            assertEquals(name, ImportFormat.SHAPEFILE, detect(fixture("shp_lepas/bidang_utm.shp", "a"), name))
            assertEquals(name, ImportFormat.CSV, detect(fixture("patok_xy.csv", "a"), name))
        }
    }

    @Test fun swMapsFilesAreToldFromGeoPackagesAndOtherZips() {
        assertEquals(ImportFormat.SWMAPS, detect(sqlite("a.swmaps")))
        assertEquals(ImportFormat.SWMAPS, detect(sqlite("a.swmt")))
        assertEquals(ImportFormat.SWMAPS, detect(file("a.swmz", zip("photos/a.jpg", "b.swmaps"))))
        assertEquals(ImportFormat.SWMAPS, detect(file("b.swmz", zip("x.kml", "data.db"))))
        assertEquals(ImportFormat.SWMAPS, detect(file("c", zip("b.swmaps"))))
        // A GeoPackage keeps its format whatever it is called.
        assertEquals(ImportFormat.GEOPACKAGE, detect(fixture("campur.gpkg", "d.swmaps")))
        assertEquals(ImportError.UNKNOWN_FORMAT, error(sqlite("e.swmaps")).error) // until t3c-sw is merged
    }

    @Test fun unknownThings() {
        assertNull(detect(file("a.zip", zip("a.txt"))))
        assertNull(detect(sqlite("b.db")))
        assertNull(detect(file("c.xml", "<html></html>")))
        assertNull(detect(file("d.json", """{"a":1}""").let { it.renameTo(File(dir, "d.x")); File(dir, "d.x") }))
        assertNull(detect(file("e.jpg", byteArrayOf(-1, -40, -1, -32, 0, 16))))
        assertNull(detect(file("f.shp", "bukan shp")))
        assertNull(detect(File(dir, "tidak_ada.kml")))
        assertNull(detect(dir))
        assertEquals(ImportError.UNKNOWN_FORMAT, error(file("e.jpg", byteArrayOf(-1, -40, -1, -32))).error)
        assertEquals(ImportError.CORRUPT, error(File(dir, "tidak_ada.kml")).error)
    }

    @Test fun filesOverTheLimitAreRefusedUnread() {
        fun big(name: String, head: ByteArray, size: Long) = File(dir, name).also { f -> RandomAccessFile(f, "rw").use { it.write(head); it.setLength(size) } }
        val head = """{"type":"FeatureCollection","features":[""".toByteArray()
        assertEquals(ImportError.TOO_LARGE, error(big("a.geojson", head, 200L * 1024 * 1024 + 1)).error)
        // SwMapsReader has limits of its own.
        assertEquals(ImportError.UNKNOWN_FORMAT, error(big("b.swmaps", "SQLite format 3\u0000".toByteArray(), 200L * 1024 * 1024 + 1)).error)
    }

    @Test fun layerNamesAreUnique() {
        val z = ByteArrayOutputStream().also { b ->
            ZipOutputStream(b).use { out ->
                for (folder in listOf("a", "b")) for (ext in listOf("shp", "dbf", "prj")) {
                    out.putNextEntry(ZipEntry("$folder/bidang.$ext"))
                    out.write(Fixtures.bytes("shp_lepas/bidang_utm.$ext"))
                    out.closeEntry()
                }
            }
        }.toByteArray()
        assertEquals(listOf("bidang", "bidang_2"), read(file("z.zip", z)).layers.map { it.name })
    }

    @Test fun largeFileIsReadInReasonableTime() {
        val f = File(dir, "besar.geojson")
        f.bufferedWriter().use { w ->
            w.write("""{"type":"FeatureCollection","features":[""")
            repeat(20_000) { i ->
                if (i > 0) w.write(",")
                w.write("""{"type":"Feature","properties":{"name":"N$i","a":$i,"b":"teks $i"},"geometry":{"type":"LineString","coordinates":[[107,-6],[107.1,-6.1],[107.2,-6.2],[107.3,-6.1]]}}""")
            }
            w.write("]}")
        }
        val start = System.nanoTime()
        assertEquals(20_000, read(f).layers.single().features.size)
        val seconds = (System.nanoTime() - start) / 1e9
        println("GeoJSON: 20000 lines in $seconds s")
        assertTrue("took $seconds s", seconds < 30)
    }
}
