package app.map123

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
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
import app.map123.core.model.PointShape
import app.map123.core.model.SyncMeta
import app.map123.core.storage.ProjectSummary
import app.map123.feature.collect.CollectState
import app.map123.feature.collect.NewField
import app.map123.feature.collect.NewLayer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
