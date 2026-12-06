package app.map123.core.storage

import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import app.map123.core.model.PointShape
import app.map123.core.model.ProjectAttributeType
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

/** P-05. */
@RunWith(RobolectricTestRunner::class)
class TemplateStoreTest : StorageTestBase() {
    private lateinit var templates: TemplateStore

    @Before fun openTemplates() {
        templates = TemplateStore(File(dir, "templates"))
    }

    private fun project(): ProjectDb = store.create("Asal").also { p ->
        val patok = p.addLayer("Patok", GeometryType.POINT, 0xFF112233.toInt(), fillColor = 0x40112233, group = "Batas")
        val kode = p.addField(patok.meta.uuid, "Kode", AttributeType.TEXT)
        val jenis = p.addField(patok.meta.uuid, "Jenis", AttributeType.OPTIONS, listOf("beton", "kayu, bambu"))
        p.addField(patok.meta.uuid, "Salah", AttributeType.TEXT).let { p.deleteField(patok.meta.uuid, it.meta.uuid) }
        p.updateLayer(
            patok.copy(
                lineWidth = 2.5f, pointShape = PointShape.TRIANGLE, pngSymbol = byteArrayOf(1, 2, -3), zIndex = 4,
                labelFieldUuid = jenis.meta.uuid, active = false, visible = false,
            ),
        )
        val f = p.newFeature(patok.meta.uuid, "RAHASIA")
        p.appendVertex(patok.meta.uuid, f.meta.uuid, v(-6.9, 107.6))
        p.setAttribute(patok.meta.uuid, f.meta.uuid, kode.meta.uuid, "RAHASIA")
        p.addLayer("Bidang", GeometryType.POLYGON, 1)
        p.addLayer("Hapus", GeometryType.LINE, 1).let { p.deleteLayer(it.meta.uuid) }
        p.saveProjectAttributes(
            listOf(attribute("Surveyor", "RAHASIA", required = true, maxLength = 30), attribute("Tahap", "", ProjectAttributeType.OPTIONS, listOf("1", "2"))),
        )
    }

    @Test fun savedStructureMakesANewProject() {
        val s = project().use { templates.save(it, " Batas Desa ", "BPN") }
        assertEquals(listOf("Batas Desa", "BPN", 2, 2), listOf(s.name, s.author, s.layerCount, s.attributeCount))
        assertEquals(listOf(s), templates.list())
        assertFalse(s.file.readText().contains("RAHASIA")) // structure only
        templates.create(store, s.id, "Proyek Baru").use { p ->
            assertEquals("Proyek Baru", p.project.name)
            assertEquals("Batas Desa", p.project.templateName)
            assertEquals("BPN", p.project.templateAuthor)
            val (patok, bidang) = p.layers() // a layer added later goes on top
            assertEquals(listOf("Patok" to GeometryType.POINT, "Bidang" to GeometryType.POLYGON), listOf(patok, bidang).map { it.name to it.geometryType })
            assertEquals(listOf(0xFF112233.toInt(), 0x40112233), listOf(patok.color, patok.fillColor))
            assertEquals("Batas", patok.group)
            assertEquals(2.5f, patok.lineWidth, 0f)
            assertEquals(PointShape.TRIANGLE, patok.pointShape)
            assertArrayEquals(byteArrayOf(1, 2, -3), patok.pngSymbol)
            assertEquals(false to false, patok.active to patok.visible)
            val fields = p.fields(patok.meta.uuid)
            assertEquals(listOf("Kode" to AttributeType.TEXT, "Jenis" to AttributeType.OPTIONS), fields.map { it.name to it.type })
            assertEquals(listOf("beton", "kayu, bambu"), fields[1].choices)
            assertEquals(fields[1].meta.uuid, patok.labelFieldUuid)
            assertTrue(p.features(patok.meta.uuid).isEmpty())
            val (surveyor, tahap) = p.projectAttributes()
            assertEquals(listOf("Surveyor", "", true, 30), listOf(surveyor.name, surveyor.value, surveyor.required, surveyor.maxLength))
            assertEquals(listOf("1", "2"), tahap.choices)
        }
        assertEquals(2, store.list().size)
    }

    @Test fun exportAndImportRoundTrip() {
        val s = project().use { templates.save(it, "T", "") }
        val out = File(dir, "t.json")
        templates.export(s.id, out)
        assertTrue(templates.delete(s.id))
        assertFalse(templates.delete(s.id))
        assertTrue(templates.list().isEmpty())
        val i = templates.import(out)
        assertEquals(listOf("T", 2, 2), listOf(i.name, i.layerCount, i.attributeCount))
        assertEquals(1, JSONObject(out.readText()).getInt("version"))
        templates.import(out)
        assertEquals(2, templates.list().size) // never overwrites
        templates.create(store, i.id, "P").use { assertEquals(2, it.layers().size) }
    }

