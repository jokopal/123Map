package app.map123.core.io.imports

import app.map123.core.model.GeometryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** FlatGeobuf and MapInfo MIF fixtures written by GDAL's own drivers (scripts/make_import_fixtures.py). */
class FlatGeobufMifReaderTest : ImportTest() {
    @Test fun flatGeobufPointsWithIndexAndAttributes() {
        val r = readFixture("patok.fgb")
        assertEquals(ImportFormat.FLATGEOBUF, r.format)
        assertEquals("EPSG:4326", r.crs)
        val l = r.layers.single()
        assertEquals(GeometryType.POINT, l.geometryType)
        // With a spatial index GDAL writes features in Hilbert order, as ogrinfo shows them.
        val byName = l.features.associateBy { it.name }
        assertEquals(setOf("P1", "P2", "P3"), byName.keys)
        val p1 = byName.getValue("P1")
        assertPoint(-6.9147, 107.6098, (p1.geometry as ImportedGeometry.Points).points.single())
        assertEquals(mapOf("kode" to "001", "tinggi" to "701.5", "jumlah" to "3", "ket" to "Désa Cibiru, \"blok A\""), p1.attributes)
        assertEquals(setOf("kode", "tinggi", "jumlah"), byName.getValue("P2").attributes.keys)
    }

    @Test fun flatGeobufProjectedPolygonsWithHolesAndParts() {
        val r = readFixture("bidang_32748.fgb")
        assertEquals("EPSG:32748", r.crs)
        val l = r.layers.single()
        assertEquals(GeometryType.POLYGON, l.geometryType)
        val one = (l.features[0].geometry as ImportedGeometry.Polygons).polygons.single()
        assertEquals(listOf(4, 4), one.map { it.size })
        assertPoint(-6.92, 107.60, one[0][0], 1e-8)
        val two = (l.features[1].geometry as ImportedGeometry.Polygons).polygons
        assertEquals(listOf(listOf(3), listOf(4, 3)), two.map { p -> p.map { it.size } })
    }

    @Test fun flatGeobufLinesKeepPartsAndHeights() {
        val l = readFixture("jalan_3d.fgb").layers.single()
        assertEquals(GeometryType.LINE, l.geometryType)
        val one = (l.features[0].geometry as ImportedGeometry.Lines).lines.single()
        assertEquals(listOf(700.5, 701.5, 702.5), one.map { it.height })
        assertEquals(2, (l.features[1].geometry as ImportedGeometry.Lines).lines.size)
    }

    @Test fun truncatedFlatGeobufIsCorrupt() {
        val bytes = Fixtures.bytes("patok.fgb")
        val f = dir.resolve("cut.fgb").apply { writeBytes(bytes.copyOf(bytes.size - 7)) }
        assertEquals(ImportError.CORRUPT, assertThrows(ImportException::class.java) { read(f) }.error)
    }

    @Test fun indexSizeMatchesThePackedRtree() {
        assertEquals((3 + 1) * 40, FlatGeobufReader.indexSize(3, 16))
        assertEquals((20 + 2 + 1) * 40, FlatGeobufReader.indexSize(20, 16))
    }

    @Test fun mifZipPointsWithAttributes() {
        val r = readFixture("mif_patok.zip")
        assertEquals(ImportFormat.MAPINFO, r.format)
        assertEquals("EPSG:4326", r.crs)
        val l = r.layers.single()
        assertEquals(listOf("P1", "P2", "P3"), l.features.map { it.name })
        assertPoint(-6.9147, 107.6098, (l.features[0].geometry as ImportedGeometry.Points).points.single())
        assertEquals("Désa Cibiru, \"blok A\"", l.features[0].attributes["ket"])
        assertEquals("701.5", l.features[0].attributes["tinggi"])
    }

    @Test fun mifZipUtmRegionsFindTheirHoles() {
        val r = readFixture("mif_bidang_32748.zip")
        assertEquals("EPSG:32748", r.crs) // MapInfo's TM parameters, recognised as UTM 48S
        val l = r.layers.single()
        assertEquals(GeometryType.POLYGON, l.geometryType)
        val one = (l.features[0].geometry as ImportedGeometry.Polygons).polygons.single()
        assertEquals(listOf(4, 4), one.map { it.size })
        assertPoint(-6.92, 107.60, one[0][0], 1e-7)
        val two = (l.features[1].geometry as ImportedGeometry.Polygons).polygons
        assertEquals(listOf(listOf(3), listOf(4, 3)), two.map { p -> p.map { it.size } })
        assertEquals("2.5", l.features[0].attributes["luas"])
    }
}
