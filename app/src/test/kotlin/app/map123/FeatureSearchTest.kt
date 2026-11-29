package app.map123

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.map123.core.designsystem.MapTheme
import app.map123.core.model.AttributeField
import app.map123.core.model.AttributeType
import app.map123.core.model.AttributeValue
import app.map123.core.model.CoordinateSource
import app.map123.core.model.Feature
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.HeightSource
import app.map123.core.model.LatLon
import app.map123.core.model.Layer
import app.map123.core.model.SyncMeta
import app.map123.core.model.Vertex
import app.map123.feature.collect.CollectState
import app.map123.feature.collect.FeatureRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class FeatureSearchTest {
    @get:Rule val rule = createComposeRule()

    private fun meta(id: String, updated: Long = 0) = SyncMeta(id, 0, updated, "d")

    private fun layer(id: String, name: String) = Layer(meta(id), name, geometryType = GeometryType.POINT, color = LAYER_COLORS[0], fillColor = LAYER_COLORS[0])

    private fun feature(id: String, layer: String, name: String, updated: Long, remarks: String = "", vararg values: Pair<String, String>) = Feature(
        meta(id, updated), layer, name, remarks, GeometryType.POINT,
        listOf(
            Vertex(
                meta("v$id"), id, 0, -6.9, 107.6, null, null, null, HeightSource.NONE, null, null, 0, null, null, null, FixQuality.MANUAL, 0.0, null,
                null, null, CoordinateSource.MANUAL,
            ),
        ),
        values.map { AttributeValue(meta(id + it.first), id, it.first, it.second) },
    )

    private val state = CollectState(
        "u", "Desa", listOf(layer("a", "Patok"), layer("b", "Pohon")),
        fields = mapOf(
            "a" to listOf(AttributeField(meta("k"), "a", "Jenis", AttributeType.TEXT, order = 0), AttributeField(meta("m"), "a", "Foto", AttributeType.PHOTO, order = 1)),
        ),
        features = mapOf(
            "a" to listOf(feature("1", "a", "P10", 5, "", "k" to "Beton bertulang"), feature("2", "a", "P2", 9, "dekat sungai", "m" to "foto/beton.jpg")),
            "b" to listOf(feature("3", "b", "Jati", 7)),
        ),
    )

    private fun ids(query: String = "", layer: String? = null, sort: FeatureSort = FeatureSort.NAME) = searchFeatures(state, query, layer, sort).map { it.ref.feature }

    @Test fun numbersSortNaturally() = assertEquals(listOf("3", "2", "1"), ids())

    @Test fun newestFirst() = assertEquals(listOf("2", "3", "1"), ids(sort = FeatureSort.NEWEST))

    @Test fun layerFilter() = assertEquals(listOf("3"), ids(layer = "b"))

    @Test fun findsNamesRemarksAndAttributesButNotMediaPaths() {
        assertEquals(listOf("2"), ids("SUNGAI"))
        assertEquals(listOf("1"), ids("beton"))
        assertEquals(listOf("1"), ids("p10 bertulang"))
        assertEquals(emptyList<String>(), ids("p2 beton"))
        assertEquals("Jenis: Beton bertulang", searchFeatures(state, "beton", null, FeatureSort.NAME).single().found)
        assertEquals("dekat sungai", searchFeatures(state, "sungai", null, FeatureSort.NAME).single().found)
    }

    @Test fun oddNamesDoNotBreakSorting() = assertEquals(4, listOf("a", "٣x", "99999999999999999999999", "").sortedWith(NaturalOrder).size)

    @Test fun coordinates() {
        assertEquals(LatLon(-6.9, 107.6), parseLatLon(" -6.9, 107.6 "))
        assertEquals(LatLon(-6.9, 107.6), parseLatLon("-6.9 107.6"))
        listOf("P2", "-6.9", "95, 107", "1, 181", "").forEach { assertNull(it, parseLatLon(it)) }
    }

    @Test fun screenFiltersZoomsAndOpens() {
        val hits = mutableListOf<Any>()
        rule.setContent { MapTheme { FeatureSearchScreen(state, { hits.add(it) }, { hits.add(it) }, { hits.add("close") }) } }
        rule.onNodeWithTag("search_count").assertTextContains("3 features")
        rule.onNodeWithTag("search_layer_Patok").performClick()
        rule.onNodeWithTag("search_count").assertTextContains("2 features")
        rule.onNodeWithTag("search_query").performTextInput("beton")
        rule.onNodeWithTag("search_count").assertTextContains("1 features")
        rule.onNodeWithTag("search_zoom_P10").performClick()
        rule.onNodeWithTag("search_item_P10").performClick()
        rule.onNodeWithTag("search_query").performTextReplacement("-6.5, 107")
        rule.onNodeWithTag("search_go_to").assertIsDisplayed().performClick()
        assertEquals(listOf(listOf(LatLon(-6.9, 107.6)), FeatureRef("a", "1"), listOf(LatLon(-6.5, 107.0))), hits)
    }
}