    @Test fun missingOrBadIds() {
        val e = assertThrows(TemplateException::class.java) { templates.create(store, "00000000-0000-0000-0000-000000000000", "P") }
        assertEquals(TemplateError.NOT_FOUND, e.error)
        for (id in listOf("../x", "", "a/b", "..")) assertThrows(IllegalArgumentException::class.java) { templates.delete(id) }
        assertTrue(store.list().isEmpty())
        assertThrows(IOException::class.java) { templates.import(File(dir, "tidak-ada.json")) }
        store.create("P").use { p -> assertThrows(IllegalArgumentException::class.java) { templates.save(p, " ", "") } }
    }

    private fun import(text: String): TemplateError {
        val f = File(dir, "i.json").apply { writeText(text) }
        val e = assertThrows(text.take(80), TemplateException::class.java) { templates.import(f) }
        assertEquals(emptyList<String>(), File(dir, "templates").list().orEmpty().toList())
        return e.error
    }

    @Test fun hostileFilesAreRefused() {
        fun doc(body: String) = """{"format":"123map-template","version":1,"name":"T",$body}"""
        assertEquals(TemplateError.NOT_A_TEMPLATE, import(""))
        assertEquals(TemplateError.NOT_A_TEMPLATE, import("[]"))
        assertEquals(TemplateError.NOT_A_TEMPLATE, import("{}"))
        assertEquals(TemplateError.NOT_A_TEMPLATE, import("""{"type":"FeatureCollection"}"""))
        assertEquals(TemplateError.CORRUPT, import("""{"format":"123map-template","version":1,"name":"T"""))
        assertEquals(TemplateError.TOO_NEW, import("""{"format":"123map-template","version":2,"name":"T"}"""))
        assertEquals(TemplateError.CORRUPT, import("""{"format":"123map-template","version":0,"name":"T"}"""))
        assertEquals(TemplateError.CORRUPT, import("""{"format":"123map-template","version":1,"name":" "}"""))
        assertEquals(TemplateError.CORRUPT, import(doc(""""layers":{}""")))
        assertEquals(TemplateError.CORRUPT, import(doc(""""layers":[1]""")))
        fun layer(body: String) = doc(""""layers":[{"name":"L","color":0,"geometryType":"POINT"$body}]""")
        assertEquals(TemplateError.CORRUPT, import(layer("").replace("POINT", "SURFACE")))
        assertEquals(TemplateError.CORRUPT, import(layer(""","pointShape":"STAR"""")))
        assertEquals(TemplateError.CORRUPT, import(layer(""","labelField":0""")))
        assertEquals(TemplateError.CORRUPT, import(layer(""","labelField":-1,"fields":[{"name":"a","type":"TEXT"}]""")))
        assertEquals(TemplateError.CORRUPT, import(layer(""","pngSymbol":"%%%"""")))
        assertEquals(TemplateError.CORRUPT, import(layer(""","lineWidth":1e9""")))
        assertEquals(TemplateError.CORRUPT, import(layer(""","fields":[{"name":"a","type":"X"}]""")))
        assertEquals(TemplateError.CORRUPT, import(layer(""","fields":[${List(501) { """{"name":"a","type":"TEXT"}""" }.joinToString()}]""")))
        assertEquals(TemplateError.CORRUPT, import(layer("").replace("\"L\"", "\"${"x".repeat(1001)}\"")))
        assertEquals(TemplateError.CORRUPT, import(doc(""""projectAttributes":[{"name":"a","type":"CHECKLIST"}]""")))
        assertEquals(TemplateError.CORRUPT, import(doc(""""projectAttributes":[{"name":"a","type":"TEXT","maxLength":-1}]""")))
        assertEquals(TemplateError.CORRUPT, import(doc(""""x":""" + "[".repeat(200_000))))
        assertEquals(TemplateError.TOO_LARGE, import(" ".repeat(20_000_001)))
    }

    @Test fun smallestTemplateAndOddNames() {
        val f = File(dir, "i.json")
        f.writeText("﻿ {\"format\":\"123map-template\",\"version\":1,\"name\":\"T\"}")
        templates.create(store, templates.import(f).id, "Kosong").use { assertTrue(it.layers().isEmpty()) }
        f.writeText(
            """{"format":"123map-template","version":1,"name":"T","layers":[
               {"name":"","color":0,"geometryType":"POINT","fields":[{"name":"uuid","type":"TEXT"},{"name":"UUID","type":"NUMERIC"},{"name":"","type":"TEXT"}]},
               {"name":"m123_vertices","color":0,"geometryType":"LINE"},{"name":"\"; DROP TABLE m123_layers","color":0,"geometryType":"LINE"}]}""",
        )
        templates.create(store, templates.import(f).id, "P").use { p ->
            assertEquals(3, p.layers().size)
            assertEquals(listOf("uuid", "UUID", ""), p.fields(p.layers()[0].meta.uuid).map { it.name })
        }
    }

    @Test fun unreadableTemplatesAreNotListed() {
        val s = project().use { templates.save(it, "T", "") }
        File(s.file.parentFile, "11111111-1111-1111-1111-111111111111.json").writeText("rusak")
        File(s.file.parentFile, "catatan.json").writeText("{}")
        assertEquals(listOf(s.id), templates.list().map { it.id })
    }
}
