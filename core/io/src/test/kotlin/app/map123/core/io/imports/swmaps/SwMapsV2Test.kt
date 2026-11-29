package app.map123.core.io.imports.swmaps

import android.database.sqlite.SQLiteDatabase
import app.map123.core.io.imports.ImportFormat
import app.map123.core.io.imports.ImportResult
import app.map123.core.io.imports.ImportWarningKind
import app.map123.core.io.imports.ImportedField
import app.map123.core.io.imports.ImportedGeometry.Lines
import app.map123.core.io.imports.ImportedGeometry.Points
import app.map123.core.io.imports.ImportedGeometry.Polygons
import app.map123.core.io.imports.ImportedLayer
import app.map123.core.io.imports.ImportedPoint
import app.map123.core.io.imports.swmaps.SwMapsFiles.feature2
import app.map123.core.io.imports.swmaps.SwMapsFiles.field2
import app.map123.core.io.imports.swmaps.SwMapsFiles.layer2
import app.map123.core.io.imports.swmaps.SwMapsFiles.point
import app.map123.core.io.imports.swmaps.SwMapsFiles.row
import app.map123.core.io.imports.swmaps.SwMapsFiles.value2
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class SwMapsV2Test {
    private lateinit var root: File

    @Before fun setUp() { root = Files.createTempDirectory("sw2").toFile() }

    @After fun tearDown() { root.deleteRecursively() }

    private fun swmz(version: Int = 115, schema: List<String> = SwMapsFiles.V2, fill: SQLiteDatabase.() -> Unit): File {
        val db = SwMapsFiles.db(File(root, "p.db"), version, schema, fill)
        return SwMapsFiles.zip(File(root, "p.swmz"), "Projects/Survei.swm2" to db.readBytes())
    }

    private fun read(version: Int = 115, schema: List<String> = SwMapsFiles.V2, fill: SQLiteDatabase.() -> Unit): ImportResult =
        SwMapsReader.read(swmz(version, schema, fill), "p.swmz")

    private fun ImportResult.layer(name: String): ImportedLayer = layers.single { it.name == name }

    private fun ImportResult.count(kind: ImportWarningKind, detail: String = ""): Int =
        warnings.filter { it.kind == kind && it.detail.contains(detail) }.sumOf { it.count }

    @Test fun recognisesSwmzByContentNotByName() {
        val f = swmz { layer2("l", "Patok", "POINT") }
        val renamed = File(root, "unknown.bin").also { f.copyTo(it) }
        assertTrue(SwMapsReader.canRead(renamed))
        assertFalse(SwMapsReader.canRead(SwMapsFiles.zip(File(root, "a.swmz"), "doc.kml" to byteArrayOf(1))))
        assertFalse(SwMapsReader.canRead(File(root, "t.swmaps").apply { writeText("hello") }))
        assertFalse(SwMapsReader.canRead(File(root, "absent")))
    }

    @Test fun readsPointLayerWithFieldsValuesAndColour() {
        val r = read {
            layer2("l", "Patok", "POINT", -8323328)
            field2("f1", "l", "Kode", "TEXT")
            field2("f2", "l", "Tinggi", "NUMERIC")
            field2("f3", "l", "Jenis", "OPTIONS", "Beton||Besi")
            field2("f4", "l", "Kondisi", "CHECKLIST", "Utuh||Retak||Miring")
            feature2("a", "l", "P1", "dekat pagar")
            point("a", 0, -6.9147, 107.6098, 712.5)
            value2("a", "f1", "BPN-01")
            value2("a", "f2", "1.50")
            value2("a", "f3", "Besi")
            value2("a", "f4", "Utuh||Miring")
        }
        assertEquals(ImportFormat.SWMAPS, r.format)
        val l = r.layer("Patok")
        assertEquals(GeometryType.POINT, l.geometryType)
        assertEquals(-8323328, l.color)
        assertEquals(
            listOf(
                ImportedField("Kode", AttributeType.TEXT),
                ImportedField("Tinggi", AttributeType.NUMERIC),
                ImportedField("Jenis", AttributeType.OPTIONS, listOf("Beton", "Besi")),
                ImportedField("Kondisi", AttributeType.CHECKLIST, listOf("Utuh", "Retak", "Miring")),
            ),
            l.fields,
        )
        val f = l.features.single()
        assertEquals("P1", f.name)
        assertEquals("dekat pagar", f.remarks)
        assertEquals(Points(listOf(ImportedPoint(-6.9147, 107.6098, 712.5))), f.geometry)
        // 123Map stores a checklist as ticked options joined by ", "
        assertEquals(mapOf("Kode" to "BPN-01", "Tinggi" to "1.50", "Jenis" to "Besi", "Kondisi" to "Utuh, Miring"), f.attributes)
        assertTrue(r.warnings.toString(), r.warnings.isEmpty())
    }

    @Test fun checklistWhoseOptionsContainTheSeparatorStaysReadableAsText() {
        val r = read {
            layer2("l", "L", "POINT")
            field2("f", "l", "K", "CHECKLIST", "Retak, kecil||Utuh")
            feature2("a", "l")
            point("a", 0, 1.0, 2.0)
            value2("a", "f", "Retak, kecil||Utuh")
        }
        assertEquals(listOf(ImportedField("K", AttributeType.TEXT)), r.layer("L").fields)
        assertEquals("Retak, kecil||Utuh", r.layer("L").features.single().attributes["K"])
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "checklist"))
    }

    @Test fun lineVerticesFollowSeqAndPolygonRingIsOpen() {
        val r = read {
            layer2("l", "Jalan", "LINE")
            layer2("g", "Bidang", "Polygon")
            feature2("a", "l")
            point("a", 10, 3.0, 13.0)
            point("a", 2, 2.0, 12.0, null)
            point("a", 1, 1.0, 11.0, 5)
            feature2("b", "g")
            listOf(0.0 to 0.0, 0.0 to 1.0, 1.0 to 1.0, 0.0 to 0.0).forEachIndexed { i, (la, lo) -> point("b", i, la, lo) }
        }
        assertEquals(
            Lines(listOf(listOf(ImportedPoint(1.0, 11.0, 5.0), ImportedPoint(2.0, 12.0), ImportedPoint(3.0, 13.0, 0.0)))),
            r.layer("Jalan").features.single().geometry,
        )
        val ring = listOf(ImportedPoint(0.0, 0.0, 0.0), ImportedPoint(0.0, 1.0, 0.0), ImportedPoint(1.0, 1.0, 0.0))
        assertEquals(Polygons(listOf(listOf(ring))), r.layer("Bidang").features.single().geometry)
        assertEquals(GeometryType.POLYGON, r.layer("Bidang").geometryType)
    }

    @Test fun pointMetadataBecomesAttributes() {
        val r = read {
            layer2("l", "Patok", "POINT")
            field2("f", "l", "time", "TEXT") // a user field with the same name keeps it
            feature2("a", "l")
            point(
                "a", 0, -6.9, 107.6, 700.0, "ortho_ht" to 675.123456789, "time" to 1_764_300_000_000L, "start_time" to 1_764_299_990_000L,
                "instrument_ht" to 1.8, "fix_quality" to 4, "speed" to 0, "snap_id" to "s1", "bearing" to 0, "accuracy_h" to 0.012345678,
                "accuracy_v" to 0.021, "pos_data" to "PD", "additional_data" to "{\"sats\":22}",
            )
            value2("a", "f", "pagi")
            feature2("b", "l")
            point("b", 0, -6.9, 107.6, 700.0, "accuracy_h" to 0, "fix_quality" to 42)
        }
        val l = r.layer("Patok")
        val (a, b) = l.features
        assertEquals(
            mapOf(
                "time" to "pagi", "fix_quality" to "4 (RTK Fix)", "accuracy_h" to "0.012345678", "accuracy_v" to "0.021", "time_2" to "2025-11-28T03:20:00Z",
                "start_time" to "2025-11-28T03:19:50Z", "instrument_ht" to "1.8", "ortho_ht" to "675.123456789", "snap_id" to "s1", "pos_data" to "PD",
                "additional_data" to "{\"sats\":22}",
            ),
            a.attributes,
        )
        assertEquals(mapOf("accuracy_h" to "0", "fix_quality" to "42"), b.attributes)
        assertEquals(AttributeType.NUMERIC, l.fields.single { it.name == "accuracy_h" }.type)
        assertEquals(AttributeType.TEXT, l.fields.single { it.name == "fix_quality" }.type)
        assertFalse("columns that are 0 everywhere carry nothing", l.fields.any { it.name == "speed" || it.name == "bearing" })
        assertEquals(0, r.count(ImportWarningKind.UNSUPPORTED_CONTENT))
    }

    @Test fun lostVertexMetadataOfLinesAndPolygonsIsReported() {
        val r = read {
            layer2("l", "Jalan", "LINE")
            feature2("a", "l")
            point("a", 0, 1.0, 1.0, 0, "fix_quality" to 4, "accuracy_h" to 0.01)
            point("a", 1, 1.0, 2.0, 0, "fix_quality" to 5)
            point("a", 2, 1.0, 3.0, 0, "fix_quality" to 0)
        }
        val w = r.warnings.single()
        assertEquals(ImportWarningKind.UNSUPPORTED_CONTENT, w.kind)
        assertEquals(2, w.count)
        assertTrue(w.detail, w.detail.contains("accuracy_h") && w.detail.contains("fix_quality") && !w.detail.contains("bearing"))
    }

    @Test fun multiPointFeatureKeepsAllPointsAndReportsLostMetadata() {
        val r = read {
            layer2("l", "P", "POINT")
            feature2("a", "l")
            point("a", 0, 1.0, 1.0, 0, "fix_quality" to 4)
            point("a", 1, 2.0, 2.0, 0, "fix_quality" to 1)
        }
        val f = r.layer("P").features.single()
        assertEquals(2, (f.geometry as Points).points.size)
        assertEquals("4 (RTK Fix)", f.attributes["fix_quality"])
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "fix_quality"))
    }

    @Test fun tracksBecomeALineLayer() {
        val r = read {
            layer2("l", "Tracks", "POINT") // the name is taken
            row("tracks", "uuid" to "t1", "name" to "Pagi", "color" to "-65536", "description" to "jalan kaki")
            row("tracks", "uuid" to "t2", "name" to "Siang", "color" to "-65536", "description" to null)
            point("t1", 1, 1.0, 2.0)
            point("t1", 0, 1.0, 1.0)
            point("t2", 0, 3.0, 1.0)
            point("t2", 1, 3.0, 2.0)
        }
        val t = r.layer("Tracks_2")
        assertEquals(GeometryType.LINE, t.geometryType)
        assertEquals(-65536, t.color)
        assertEquals(listOf("Pagi", "Siang"), t.features.map { it.name })
        assertEquals("jalan kaki", t.features[0].remarks)
        assertEquals(Lines(listOf(listOf(ImportedPoint(1.0, 1.0, 0.0), ImportedPoint(1.0, 2.0, 0.0)))), t.features[0].geometry)
    }

    @Test fun tracksOfDifferentColoursLoseThemAndSaySo() {
        val r = read {
            row("tracks", "uuid" to "t1", "name" to "A", "color" to "-65536")
            row("tracks", "uuid" to "t2", "name" to "B", "color" to "-1")
            for (t in listOf("t1", "t2")) { point(t, 0, 1.0, 1.0); point(t, 1, 1.0, 2.0) }
        }
        assertNull(r.layer("Tracks").color)
        assertEquals(2, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "track colour"))
    }

    @Test fun photoPointsBecomeAPointLayer() {
        val r = read {
            row("photos", "uuid" to "h1", "remarks" to "sumber air", "photo_path" to "/storage/emulated/0/Photos/a.jpg")
            row("photos", "uuid" to "h2", "remarks" to "", "photo_path" to "..")
            point("h1", null, 1.0, 2.0, 3.0, "time" to 1_764_300_000_000L)
        }
        val l = r.layer("Photo points")
        assertEquals(GeometryType.POINT, l.geometryType)
        assertEquals(ImportedField("photo", AttributeType.PHOTO), l.fields.first())
        val (a, b) = l.features
        assertEquals("sumber air", a.remarks)
        assertEquals(Points(listOf(ImportedPoint(1.0, 2.0, 3.0))), a.geometry)
        assertEquals(mapOf("photo" to "a.jpg", "time" to "2025-11-28T03:20:00Z"), a.attributes)
        assertNull(b.geometry)
        assertFalse("photo" in b.attributes)
        assertEquals(1, r.count(ImportWarningKind.MEDIA_MISSING))
        assertEquals(1, r.count(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY))
    }

    @Test fun mediaValuesAreReducedToFileNamesAndCounted() {
        val r = read {
            layer2("l", "L", "POINT")
            field2("f", "l", "Foto", "PHOTO")
            field2("v", "l", "Video", "VIDEO")
            field2("s", "l", "Suara", "AUDIO")
            feature2("a", "l"); point("a", 0, 1.0, 1.0)
            value2("a", "f", "../../x/foto.jpg", "PHOTO")
            value2("a", "v", "C:\\dir\\v.mp4", "VIDEO")
            value2("a", "s", "", "AUDIO")
        }
        assertEquals(listOf(AttributeType.PHOTO, AttributeType.VIDEO, AttributeType.AUDIO), r.layer("L").fields.map { it.type })
        assertEquals(mapOf("Foto" to "foto.jpg", "Video" to "v.mp4"), r.layer("L").features.single().attributes)
        assertEquals(2, r.count(ImportWarningKind.MEDIA_MISSING))
    }

    @Test fun badCoordinateDropsTheWholeGeometryNotJustTheVertex() {
        val r = read {
            layer2("l", "L", "LINE")
            feature2("a", "l", "A")
            point("a", 0, 1.0, 1.0); point("a", 1, 91.0, 1.0); point("a", 2, 1.0, 2.0)
            feature2("b", "l", "B")
            point("b", 0, "1,5", 1.0); point("b", 1, 1.0, 1.0)
            feature2("c", "l", "C")
            point("c", 0, null, 1.0); point("c", 1, 1.0, 1.0)
        }
        assertEquals(listOf(null, null, null), r.layer("L").features.map { it.geometry })
        assertEquals(3, r.count(ImportWarningKind.COORDINATES_OUT_OF_RANGE))
    }

    @Test fun incompleteGeometryIsKeptAndReported() {
        val r = read {
            layer2("l", "L", "LINE"); layer2("g", "G", "POLYGON")
            feature2("a", "l"); point("a", 0, 1.0, 1.0)
            feature2("b", "g"); point("b", 0, 1.0, 1.0); point("b", 1, 1.0, 2.0)
            feature2("c", "g")
        }
        assertEquals(Lines(listOf(listOf(ImportedPoint(1.0, 1.0, 0.0)))), r.layer("L").features.single().geometry)
        assertNull(r.layer("G").features[1].geometry)
        assertEquals(2, r.count(ImportWarningKind.INCOMPLETE_GEOMETRY))
        assertEquals(1, r.count(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY))
    }

    @Test fun fieldsThatNameTheirLayerInsteadOfItsUuidAreFound() { // as in SwMapsLib's converted sample
        val r = read {
            layer2("l", "Patok", "POINT")
            field2("f", "Patok", "Kode", "TEXT")
            feature2("a", "l"); point("a", 0, 1.0, 1.0); value2("a", "f", "X")
        }
        assertEquals("X", r.layer("Patok").features.single().attributes["Kode"])
    }

    @Test fun duplicateAndBlankFieldNamesStayApart() {
        val r = read {
            layer2("l", "L", "POINT")
            field2("f1", "l", "Kode", "TEXT"); field2("f2", "l", "kode", "TEXT"); field2("f3", "l", null, "TEXT")
            feature2("a", "l"); point("a", 0, 1.0, 1.0)
            value2("a", "f1", "1"); value2("a", "f2", "2"); value2("a", "f3", "3")
        }.let { it.layer("L") }
        assertEquals(listOf("Kode", "kode_2", "field"), r.fields.map { it.name })
        assertEquals(mapOf("Kode" to "1", "kode_2" to "2", "field" to "3"), r.features.single().attributes)
    }

    @Test fun orphansAreCountedNotSilentlyDropped() {
        val r = read {
            layer2("l", "L", "POINT")
            field2("f", "gone", "X", "TEXT")
            feature2("a", "l"); point("a", 0, 1.0, 1.0)
            feature2("b", "gone"); point("b", 0, 1.0, 1.0)
            value2("a", "nofield", "v"); value2("nofeature", "f", "v"); value2("a", "nofield", "")
            point("nofeature", 0, 1.0, 1.0)
        }
        assertEquals(1, r.layers.size)
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "features without a layer"))
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "vertices without a feature"))
        assertEquals(2, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "attribute values"))
    }

    @Test fun contentTheContractCannotCarryIsReported() {
        val r = read {
            layer2("l", "L", "POINT")
            execSQL("UPDATE feature_layers SET group_name = 'G', png_symbol = x'00'")
            row("project_attributes", "attr" to "Surveyor", "value" to "x")
            row("external_layers", "uuid" to "e", "name" to "Peta")
            row("layer_style", "layer_id" to "l")
        }
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "project attributes: Surveyor"))
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "external layers: Peta"))
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "layer groups"))
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "icons"))
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "styles by value"))
    }

    @Test fun unknownTypesFallBackLikeTheReferenceAndAreReported() {
        val r = read {
            layer2("l", "L", "BLOB"); layer2("m", "M", null)
            field2("f", "l", "X", "SIGNATURE"); field2("n", "l", "Y", null)
        }
        assertEquals(GeometryType.POINT, r.layer("L").geometryType)
        assertEquals(GeometryType.POINT, r.layer("M").geometryType)
        assertEquals(listOf(AttributeType.TEXT, AttributeType.TEXT), r.layer("L").fields.map { it.type })
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "SIGNATURE"))
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "BLOB"))
    }

    @Test fun olderSchemaWithFewerColumnsIsRead() {
        val r = read(102, SwMapsFiles.V2_102) {
            row("feature_layers", "uuid" to "l", "name" to "Sumber", "geom_type" to "Point", "color" to 0)
            field2("f", "l", "Nama", "Text")
            feature2("a", "l"); point("a", 0, 27.75, 86.06, 2447.2, "instrument_ht" to 2.3, "fix_quality" to 2)
            value2("a", "f", "X", "Text")
        }
        val l = r.layer("Sumber")
        assertNull(l.color)
        assertEquals(mapOf("Nama" to "X", "fix_quality" to "2 (DGPS)", "instrument_ht" to "2.3"), l.features.single().attributes)
    }

    @Test fun rawDataInTheArchiveIsReported() {
        val db = SwMapsFiles.db(File(root, "p.db"), 115, SwMapsFiles.V2) { layer2("l", "L", "POINT") }
        val z = SwMapsFiles.zip(
            File(root, "p.swmz"), "RawData/1.sbf" to byteArrayOf(1), "Photos/a.jpg" to byteArrayOf(1), "Projects/a.swm2" to db.readBytes(),
            "Projects/a.swm2-wal" to byteArrayOf(1),
        )
        val r = SwMapsReader.read(z, "p.swmz")
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "RawData/1.sbf"))
        assertEquals(1, r.count(ImportWarningKind.UNSUPPORTED_CONTENT, "unsaved changes"))
    }
}
