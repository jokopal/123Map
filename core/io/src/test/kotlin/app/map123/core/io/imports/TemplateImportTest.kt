package app.map123.core.io.imports

import app.map123.core.io.imports.swmaps.SwMapsFiles
import app.map123.core.io.imports.swmaps.SwMapsFiles.row
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import app.map123.core.model.ProjectAttributeType
import app.map123.core.storage.ProjectStore
import app.map123.core.storage.TemplateError
import app.map123.core.storage.TemplateException
import app.map123.core.storage.TemplateStore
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

/** P-05: templates of SW Maps. The files are made here with the published table definitions. */
@RunWith(RobolectricTestRunner::class)
class TemplateImportTest {
    private lateinit var dir: File
    private lateinit var templates: TemplateStore
    private lateinit var store: ProjectStore

    @Before fun setUp() {
        dir = Files.createTempDirectory("tpl").toFile()
        templates = TemplateStore(File(dir, "templates"))
        store = ProjectStore(File(dir, "projects"), "dev")
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    private fun swmt(name: String = "Batas Tanah"): File = SwMapsFiles.db(
        File(dir, "t.swmt"), 104,
        listOf(
            "CREATE TABLE template_info(attr TEXT, value TEXT)",
            "CREATE TABLE project_attributes(attr TEXT,value TEXT,data_type TEXT,field_choices TEXT,required_field INTEGER,field_length INTEGER)",
            "CREATE TABLE feature_layers(uuid TEXT,name TEXT,group_name TEXT,geom_type TEXT,point_symbol TEXT,color INTEGER,fill_color INTEGER,line_width INTEGER,label_field_id TEXT,active INTEGER,drawn INTEGER,png_symbol BLOB)",
            "CREATE TABLE attribute_fields(uuid TEXT,layer_id TEXT,field_name TEXT,data_type TEXT,field_choices TEXT)",
        ),
    ) {
        row("template_info", "attr" to "template_name", "value" to name)
        row("template_info", "attr" to "template_author", "value" to "Kantor")
        row("project_attributes", "attr" to "Surveyor", "value" to "contoh", "data_type" to "TEXT", "required_field" to 1, "field_length" to 30)
        row("project_attributes", "attr" to "Tahap", "data_type" to "OPTIONS", "field_choices" to "1||2", "required_field" to 0, "field_length" to -4)
        row("feature_layers", "uuid" to "l", "name" to "Bidang", "group_name" to "G", "geom_type" to "POLYGON", "color" to -65536)
        row("feature_layers", "uuid" to "m", "name" to "Patok", "geom_type" to "POINT")
        row("attribute_fields", "uuid" to "f", "layer_id" to "l", "field_name" to "Hak", "data_type" to "OPTIONS", "field_choices" to "HM||HGB")
    }

    @Test fun swMapsTemplateMakesAProject() {
        val (summary, warnings) = templates.importTemplate(swmt(), "t.swmt", 0xFF00FF00.toInt())
        assertEquals(listOf("Batas Tanah", "Kantor", 2, 2), listOf(summary.name, summary.author, summary.layerCount, summary.attributeCount))
        assertEquals(listOf("layer groups"), warnings.map { it.detail }) // the attributes are not lost here
        templates.create(store, summary.id, "P").use { p ->
            val (bidang, patok) = p.layers()
            assertEquals(GeometryType.POLYGON, bidang.geometryType)
            assertEquals(listOf(0xFFFF0000.toInt(), 0x40FF0000, 0xFF00FF00.toInt()), listOf(bidang.color, bidang.fillColor, patok.color))
            val hak = p.fields(bidang.meta.uuid).single()
            assertEquals("Hak" to AttributeType.OPTIONS, hak.name to hak.type)
            assertEquals(listOf("HM", "HGB"), hak.choices)
            val (surveyor, tahap) = p.projectAttributes()
            assertEquals(listOf("Surveyor", "", true, 30), listOf(surveyor.name, surveyor.value, surveyor.required, surveyor.maxLength))
            assertEquals(ProjectAttributeType.OPTIONS, tahap.type)
            assertEquals(listOf("1", "2"), tahap.choices)
            assertEquals(0, tahap.maxLength)
        }
    }

    @Test fun namelessTemplateIsNamedAfterItsFile() {
        assertEquals("Punya Saya", templates.importTemplate(swmt(""), "Punya Saya.swmt", 0).summary.name)
    }

    @Test fun ownTemplateAndOtherFiles() {
        val own = store.create("P").use { p -> p.addLayer("L", GeometryType.LINE, 1); templates.save(p, "T", "A") }
        val f = File(dir, "x.json").also { templates.export(own.id, it) }
        val again = templates.importTemplate(f, "x.json", 0)
        assertEquals("T" to 1, again.summary.name to again.summary.layerCount)
        assertTrue(again.warnings.isEmpty())
        f.writeText("bukan template")
        assertEquals(TemplateError.NOT_A_TEMPLATE, assertThrows(TemplateException::class.java) { templates.importTemplate(f, "x.swmt", 0) }.error)
    }

    @Test fun projectIsNotATemplate() {
        val f = SwMapsFiles.db(File(dir, "p.swmaps"), 20, SwMapsFiles.V1) {
            row("data_layers", "name" to "L", "data_type" to "Point")
            row("points", "id" to 1, "lat" to 1, "lon" to 1, "layer" to "L")
        }
        assertEquals(TemplateError.NOT_A_TEMPLATE, assertThrows(TemplateException::class.java) { templates.importTemplate(f, "p.swmaps", 0) }.error)
        assertTrue(templates.list().isEmpty())
    }
}
