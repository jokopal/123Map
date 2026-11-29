package app.map123.core.io.imports

import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class KmlReaderTest : ImportTest() {
    private fun kml(body: String, head: String = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n") =
        "$head<kml xmlns=\"http://www.opengis.net/kml/2.2\">$body</kml>"

    private fun point(name: String = "P", extra: String = "") =
        "<Placemark><name>$name</name>$extra<Point><coordinates>107.6,-6.9,0</coordinates></Point></Placemark>"

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { z ->
            for ((name, data) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
    }.toByteArray()

    @Test fun pointsWithSchemaData() {
        val r = readFixture("patok.kml")
        assertEquals(ImportFormat.KML, r.format)
        assertEquals("EPSG:4326", r.crs)
        assertEquals(emptyList<ImportWarning>(), r.warnings)
        val l = r.layers.single()
        assertEquals("patok", l.name)
        assertEquals(listOf("P1", "P2", "P3"), l.features.map { it.name })
        assertEquals(
            listOf("kode" to AttributeType.TEXT, "tinggi" to AttributeType.NUMERIC, "jumlah" to AttributeType.NUMERIC, "ket" to AttributeType.TEXT),
            l.fields.map { it.name to it.type },
        )
        assertEquals(mapOf("kode" to "001", "tinggi" to "701.5", "jumlah" to "3", "ket" to "Désa Cibiru, \"blok A\""), l.features[0].attributes)
        assertPoint(-6.9147, 107.6098, (l.features[0].geometry as ImportedGeometry.Points).points.single())
    }

    @Test fun linesKeepAbsoluteHeights() {
        val l = readFixture("jalan.kml").layers.single()
        assertEquals(GeometryType.LINE, l.geometryType)
        assertEquals(listOf(700.5, 701.5, 702.5), (l.features[0].geometry as ImportedGeometry.Lines).lines.single().map { it.height })
        assertEquals(2, (l.features[1].geometry as ImportedGeometry.Lines).lines.size)
        assertEquals(0xFFFF0000.toInt(), l.color) // KML ff0000ff is red
    }

    @Test fun polygonsKeepHolesAndParts() {
        val l = readFixture("bidang.kml").layers.single()
        val one = (l.features[0].geometry as ImportedGeometry.Polygons).polygons.single()
        assertEquals(listOf(4, 4), one.map { it.size })
        assertPoint(-6.915, 107.605, one[1][0])
        assertEquals(2, (l.features[1].geometry as ImportedGeometry.Polygons).polygons.size)
    }

    @Test fun foldersBecomeLayersWithSharedStyleColors() {
        val f = file(
            "proyek.kml",
            kml(
                """<Document><name>Dok</name>
                <StyleMap id="m"><Pair><key>highlight</key><styleUrl>#b</styleUrl></Pair><Pair><key>normal</key><styleUrl>#a</styleUrl></Pair></StyleMap>
                <Style id="a"><IconStyle><color>80112233</color></IconStyle><LineStyle><color>ff445566</color></LineStyle></Style>
                ${point("lepas")}
                <Folder><name>Satu</name>${point("s1", "<styleUrl>#m</styleUrl>")}<Folder><name>Anak</name>${point("c1")}</Folder>${point("s2")}</Folder>
                <Folder><name>Satu</name>${point("t1")}</Folder></Document>""",
            ),
        )
        val r = read(f)
        assertEquals(listOf("Dok", "Satu", "Anak", "Satu_2"), r.layers.map { it.name })
        assertEquals(listOf("s1", "s2"), r.layer("Satu").features.map { it.name })
        assertEquals(0x80332211.toInt(), r.layer("Satu").color)
        assertNull(r.layer("Dok").color)
    }

    @Test fun manyFoldersBecomeOneLayer() {
        val f = file("banyak.kml", kml("<Document>" + (1..120).joinToString("") { "<Folder><name>F$it</name>${point("P$it")}</Folder>" } + "</Document>"))
        val l = read(f).layers.single()
        assertEquals("banyak", l.name)
        assertEquals(120, l.features.size)
    }

    @Test fun descriptionHtmlBecomesPlainRemarks() {
        val html = "<![CDATA[<b>Batas</b> utara<br/>RT&nbsp;01 &amp; 02<table><tr><td>a</td><td>b</td></tr></table>]]>"
        val l = read(file("d.kml", kml(point("P", "<description>$html</description>")))).layers.single()
        assertEquals("Batas utara\nRT 01 & 02\na b", l.features[0].remarks)
    }

    @Test fun dataElementsAndTime() {
        val extra = """<TimeStamp><when>2026-01-02T03:04:05Z</when></TimeStamp><ExtendedData><Data name="luas"><displayName>L</displayName><value> 12.50 </value></Data>
            <Data name="kosong"><value/></Data></ExtendedData>"""
        val f = read(file("e.kml", kml(point("P", extra)))).layers.single().features.single()
        assertEquals(mapOf("time" to "2026-01-02T03:04:05Z", "luas" to "12.50"), f.attributes)
    }

    @Test fun mixedMultiGeometrySplitsIntoKinds() {
        val body = """<Placemark><name>M</name><MultiGeometry><Point><coordinates>107,-6</coordinates></Point>
            <MultiGeometry><Point><coordinates>107.1,-6</coordinates></Point><LineString><coordinates>107,-6 108,-6</coordinates></LineString></MultiGeometry>
            <Polygon><outerBoundaryIs><LinearRing><coordinates>107,-6 108,-6 108,-7 107,-6</coordinates></LinearRing></outerBoundaryIs></Polygon></MultiGeometry></Placemark>"""
        val r = read(file("m.kml", kml(body)))
        assertEquals(listOf("m_point", "m_line", "m_polygon"), r.layers.map { it.name })
        assertEquals(2, (r.layers[0].features[0].geometry as ImportedGeometry.Points).points.size)
    }

    @Test fun tracksAndRings() {
        val body = """<Placemark><name>T</name><gx:Track><when>2026-01-01T00:00:00Z</when><gx:coord>107 -6 700</gx:coord><gx:coord>107.1 -6.1 701</gx:coord></gx:Track></Placemark>
            <Placemark><name>U</name><gx:MultiTrack><gx:Track><gx:coord>107 -6 1</gx:coord><gx:coord>107.1 -6.1 1</gx:coord></gx:Track>
            <gx:Track><gx:coord>107 -7 1</gx:coord><gx:coord>107.1 -7.1 1</gx:coord></gx:Track></gx:MultiTrack></Placemark>
            <Placemark><name>R</name><LinearRing><coordinates>107,-6 108,-6 108,-7 107,-6</coordinates></LinearRing></Placemark>"""
        // The gx prefix is not declared, as in files edited by hand.
        val l = read(file("t.kml", kml(body))).layers.single()
        assertEquals(GeometryType.LINE, l.geometryType)
        assertEquals(listOf(700.0, 701.0), (l.features[0].geometry as ImportedGeometry.Lines).lines[0].map { it.height })
        assertEquals(2, (l.features[1].geometry as ImportedGeometry.Lines).lines.size)
        assertEquals(4, (l.features[2].geometry as ImportedGeometry.Lines).lines[0].size) // a ring drawn as a line stays closed
    }

    @Test fun sloppyCoordinatesAndZeroHeights() {
        val body = "<Placemark><LineString><coordinates>\n 107.6, -6.9, 0\n\t107.7 , -6.8,0 \r\n107.8,-6.7</coordinates></LineString></Placemark>"
        val line = (read(file("s.kml", kml(body))).layers.single().features.single().geometry as ImportedGeometry.Lines).lines.single()
        assertEquals(listOf(107.6, 107.7, 107.8), line.map { it.lon })
        assertTrue(line.all { it.height == null }) // Google Earth writes 0 for "on the ground"
    }

    @Test fun badCoordinateTextIsCounted() {
        val body = point() + "<Placemark><Point><coordinates>abc,def</coordinates></Point></Placemark><Placemark><Point><coordinates></coordinates></Point></Placemark>" +
            "<Placemark><LineString><coordinates>107,-6 108</coordinates></LineString></Placemark>"
        val r = read(file("b.kml", kml(body)))
        assertEquals(2, r.warned(ImportWarningKind.COORDINATES_OUT_OF_RANGE))
        assertEquals(1, r.warned(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY))
    }

    @Test fun whatIsNotVectorIsReported() {
        val body = "<Document><NetworkLink><Link><href>http://x/y.kml</href></Link></NetworkLink><GroundOverlay><name>o</name></GroundOverlay>" +
            point() + "<Placemark><Model><Link/></Model></Placemark></Document>"
        val w = read(file("n.kml", kml(body))).warnings.filter { it.kind == ImportWarningKind.UNSUPPORTED_CONTENT }
        assertEquals(setOf("NetworkLink", "GroundOverlay", "Model"), w.map { it.detail }.toSet())
    }

    @Test fun undefinedEntitiesAndPrefixesAreTolerated() {
        val f = file("x.kml", "\n  " + kml(point("A&nbsp;&copyright; &lt;B&gt;"), head = "<?xml version='1.0'?>\n"))
        assertEquals("A\u00A0&copyright; <B>", read(f).layers[0].features[0].name)
    }

    @Test fun encodings() {
        val declared = kml(point("Désa"), "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>").toByteArray(Charsets.ISO_8859_1)
        val a = read(file("a.kml", declared))
        assertEquals("Désa", a.layers[0].features[0].name)
        assertEquals(0, a.warned(ImportWarningKind.ENCODING_GUESSED))
        val wrong = read(file("b.kml", kml(point("Désa")).toByteArray(Charsets.ISO_8859_1))) // says UTF-8 but is not
        assertEquals("Désa", wrong.layers[0].features[0].name)
        assertEquals(1, wrong.warned(ImportWarningKind.ENCODING_GUESSED))
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + kml(point("Désa")).toByteArray()
        assertEquals("Désa", read(file("c.kml", bom)).layers[0].features[0].name)
        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + kml(point("Désa"), "<?xml version=\"1.0\" encoding=\"UTF-16\"?>").toByteArray(Charsets.UTF_16LE)
        assertEquals("Désa", read(file("d.kml", utf16)).layers[0].features[0].name)
    }

    @Test fun doctypeIsRefused() {
        val secret = File(dir, "secret.txt").apply { writeText("TOP") }
        val xxe = "<?xml version=\"1.0\"?><!DOCTYPE kml [<!ENTITY e SYSTEM \"file://${secret.path}\">]><kml>${point("&e;")}</kml>"
        assertEquals(ImportError.CORRUPT, error(file("xxe.kml", xxe)).error)
        val laughs = "<?xml version=\"1.0\"?><!DOCTYPE kml [<!ENTITY a \"${"x".repeat(1000)}\"><!ENTITY b \"${"&a;".repeat(1000)}\"><!ENTITY c \"${"&b;".repeat(1000)}\">]>" +
            "<kml>${point("&c;")}</kml>"
        assertEquals(ImportError.CORRUPT, error(file("bomb.kml", laughs)).error)
    }

    @Test fun emptyAndBroken() {
        assertEquals(ImportError.EMPTY, error(file("e.kml", kml("<Document/>"))).error)
        assertEquals(ImportError.CORRUPT, error(file("c.kml", "<kml><Document><Placemark><name>x")).error)
        assertEquals(ImportError.CORRUPT, error(file("m.kml", "<kml><Document></Folder></kml>")).error)
        assertEquals(ImportError.CORRUPT, error(file("deep.kml", "<kml>" + "<Folder>".repeat(100_000))).error)
        assertEquals(ImportError.CORRUPT, error(file("deep2.kml", "<kml><Placemark>" + "<MultiGeometry>".repeat(100_000))).error)
    }

    @Test fun truncatedAndCorruptedFilesGiveImportExceptions() {
        val errors = fuzz(Fixtures.bytes("bidang.kml"), "fuzz.kml")
        assertTrue(errors.toString(), errors.drop(1).all { it == ImportError.CORRUPT || it == ImportError.EMPTY })
    }

    @Test fun kmzReadsTheMainDocument() {
        val doc = kml("<Document><Style id=\"s\"><IconStyle><Icon><href>files/ikon.png</href></Icon></IconStyle></Style>${point("K")}</Document>").toByteArray()
        val bytes = zip(
            "lain/extra.kml" to kml(point("X")).toByteArray(), "files/ikon.png" to ByteArray(3), "files/foto 1.JPG" to ByteArray(3),
            "files/suara.mp3" to ByteArray(3), "doc.kml" to doc,
        )
        val r = read(file("a.kmz", bytes))
        assertEquals(ImportFormat.KMZ, r.format)
        assertEquals(listOf("K"), r.layers.single().features.map { it.name })
        assertEquals("a", r.layers.single().name)
        assertEquals(2, r.warned(ImportWarningKind.MEDIA_MISSING))
        assertEquals(1, r.warned(ImportWarningKind.UNSUPPORTED_CONTENT)) // the second kml
        assertEquals(ImportFormat.KMZ, read(file("noext", bytes)).format)
    }

    @Test fun kmzZipSlipAndBombs() {
        val outside = File(dir.parentFile, "slip_${dir.name}.kml")
        val r = runCatching { read(file("slip.kmz", zip("../${outside.name}" to kml(point()).toByteArray()))) }
        assertTrue("$r", r.isSuccess || r.exceptionOrNull() is ImportException)
        assertTrue(!outside.exists())
        val bomb = zip("doc.kml" to (kml("<Document><!--").toByteArray() + ByteArray(5_000_000) { ' '.code.toByte() }))
        assertTrue(bomb.size < 100_000)
        val e = org.junit.Assert.assertThrows(ImportException::class.java) {
            Importer.read(file("bomb.kmz", bomb), "bomb.kmz", ImportOptions(), Limits(maxBytes = 1_000_000))
        }
        assertEquals(ImportError.TOO_LARGE, e.error)
        val many = zip(*Array(60) { "f$it.txt" to ByteArray(0) }, "doc.kml" to kml(point()).toByteArray())
        val e2 = org.junit.Assert.assertThrows(ImportException::class.java) {
            Importer.read(file("many.kmz", many), "many.kmz", ImportOptions(), Limits(maxZipEntries = 50))
        }
        assertEquals(ImportError.TOO_LARGE, e2.error)
    }

    @Test fun encryptedKmz() {
        val bytes = zip("doc.kml" to kml(point()).toByteArray())
        bytes[6] = (bytes[6].toInt() or 1).toByte() // local header flag
        val central = (0 until bytes.size - 4).first { bytes[it] == 'P'.code.toByte() && bytes[it + 1] == 'K'.code.toByte() && bytes[it + 2].toInt() == 1 && bytes[it + 3].toInt() == 2 }
        bytes[central + 8] = (bytes[central + 8].toInt() or 1).toByte()
        assertEquals(ImportError.ENCRYPTED, error(file("enc.kmz", bytes)).error)
    }

    @Test fun corruptedKmz() {
        val errors = fuzz(zip("doc.kml" to Fixtures.bytes("bidang.kml")), "fuzz.kmz")
        assertTrue(errors.toString(), errors.drop(1).all { it == ImportError.CORRUPT || it == ImportError.UNKNOWN_FORMAT || it == ImportError.EMPTY })
    }

    @Test fun temporaryFilesAreRemoved() {
        fun temps() = File(System.getProperty("java.io.tmpdir")!!).list().orEmpty().filter { it.startsWith(TempDir.PREFIX) }.toSet()
        val before = temps()
        read(file("a.kmz", zip("doc.kml" to kml(point()).toByteArray())))
        error(file("b.kmz", zip("doc.kml" to "<kml><Docu".toByteArray())))
        assertEquals(before, temps())
    }
}
