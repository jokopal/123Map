package app.map123.core.io.imports

import app.map123.core.model.AttributeType
import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.HeightSource
import app.map123.core.model.LatLon
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.ProjectStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class ProjectImporterTest : ImportTest() {
    private lateinit var db: ProjectDb
    private val default = 0xFF123456.toInt()

    @Before fun openProject() {
        db = ProjectStore(File(dir, "projects"), "dev").create("P")
    }

    @After fun closeProject() = db.close()

    private fun p(lat: Double, lon: Double, h: Double? = null) = ImportedPoint(lat, lon, h)
    private fun feature(g: ImportedGeometry?, name: String = "", attributes: Map<String, String> = emptyMap()) = ImportedFeature(name, "", g, attributes)
    private fun layer(type: GeometryType, features: List<ImportedFeature>, fields: List<ImportedField> = emptyList(), name: String = "L", color: Int? = null) =
        ImportedLayer(name, type, fields, features, color)

    private fun import(vararg layers: ImportedLayer) =
        ProjectImporter.import(db, ImportResult(ImportFormat.GEOJSON, layers.toList(), "EPSG:4326", emptyList()), defaultColor = default)

    private fun features(i: Int = 0) = db.features(db.layers()[i].meta.uuid)
    private fun attributes(i: Int = 0): List<Map<String, String>> {
        val fields = db.fields(db.layers()[i].meta.uuid).associate { it.meta.uuid to it.name }
        return features(i).map { f -> f.attributes.associate { fields.getValue(it.fieldUuid) to it.value } }
    }

    @Test fun pointsWithFieldsAndManualVertices() {
        val warnings = import(
            layer(
                GeometryType.POINT,
                listOf(
                    ImportedFeature("A", "cat", ImportedGeometry.Points(listOf(p(-6.0, 107.0, 12.5))), mapOf("Kode" to "x", "Nilai" to "1.5", "tidak ada" to "z")),
                    feature(ImportedGeometry.Points(listOf(p(-6.1, 107.1)))),
                ),
                listOf(ImportedField("Kode", AttributeType.TEXT), ImportedField("Nilai", AttributeType.NUMERIC), ImportedField("Pilih", AttributeType.OPTIONS, listOf("a", "b"))),
                name = "Patok", color = 0x80FF0000.toInt(),
            ),
        )
        assertEquals(emptyList<ImportWarning>(), warnings)
        val l = db.layers().single()
        assertEquals("Patok", l.name)
        assertEquals(GeometryType.POINT, l.geometryType)
        assertEquals(0xFFFF0000.toInt(), l.color)
        val fields = db.fields(l.meta.uuid)
        assertEquals(listOf("Kode", "Nilai", "Pilih", "elev_file"), fields.map { it.name })
        assertEquals(listOf("a", "b"), fields[2].choices)
        assertEquals(AttributeType.NUMERIC, fields[3].type)
        assertEquals(listOf(mapOf("Kode" to "x", "Nilai" to "1.5", "elev_file" to "12.5"), emptyMap()), attributes())
        val f = features()[0]
        assertEquals("A" to "cat", f.name to f.remarks)
        val v = f.vertices.single()
        assertEquals(LatLon(-6.0, 107.0), v.toLatLon())
        assertEquals(CoordinateSource.MANUAL, v.source)
        assertEquals(FixQuality.MANUAL, v.fixQuality)
        assertEquals(HeightSource.NONE, v.heightSource)
        for (x in listOf(v.ellipsoidHeight, v.orthoHeight, v.geoidSeparation, v.accuracyH, v.accuracyV, v.hdop, v.pdop)) assertNull(x)
        assertTrue(v.time > 1_700_000_000_000L)
    }

    @Test fun noHeightsNoField() {
        import(layer(GeometryType.POINT, listOf(feature(ImportedGeometry.Points(listOf(p(-6.0, 107.0)))))))
        assertEquals(emptyList<String>(), db.fields(db.layers().single().meta.uuid).map { it.name })
        assertEquals(default, db.layers().single().color)
    }

    @Test fun existingElevationFieldIsReused() {
        import(
            layer(
                GeometryType.POINT,
                listOf(
                    feature(ImportedGeometry.Points(listOf(p(-6.0, 107.0, 5.0))), attributes = mapOf("elev_file" to "9")),
                    feature(ImportedGeometry.Points(listOf(p(-6.0, 107.0, 5.0)))),
                ),
                listOf(ImportedField("elev_file", AttributeType.NUMERIC)),
            ),
        )
        assertEquals(listOf(mapOf("elev_file" to "9"), mapOf("elev_file" to "5")), attributes())
    }

    /** A contour has one height; a profile has many, which an attribute cannot hold. */
    @Test fun lineHeights() {
        val w = import(
            layer(
                GeometryType.LINE,
                listOf(
                    feature(ImportedGeometry.Lines(listOf(listOf(p(-6.0, 107.0, 25.0), p(-6.1, 107.0, 25.0))))),
                    feature(ImportedGeometry.Lines(listOf(listOf(p(-6.0, 107.0, 1.0), p(-6.1, 107.0, 2.0))))),
                ),
            ),
        )
        assertEquals(listOf(mapOf("elev_file" to "25"), emptyMap()), attributes())
        assertEquals(listOf(ImportWarning(ImportWarningKind.UNSUPPORTED_CONTENT, 1, "elev_file")), w)
    }

    @Test fun multipartsAreSplitAndHolesDropped() {
        val square = listOf(p(-6.0, 107.0), p(-6.0, 107.1), p(-6.1, 107.1), p(-6.1, 107.0))
        val hole = listOf(p(-6.02, 107.02), p(-6.02, 107.03), p(-6.03, 107.03))
        val w = import(
            layer(
                GeometryType.POLYGON,
                listOf(
                    feature(ImportedGeometry.Polygons(listOf(listOf(square, hole, hole), listOf(square))), "M", mapOf("a" to "1")),
                    feature(ImportedGeometry.Polygons(listOf(listOf(square))), "S"),
                ),
                listOf(ImportedField("a", AttributeType.TEXT)),
            ),
            layer(GeometryType.POINT, listOf(feature(ImportedGeometry.Points(listOf(p(-6.0, 107.0), p(-6.1, 107.0)))))),
        )
        assertEquals(listOf("M", "M", "S"), features(0).map { it.name })
        assertEquals(listOf(4, 4, 4), features(0).map { it.vertices.size })
        assertEquals(listOf("1", "1", null), attributes(0).map { it["a"] })
        assertEquals(2, features(1).size)
        assertEquals(setOf(ImportWarning(ImportWarningKind.PARTS_SPLIT, 2), ImportWarning(ImportWarningKind.HOLES_DROPPED, 1)), w.toSet())
    }

    @Test fun incompleteGeometriesKeepTheirVertices() {
        import(
            layer(GeometryType.LINE, listOf(feature(ImportedGeometry.Lines(listOf(listOf(p(-6.0, 107.0))))), feature(ImportedGeometry.Lines(listOf(emptyList()))), feature(ImportedGeometry.Lines(emptyList())))),
            layer(
                GeometryType.POLYGON,
                listOf(
                    feature(ImportedGeometry.Polygons(listOf(listOf(listOf(p(-6.0, 107.0)))))),
                    feature(ImportedGeometry.Polygons(listOf(listOf(listOf(p(-6.0, 107.0), p(-6.1, 107.0)))))),
                    feature(ImportedGeometry.Polygons(listOf(emptyList()))), feature(ImportedGeometry.Polygons(listOf(listOf(emptyList())))),
                    feature(null),
                ),
            ),
            layer(GeometryType.POINT, listOf(feature(ImportedGeometry.Points(emptyList())))),
        )
        assertEquals(listOf(1, 0, 0), features(0).map { it.vertices.size })
        assertTrue(features(0).none { it.isGeometryComplete() })
        assertEquals(listOf(1, 2, 0, 0, 0), features(1).map { it.vertices.size })
        assertEquals(listOf(0), features(2).map { it.vertices.size })
    }

    @Test fun unplaceableVerticesAreLeftOutAndCounted() {
        val w = import(layer(GeometryType.LINE, listOf(feature(ImportedGeometry.Lines(listOf(listOf(p(-6.0, 107.0), p(Double.NaN, 107.0), p(-6.0, 999.0))))))))
        assertEquals(1, features().single().vertices.size)
        assertEquals(listOf(ImportWarning(ImportWarningKind.COORDINATES_OUT_OF_RANGE, 2)), w)
    }

    @Test fun onlyChosenLayers() {
        val a = layer(GeometryType.POINT, listOf(feature(ImportedGeometry.Points(listOf(p(-6.0, 107.0))))), name = "A")
        val result = ImportResult(ImportFormat.CSV, listOf(a, a.copy(name = "B"), a.copy(name = "C")), "EPSG:4326", emptyList())
        ProjectImporter.import(db, result, setOf(2, 0), default)
        assertEquals(listOf("A", "C"), db.layers().map { it.name })
    }

    @Test fun blankAndDuplicateNames() {
        import(
            layer(
                GeometryType.POINT, listOf(feature(ImportedGeometry.Points(listOf(p(-6.0, 107.0))), attributes = mapOf("" to "x", "a" to "1", "A" to "2"))),
                listOf(ImportedField("", AttributeType.TEXT), ImportedField("a", AttributeType.TEXT), ImportedField("A", AttributeType.TEXT)), name = " ",
            ),
        )
        assertEquals(1, db.layers().size)
        assertNotEquals("", db.layers()[0].name.trim())
        assertEquals(setOf("x", "1", "2"), attributes().single().values.toSet())
    }

    /** All or nothing: an error in the second layer undoes the first. */
    @Test fun failureLeavesTheProjectUntouched() {
        db.addLayer("Lama", GeometryType.POINT, 1)
        val good = layer(GeometryType.POINT, listOf(feature(ImportedGeometry.Points(listOf(p(-6.0, 107.0))))))
        val bad = layer(
            GeometryType.POINT,
            object : AbstractList<ImportedFeature>() {
                override val size = 2
                override fun get(index: Int) = if (index == 0) good.features[0] else throw IllegalStateException("stop")
            },
        )
        assertThrows(IllegalStateException::class.java) { import(good, bad) }
        assertEquals(listOf("Lama"), db.layers().map { it.name })
        // The project still works.
        import(good)
        assertEquals(2, db.layers().size)
    }

    @Test fun manyFeaturesAreFast() {
        val features = List(12_000) { i -> feature(ImportedGeometry.Points(listOf(p(-6.0 - i * 1e-5, 107.0, 1.0))), "P$i", mapOf("a" to "v$i", "n" to "$i")) }
        val long = feature(ImportedGeometry.Lines(listOf(List(60_000) { i -> p(-6.0 - i * 1e-6, 107.0) })))
        val start = System.nanoTime()
        import(
            layer(GeometryType.POINT, features, listOf(ImportedField("a", AttributeType.TEXT), ImportedField("n", AttributeType.NUMERIC))),
            layer(GeometryType.LINE, listOf(long)),
        )
        val seconds = (System.nanoTime() - start) / 1e9
        println("ProjectImporter: 12000 points and a 60000 vertex line in $seconds s")
        assertTrue("took $seconds s", seconds < 30)
        assertEquals(12_000, features(0).size)
        assertEquals(60_000, features(1).single().vertices.size)
    }
}
