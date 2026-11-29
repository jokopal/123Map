package app.map123

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.map123.core.designsystem.MapTheme
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import app.map123.core.storage.ProjectSummary
import app.map123.feature.collect.NewField
import app.map123.feature.collect.NewLayer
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
