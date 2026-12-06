package app.map123

import android.app.Application
import app.map123.core.model.Feature
import app.map123.core.model.GeometryType
import app.map123.core.model.LatLon
import app.map123.core.model.Layer
import app.map123.core.model.SyncMeta
import app.map123.core.model.Track
import app.map123.feature.collect.CollectState
import app.map123.feature.collect.Vertices
import app.map123.feature.map.VectorOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A place [north] and [east] metres from [HERE]. */
internal fun offset(north: Double, east: Double = 0.0, from: LatLon = ArSceneTest.HERE) = LatLon(
    from.lat + Math.toDegrees(north / 6_371_008.8),
    from.lon + Math.toDegrees(east / (6_371_008.8 * Math.cos(Math.toRadians(from.lat)))),
)

internal object ArFixtures {
    private fun meta(id: String) = SyncMeta(id, 0, 0, "d")

    fun layer(id: String, type: GeometryType, visible: Boolean = true) =
        Layer(meta(id), "L$id", geometryType = type, color = LAYER_COLORS[0], fillColor = LAYER_COLORS[0], visible = visible)

    fun feature(id: String, layer: String, name: String, type: GeometryType, vararg at: LatLon) = Feature(
        meta(id), layer, name, "", type,
        at.mapIndexed { i, p -> Vertices.manual(p.lat, p.lon, 0).copy(meta = meta("$id-$i"), featureUuid = id, seq = i) },
        emptyList(),
    )

    fun track(id: String, name: String, vararg at: LatLon) =
        Track(meta(id), name, 0, "", at.mapIndexed { i, p -> Vertices.manual(p.lat, p.lon, 0).copy(meta = meta("$id-$i"), seq = i) })
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ArSceneTest {
    companion object {
        val HERE = LatLon(-6.9147, 107.6098)
    }

    private val state = CollectState(
        "u", "Desa",
        listOf(ArFixtures.layer("pt", GeometryType.POINT), ArFixtures.layer("hid", GeometryType.POINT, visible = false), ArFixtures.layer("pg", GeometryType.POLYGON)),
        features = mapOf(
            "pt" to listOf(
                ArFixtures.feature("a", "pt", "Far", GeometryType.POINT, offset(900.0)),
                ArFixtures.feature("b", "pt", "Mid", GeometryType.POINT, offset(200.0)),
                ArFixtures.feature("c", "pt", "Near", GeometryType.POINT, offset(50.0)),
            ),
            "hid" to listOf(ArFixtures.feature("d", "hid", "Hidden", GeometryType.POINT, offset(10.0))),
            "pg" to listOf(ArFixtures.feature("e", "pg", "Kebun", GeometryType.POLYGON, offset(20.0, -20.0), offset(20.0, 20.0), offset(60.0, 0.0))),
        ),
        tracks = listOf(ArFixtures.track("t", "Jalan pagi", offset(-30.0), offset(-30.0, 100.0)), ArFixtures.track("far", "Jauh", offset(5000.0), offset(5100.0))),
    )

    @Test fun pinsAreNearestFirstAndWithinRange() {
        val scene = arScene(state, emptyList(), emptyList(), HERE, 300.0)
        assertEquals(listOf("Near", "Mid"), scene.pins.map { it.name })
        assertEquals("Near", scene.pins[0].target.name)
    }

    @Test fun hiddenLayersAreLeftOut() {
        assertTrue(arScene(state, emptyList(), emptyList(), HERE, 1000.0).pins.none { it.name == "Hidden" })
    }

    @Test fun linesAndTracksBecomeRibbons() {
        val scene = arScene(state, emptyList(), emptyList(), HERE, 300.0)
        assertEquals(listOf("Kebun", "Jalan pagi"), scene.lines.map { it.name })
        assertTrue(scene.lines[0].closed)
        assertEquals(4, scene.lines[0].path.size)
        // A followed line stays although it is far.
        assertEquals(3, arScene(state, emptyList(), emptyList(), HERE, 300.0, keep = "t:far").lines.size)
        assertEquals("Jalan pagi #1", scene.lines[1].nearestVertexTarget(HERE).name)
    }

    @Test fun overlayGeoJsonIsRead() {
        val file = File.createTempFile("overlay", ".geojson")
        file.writeText(
            """{"type":"FeatureCollection","features":[
              {"type":"Feature","properties":{"name":"BM 1"},"geometry":{"type":"Point","coordinates":[107.6098,-6.9140]}},
              {"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[[107.6090,-6.9147],[107.6100,-6.9147]]}},
              {"type":"Feature","properties":null,"geometry":{"type":"MultiPolygon","coordinates":[[[[107.6,-6.9],[107.61,-6.9],[107.61,-6.91],[107.6,-6.9]]]]}}
            ]}""",
        )
        val shapes = readOverlayShapes(VectorOverlay("o1", "Batas", file.path, 0xFF00FF00.toInt()))
        assertEquals(listOf("BM 1"), shapes.points.map { it.first })
        assertEquals(2, shapes.lines.size)
        assertEquals(3, shapes.lines[1].first.size)
        assertTrue(shapes.lines[1].second)
        val scene = arScene(CollectState(), emptyList(), listOf(shapes), HERE, 300.0)
        assertEquals("BM 1", scene.pins.single().name)
        assertEquals("Batas", scene.lines.single().name)

        file.writeText("not json")
        assertEquals(OverlayShapes("o1", "Batas", 0xFF00FF00.toInt()), readOverlayShapes(VectorOverlay("o1", "Batas", file.path, 0xFF00FF00.toInt())))
        file.delete()
    }
}
