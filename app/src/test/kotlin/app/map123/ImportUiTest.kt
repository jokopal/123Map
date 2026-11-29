package app.map123

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.MapTheme
import app.map123.core.io.imports.CsvColumns
import app.map123.core.io.imports.ImportError
import app.map123.core.io.imports.ImportWarning
import app.map123.core.io.imports.ImportWarningKind
import app.map123.core.io.imports.ImportedPoint
import app.map123.core.model.FixQuality
import app.map123.feature.collect.CollectMessage
import app.map123.feature.map.OverlayHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class ImportUiTest {
    @get:Rule val rule = createComposeRule()

    private val log = mutableListOf<String>()
    private val actions = ImportActions(
        onOverlay = { log += "overlay $it" },
        onProject = { log += "project $it" },
        onRaster = { log += "raster $it" },
        onColumns = { log += "columns $it" },
        onBack = { log += "back" },
        onDismiss = { log += "dismiss" },
    )

    private fun show(content: @Composable () -> Unit) = rule.setContent { MapTheme { content() } }

    private fun dialog(state: ImportState, project: String? = "Desa Cibiru") = show { ImportDialogs(state, project, actions) }

    private fun review(vararg warnings: ImportWarning, refused: CollectMessage? = null) =
        ImportState.Review("desa.kml", result(patok, jalan, warnings = warnings.toList()), refused)

    private fun context(language: String): Context {
        val app = RuntimeEnvironment.getApplication()
        return app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) })
    }

    @Test fun everyProblemHasItsOwnTextInBothLanguages() {
        val problems = ImportError.entries.map { ImportProblem.Read(it) } + ImportProblem.Host.entries
        val ids = problems.map(::problemText)
        assertEquals(problems.size, ids.distinct().size)
        for (id in ids + ImportWarningKind.entries.map(::warningText)) {
            assertTrue(context("en").getString(id, 3, "x").length > 10)
            assertNotEquals(context("en").getString(id), context("id").getString(id))
        }
        assertEquals(ImportWarningKind.entries.size, ImportWarningKind.entries.map(::warningText).distinct().size)
    }

    @Test fun reviewShowsFormatCrsLayersAndWarnings() {
        dialog(review(ImportWarning(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY, 3), ImportWarning(ImportWarningKind.UNSUPPORTED_CONTENT, 1, "NetworkLink")))
        rule.onNodeWithText("desa.kml").assertIsDisplayed()
        rule.onNodeWithText("KML · EPSG:4326").assertIsDisplayed()
        rule.onNodeWithText("Patok").assertIsDisplayed()
        rule.onNodeWithText("Point · 2 features").assertIsDisplayed()
        rule.onNodeWithText("3 features without geometry are skipped").assertExists()
        rule.onNodeWithText("Some content is not supported and is skipped (1): NetworkLink").assertExists()
        rule.onNodeWithTag("import_review_overlay").performClick()
        rule.onNodeWithTag("import_layer_0").performClick()
        rule.onNodeWithTag("import_review_project").performClick()
        assertEquals(listOf("overlay [0, 1]", "project [1]"), log)
    }

    @Test fun nothingSelectedOrNoProjectDisablesTheChoices() {
        dialog(review(), project = null)
        rule.onNodeWithTag("import_review_project").assertIsNotEnabled()
        rule.onNodeWithText("Open a project first to import editable layers.").assertExists()
        rule.onNodeWithTag("import_review_overlay").assertIsEnabled()
        rule.onNodeWithTag("import_layer_0").performClick()
        rule.onNodeWithTag("import_layer_1").performClick()
        rule.onNodeWithTag("import_review_overlay").assertIsNotEnabled()
    }

    @Test fun refusalUsesTheExistingMessage() {
        dialog(review(refused = CollectMessage.TRACK_RECORDING))
        rule.onNodeWithText("Stop the track recording first").assertExists()
    }

    @Test fun progressCanBeCancelledButSavingCannot() {
        dialog(ImportState.Copying("besar.gpkg", 25_000_000, 100_000_000))
        rule.onNodeWithText("25 MB / 100 MB").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("dismiss"), log)
    }

    @Test fun savingHasNoButtons() {
        dialog(ImportState.Saving("a.kml"))
        rule.onNodeWithText("Cancel").assertDoesNotExist()
    }

    @Test fun failureExplainsAndOffersTheWayBack() {
        dialog(ImportState.Failed("a.shp", ImportProblem.Read(ImportError.CRS_UNSUPPORTED), "ED50 / UTM 30N", canGoBack = true))
        rule.onNodeWithText("ED50 / UTM 30N", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("import_back").performClick()
        rule.onNodeWithText("Close").performClick()
        assertEquals(listOf("back", "dismiss"), log)
    }

    @Test fun doneListsWhatWasChanged() {
        dialog(ImportState.Done("a.kml", ImportTarget.PROJECT, null, listOf(ImportWarning(ImportWarningKind.PARTS_SPLIT, 4))))
        rule.onNodeWithText("Multi-part features were split (4)").assertIsDisplayed()
    }

    @Test fun doneWithoutWarningsShowsNoDialog() {
        dialog(ImportState.Done("a.kml", ImportTarget.OVERLAY, null))
        rule.onNodeWithText("Close").assertDoesNotExist()
    }

    @Test fun rasterAsksBasemapOrOverlay() {
        dialog(ImportState.Raster("desa.mbtiles"))
        rule.onNodeWithTag("import_overlay").performClick()
        assertEquals(listOf("raster true"), log)
    }

    private fun pick(field: String, column: Int) {
        rule.onNodeWithTag("csv_$field").performClick()
        rule.onNodeWithTag("csv_${field}_$column").performClick()
    }

    @Test fun csvNeedsTwoDifferentColumns() {
        dialog(ImportState.NeedColumns("a.csv", listOf("kode", "timur", "utara", "")))
        rule.onNodeWithTag("csv_ok").assertIsNotEnabled()
        pick("x", 1)
        pick("y", 1)
        rule.onNodeWithTag("csv_ok").assertIsNotEnabled()
        pick("y", 2)
        pick("height", 3)
        rule.onNodeWithTag("csv_height").assertTextContains("Column 4", substring = true)
        rule.onNodeWithTag("csv_ok").performClick()
        assertEquals(listOf("columns ${CsvColumns(1, 2, 3)}"), log)
    }

    private val engine = FakeEngine { _, _, _ -> result(patok) }

    @Test fun crsIsSearchedPreviewedAndUsed() {
        var shown: ImportedPoint? = null
        var used: Int? = null
        show { CrsPanel(ImportState.NeedCrs("a.csv", 787_000.0, 9_237_000.0), engine.crsChoices, engine::toWgs84, { shown = it }, { used = it }, {}) }
        rule.onNodeWithTag("crs_use").assertIsNotEnabled()
        rule.onNodeWithTag("crs_search").performTextInput("utm 48")
        rule.onNodeWithTag("crs_4326").assertDoesNotExist()
        rule.onNodeWithTag("crs_32748").performClick()
        rule.onNodeWithText("-6.900000, 107.600000", substring = true).assertIsDisplayed()
        assertEquals(107.6, shown!!.lon, 1e-9)
        rule.onNodeWithTag("crs_use").performClick()
        assertEquals(32748, used)
    }

    @Test fun crsOutOfRangeCannotBeUsed() {
        var shown: ImportedPoint? = ImportedPoint(0.0, 0.0)
        show { CrsPanel(ImportState.NeedCrs("a.csv", 787_000.0, 9_237_000.0), engine.crsChoices, engine::toWgs84, { shown = it }, {}, {}) }
        rule.onNodeWithTag("crs_list").performScrollToNode(hasTestTag("crs_23834"))
        rule.onNodeWithTag("crs_23834").performClick()
        rule.onNodeWithText("The coordinates do not fit this system.").assertIsDisplayed()
        rule.onNodeWithTag("crs_use").assertIsNotEnabled()
        assertNull(shown)
    }

    @Test fun crsWithoutSampleCanStillBeChosen() {
        var used: Int? = null
        show { CrsPanel(ImportState.NeedCrs("a.csv", null, null), engine.crsChoices, engine::toWgs84, {}, { used = it }, {}) }
        rule.onNodeWithTag("crs_search").performTextInput("23834")
        rule.onNodeWithTag("crs_23834").performClick()
        rule.onNodeWithTag("crs_use").performClick()
        assertEquals(23834, used)
    }

    @Test fun overlayAttributesAreShownReadOnly() {
        var closed = false
        show {
            OverlayInfoDialog(
                listOf(OverlayHit("a", "Bidang", listOf("name" to "B-7", "nib" to "0123")), OverlayHit("b", "Jalan", emptyList())),
            ) { closed = true }
        }
        rule.onNodeWithText("Bidang").assertIsDisplayed()
        rule.onNodeWithText("nib").assertIsDisplayed()
        rule.onNodeWithText("0123").assertIsDisplayed()
        rule.onNodeWithText("No attributes").assertExists()
        rule.onNodeWithText("Close").performClick()
        assertTrue(closed)
    }

    @Test fun menuHasTheImportEntry() {
        var opened = 0
        show {
            androidx.compose.runtime.CompositionLocalProvider(LocalImport provides { opened++ }) {
                MainScreen(GnssBadgeState(FixQuality.NONE, null, null, null), null, MapActions()) {}
            }
        }
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Import…").performClick()
        assertEquals(1, opened)
        rule.onNodeWithText("Import…").assertDoesNotExist()
    }
}
