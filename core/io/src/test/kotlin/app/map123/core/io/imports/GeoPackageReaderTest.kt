package app.map123.core.io.imports

import android.database.sqlite.SQLiteDatabase
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GeoPackageReaderTest : ImportTest() {
    /** A minimal GeoPackage; [fill] adds the feature tables. */
    private fun gpkg(name: String, fill: (SQLiteDatabase) -> Unit): File {
        val f = File(dir, name)
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("PRAGMA application_id=1196444487")
            db.execSQL("CREATE TABLE gpkg_spatial_ref_sys (srs_name TEXT, srs_id INTEGER PRIMARY KEY, organization TEXT, organization_coordsys_id INTEGER, definition TEXT)")
            db.execSQL("INSERT INTO gpkg_spatial_ref_sys VALUES ('u', -1, 'NONE', -1, 'undefined'), ('g', 0, 'NONE', 0, 'undefined'), ('w', 4326, 'EPSG', 4326, '')")
            db.execSQL("CREATE TABLE gpkg_contents (table_name TEXT PRIMARY KEY, data_type TEXT, identifier TEXT, srs_id INTEGER)")
            db.execSQL("CREATE TABLE gpkg_geometry_columns (table_name TEXT, column_name TEXT, geometry_type_name TEXT, srs_id INTEGER, z INTEGER, m INTEGER)")
            fill(db)
        }
        return f
    }

    private fun q(name: String) = "\"" + name.replace("\"", "\"\"") + "\""

    private fun SQLiteDatabase.layer(table: String, srs: Int = 4326, type: String = "GEOMETRY", columns: String = "") {
        execSQL("CREATE TABLE ${q(table)} (fid INTEGER PRIMARY KEY, geom BLOB$columns)")
        register(table, srs, type)
    }

    private fun SQLiteDatabase.register(table: String, srs: Int = 4326, type: String = "GEOMETRY") {
        execSQL("INSERT INTO gpkg_contents VALUES (?, 'features', ?, ?)", arrayOf<Any>(table, table, srs))
        execSQL("INSERT INTO gpkg_geometry_columns VALUES (?, 'geom', ?, ?, 0, 0)", arrayOf<Any>(table, type, srs))
    }

    private fun gp(wkb: ByteArray, flags: Int = 1, srs: Int = 4326): ByteArray =
        ByteBuffer.allocate(8 + wkb.size).order(ByteOrder.LITTLE_ENDIAN).put('G'.code.toByte()).put('P'.code.toByte()).put(0).put(flags.toByte()).putInt(srs).put(wkb).array()

    private fun pointWkb(x: Double, y: Double) = ByteBuffer.allocate(21).order(ByteOrder.LITTLE_ENDIAN).put(1).putInt(1).putDouble(x).putDouble(y).array()

    private fun lineWkb(n: Int) = ByteBuffer.allocate(9 + 16 * n).order(ByteOrder.LITTLE_ENDIAN).put(1).putInt(2).putInt(n)
        .apply { repeat(n) { putDouble(107 + it * 1e-6).putDouble(-6.0) } }.array()

    @Test fun layersOfSeveralKindsAndCrs() {
        val r = readFixture("campur.gpkg")
        assertEquals(ImportFormat.GEOPACKAGE, r.format)
        assertEquals(setOf("patok", "bidang", "jalan"), r.layers.map { it.name }.toSet())
        assertEquals(setOf("EPSG:4326", "EPSG:32748", "EPSG:23834"), r.crs.split(", ").toSet())
        val patok = r.layer("patok")
        assertEquals(GeometryType.POINT, patok.geometryType)
        assertEquals(
            listOf("kode" to AttributeType.TEXT, "tinggi" to AttributeType.NUMERIC, "jumlah" to AttributeType.NUMERIC, "ket" to AttributeType.TEXT),
            patok.fields.map { it.name to it.type },
        )
        assertEquals(mapOf("kode" to "001", "tinggi" to "701.5", "jumlah" to "3", "ket" to "Désa Cibiru, \"blok A\""), patok.features[0].attributes)
        assertEquals("P1", patok.features[0].name)
        assertPoint(-6.9147, 107.6098, (patok.features[0].geometry as ImportedGeometry.Points).points.single())
        val bidang = r.layer("bidang")
        assertEquals(listOf(4, 4), (bidang.features[0].geometry as ImportedGeometry.Polygons).polygons.single().map { it.size })
        assertEquals(listOf(listOf(3), listOf(4, 3)), (bidang.features[1].geometry as ImportedGeometry.Polygons).polygons.map { p -> p.map { it.size } })
        assertPoint(-6.92, 107.60, (bidang.features[0].geometry as ImportedGeometry.Polygons).polygons[0][0][0])
        val jalan = r.layer("jalan")
        assertEquals(listOf(700.5, 701.5, 702.5), (jalan.features[0].geometry as ImportedGeometry.Lines).lines.single().map { it.height })
        // The ID74 layer is left out, with the reason.
        val left = r.warnings.single { it.kind == ImportWarningKind.UNSUPPORTED_CONTENT }
        assertEquals(3, left.count)
        assertTrue(left.detail, left.detail.contains("id74") && left.detail.contains("23888"))
    }

    @Test fun onlyAnUnsupportedLayerIsAnError() {
        assertEquals(ImportError.CRS_UNSUPPORTED, error(fixture("id74.gpkg")).error)
    }

    @Test fun theFileIsNeverChanged() {
        val f = fixture("campur.gpkg")
        read(f)
        assertArrayEquals(Fixtures.bytes("campur.gpkg"), f.readBytes())
        assertEquals(listOf("campur.gpkg"), dir.list()!!.toList())
    }

    @Test fun walModeFileIsReadable() {
        val bytes = Fixtures.bytes("campur.gpkg")
        bytes[18] = 2
        bytes[19] = 2
        assertEquals(3, read(file("wal.gpkg", bytes)).layers.size)
    }

    @Test fun detectedWithoutExtension() {
        assertEquals(ImportFormat.GEOPACKAGE, Importer.detect(fixture("campur.gpkg", "data"), "data"))
    }

    @Test fun geometryCollectionsEmptiesAndNulls() {
        val f = gpkg("g.gpkg") { db ->
            db.layer("t", columns = ", nama TEXT")
            val collection = ByteBuffer.allocate(9 + 21 + 41).order(ByteOrder.LITTLE_ENDIAN).put(1).putInt(7).putInt(2).put(pointWkb(107.0, -6.0)).put(lineWkb(2)).array()
            val emptyPoint = gp(pointWkb(Double.NaN, Double.NaN), flags = 0x11)
            for ((i, g) in listOf(gp(collection), emptyPoint, null, gp(pointWkb(107.0, -6.0))).withIndex()) {
                db.execSQL("INSERT INTO t (geom, nama) VALUES (?, ?)", arrayOf<Any?>(g, "f$i"))
            }
        }
        val r = read(f)
        assertEquals(listOf("t_point", "t_line"), r.layers.map { it.name })
        assertEquals(listOf("f0", "f1", "f2", "f3"), r.layers[0].features.map { it.name })
        assertEquals(2, r.warned(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY))
    }

    @Test fun bigEndianIsoZAndEwkbZ() {
        val be = ByteBuffer.allocate(29).order(ByteOrder.BIG_ENDIAN).put(0).putInt(1001).putDouble(107.0).putDouble(-6.0).putDouble(5.0).array()
        val ewkb = ByteBuffer.allocate(29).order(ByteOrder.LITTLE_ENDIAN).put(1).putInt(0x80000001.toInt()).putDouble(107.0).putDouble(-6.0).putDouble(6.0).array()
        val m = ByteBuffer.allocate(29).order(ByteOrder.LITTLE_ENDIAN).put(1).putInt(2001).putDouble(107.0).putDouble(-6.0).putDouble(7.0).array()
        val f = gpkg("z.gpkg") { db ->
            db.layer("t")
            for (g in listOf(be, ewkb, m)) db.execSQL("INSERT INTO t (geom) VALUES (?)", arrayOf<Any>(gp(g)))
        }
        assertEquals(listOf(5.0, 6.0, null), read(f).layers.single().features.map { (it.geometry as ImportedGeometry.Points).points.single().height })
    }

    /** Geometries larger than a cursor window (2 MB) are read in pieces. */
    @Test fun hugeGeometryAndHugeTexts() {
        val n = 200_000
        val f = gpkg("h.gpkg") { db ->
            db.layer("t", columns = ", a TEXT, b BLOB")
            db.execSQL("INSERT INTO t (geom, a, b) VALUES (?, ?, ?)", arrayOf<Any>(gp(lineWkb(n)), "é".repeat(500_000), ByteArray(3_000_000)))
            db.execSQL("INSERT INTO t (geom, a) VALUES (?, 'x')", arrayOf<Any>(gp(lineWkb(2))))
        }
        val r = read(f)
        assertEquals(n, (r.layers.single().features[0].geometry as ImportedGeometry.Lines).lines.single().size)
        assertEquals("x", r.layers.single().features[1].attributes["a"])
        assertTrue(r.warned(ImportWarningKind.UNSUPPORTED_CONTENT) >= 2) // the cut text and the blob column
    }

    @Test fun crsByDefinitionAndUndefined() {
        val wkt = org.json.JSONObject(Fixtures.text("wkt.json")).getString("32748:wkt_esri")
        val f = gpkg("c.gpkg") { db ->
            db.execSQL("INSERT INTO gpkg_spatial_ref_sys VALUES ('lokal', 100001, 'LOKAL', 1, ?)", arrayOf(wkt))
            db.layer("t", srs = 100001)
            db.execSQL("INSERT INTO t (geom) VALUES (?)", arrayOf<Any>(gp(pointWkb(788404.624328204, 9234889.54893421))))
        }
        assertEquals("EPSG:32748", read(f).crs)
        val u = gpkg("u.gpkg") { db ->
            db.layer("t", srs = -1)
            db.execSQL("INSERT INTO t (geom) VALUES (?)", arrayOf<Any>(gp(pointWkb(788404.6, 9234889.5))))
        }
        assertEquals(ImportError.CRS_NEEDED, error(u).error)
        assertEquals("EPSG:32748", read(u, ImportOptions(epsg = 32748)).crs)
    }

    /** A view or virtual table could hide an endless query. */
    @Test fun viewsAreNotRead() {
        val f = gpkg("v.gpkg") { db ->
            db.layer("t")
            db.execSQL("INSERT INTO t (geom) VALUES (?)", arrayOf<Any>(gp(pointWkb(107.0, -6.0))))
            db.execSQL("CREATE VIEW jebakan AS WITH RECURSIVE c(fid) AS (SELECT 1 UNION ALL SELECT fid + 1 FROM c) SELECT fid, NULL AS geom FROM c")
            db.register("jebakan")
        }
        val r = read(f)
        assertEquals(listOf("t"), r.layers.map { it.name })
        assertEquals(1, r.warned(ImportWarningKind.UNSUPPORTED_CONTENT))
    }

    @Test fun oddTableAndColumnNames() {
        val odd = "a \"b\"; DROP TABLE x"
        val f = gpkg("o.gpkg") { db ->
            db.layer(odd, columns = ", ${q("kolom \"1\"")} REAL, \"select\" TEXT")
            db.execSQL("INSERT INTO ${q(odd)} (geom, ${q("kolom \"1\"")}, \"select\") VALUES (?, 1.50, 's')", arrayOf<Any>(gp(pointWkb(107.0, -6.0))))
        }
        assertEquals(mapOf("kolom \"1\"" to "1.5", "select" to "s"), read(f).layers.single().features.single().attributes)
    }

    @Test fun valueKinds() {
        val f = gpkg("k.gpkg") { db ->
            db.layer("t", columns = ", i INTEGER, r REAL, d DATE, b BOOLEAN, nik INTEGER, t TEXT(5)")
            db.execSQL("INSERT INTO t (geom, i, r, d, b, nik, t) VALUES (?, 12, 0.1, '2026-01-31', 1, 3273010101900001, 'x')", arrayOf<Any>(gp(pointWkb(107.0, -6.0))))
        }
        val l = read(f).layers.single()
        assertEquals(mapOf("i" to "12", "r" to "0.1", "d" to "2026-01-31", "b" to "1", "nik" to "3273010101900001", "t" to "x"), l.features.single().attributes)
        assertEquals(
            listOf(AttributeType.NUMERIC, AttributeType.NUMERIC, AttributeType.TEXT, AttributeType.NUMERIC, AttributeType.TEXT, AttributeType.TEXT),
            l.fields.map { it.type },
        )
    }

    @Test fun brokenGeometriesAreCorrupt() {
        fun geometry(g: ByteArray): ImportError? {
            val f = gpkg("b${System.nanoTime()}.gpkg") { db ->
                db.layer("t")
                db.execSQL("INSERT INTO t (geom) VALUES (?)", arrayOf<Any>(g))
            }
            return runCatching { read(f) }.exceptionOrNull().let { (it as ImportException).error }
        }
        assertEquals(ImportError.CORRUPT, geometry(byteArrayOf(1, 2, 3)))
        assertEquals(ImportError.CORRUPT, geometry(gp(lineWkb(2).copyOf(20))))
        val lying = lineWkb(2).also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(5, Int.MAX_VALUE) }
        assertEquals(ImportError.CORRUPT, geometry(gp(lying)))
        val negative = lineWkb(2).also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(5, -2) }
        assertEquals(ImportError.CORRUPT, geometry(gp(negative)))
        val deep = ByteBuffer.allocate(9 * 50_000).order(ByteOrder.LITTLE_ENDIAN).apply { repeat(50_000) { put(1).putInt(7).putInt(1) } }.array()
        assertEquals(ImportError.CORRUPT, geometry(gp(deep)))
    }

    @Test fun otherDatabasesAreNotGeoPackages() {
        val f = File(dir, "x.db")
        SQLiteDatabase.openOrCreateDatabase(f, null).use { it.execSQL("CREATE TABLE a (b)") }
        assertEquals(ImportError.UNKNOWN_FORMAT, error(f).error)
        val empty = gpkg("e.gpkg") { }
        assertEquals(ImportError.EMPTY, error(empty).error)
        assertEquals(ImportError.CORRUPT, error(file("z.gpkg", "SQLite format 3\u0000".toByteArray() + ByteArray(500))).error)
    }

    @Test fun truncatedAndCorruptedFilesGiveImportExceptions() {
        val errors = fuzz(Fixtures.bytes("id74.gpkg"), "fuzz.gpkg", steps = 40)
        assertTrue(errors.toString(), errors.none { it == null })
        fuzz(Fixtures.bytes("campur.gpkg"), "fuzz2.gpkg", steps = 40)
    }
}
