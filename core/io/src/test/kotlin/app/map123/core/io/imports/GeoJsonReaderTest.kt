package app.map123.core.io.imports

import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoJsonReaderTest : ImportTest() {
    @Test fun pointsWithAttributes() {
        val r = readFixture("patok_rfc7946.geojson")
        assertEquals(ImportFormat.GEOJSON, r.format)
        assertEquals("EPSG:4326", r.crs)
        assertEquals(emptyList<ImportWarning>(), r.warnings)
        val l = r.layers.single()
        assertEquals("patok", l.name)
        assertEquals(GeometryType.POINT, l.geometryType)
        assertEquals(
            listOf(
                ImportedField("kode", AttributeType.TEXT), // "001" is a code, not a number
                ImportedField("tinggi", AttributeType.NUMERIC), ImportedField("jumlah", AttributeType.NUMERIC), ImportedField("ket", AttributeType.TEXT),
            ),
            l.fields,
        )
        assertEquals(listOf("P1", "P2", "P3"), l.features.map { it.name })
        val p1 = l.features[0]
        assertPoint(-6.9147, 107.6098, (p1.geometry as ImportedGeometry.Points).points.single())
        assertEquals(mapOf("kode" to "001", "tinggi" to "701.5", "jumlah" to "3", "ket" to "Désa Cibiru, \"blok A\""), p1.attributes)
        assertEquals(setOf("kode", "tinggi", "jumlah"), l.features[1].attributes.keys) // null is absent
    }

    @Test fun projectedPolygonsWithHolesAndParts() {
        val r = readFixture("bidang_32748.geojson")
        assertEquals("EPSG:32748", r.crs)
        val l = r.layers.single()
        assertEquals(GeometryType.POLYGON, l.geometryType)
        val one = (l.features[0].geometry as ImportedGeometry.Polygons).polygons.single()
        assertEquals(listOf(4, 4), one.map { it.size }) // outer and hole, open rings
        assertPoint(-6.92, 107.60, one[0][0], 1e-8)
        val two = (l.features[1].geometry as ImportedGeometry.Polygons).polygons
        assertEquals(listOf(listOf(3), listOf(4, 3)), two.map { p -> p.map { it.size } })
        assertPoint(-6.905, 107.665, two[1][1][2], 1e-8)
    }

    @Test fun linesKeepPartsAndHeights() {
        val l = readFixture("jalan_3d.geojson").layers.single()
        assertEquals(GeometryType.LINE, l.geometryType)
        val one = (l.features[0].geometry as ImportedGeometry.Lines).lines.single()
        assertEquals(listOf(700.5, 701.5, 702.5), one.map { it.height })
        assertEquals(2, (l.features[1].geometry as ImportedGeometry.Lines).lines.size)
    }

    @Test fun keyOrderDoesNotMatter() {
        val f = file(
            "a.geojson",
            """{"features":[{"geometry":{"coordinates":[788404.624328204,9234889.54893421],"type":"Point"},"properties":{"nama":"A"},"type":"Feature"}],
               "crs":{"properties":{"name":"EPSG:32748"},"type":"name"},"type":"FeatureCollection"}""",
        )
        val r = read(f)
        assertEquals("EPSG:32748", r.crs)
        assertEquals("a", r.layers[0].name)
        assertEquals("A", r.layers[0].features[0].name)
        assertPoint(-6.9147, 107.6098, (r.layers[0].features[0].geometry as ImportedGeometry.Points).points[0])
    }

    @Test fun mixedGeometryGivesOneLayerPerKind() {
        val f = file(
            "campur.geojson",
            """{"type":"FeatureCollection","features":[
              {"type":"Feature","geometry":{"type":"Point","coordinates":[107,-6]},"properties":{"a":1}},
              {"type":"Feature","geometry":{"type":"LineString","coordinates":[[107,-6],[108,-6]]},"properties":{"b":"x"}},
              {"type":"Feature","geometry":{"type":"GeometryCollection","geometries":[{"type":"MultiPoint","coordinates":[[107,-6],[107,-7]]},
                 {"type":"Polygon","coordinates":[[[107,-6],[108,-6],[108,-7],[107,-6]]]}]},"properties":{"name":"K"}},
              {"type":"Feature","geometry":null,"properties":{"a":2}}]}""",
        )
        val r = read(f)
        assertEquals(listOf("campur_point", "campur_line", "campur_polygon"), r.layers.map { it.name })
        assertEquals(listOf(GeometryType.POINT, GeometryType.LINE, GeometryType.POLYGON), r.layers.map { it.geometryType })
        assertEquals(listOf(3, 1, 1), r.layers.map { it.features.size })
        assertEquals(2, (r.layers[0].features[1].geometry as ImportedGeometry.Points).points.size)
        assertNull(r.layers[0].features[2].geometry)
        assertEquals("K", r.layers[2].features[0].name)
        assertEquals(1, r.warned(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY))
        assertEquals(listOf("a"), r.layers[0].fields.map { it.name })
        assertEquals(listOf("b"), r.layers[1].fields.map { it.name })
    }

    @Test fun rootFeatureAndRootGeometry() {
        assertEquals(1, read(file("f.json", """{"type":"Feature","properties":{"name":"x"},"geometry":{"type":"Point","coordinates":[107,-6]}}""")).layers[0].features.size)
        assertEquals(1, read(file("g.json", """{"type":"Point","coordinates":[107,-6]}""")).layers[0].features.size)
    }

    @Test fun propertyValuesOfEveryKind() {
        val l = read(
            file(
                "p.geojson",
                """{"type":"Feature","geometry":{"type":"Point","coordinates":[107,-6]},"properties":
                  {"b":true,"list":["x",1,null],"obj":{"k":1},"nik":3273010101900001,"exp":1.5e3,"kosong":"","minus":-0.5,"kode":"007"}}""",
            ),
        )
        val f = l.layers[0].features[0]
        assertEquals("true", f.attributes["b"])
        assertEquals("x, 1", f.attributes["list"])
        assertNull(f.attributes["obj"])
        assertEquals(1, l.warned(ImportWarningKind.UNSUPPORTED_CONTENT))
        assertEquals("3273010101900001", f.attributes["nik"])
        assertEquals("1500", f.attributes["exp"])
        val types = l.layers[0].fields.associate { it.name to it.type }
        assertEquals(AttributeType.TEXT, types["nik"]) // 16 digits do not fit a double
        assertEquals(AttributeType.NUMERIC, types["exp"])
        assertEquals(AttributeType.NUMERIC, types["minus"])
        assertEquals(AttributeType.TEXT, types["kode"])
        assertEquals(AttributeType.TEXT, types["b"])
    }

    @Test fun projectedCoordinatesWithoutCrsAskForOne() {
        val f = file("u.geojson", """{"type":"Feature","geometry":{"type":"Point","coordinates":[788404.624328204,9234889.54893421]},"properties":{}}""")
        val e = error(f)
        assertEquals(ImportError.CRS_NEEDED, e.error)
        assertEquals(788404.624328204, e.sampleX!!, 1e-6)
        assertEquals(9234889.54893421, e.sampleY!!, 1e-6)
        val r = read(f, ImportOptions(epsg = 32748))
        assertEquals("EPSG:32748", r.crs)
        assertPoint(-6.9147, 107.6098, (r.layers[0].features[0].geometry as ImportedGeometry.Points).points[0])
    }

    /** A CRS the user chose that puts everything off the map asks again instead of importing nothing. */
    @Test fun wrongChoiceAsksAgain() {
        val f = file("u.geojson", """{"type":"Feature","geometry":{"type":"Point","coordinates":[788404.6,9234889.5]},"properties":{}}""")
        assertEquals(ImportError.CRS_NEEDED, error(f, ImportOptions(epsg = 4326)).error)
        assertEquals(ImportError.CRS_UNSUPPORTED, error(f, ImportOptions(epsg = 23888)).error)
    }

    @Test fun unsupportedCrsIsNamed() {
        val f = file(
            "b.geojson",
            """{"type":"FeatureCollection","crs":{"type":"name","properties":{"name":"urn:ogc:def:crs:EPSG::23888"}},"features":[
               {"type":"Feature","geometry":{"type":"Point","coordinates":[788404.6,9234889.5]},"properties":{}}]}""",
        )
        val e = error(f, ImportOptions(epsg = 32748))
        assertEquals(ImportError.CRS_UNSUPPORTED, e.error)
        assertTrue(e.detail, e.detail.contains("23888"))
    }

    @Test fun datumAssumptionIsReported() {
        val f = file(
            "s.geojson",
            """{"type":"FeatureCollection","crs":{"type":"name","properties":{"name":"urn:ogc:def:crs:EPSG::9470"}},"features":[
               {"type":"Feature","geometry":{"type":"Point","coordinates":[107,-6]},"properties":{}}]}""",
        )
        val w = read(f).warnings.single()
        assertEquals(ImportWarningKind.DATUM_ASSUMED_WGS84, w.kind)
        assertEquals("EPSG:9470", w.detail)
    }

    @Test fun badCoordinatesAndIncompleteGeometriesAreCounted() {
        val f = file(
            "x.geojson",
            """{"type":"FeatureCollection","features":[
              {"type":"Feature","geometry":{"type":"Point","coordinates":[107,-6]},"properties":{}},
              {"type":"Feature","geometry":{"type":"Point","coordinates":[1e30,-6]},"properties":{"a":"bad"}},
              {"type":"Feature","geometry":{"type":"Point","coordinates":[107,null]},"properties":{}},
              {"type":"Feature","geometry":{"type":"Point","coordinates":[]},"properties":{}},
              {"type":"Feature","geometry":{"type":"LineString","coordinates":[[107,-6]]},"properties":{}},
              {"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[107,-6],[108,-6],[107,-6]]]},"properties":{}},
              {"type":"Feature","geometry":{"type":"LineString","coordinates":[[107,-6],[400,-6],[108,-6]]},"properties":{}}]}""",
        )
        val r = read(f)
        assertEquals(3, r.warned(ImportWarningKind.COORDINATES_OUT_OF_RANGE)) // two points and the last line
        assertEquals(2, r.warned(ImportWarningKind.INCOMPLETE_GEOMETRY))
        assertEquals(1, r.warned(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY))
        assertEquals(7, r.layers.sumOf { it.features.size })
        assertEquals(1, r.layers.sumOf { l -> l.features.count { it.geometry != null } })
    }

    @Test fun encodings() {
        val text = """{"type":"Feature","geometry":{"type":"Point","coordinates":[107,-6]},"properties":{"name":"Désa"}}"""
        assertEquals("Désa", read(file("bom.json", byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray())).layers[0].features[0].name)
        assertEquals("Désa", read(file("u16.json", byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE))).layers[0].features[0].name)
        val old = read(file("cp.json", text.toByteArray(Charsets.ISO_8859_1)))
        assertEquals("Désa", old.layers[0].features[0].name)
        assertEquals(1, old.warned(ImportWarningKind.ENCODING_GUESSED))
    }

    @Test fun lineDelimitedFeatures() {
        val line = """{"type":"Feature","geometry":{"type":"Point","coordinates":[107,-6]},"properties":{}}"""
        assertEquals(2, read(file("s.geojson", "$line\n$line\n")).layers[0].features.size)
    }

    @Test fun emptyAndBroken() {
        assertEquals(ImportError.EMPTY, error(file("0.geojson", "")).error)
        assertEquals(ImportError.EMPTY, error(file("e.geojson", """{"type":"FeatureCollection","features":[]}""")).error)
        assertEquals(ImportError.CORRUPT, error(file("c.geojson", """{"type":"FeatureCollection","features":[{"type":"Fea""")).error)
        assertEquals(ImportError.CORRUPT, error(file("d.geojson", """{"type":"FeatureCollection","features":[}""")).error)
        assertEquals(ImportError.CORRUPT, error(file("n.geojson", """{"type":"Feature","geometry":{"type":"Point","coordinates":""" + "[".repeat(100_000))).error)
        val nested = """{"type":"GeometryCollection","geometries":[""".repeat(50_000)
        assertEquals(ImportError.CORRUPT, error(file("g.geojson", nested)).error)
    }

    @Test fun truncatedAndCorruptedFilesGiveImportExceptions() {
        val errors = fuzz(Fixtures.bytes("bidang_32748.geojson"), "fuzz.geojson")
        assertTrue(errors.drop(1).all { it == ImportError.CORRUPT || it == ImportError.EMPTY || it == ImportError.UNKNOWN_FORMAT })
    }

    @Test fun limitsGiveTooLarge() {
        val feature = """{"type":"Feature","geometry":{"type":"LineString","coordinates":[[107,-6],[108,-6]]},"properties":{"a":"xxxxxxxxxx"}}"""
        val f = file("l.geojson", """{"type":"FeatureCollection","features":[${List(50) { feature }.joinToString(",")}]}""")
        fun tooLarge(limits: Limits) {
            val e = org.junit.Assert.assertThrows(ImportException::class.java) { Importer.read(f, f.name, ImportOptions(), limits) }
            assertEquals(ImportError.TOO_LARGE, e.error)
        }
        tooLarge(Limits(maxBytes = 100))
        tooLarge(Limits(maxFeatures = 49))
        tooLarge(Limits(maxVertices = 99))
        tooLarge(Limits(memoryBytes = 10_000))
        assertEquals(50, Importer.read(f, f.name, ImportOptions(), Limits(maxFeatures = 50, maxVertices = 100)).layers[0].features.size)
    }
}
