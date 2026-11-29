package app.map123.core.io.imports

import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpxReaderTest : ImportTest() {
    private fun gpx(body: String, creator: String = "x") =
        "<?xml version=\"1.0\"?><gpx version=\"1.1\" creator=\"$creator\" xmlns=\"http://www.topografix.com/GPX/1/1\">$body</gpx>"

    @Test fun waypointsWithExtensions() {
        val r = readFixture("patok.gpx")
        assertEquals(ImportFormat.GPX, r.format)
        assertEquals("EPSG:4326", r.crs)
        val l = r.layers.single()
        assertEquals("patok", l.name)
        assertEquals(GeometryType.POINT, l.geometryType)
        assertEquals(listOf("P1", "P2", "P3"), l.features.map { it.name })
        assertEquals(mapOf("kode" to "001", "tinggi" to "701.5", "jumlah" to "3", "ket" to "Désa Cibiru, \"blok A\""), l.features[0].attributes)
        assertEquals(AttributeType.NUMERIC, l.fields.single { it.name == "tinggi" }.type)
        assertPoint(-6.9147, 107.6098, (l.features[0].geometry as ImportedGeometry.Points).points.single())
    }

    @Test fun tracksKeepSegments() {
        val l = readFixture("jalan.gpx").layers.single()
        assertEquals(GeometryType.LINE, l.geometryType)
        assertEquals(listOf(1, 2), l.features.map { (it.geometry as ImportedGeometry.Lines).lines.size })
        assertEquals("4.5", l.features[0].attributes["lebar"])
        assertPoint(-6.94, 107.63, (l.features[1].geometry as ImportedGeometry.Lines).lines[1][1])
    }

    @Test fun everyKindGetsItsLayer() {
        val f = file(
            "rute.gpx",
            gpx(
                """<metadata><name>Meta</name></metadata>
                <wpt lat="-6.9" lon="107.6"><ele>700.5</ele><time>2026-01-02T03:04:05Z</time><name>W</name><desc>ket</desc><sym>Flag</sym></wpt>
                <rte><name>R</name><rtept lat="-6.9" lon="107.6"/><rtept lat="-6.8" lon="107.7"><ele>5</ele></rtept></rte>
                <trk><name>T</name><cmt>c</cmt><trkseg><trkpt lat="-6.9" lon="107.6"><ele>1</ele><time>2026-01-02T03:04:05Z</time></trkpt>
                <trkpt lat="-6.8" lon="107.7"><ele>2</ele></trkpt></trkseg><trkseg></trkseg></trk>""",
            ),
        )
        val r = read(f)
        assertEquals(listOf("rute_waypoints", "rute_routes", "rute_tracks"), r.layers.map { it.name })
        val w = r.layers[0].features.single()
        assertEquals("ket", w.remarks)
        assertEquals(mapOf("time" to "2026-01-02T03:04:05Z", "sym" to "Flag"), w.attributes)
        assertEquals(700.5, (w.geometry as ImportedGeometry.Points).points.single().height!!, 0.0)
        assertEquals(listOf(null, 5.0), (r.layers[1].features.single().geometry as ImportedGeometry.Lines).lines.single().map { it.height })
        val t = r.layers[2].features.single()
        assertEquals(1, (t.geometry as ImportedGeometry.Lines).lines.size)
        assertEquals(mapOf("cmt" to "c", "time" to "2026-01-02T03:04:05Z"), t.attributes) // a track takes the time of its first point
        assertEquals(emptyList<ImportWarning>(), r.warnings)
    }

    @Test fun badPointsAreCounted() {
        val r = read(file("b.gpx", gpx("""<wpt lat="x" lon="107"/><wpt lon="107"/><wpt lat="91" lon="1"/><wpt lat="-6" lon="107"/>""")))
        assertEquals(3, r.warned(ImportWarningKind.COORDINATES_OUT_OF_RANGE))
        assertEquals(1, r.layers.single().features.count { it.geometry != null })
        assertNull(r.layers.single().features[0].geometry)
    }

    @Test fun decimalCommaCoordinates() {
        val p = read(file("c.gpx", gpx("""<wpt lat="-6,9" lon="107,6"/>"""))).layers.single().features.single().geometry as ImportedGeometry.Points
        assertPoint(-6.9, 107.6, p.points.single())
    }

    @Test fun shortTracksAreIncomplete() {
        val r = read(file("s.gpx", gpx("""<trk><trkseg><trkpt lat="-6" lon="107"/></trkseg></trk><trk/>""")))
        assertEquals(1, r.warned(ImportWarningKind.INCOMPLETE_GEOMETRY))
        assertEquals(1, r.warned(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY))
        assertEquals(GeometryType.LINE, r.layers.single().geometryType)
    }

    @Test fun emptyAndBroken() {
        assertEquals(ImportError.EMPTY, error(file("e.gpx", gpx("<metadata/>"))).error)
        assertEquals(ImportError.CORRUPT, error(file("c.gpx", "<gpx><wpt lat=\"1\" lon=\"2\">")).error)
        assertEquals(ImportError.CORRUPT, error(file("d.gpx", "<!DOCTYPE gpx [<!ENTITY a 'b'>]><gpx><wpt lat=\"1\" lon=\"2\"><name>&a;</name></wpt></gpx>")).error)
        assertEquals(ImportError.CORRUPT, error(file("deep.gpx", "<gpx><wpt lat=\"1\" lon=\"2\"><extensions>" + "<a>".repeat(100_000))).error)
    }

    @Test fun truncatedAndCorruptedFilesGiveImportExceptions() {
        val errors = fuzz(Fixtures.bytes("jalan.gpx"), "fuzz.gpx")
        assertTrue(errors.toString(), errors.drop(1).all { it == ImportError.CORRUPT || it == ImportError.EMPTY || it == ImportError.UNKNOWN_FORMAT })
    }
}
