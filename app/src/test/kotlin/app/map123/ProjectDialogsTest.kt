package app.map123

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.map123.core.designsystem.MapTheme
import app.map123.core.model.AttributeField
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import app.map123.core.model.Layer
import app.map123.core.io.ExportOptions
import app.map123.core.model.PointShape
import app.map123.core.model.ProjectAttribute
import app.map123.core.model.ProjectAttributeType
import app.map123.core.model.SyncMeta
import app.map123.core.storage.ProjectSummary
import app.map123.core.storage.TemplateSummary
import app.map123.feature.collect.CollectState
import app.map123.feature.collect.FieldEdits
import app.map123.feature.collect.NewField
import app.map123.feature.collect.NewLayer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ProjectDialogsTest {
    @get:Rule val rule = createComposeRule()

    private fun show(content: @Composable () -> Unit) = rule.setContent { MapTheme { content() } }

    @Test fun projectsCreateOpenAndDelete() {
        val log = mutableListOf<String>()
        val list = listOf(ProjectSummary("1", "Desa A", 0, File(".")), ProjectSummary("2", "Desa B", 0, File(".")))
        show { ProjectsScreen(list, "1", { log += "open $it" }, { n, l -> log += "new $n $l" }, {}, { log += "del $it" }, {}) }
        rule.onNodeWithTag("project_Desa B").performClick()
        rule.onNodeWithTag("project_new").performClick()
        rule.onNodeWithTag("project_create").assertIsNotEnabled()
        rule.onNodeWithTag("project_name").performTextInput("Desa C")
        rule.onNodeWithTag("project_create").performClick()
        assertEquals(listOf("open 2", "new Desa C true"), log)
    }

    private fun summary(id: String, name: String) = ProjectSummary(id, name, 0, File("."), 12, 3)

    private fun menu(project: String, item: String) {
        rule.onNodeWithTag("project_menu_$project").performClick()
        rule.onNodeWithTag(item).performClick()
    }

    @Test fun projectMenu() {
        val log = mutableListOf<String>()
        val more = ProjectActions(
            listOf(TemplateSummary("t1", "Bidang", "", 2, 1, File("."))),
            onAttributes = { log += "attributes" }, onDuplicate = { u, n -> log += "dup $u $n" }, onBackup = { u, f -> log += "backup $u $f" },
            onRestore = { log += "restore" }, onSaveTemplate = { u, n -> log += "tpl $u $n" }, onCreateFrom = { t, n -> log += "from $t $n" },
            onImportTemplate = { log += "import" }, onShareTemplate = { log += "share $it" }, onDeleteTemplate = { log += "deltpl $it" },
        )
        show { ProjectsScreen(listOf(summary("1", "Desa A"), summary("2", "Desa B")), "1", {}, { n, l -> log += "new $n $l" }, {}, { log += "del $it" }, {}, more) }
        rule.onAllNodesWithText("12 features, 3 tracks", substring = true).assertCountEquals(2)
        menu("Desa A", "project_attributes")
        rule.onNodeWithTag("project_menu_Desa B").performClick()
        rule.onNodeWithTag("project_attributes").assertDoesNotExist() // only of the open project
        rule.onNodeWithTag("project_duplicate").performClick()
        rule.onNodeWithText("Save").performClick()
        menu("Desa A", "project_backup")
        rule.onNodeWithTag("backup_folder").performClick()
        menu("Desa B", "project_to_template")
        rule.onNodeWithText("Save").performClick()
        menu("Desa B", "project_delete")
        rule.onNodeWithTag("project_delete_ok").performClick()
        rule.onNodeWithTag("project_restore").performClick()
        rule.onNodeWithTag("project_new").performClick()
        rule.onNodeWithTag("project_name").performTextInput("Desa C")
        rule.onNodeWithTag("start_Template: Bidang").performClick()
        rule.onNodeWithTag("project_create").performClick()
        rule.onNodeWithTag("project_templates").performClick()
        rule.onNodeWithTag("template_share_Bidang").performClick()
        rule.onNodeWithTag("template_delete_Bidang").performClick()
        rule.onNodeWithTag("template_import").performClick()
        assertEquals(
            listOf("attributes", "dup 2 Desa B copy", "backup 1 true", "tpl 2 Desa B", "del 2", "restore", "from t1 Desa C", "share t1", "deltpl t1", "import"),
            log,
        )
    }

    private fun attribute(name: String, type: ProjectAttributeType, required: Boolean = false, max: Int = 0, choices: List<String> = emptyList(), value: String = "") =
        ProjectAttribute(meta(name), name, value, type, choices, required, max)

    @Test fun attributeValuesAreChecked() {
        val n = attribute("N", ProjectAttributeType.NUMERIC)
        assertEquals(null, attributeProblem(n))
        assertEquals(AttributeProblem.MISSING, attributeProblem(n.copy(required = true, value = " ")))
        assertEquals(null, attributeProblem(n.copy(value = "1,5")))
        assertEquals(AttributeProblem.NOT_A_NUMBER, attributeProblem(n.copy(value = "satu")))
        assertEquals(AttributeProblem.TOO_LONG, attributeProblem(attribute("T", ProjectAttributeType.TEXT, max = 3, value = "abcd")))
        assertEquals(AttributeProblem.NOT_A_CHOICE, attributeProblem(attribute("O", ProjectAttributeType.OPTIONS, choices = listOf("a"), value = "b")))
    }

    @Test fun projectAttributesAreFilledInAndDefined() {
        var saved: List<ProjectAttribute>? = null
        val list = listOf(
            attribute("Surveyor", ProjectAttributeType.TEXT, required = true, max = 10),
            attribute("Cuaca", ProjectAttributeType.OPTIONS, choices = listOf("Cerah", "Hujan")),
            attribute("Lama", ProjectAttributeType.TEXT),
        )
        show { ProjectAttributesDialog(list, { saved = it }, {}) }
        rule.onNodeWithTag("attributes_save").assertIsNotEnabled()
        rule.onNodeWithTag("attribute_Surveyor").performTextInput("Budi")
        rule.onNodeWithTag("attribute_Cuaca").performClick()
        rule.onNodeWithTag("choice_Hujan").performClick()
        rule.onNodeWithTag("attribute_delete_Lama").performClick()
        rule.onNodeWithTag("attribute_add").performScrollTo().performClick()
        rule.onNodeWithTag("attribute_name").performTextInput("cuaca")
        rule.onNodeWithTag("attribute_ok").assertIsNotEnabled() // taken
        rule.onNodeWithTag("attribute_name").performTextInput(" 2")
        rule.onNodeWithTag("attribute_required").performScrollTo().performClick()
        rule.onNodeWithTag("attribute_type_NUMERIC").performScrollTo().performClick()
        rule.onNodeWithTag("attribute_ok").performClick()
        rule.onNodeWithTag("attributes_save").assertIsNotEnabled()
        rule.onNodeWithTag("attribute_cuaca 2").performScrollTo().performTextInput("7")
        rule.onNodeWithTag("attributes_save").performClick()
        assertEquals(listOf("Surveyor=Budi", "Cuaca=Hujan", "cuaca 2=7"), saved!!.map { "${it.name}=${it.value}" })
        assertEquals("", saved!!.last().meta.uuid)
    }

    @Test fun fieldsAreRenamedMovedAndDeleted() {
        val a = AttributeField(meta("a"), "POINT", "A", AttributeType.TEXT, order = 0)
        val b = AttributeField(meta("b"), "POINT", "B", AttributeType.OPTIONS, listOf("x"), order = 1)
        val c = AttributeField(meta("c"), "POINT", "C", AttributeType.TEXT, order = 2)
        var edits: FieldEdits? = null
        show { LayerEditor(layer(GeometryType.POINT), listOf(a, b, c), {}, { _, e -> edits = e }, {}, {}) }
        rule.onNodeWithTag("field_edit_B").performScrollTo().performClick()
        rule.onNodeWithTag("field_type_TEXT").assertDoesNotExist() // a field keeps its type
        rule.onNodeWithTag("field_choices").performTextInput("y,")
        rule.onNodeWithTag("field_ok").performClick()
        rule.onNodeWithTag("field_up_C").performScrollTo().performClick()
        rule.onNodeWithTag("field_delete_A").performScrollTo().performClick()
        rule.onNodeWithTag("layer_save").performClick()
        assertEquals(listOf("a"), edits!!.deleted)
        assertEquals(listOf("C" to 0, "B" to 1), edits!!.changed.map { it.name to it.order })
        assertEquals(listOf("y", "x"), edits!!.changed.last().choices)
        assertEquals(FieldEdits(), fieldEdits(listOf(a, b), listOf(a, b), emptyList()))
        assertEquals(FieldEdits(deleted = listOf("a")), fieldEdits(listOf(a, b), listOf(b), emptyList()))
    }

    @Test fun exportRange() {
        val zone = java.time.ZoneId.of("Asia/Jakarta")
        val now = java.time.Instant.parse("2026-11-29T03:00:00Z").toEpochMilli()
        fun at(s: String) = java.time.Instant.parse(s).toEpochMilli()
        assertEquals(null to null, timeRange(TimeSpan.ALL, "", "", now, zone))
        assertEquals(at("2026-11-28T17:00:00Z") to null, timeRange(TimeSpan.TODAY, "", "", now, zone))
        assertEquals(at("2026-11-22T17:00:00Z") to null, timeRange(TimeSpan.WEEK, "", "", now, zone))
        assertEquals(at("2026-11-27T17:00:00Z") to at("2026-11-28T17:00:00Z") - 1, timeRange(TimeSpan.CUSTOM, "2026-11-28", "2026-11-28", now, zone))
        assertEquals(null to at("2026-11-28T17:00:00Z") - 1, timeRange(TimeSpan.CUSTOM, "", "2026-11-28", now, zone))
        for ((a, b) in listOf("" to "", "28-11-2026" to "", "2026-11-28" to "2026-11-27")) assertEquals(null, timeRange(TimeSpan.CUSTOM, a, b, now, zone))
    }

    @Test fun exportCrsOnlyForFormatsThatCarryOne() {
        val got = mutableListOf<ExportOptions>()
        show { ExportDialog(listOf(layer(GeometryType.POINT)), false, { _, o, _ -> got += o }, {}, defaultEpsg = 32748) }
        rule.onNodeWithTag("export_crs").assertDoesNotExist()
        rule.onNodeWithTag("export_share").performClick()
        rule.onNodeWithTag("export_CSV").performScrollTo().performClick()
        rule.onNodeWithTag("export_crs").performScrollTo().performClick()
        rule.onNodeWithTag("crspick_search").performTextInput("23830")
        rule.onNodeWithTag("crspick_23830").performClick()
        rule.onNodeWithTag("export_time_CUSTOM").performScrollTo().performClick()
        rule.onNodeWithTag("export_share").assertIsNotEnabled()
        rule.onNodeWithTag("export_from").performScrollTo().performTextInput("2026-11-01")
        rule.onNodeWithTag("export_share").performClick()
        assertEquals(4326, got[0].epsg)
        assertEquals(null, got[0].from)
        assertEquals(23830, got[1].epsg)
        assertEquals(null, got[1].to)
        assertNotNull(got[1].from)
    }

    @Test fun backupNamesAreSafe() {
        assertEquals("a_b_c_20261129_0500.zip", backupName("a/b:c", java.util.GregorianCalendar(2026, 10, 29, 5, 0).time))
        assertEquals("123map", safeFile("..."))
    }

    private fun meta(id: String) = SyncMeta(id, 0, 0, "d")

    private fun layer(type: GeometryType) = Layer(meta(type.name), "L ${type.name}", geometryType = type, color = LAYER_COLORS[0], fillColor = fillOf(LAYER_COLORS[0]))

    private fun edit(l: Layer, fields: List<AttributeField> = emptyList(), pick: ((ByteArray) -> Unit) -> Unit = {}, change: () -> Unit): Layer {
        var saved: Layer? = null
        show { LayerEditor(l, fields, {}, { it, _ -> saved = it }, {}, {}, pick) }
        change()
        rule.onNodeWithTag("layer_save").performClick()
        return saved!!
    }

    @Test fun pointLayerStyle() {
        val png = byteArrayOf(1, 2)
        val saved = edit(layer(GeometryType.POINT), pick = { it(png) }) {
            rule.onNodeWithTag("symbol_pick").performScrollTo().performClick()
            rule.onNodeWithTag("shape_TRIANGLE").performScrollTo().performClick() // a shape replaces the image
            rule.onNodeWithTag("layer_group").performScrollTo().performTextInput("Batas")
            rule.onNodeWithTag("line_width").assertDoesNotExist()
        }
        assertEquals(PointShape.TRIANGLE, saved.pointShape)
        assertEquals(null, saved.pngSymbol)
        assertEquals("Batas", saved.group)
    }

    @Test fun pointImage() {
        val png = byteArrayOf(1, 2)
        assertArrayEquals(png, edit(layer(GeometryType.POINT), pick = { it(png) }) { rule.onNodeWithTag("symbol_pick").performScrollTo().performClick() }.pngSymbol)
    }

    @Test fun polygonStyleKeepsFillWhenTheColourChanges() {
        val kode = AttributeField(meta("k"), "POLYGON", "Kode", AttributeType.TEXT, order = 0)
        val foto = AttributeField(meta("p"), "POLYGON", "Foto", AttributeType.PHOTO, order = 1)
        val saved = edit(layer(GeometryType.POLYGON), listOf(kode, foto)) {
            rule.onNodeWithTag("line_width").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(7f) }
            rule.onNodeWithTag("fill_alpha").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
            rule.onNodeWithTag("label_pick").performScrollTo().performClick()
            rule.onNodeWithTag("label_Foto").assertDoesNotExist()
            rule.onNodeWithTag("label_Kode").performClick()
        }
        assertEquals(7f, saved.lineWidth)
        assertEquals(0, saved.fillColor ushr 24)
        assertEquals("k", saved.labelFieldUuid)
    }

    @Test fun layersListIsTopmostFirstAndMoves() {
        val log = mutableListOf<String>()
        val state = CollectState("u", "P", listOf(layer(GeometryType.POLYGON), layer(GeometryType.POINT).copy(group = "Batas")))
        show { DataLayersSection(state, { _, _ -> }, {}, {}, { l, up -> log += "${l.name} $up" }) }
        rule.onNodeWithText("Batas").assertExists()
        rule.onNodeWithTag("layer_up_L POINT").assertIsNotEnabled()
        rule.onNodeWithTag("layer_down_L POLYGON").assertIsNotEnabled()
        rule.onNodeWithTag("layer_zoom_L POINT").assertIsNotEnabled() // empty
        rule.onNodeWithTag("layer_down_L POINT").performClick()
        rule.onNodeWithTag("layer_up_L POLYGON").performClick()
        assertEquals(listOf("L POINT false", "L POLYGON true"), log)
    }

    @Test fun layerEditorCreatesLayerWithFields() {
        var created: NewLayer? = null
        show { LayerEditor(null, emptyList(), { created = it }, { _, _ -> }, {}, {}) }
        rule.onNodeWithTag("layer_name").performTextInput("Pohon")
        rule.onNodeWithTag("layer_type_LINE").performClick()
        rule.onNodeWithTag("field_add").performScrollTo().performClick()
        rule.onNodeWithTag("field_name").performTextInput("Jenis")
        rule.onNodeWithTag("field_type_OPTIONS").performClick()
        rule.onNodeWithTag("field_ok").assertIsNotEnabled()
        rule.onNodeWithTag("field_choices").performTextInput("Jati, Mahoni,, Jati")
        rule.onNodeWithTag("field_ok").performClick()
        rule.onNodeWithTag("layer_save").performClick()
        assertEquals(NewLayer("Pohon", GeometryType.LINE, LAYER_COLORS[0], listOf(NewField("Jenis", AttributeType.OPTIONS, listOf("Jati", "Mahoni")))), created)
    }
}
