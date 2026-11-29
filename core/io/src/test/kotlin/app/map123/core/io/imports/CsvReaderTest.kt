package app.map123.core.io.imports

import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvReaderTest : ImportTest() {
    private fun point(f: ImportedFeature) = (f.geometry as ImportedGeometry.Points).points.single()

    @Test fun ogrXyFile() {
        val r = readFixture("patok_xy.csv")
        assertEquals(ImportFormat.CSV, r.format)
        assertEquals("EPSG:4326", r.crs)
        val l = r.layers.single()
        assertEquals("patok_xy", l.name)
        assertEquals(
            listOf("kode" to AttributeType.TEXT, "tinggi" to AttributeType.NUMERIC, "jumlah" to AttributeType.NUMERIC, "ket" to AttributeType.TEXT),
            l.fields.map { it.name to it.type },
        )
        assertEquals(mapOf("kode" to "001", "tinggi" to "701.5", "jumlah" to "3", "ket" to "Désa Cibiru, \"blok A\""), l.features[0].attributes)
        assertEquals("P1", l.features[0].name)
        assertPoint(-6.9147, 107.6098, point(l.features[0]))
        assertEquals(setOf("kode", "ket"), l.features[2].attributes.keys)
    }

    @Test fun ogrTabFileWithBom() {
        val l = readFixture("patok_yx_tab.csv").layers.single()
        assertPoint(-6.915, 107.6101, point(l.features[1]))
        assertEquals("002", l.features[1].attributes["kode"])
    }

    @Test fun ogrSemicolonProjectedFileNeedsACrs() {
        val f = fixture("patok_utm_semicolon.csv")
        val e = error(f)
        assertEquals(ImportError.CRS_NEEDED, e.error)
        assertEquals(788404.624328204, e.sampleX!!, 1e-6)
        assertPoint(-6.9147, 107.6098, point(read(f, ImportOptions(epsg = 32748)).layers.single().features[0]))
    }

    @Test fun ogrWktFile() {
        val l = readFixture("bidang_wkt.csv").layers.single()
        assertEquals(GeometryType.POLYGON, l.geometryType)
        assertEquals(listOf(4, 4), (l.features[0].geometry as ImportedGeometry.Polygons).polygons.single().map { it.size })
        assertEquals(listOf(listOf(3), listOf(4, 3)), (l.features[1].geometry as ImportedGeometry.Polygons).polygons.map { p -> p.map { it.size } })
        assertEquals(listOf("luas"), l.fields.map { it.name })
        assertEquals("Bidang 1", l.features[0].name)
    }

    @Test fun decimalCommaWithSemicolon() {
        val r = read(file("k.csv", "Nama;Lintang;Bujur;Z;Harga\r\nA;-6,9147;107,6098;701,5;1.234.567,89\r\nB;-6,915;107,61;;2\r\n"))
        assertEquals(emptyList<ImportWarning>(), r.warnings)
        val l = r.layers.single()
        assertPoint(-6.9147, 107.6098, point(l.features[0]))
        assertEquals(701.5, point(l.features[0]).height!!, 0.0)
        assertNull(point(l.features[1]).height)
        assertEquals("1234567.89", l.features[0].attributes["Harga"])
        assertEquals(AttributeType.NUMERIC, l.fields.single().type)
    }

    @Test fun decimalCommaInQuotesWithCommaDelimiter() {
        val l = read(file("q.csv", "lat,lon,nilai\n\"-6,9\",\"107,6\",\"1,5\"\n")).layers.single()
        assertPoint(-6.9, 107.6, point(l.features[0]))
        assertEquals("1.5", l.features[0].attributes["nilai"])
    }

    @Test fun headerSpellings() {
        for ((y, x) in listOf(
            "lat" to "lon", "LATITUDE" to "LONGITUDE", "Lat." to "Long", "latitude (deg)" to "longitude (deg)", "lintang" to "bujur", "Y" to "X", "lat" to "lng",
            "gps_lat" to "gps_lon", "koordinat_y" to "koordinat_x",
        )) {
            assertPoint(-6.9, 107.6, point(read(file("h.csv", "id,$x,$y\n1,107.6,-6.9\n")).layers.single().features[0]))
        }
        for ((n, e) in listOf("Northing" to "Easting", "N" to "E", "NORTH" to "EAST", "utara" to "timur", "northing (m)" to "easting (m)", "Y" to "X")) {
            assertPoint(-6.9147, 107.6098, point(read(file("p.csv", "id;$n;$e\n1;9234889.54893421;788404.624328204\n"), ImportOptions(epsg = 32748)).layers.single().features[0]))
        }
    }

    @Test fun thousandsSeparatorsInCoordinates() {
        val o = ImportOptions(epsg = 32748)
        assertPoint(-6.9147, 107.6098, point(read(file("t.csv", "x;y\n788.404,6243;9.234.889,5489\n"), o).layers[0].features[0]), 1e-7)
        assertPoint(-6.9147, 107.6098, point(read(file("u.csv", "x;y\n788,404.6243;9,234,889.5489\n"), o).layers[0].features[0]), 1e-7)
    }

    @Test fun degreesMinutesSeconds() {
        val l = read(file("d.csv", "lat;lon\n6°54'52.92\"S;107°36'35.28\"E\n6° 54' 52,92\" LS;107 36 35.28 BT\n-6 54 52.92;107 36 35.28\n")).layers.single()
        for (f in l.features) assertPoint(-6.9147, 107.6098, point(f))
    }

    @Test fun excelSepLineBlankLinesAndRaggedRows() {
        val l = read(file("e.csv", "sep=;\nlat;lon;a;b\n-6;107;1\n\n;;;\n-7;108;2;3;extra\n")).layers.single()
        assertEquals(2, l.features.size)
        assertEquals(mapOf("a" to "2", "b" to "3"), l.features[1].attributes)
    }

    @Test fun quotedNewlinesAndQuotes() {
        val l = read(file("q.csv", "lat,lon,ket\n-6,107,\"baris 1\nbaris \"\"2\"\"\"\n-6,107,5\" pipa\n")).layers.single()
        assertEquals("baris 1\nbaris \"2\"", l.features[0].attributes["ket"])
        assertEquals("5\" pipa", l.features[1].attributes["ket"])
    }

    @Test fun duplicateAndEmptyHeaders() {
        val l = read(file("d.csv", "lat,lon,a,A,,\n-6,107,1,2,3,4\n")).layers.single()
        assertEquals(mapOf("a" to "1", "A_2" to "2", "field" to "3", "field_2" to "4"), l.features[0].attributes)
    }

    @Test fun encodings() {
        val text = "lat,lon,nama\n-6,107,Désa\n"
        val old = read(file("o.csv", text.toByteArray(Charsets.ISO_8859_1)))
        assertEquals("Désa", old.layers[0].features[0].name)
        assertEquals(1, old.warned(ImportWarningKind.ENCODING_GUESSED))
        assertEquals("Désa", read(file("u.csv", byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE))).layers[0].features[0].name)
        assertEquals("Désa", read(file("b.csv", "\uFEFF$text")).layers[0].features[0].name)
    }

    @Test fun unknownColumnsAreAskedFor() {
        val e = error(file("a.csv", "kode,p,q\nA,788404.6,9234889.5\n"))
        assertEquals(ImportError.CSV_COLUMNS_NEEDED, e.error)
        assertEquals("kode\np\nq", e.detail)
        val r = read(file("a.csv", "kode,p,q\nA,788404.624328204,9234889.54893421\n"), ImportOptions(32748, CsvColumns(1, 2)))
        assertPoint(-6.9147, 107.6098, point(r.layers[0].features[0]))
        assertEquals(listOf("kode"), r.layers[0].fields.map { it.name })
    }

    /** Surveyor's PNEZD lists have no header: the first row is data. */
    @Test fun filesWithoutHeader() {
        val f = file("pnezd.txt", "1,9234889.54893421,788404.624328204,701.5,BM\n2,9234856.16936328,788437.617055907,702,PATOK\n")
        val e = error(f)
        assertEquals(ImportError.CSV_COLUMNS_NEEDED, e.error)
        assertEquals("1\n9234889.54893421\n788404.624328204\n701.5\nBM", e.detail)
        val l = read(f, ImportOptions(32748, CsvColumns(2, 1, 3))).layers.single()
        assertEquals(2, l.features.size)
        assertPoint(-6.9147, 107.6098, point(l.features[0]))
        assertEquals(701.5, point(l.features[0]).height!!, 0.0)
        assertEquals(mapOf("column_1" to "1", "column_5" to "BM"), l.features[0].attributes)
    }

    @Test fun chosenColumnsThatHoldNoNumbersAreAskedAgain() {
        val f = file("a.csv", "kode,p,q\nA,x,y\n")
        assertEquals(ImportError.CSV_COLUMNS_NEEDED, error(f, ImportOptions(csvColumns = CsvColumns(1, 2))).error)
        assertEquals(ImportError.CSV_COLUMNS_NEEDED, error(f, ImportOptions(csvColumns = CsvColumns(7, -1))).error)
    }

    @Test fun badRowsAreCounted() {
        val r = read(file("b.csv", "lat,lon,a\n-6,107,1\n,,2\nabc,107,3\n-91,107,4\n"))
        assertEquals(4, r.layers.single().features.size)
        assertEquals(1, r.warned(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY))
        assertEquals(2, r.warned(ImportWarningKind.COORDINATES_OUT_OF_RANGE))
    }

    @Test fun zeroHeightAndAmbiguousHeightColumns() {
        val l = read(file("h.csv", "lat,lon,tinggi,elevasi\n-6,107,3,700\n")).layers.single()
        assertEquals(700.0, point(l.features[0]).height!!, 0.0)
        assertEquals(mapOf("tinggi" to "3"), l.features[0].attributes) // may be the height of a tree
    }

    @Test fun wktKinds() {
        val rows = listOf(
            "POINT Z (107 -6 5)", "POINT EMPTY", "SRID=4326;POINT(107 -6)", "MULTIPOINT ((107 -6),(108 -6))", "MULTIPOINT (107 -6, 108 -6)",
            "LINESTRING(107 -6, 108 -6)", "MULTILINESTRING M ((107 -6 1, 108 -6 1))", "GEOMETRYCOLLECTION (POINT (107 -6), POLYGON ((107 -6, 108 -6, 108 -7, 107 -6)))",
            "CIRCULARSTRING (1 2, 3 4, 5 6)", "bukan wkt", "POINT (107",
        )
        val r = read(file("w.csv", "id;wkt\n" + rows.mapIndexed { i, w -> "$i;\"$w\"" }.joinToString("\n")))
        assertEquals(listOf("w_point", "w_line", "w_polygon"), r.layers.map { it.name })
        val byId = r.layers[0].features.filter { it.geometry != null }.associateBy { it.attributes["id"] }
        assertEquals(setOf("0", "2", "3", "4", "7"), byId.keys)
        assertEquals(5.0, point(byId.getValue("0")).height!!, 0.0)
        assertEquals(2, (byId.getValue("4").geometry as ImportedGeometry.Points).points.size)
        assertEquals(2, r.layers[1].features.count { it.geometry != null })
        assertEquals(1, r.layers[2].features.size)
        assertEquals(1, r.warned(ImportWarningKind.UNSUPPORTED_CONTENT)) // CIRCULARSTRING
        assertEquals(2, r.warned(ImportWarningKind.COORDINATES_OUT_OF_RANGE)) // unreadable WKT
    }

    @Test fun detection() {
        fun detect(name: String, text: String) = Importer.detect(file(name, text), name)
        assertEquals(ImportFormat.CSV, detect("a.csv", "x\n1\n"))
        assertEquals(ImportFormat.CSV, detect("a.txt", "1,2,3\n"))
        assertEquals(ImportFormat.CSV, detect("tanpa_ekstensi", "lat,lon\n1,2\n"))
        assertNull(detect("a.bin", "halo"))
        assertNull(Importer.detect(file("a.csv", ByteArray(200) { (it * 7).toByte() }), "a.csv"))
    }

    @Test fun emptyAndBroken() {
        assertEquals(ImportError.EMPTY, error(file("e.csv", "lat,lon\n")).error)
        assertEquals(ImportError.EMPTY, error(file("b.csv", "\n\n  \n")).error)
        assertEquals(ImportError.CORRUPT, error(file("q.csv", "lat,lon,a\n-6,107,\"x\n-6,107,y\n")).error)
        val wide = List(100_000) { "c$it" }.joinToString(",")
        assertEquals(ImportError.TOO_LARGE, error(file("w.csv", "$wide\n$wide\n")).error)
        val deep = "wkt\n\"" + "GEOMETRYCOLLECTION (".repeat(50_000) + "\"\n"
        assertTrue(runCatching { read(file("d.csv", deep)) }.let { it.isSuccess || it.exceptionOrNull() is ImportException })
    }

    @Test fun truncatedAndCorruptedFilesGiveImportExceptions() {
        fuzz(Fixtures.bytes("bidang_wkt.csv"), "fuzz.csv")
        fuzz(Fixtures.bytes("patok_xy.csv"), "fuzz2.csv")
    }
}
