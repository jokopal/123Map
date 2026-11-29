package app.map123.core.io.imports

import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ShapefileReaderTest : ImportTest() {
    /** Files of a fixture zip by extension. */
    private fun unzip(name: String): Map<String, ByteArray> = buildMap {
        ZipInputStream(Fixtures.bytes(name).inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                put(e.name.substringAfterLast('.'), z.readBytes())
            }
        }
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { z ->
            for ((name, data) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
    }.toByteArray()

    private fun le(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)

    /** A .shp of one shape type; each record is the content after the shape type. */
    private fun shp(type: Int, vararg records: ByteArray?): ByteArray {
        val total = 100 + records.sumOf { 8 + 4 + (it?.size ?: 0) }
        val b = ByteBuffer.allocate(total)
        b.putInt(9994)
        b.position(24)
        b.putInt(total / 2)
        b.order(ByteOrder.LITTLE_ENDIAN).putInt(1000).putInt(type)
        b.position(100)
        records.forEachIndexed { i, r ->
            b.order(ByteOrder.BIG_ENDIAN).putInt(i + 1).putInt((4 + (r?.size ?: 0)) / 2)
            b.order(ByteOrder.LITTLE_ENDIAN).putInt(if (r == null) 0 else type)
            r?.let { b.put(it) }
        }
        return b.array()
    }

    private fun poly(vararg rings: List<Pair<Double, Double>>): ByteArray {
        val n = rings.sumOf { it.size }
        val b = ByteBuffer.allocate(32 + 8 + 4 * rings.size + 16 * n).order(ByteOrder.LITTLE_ENDIAN)
        repeat(4) { b.putDouble(0.0) }
        b.putInt(rings.size).putInt(n)
        var start = 0
        rings.forEach { b.putInt(start); start += it.size }
        rings.forEach { r -> r.forEach { (x, y) -> b.putDouble(x).putDouble(y) } }
        return b.array()
    }

    private fun square(x: Double, y: Double, s: Double, clockwise: Boolean): List<Pair<Double, Double>> {
        val ccw = listOf(x to y, x + s to y, x + s to y + s, x to y + s, x to y)
        return if (clockwise) ccw.reversed() else ccw
    }

    @Test fun zippedPoints() {
        val r = readFixture("shp_patok_utf8.zip")
        assertEquals(ImportFormat.SHAPEFILE, r.format)
        assertEquals("EPSG:4326", r.crs)
        assertEquals(emptyList<ImportWarning>(), r.warnings)
        val l = r.layers.single()
        assertEquals("patok_utf8", l.name)
        assertEquals(GeometryType.POINT, l.geometryType)
        assertEquals(
            listOf("kode" to AttributeType.TEXT, "tinggi" to AttributeType.NUMERIC, "jumlah" to AttributeType.NUMERIC, "ket" to AttributeType.TEXT),
            l.fields.map { it.name to it.type },
        )
        assertEquals(listOf("P1", "P2", "P3"), l.features.map { it.name })
        assertEquals(mapOf("kode" to "001", "tinggi" to "701.5", "jumlah" to "3", "ket" to "Désa Cibiru, \"blok A\""), l.features[0].attributes)
        assertEquals(setOf("kode", "ket"), l.features[2].attributes.keys)
        assertPoint(-6.9147, 107.6098, (l.features[0].geometry as ImportedGeometry.Points).points.single())
    }

    @Test fun codepages() {
        val cpg = readFixture("shp_patok_cp1252.zip")
        assertEquals("Désa Cibiru, \"blok A\"", cpg.layers[0].features[0].attributes["ket"])
        assertEquals(0, cpg.warned(ImportWarningKind.ENCODING_GUESSED))
        // Without .cpg the dbf header's language byte tells.
        assertEquals("Désa Cibiru, \"blok A\"", readFixture("shp_patok_nocpg.zip").layers[0].features[0].attributes["ket"])
        // Without both: UTF-8 if it fits, else Windows-1252.
        val f = unzip("shp_patok_nocpg.zip")
        val dbf = f.getValue("dbf").also { it[29] = 0 }
        val guessed = read(file("g.zip", zip("a.shp" to f.getValue("shp"), "a.dbf" to dbf, "a.prj" to f.getValue("prj"))))
        assertEquals("Désa Cibiru, \"blok A\"", guessed.layers[0].features[0].attributes["ket"])
        assertEquals(1, guessed.warned(ImportWarningKind.ENCODING_GUESSED))
        val u = unzip("shp_patok_utf8.zip")
        val unknown = read(file("u.zip", zip("a.shp" to u.getValue("shp"), "a.dbf" to u.getValue("dbf"), "a.prj" to u.getValue("prj"), "a.cpg" to "nonsense".toByteArray())))
        assertEquals("Désa Cibiru, \"blok A\"", unknown.layers[0].features[0].attributes["ket"])
    }

    @Test fun zipWithSeveralLayersInAFolder() {
        val r = readFixture("shp_dua_layer.zip")
        assertEquals(listOf("bidang_utm", "jalan_tm3"), r.layers.map { it.name }.sorted())
        assertEquals(setOf("EPSG:32748", "EPSG:23834"), r.crs.split(", ").toSet())
        assertEquals(listOf("EPSG:23834"), r.warnings.filter { it.kind == ImportWarningKind.DATUM_ASSUMED_WGS84 }.map { it.detail })
        val jalan = r.layer("jalan_tm3")
        val one = (jalan.features[0].geometry as ImportedGeometry.Lines).lines.single()
        assertPoint(-6.91, 107.6, one[0])
        assertEquals(listOf(700.5, 701.5, 702.5), one.map { it.height })
        assertEquals(2, (jalan.features[1].geometry as ImportedGeometry.Lines).lines.size)
        val bidang = r.layer("bidang_utm")
        val p1 = (bidang.features[0].geometry as ImportedGeometry.Polygons).polygons.single()
        assertEquals(listOf(4, 4), p1.map { it.size })
        val p2 = (bidang.features[1].geometry as ImportedGeometry.Polygons).polygons
        assertEquals(setOf(listOf(3), listOf(4, 3)), p2.map { p -> p.map { it.size } }.toSet())
        val lats = p1[0].map { it.lat }
        assertEquals(-6.92, lats.min(), 1e-9)
        assertEquals(-6.90, lats.max(), 1e-9)
    }

    @Test fun looseFilesNextToEachOther() {
        for (ext in listOf("shp", "dbf", "shx", "prj")) fixture("shp_lepas/bidang_utm.$ext")
        val r = read(File(dir, "bidang_utm.shp"))
        assertEquals("EPSG:32748", r.crs)
        assertEquals(listOf("Bidang 1", "Bidang 2"), r.layers.single().features.map { it.name })
    }

    /** The app may copy the .shp under another name and the sidecars under their own, in any case. */
    @Test fun sidecarsAreFoundByDisplayNameAndIgnoringCase() {
        val f = fixture("shp_lepas/bidang_utm.shp", "salinan.tmp")
        fixture("shp_lepas/bidang_utm.dbf", "BIDANG_UTM.DBF")
        fixture("shp_lepas/bidang_utm.prj", "Bidang_UTM.Prj")
        val r = Importer.read(f, "bidang_utm.shp")
        assertEquals("EPSG:32748", r.crs)
        assertEquals("Bidang 1", r.layers.single().features[0].name)
        assertEquals("bidang_utm", r.layers.single().name)
    }

    @Test fun shpAloneGivesGeometryOnly() {
        val f = fixture("shp_lepas/bidang_utm.shp")
        val e = error(f)
        assertEquals(ImportError.CRS_NEEDED, e.error)
        assertTrue(e.sampleX!! > 700_000 && e.sampleY!! > 9_000_000)
        val l = read(f, ImportOptions(epsg = 32748)).layers.single()
        assertEquals(2, l.features.size)
        assertEquals(emptyList<ImportedField>(), l.fields)
        assertEquals(ImportError.CRS_NEEDED, error(fixture("shp_tanpa_prj.zip")).error)
        assertEquals("EPSG:32748", readFixture("shp_tanpa_prj.zip", ImportOptions(epsg = 32748)).crs)
    }

    @Test fun degreesWithoutPrjAreAssumedWgs84WithAWarning() {
        val f = unzip("shp_patok_utf8.zip")
        val r = read(file("d.zip", zip("a.shp" to f.getValue("shp"), "a.dbf" to f.getValue("dbf"))))
        assertEquals("EPSG:4326", r.crs)
        assertEquals(3, r.warned(ImportWarningKind.DATUM_ASSUMED_WGS84))
    }

    @Test fun otherDatumIsRefused() {
        val e = error(fixture("shp_id74.zip"))
        assertEquals(ImportError.CRS_UNSUPPORTED, e.error)
        assertTrue(e.detail, e.detail.contains("1974"))
    }

    @Test fun pointZmKeepsHeightAndSrgiWarns() {
        val r = readFixture("shp_patok_zm.zip")
        assertEquals("EPSG:9470", r.crs)
        assertEquals(3, r.warned(ImportWarningKind.DATUM_ASSUMED_WGS84))
        assertEquals(0.0, (r.layers[0].features[0].geometry as ImportedGeometry.Points).points[0].height!!, 0.0)
    }

    @Test fun holesGoToTheOuterRingAroundThem() {
        val content = poly(
            square(0.0, 0.0, 10.0, clockwise = true), square(20.0, 0.0, 10.0, clockwise = true),
            square(22.0, 2.0, 2.0, clockwise = false), square(2.0, 2.0, 2.0, clockwise = false), square(24.5, 5.0, 1.0, clockwise = false),
        )
        val g = read(file("h.shp", shp(5, content))).layers.single().features.single().geometry as ImportedGeometry.Polygons
        assertEquals(listOf(2, 3), g.polygons.map { it.size })
        assertEquals(2.0, g.polygons[0][1].minOf { it.lon }, 0.0)
    }

    @Test fun polygonWithReversedRingsIsStillAPolygon() {
        val g = read(file("r.shp", shp(5, poly(square(0.0, 0.0, 10.0, clockwise = false))))).layers.single().features.single().geometry
        assertEquals(1, (g as ImportedGeometry.Polygons).polygons.size)
    }

    @Test fun holeInAnIslandInALakeGoesToTheIsland() {
        val content = poly(
            square(0.0, 0.0, 10.0, true), square(1.0, 1.0, 8.0, false), square(2.0, 2.0, 6.0, true), square(3.0, 3.0, 1.0, false),
        )
        val g = read(file("i.shp", shp(5, content))).layers.single().features.single().geometry as ImportedGeometry.Polygons
        assertEquals(listOf(listOf(0.0, 1.0), listOf(2.0, 3.0)), g.polygons.map { p -> p.map { r -> r.minOf { it.lon } } })
    }

    @Test fun partWrittenTheWrongWayRoundIsNotAHole() {
        val g = read(file("w.shp", shp(5, poly(square(0.0, 0.0, 1.0, true), square(5.0, 0.0, 1.0, false))))).layers.single().features.single().geometry
        assertEquals(listOf(1, 1), (g as ImportedGeometry.Polygons).polygons.map { it.size })
    }

    @Test fun nullShapesAndMultipatch() {
        val r = read(file("n.shp", shp(5, null, poly(square(0.0, 0.0, 1.0, true)))))
        assertEquals(1, r.warned(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY))
        assertEquals(2, r.layers.single().features.size)
        val m = read(file("m.shp", shp(31, ByteArray(60))))
        assertEquals(1, m.warned(ImportWarningKind.UNSUPPORTED_CONTENT))
    }

    @Test fun multipoint() {
        val b = ByteBuffer.allocate(36 + 32).order(ByteOrder.LITTLE_ENDIAN)
        repeat(4) { b.putDouble(0.0) }
        b.putInt(2).putDouble(107.0).putDouble(-6.0).putDouble(108.0).putDouble(-7.0)
        val g = read(file("mp.shp", shp(8, b.array()))).layers.single().features.single().geometry as ImportedGeometry.Points
        assertEquals(2, g.points.size)
        assertPoint(-7.0, 108.0, g.points[1])
    }

    // ---- dbf ----

    private fun dbf(fields: List<Triple<String, Char, Int>>, rows: List<String>): ByteArray {
        val recordLength = 1 + fields.sumOf { it.third }
        val header = 32 + 32 * fields.size + 1
        val b = ByteBuffer.allocate(header + recordLength * rows.size + 1).order(ByteOrder.LITTLE_ENDIAN)
        b.put(3).put(126).put(1).put(1).putInt(rows.size).putShort(header.toShort()).putShort(recordLength.toShort())
        fields.forEachIndexed { i, (n, t, len) ->
            b.position(32 + 32 * i)
            b.put(n.toByteArray())
            b.position(32 + 32 * i + 11)
            b.put(t.code.toByte())
            b.position(32 + 32 * i + 16)
            b.put(len.toByte())
        }
        b.position(header - 1)
        b.put(0x0D)
        rows.forEach { r -> b.put(r.padEnd(recordLength).toByteArray(Charsets.ISO_8859_1)) }
        b.put(0x1A)
        return b.array()
    }

    private fun points(n: Int) = shp(1, *Array(n) { i -> ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putDouble(107.0 + i).putDouble(-6.0).array() })

    @Test fun dbfFieldTypes() {
        val fields = listOf(Triple("D", 'D', 8), Triple("L", 'L', 1), Triple("N", 'N', 10), Triple("F", 'F', 12), Triple("NIB", 'N', 18), Triple("M", 'M', 10), Triple("C", 'C', 5))
        val rows = listOf(
            " 20260131" + "T" + "     12.50" + " 1.5000e+002" + "123456789012345678" + "         1" + " ab  ",
            " " + "        " + "?" + "**********" + "            " + "                  " + "          " + "     ",
        )
        val r = read(file("t.zip", zip("a.shp" to points(2), "a.dbf" to dbf(fields, rows))))
        val l = r.layers.single()
        assertEquals(mapOf("D" to "2026-01-31", "L" to "true", "N" to "12.5", "F" to "150", "NIB" to "123456789012345678", "C" to "ab"), l.features[0].attributes)
        assertEquals(emptyMap<String, String>(), l.features[1].attributes)
        assertEquals(AttributeType.TEXT, l.fields.single { it.name == "NIB" }.type)
        assertEquals(AttributeType.NUMERIC, l.fields.single { it.name == "N" }.type)
        assertEquals(listOf("M"), r.warnings.filter { it.kind == ImportWarningKind.UNSUPPORTED_CONTENT }.map { it.detail })
        assertNull(l.fields.firstOrNull { it.name == "M" })
    }

    @Test fun deletedRowsAndDuplicateNames() {
        val fields = listOf(Triple("A", 'C', 1), Triple("a", 'C', 1), Triple("NAMA", 'C', 3))
        val l = read(file("x.zip", zip("a.shp" to points(3), "a.dbf" to dbf(fields, listOf(" 12P1 ", "*34P2 ", " 56P3 "))))).layers.single()
        assertEquals(listOf("P1", "P3"), l.features.map { it.name })
        assertEquals(mapOf("A" to "5", "a_2" to "6"), l.features[1].attributes)
        assertPoint(-6.0, 109.0, (l.features[1].geometry as ImportedGeometry.Points).points[0])
    }

    @Test fun rowCountMayDifferFromShapes() {
        val fields = listOf(Triple("A", 'C', 1))
        val fewer = read(file("f.zip", zip("a.shp" to points(3), "a.dbf" to dbf(fields, listOf(" 1"))))).layers.single()
        assertEquals(listOf(mapOf("A" to "1"), emptyMap(), emptyMap()), fewer.features.map { it.attributes })
        val more = read(file("m.zip", zip("a.shp" to points(1), "a.dbf" to dbf(fields, listOf(" 1", " 2")))))
        assertEquals(2, more.layers.single().features.size)
        assertEquals(1, more.warned(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY))
    }

    // ---- damage ----

    @Test fun lyingLengthsAreCorruptNotFatal() {
        val good = shp(5, poly(square(0.0, 0.0, 1.0, true)))
        fun broken(change: (ByteBuffer) -> Unit) = assertEquals(ImportError.CORRUPT, error(file("b.shp", good.copyOf().also { change(le(it)) })).error)
        broken { it.putInt(100 + 8 + 4 + 32, Int.MAX_VALUE) } // parts
        broken { it.putInt(100 + 8 + 4 + 36, Int.MAX_VALUE) } // points
        broken { it.putInt(100 + 8 + 4 + 36, -1) }
        broken { it.putInt(100 + 8 + 4 + 40, 1000) } // first part index
        broken { it.order(ByteOrder.BIG_ENDIAN).putInt(104, Int.MAX_VALUE) } // record length
        broken { it.order(ByteOrder.BIG_ENDIAN).putInt(104, -5) }
        broken { it.putInt(32, 77) } // shape type
        assertEquals(ImportError.CORRUPT, error(file("short.shp", good.copyOf(good.size - 10))).error)
        assertEquals(ImportError.CORRUPT, error(file("cut.shp", good.copyOf(100))).error) // header promises more
        assertEquals(ImportError.EMPTY, error(file("none.shp", shp(5))).error)
    }

    @Test fun brokenDbfIsCorrupt() {
        val f = unzip("shp_patok_utf8.zip")
        fun broken(dbf: ByteArray) = assertEquals(ImportError.CORRUPT, error(file("b.zip", zip("a.shp" to f.getValue("shp"), "a.dbf" to dbf))).error)
        val good = f.getValue("dbf")
        broken(good.copyOf(20))
        broken(good.copyOf(100))
        broken(good.copyOf(good.size - 50))
        broken(good.copyOf().also { le(it).putShort(8, 5) })
        broken(good.copyOf().also { le(it).putShort(10, 0) })
        broken(good.copyOf().also { le(it).putInt(4, Int.MAX_VALUE) })
        broken(good.copyOf().also { le(it).putInt(4, -1) })
    }

    @Test fun manyRingsDoNotHang() {
        val rings = List(6_000) { i -> square(0.0, 0.0, 0.001 * (12_000 - i), clockwise = i % 2 == 0) }
        val start = System.nanoTime()
        read(file("rings.shp", shp(5, poly(*rings.toTypedArray()))))
        assertTrue((System.nanoTime() - start) / 1e9 < 20)
    }

    @Test fun zipSlipNamesAreNeverPaths() {
        val f = unzip("shp_patok_utf8.zip")
        val names = listOf("..\\..\\evil_${dir.name}", "/evil_${dir.name}", "a/b/../evil_${dir.name}")
        for (n in names) {
            val result = runCatching { read(file("s.zip", zip("$n.shp" to f.getValue("shp"), "$n.dbf" to f.getValue("dbf")))) }
            assertTrue("$n $result", result.isSuccess || result.exceptionOrNull() is ImportException)
        }
        assertTrue(dir.parentFile!!.list()!!.none { it.startsWith("evil_") })
        assertEquals(listOf("s.zip"), dir.list()!!.toList())
    }

    @Test fun truncatedAndCorruptedShpGiveImportExceptions() {
        val errors = fuzz(Fixtures.bytes("shp_lepas/bidang_utm.shp"), "fuzz.shp")
        assertTrue(errors.toString(), errors.none { it == null })
    }

    @Test fun truncatedAndCorruptedZipGiveImportExceptions() {
        val errors = fuzz(Fixtures.bytes("shp_dua_layer.zip"), "fuzz.zip")
        assertTrue(errors.toString(), errors.drop(1).all { it == ImportError.CORRUPT || it == ImportError.UNKNOWN_FORMAT })
    }

    @Test fun corruptedDbfBytesGiveImportExceptions() {
        val f = unzip("shp_patok_utf8.zip")
        val random = java.util.Random(3)
        repeat(150) {
            val dbf = f.getValue("dbf").copyOf()
            repeat(3) { dbf[random.nextInt(200)] = random.nextInt(256).toByte() }
            try {
                read(file("z.zip", zip("a.shp" to f.getValue("shp"), "a.dbf" to dbf)))
            } catch (_: ImportException) {
            }
        }
    }
}
