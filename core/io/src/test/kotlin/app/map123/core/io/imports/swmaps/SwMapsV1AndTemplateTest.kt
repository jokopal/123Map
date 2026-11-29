package app.map123.core.io.imports.swmaps

import android.database.sqlite.SQLiteDatabase
import app.map123.core.io.imports.ImportError
import app.map123.core.io.imports.ImportException
import app.map123.core.io.imports.ImportResult
import app.map123.core.io.imports.ImportWarningKind
import app.map123.core.io.imports.ImportedField
import app.map123.core.io.imports.ImportedGeometry.Lines
import app.map123.core.io.imports.ImportedGeometry.Points
import app.map123.core.io.imports.ImportedGeometry.Polygons
import app.map123.core.io.imports.ImportedPoint
import app.map123.core.io.imports.swmaps.SwMapsFiles.row
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class SwMapsV1AndTemplateTest {
    private lateinit var root: File

    @Before fun setUp() { root = Files.createTempDirectory("sw1").toFile() }

    @After fun tearDown() { root.deleteRecursively() }

    private fun read(version: Int = 20, schema: List<String> = SwMapsFiles.V1, fill: SQLiteDatabase.() -> Unit): ImportResult =
        SwMapsReader.read(SwMapsFiles.db(File(root, "p.swmaps"), version, schema, fill), "p.swmaps")

    private fun ImportResult.layer(name: String) = layers.single { it.name == name }

    private fun ImportResult.count(kind: ImportWarningKind, detail: String = ""): Int =
        warnings.filter { it.kind == kind && it.detail.contains(detail) }.sumOf { it.count }

    private fun SQLiteDatabase.layer1(name: String, type: String, point: Int = -1, line: Int = -2) =
        row("data_layers", "name" to name, "data_type" to type, "point_color" to point, "line_color" to line, "polygon_color" to -3)

    private fun SQLiteDatabase.value1(id: Int, layer: String, field: String, value: String) =
        row("attribute_data", "item_id" to id, "item_layer" to layer, "field" to field, "data_type" to "Text", "value" to value)

    @Test fun readsBareProject() {
        val file = SwMapsFiles.db(File(root, "p.bin"), 20, SwMapsFiles.V1) { layer1("L", "Point") }
        assertTrue(SwMapsReader.canRead(file))
        val r = read {
            layer1("Patok", "Point"); layer1("Jalan", "Line"); layer1("Bidang", "Polygon")
            row("attribute_fields", "item_layer" to "Patok", "field" to "Jenis", "data_type" to "Options", "field_choices" to "Beton||Besi")
            row("attribute_fields", "item_layer" to "Jalan", "field" to "Jenis", "data_type" to "Text")
            row("points", "id" to 1, "uuid" to "a", "lat" to -6.9, "lon" to 107.6, "elv" to 700, "layer" to "Patok", "description" to "ket", "time" to 1_764_300_000_000L, "start_time" to 0)
            row("polylines", "id" to 1, "uuid" to "b", "name" to "Ruas 1", "layer" to "Jalan", "description" to "r", "closed" to 0)
            row("polylines", "id" to 2, "uuid" to "c", "name" to "Bidang 1", "layer" to "Bidang", "closed" to 1)
            for ((line, seq, lat) in listOf(Triple(1, 1, 2.0), Triple(1, 0, 1.0), Triple(2, 0, 1.0), Triple(2, 1, 2.0), Triple(2, 2, 3.0))) {
                row("polyline_points", "line_id" to line, "seq" to seq, "lat" to lat, "lon" to lat * lat, "elv" to 0, "time" to 1_764_300_000_000L)
            }
            value1(1, "Patok", "Jenis", "Besi"); value1(1, "Jalan", "Jenis", "Aspal"); value1(2, "Bidang", "Jenis", "lost")
        }
        val patok = r.layer("Patok")
        assertEquals(-1, patok.color)
        assertEquals(ImportedField("Jenis", AttributeType.OPTIONS, listOf("Beton", "Besi")), patok.fields.first())
        val p = patok.features.single()
        assertEquals("1", p.name) // version 1 points have no name; the reference library uses the number
        assertEquals("ket", p.remarks)
        assertEquals(Points(listOf(ImportedPoint(-6.9, 107.6, 700.0))), p.geometry)
        assertEquals(mapOf("Jenis" to "Besi", "time" to "2025-11-28T03:20:00Z"), p.attributes)
        val jalan = r.layer("Jalan")
        assertEquals(-2, jalan.color)
        assertEquals("Ruas 1", jalan.features.single().name)
        assertEquals(Lines(listOf(listOf(ImportedPoint(1.0, 1.0, 0.0), ImportedPoint(2.0, 4.0, 0.0)))), jalan.features.single().geometry)
        assertEquals(mapOf("Jenis" to "Aspal"), jalan.features.single().attributes)
        assertEquals(3, (r.layer("Bidang").features.single().geometry as Polygons).polygons[0][0].size)
        assertEquals(5, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "vertex data of lines and polygons: time"))
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "attribute values"))
    }

    @Test fun layerWithMixedGeometryIsSplit() {
        val r = read {
            layer1("L", "Line")
            row("attribute_fields", "item_layer" to "L", "field" to "X", "data_type" to "Text")
            row("polylines", "id" to 1, "name" to "garis", "layer" to "L", "closed" to 0)
            row("polylines", "id" to 2, "name" to "bidang", "layer" to "L", "closed" to 1)
            row("points", "id" to 2, "lat" to 1, "lon" to 1, "layer" to "L")
            for (i in 0..2) for (l in 1..2) row("polyline_points", "line_id" to l, "seq" to i, "lat" to i, "lon" to i * i)
            value1(1, "L", "X", "v1"); value1(2, "L", "X", "v2")
        }
        assertEquals(listOf("L" to GeometryType.LINE, "L (POINT)" to GeometryType.POINT, "L (POLYGON)" to GeometryType.POLYGON), r.layers.map { it.name to it.geometryType })
        assertEquals("v1", r.layer("L").features.single().attributes["X"])
        // point 2 and polygon 2 cannot be told apart in attribute_data
        assertEquals("v2", r.layer("L (POLYGON)").features.single().attributes["X"])
        assertEquals("v2", r.layer("L (POINT)").features.single().attributes["X"])
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "share"))
    }

    @Test fun tracksAndPhotoPoints() {
        val r = read {
            row("tracks", "id" to 7, "name" to "T", "color" to -65536, "description" to "d")
            row("track_points", "line_id" to 7, "seq" to 1, "lat" to 2, "lon" to 2, "elv" to 1.5, "time" to 5)
            row("track_points", "line_id" to 7, "seq" to 0, "lat" to 1, "lon" to 1, "elv" to 1.5, "time" to 4)
            row("photos", "lat" to 1, "lon" to 2, "elv" to 3, "description" to "ket", "filename" to "a.jpg")
        }
        val t = r.layer("Tracks")
        assertEquals(-65536, t.color)
        assertEquals(Lines(listOf(listOf(ImportedPoint(1.0, 1.0, 1.5), ImportedPoint(2.0, 2.0, 1.5)))), t.features.single().geometry)
        val p = r.layer("Photo points").features.single()
        assertEquals(Points(listOf(ImportedPoint(1.0, 2.0, 3.0))), p.geometry)
        assertEquals("ket", p.remarks)
        assertEquals(mapOf("photo" to "a.jpg"), p.attributes)
        assertEquals(1, r.count(ImportWarningKind.MEDIA_MISSING))
        assertEquals(2, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "time"))
    }

    @Test fun orphansAreCounted() {
        val r = read {
            layer1("L", "Point")
            row("points", "id" to 1, "lat" to 1, "lon" to 1, "layer" to "gone")
            row("polyline_points", "line_id" to 9, "seq" to 0, "lat" to 1, "lon" to 1)
            row("track_points", "line_id" to 9, "seq" to 0, "lat" to 1, "lon" to 1)
            row("project_attributes", "attr" to "Surveyor", "value" to "x")
            row("layers", "name" to "Peta")
            value1(1, "gone", "X", "v")
        }
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "features without a layer"))
        assertEquals(2, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "vertices without a feature"))
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "project attributes: Surveyor"))
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "external layers: Peta"))
    }

    @Test fun version1InsideSwmz() {
        val db = SwMapsFiles.db(File(root, "x.db"), 20, SwMapsFiles.V1) { layer1("L", "Point") }
        val z = SwMapsFiles.zip(File(root, "p.swmz"), "MapProjects/p.swmaps" to db.readBytes())
        assertTrue(SwMapsReader.canRead(z))
        assertEquals("L", SwMapsReader.read(z, "p.swmz").layers.single().name)
    }

    @Test fun templateOfVersion1() { // TemplateV1Writer, user_version 4
        val file = SwMapsFiles.db(
            File(root, "t.swmt"), 4,
            listOf(
                "CREATE TABLE project_attributes (id INTEGER PRIMARY KEY AUTOINCREMENT, attr TEXT, value TEXT)",
                SwMapsFiles.V1.single { "data_layers" in it }, SwMapsFiles.V1.single { "TABLE attribute_fields" in it },
            ),
        ) {
            layer1("Pipa", "Line", line = -14065960)
            row("attribute_fields", "item_layer" to "Pipa", "field" to "Foto", "data_type" to "Photo", "field_choices" to "")
        }
        assertTrue(SwMapsReader.canRead(file))
        val l = SwMapsReader.read(file, "t.swmt").layers.single()
        assertEquals(GeometryType.LINE, l.geometryType)
        assertEquals(-14065960, l.color)
        assertEquals(listOf(ImportedField("Foto", AttributeType.PHOTO)), l.fields)
        assertTrue(l.features.isEmpty())
    }

    @Test fun templateOfVersion2() { // TemplateV2Writer, user_version 104
        val file = SwMapsFiles.db(
            File(root, "t.swmt"), 104,
            listOf(
                "CREATE TABLE template_info(attr TEXT, value TEXT)",
                "CREATE TABLE project_attributes(attr TEXT,value TEXT,data_type TEXT,field_choices TEXT,required_field INTEGER,field_length INTEGER)",
                "CREATE TABLE feature_layers(uuid TEXT,name TEXT,group_name TEXT,geom_type TEXT,point_symbol TEXT,color INTEGER,fill_color INTEGER,line_width INTEGER,label_field_id TEXT,active INTEGER,drawn INTEGER,png_symbol BLOB)",
                "CREATE TABLE attribute_fields(uuid TEXT,layer_id TEXT,field_name TEXT,data_type TEXT,field_choices TEXT)",
            ),
        ) {
            row("feature_layers", "uuid" to "l", "name" to "Bidang", "geom_type" to "POLYGON", "color" to -1)
            row("attribute_fields", "uuid" to "f", "layer_id" to "l", "field_name" to "Hak", "data_type" to "OPTIONS", "field_choices" to "HM||HGB")
        }
        assertTrue(SwMapsReader.canRead(file))
        val r = SwMapsReader.read(file, "t.swmt")
        assertEquals(listOf(ImportedField("Hak", AttributeType.OPTIONS, listOf("HM", "HGB"))), r.layers.single().fields)
        assertTrue(r.layers.single().features.isEmpty())
        assertTrue(r.warnings.isEmpty())
    }

    @Test fun emptyProjectIsEmpty() {
        assertEquals(ImportError.EMPTY, assertThrows(ImportException::class.java) { read { } }.error)
    }
}
