package app.map123.core.storage

import app.map123.core.model.AttributeType
import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.HeightSource
import app.map123.core.model.LatLon
import app.map123.core.model.SyncMeta
import app.map123.core.model.Vertex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

/** Bulk insert for imports: one transaction over layers, fields and many features. */
@RunWith(RobolectricTestRunner::class)
class ProjectDbBulkTest {
    private lateinit var root: File
    private lateinit var p: ProjectDb
    private var now = 1_764_300_000_000L

    @Before fun setUp() {
        root = Files.createTempDirectory("projects").toFile()
        p = ProjectStore(root, "device-A") { now++ }.create("P")
    }

    @After fun tearDown() {
        p.close()
        root.deleteRecursively()
    }

    private fun v(lat: Double, lon: Double) = Vertex(
        meta = SyncMeta("ignored", 0, 0, "x"), featureUuid = "ignored", seq = -1, lat = lat, lon = lon,
        ellipsoidHeight = null, geoidSeparation = null, orthoHeight = null, heightSource = HeightSource.NONE,
        speed = null, bearing = null, time = 5, startTime = null, accuracyH = null, accuracyV = null,
        fixQuality = FixQuality.MANUAL, antennaHeight = 0.0, satellites = null, hdop = null, pdop = null,
        source = CoordinateSource.MANUAL,
    )

    private fun column(table: String, column: String): List<Any?> =
        p.db.rawQuery("SELECT \"$column\" FROM \"$table\" ORDER BY fid", null).use { c ->
            val out = ArrayList<Any?>()
            while (c.moveToNext()) {
                out += when (c.getType(0)) {
                    android.database.Cursor.FIELD_TYPE_NULL -> null
                    android.database.Cursor.FIELD_TYPE_FLOAT -> c.getDouble(0)
                    android.database.Cursor.FIELD_TYPE_BLOB -> GpkgGeometry.decode(c.getBlob(0))!!.second
                    else -> c.getString(0)
                }
            }
            out
        }

    @Test fun addFeaturesStoresWhatTheSingleCallsStore() {
        val layer = p.addLayer("Jalan", GeometryType.LINE, 1)
        val kode = p.addField(layer.meta.uuid, "Kode", AttributeType.TEXT)
        val lebar = p.addField(layer.meta.uuid, "Lebar", AttributeType.NUMERIC)
        val n = p.addFeatures(
            layer.meta.uuid,
            sequenceOf(
                NewFeature("A", "cat", listOf(v(-6.0, 107.0), v(-6.1, 107.1)), mapOf(kode.meta.uuid to "x1", lebar.meta.uuid to "4,5")),
                NewFeature("B", "", emptyList(), emptyMap()),
                NewFeature("C", "", listOf(v(-7.0, 108.0), v(-7.1, 108.1), v(-7.2, 108.2)), mapOf(lebar.meta.uuid to "bukan angka")),
            ),
        )
        assertEquals(3, n)
        val features = p.features(layer.meta.uuid)
        assertEquals(listOf("A", "B", "C"), features.map { it.name })
        assertEquals("cat", features[0].remarks)
        assertEquals(listOf(0, 1, 2), features[2].orderedVertices().map { it.seq })
        assertEquals(LatLon(-7.2, 108.2), features[2].orderedVertices().last().toLatLon())
        val first = features[0].vertices.first()
        assertEquals("device-A", first.meta.deviceId)
        assertEquals(FixQuality.MANUAL, first.fixQuality)
        assertEquals(CoordinateSource.MANUAL, first.source)
        assertNull(first.accuracyH)
        assertEquals(5, features.flatMap { f -> f.vertices.map { it.meta.uuid } }.distinct().size)
        assertEquals(mapOf(kode.meta.uuid to "x1", lebar.meta.uuid to "4,5"), features[0].attributes.associate { it.fieldUuid to it.value })
        assertEquals(listOf("x1", null, null), column("Jalan", "Kode"))
        assertEquals(listOf(4.5, null, null), column("Jalan", "Lebar"))
        assertEquals(
            listOf(listOf(LatLon(-6.0, 107.0), LatLon(-6.1, 107.1)), null, listOf(LatLon(-7.0, 108.0), LatLon(-7.1, 108.1), LatLon(-7.2, 108.2))),
            column("Jalan", "geom"),
        )
        // The rows are ordinary ones: later edits keep working.
        p.appendVertex(layer.meta.uuid, features[0].meta.uuid, v(-6.2, 107.2))
        assertEquals(listOf(0, 1, 2), p.vertices(features[0].meta.uuid).map { it.seq })
        p.setAttribute(layer.meta.uuid, features[0].meta.uuid, kode.meta.uuid, "x2")
        assertEquals("x2", column("Jalan", "Kode")[0])
    }

    @Test fun unknownFieldFailsAndLeavesNothing() {
        val layer = p.addLayer("L", GeometryType.POINT, 1)
        assertThrows(IllegalArgumentException::class.java) {
            p.addFeatures(
                layer.meta.uuid,
                sequenceOf(NewFeature("A", "", listOf(v(-6.0, 107.0)), emptyMap()), NewFeature("B", "", emptyList(), mapOf("nope" to "1"))),
            )
        }
        assertTrue(p.features(layer.meta.uuid).isEmpty())
        assertEquals(0L, p.db.compileStatement("SELECT COUNT(*) FROM m123_vertices").simpleQueryForLong())
    }

    @Test fun transactionRollsEverythingBack() {
        p.addLayer("Lama", GeometryType.POINT, 1)
        val e = assertThrows(IllegalStateException::class.java) {
            p.transaction {
                val layer = p.addLayer("Baru", GeometryType.POINT, 1)
                p.addField(layer.meta.uuid, "f", AttributeType.TEXT)
                p.addFeatures(layer.meta.uuid, sequenceOf(NewFeature("A", "", listOf(v(-6.0, 107.0)), emptyMap())))
                error("stop")
            }
        }
        assertEquals("stop", e.message)
        assertEquals(listOf("Lama"), p.layers().map { it.name })
        assertEquals(0L, p.db.compileStatement("SELECT COUNT(*) FROM m123_vertices").simpleQueryForLong())
        assertEquals(0L, p.db.compileStatement("SELECT COUNT(*) FROM sqlite_master WHERE name = 'Baru'").simpleQueryForLong())
        assertEquals("ok", p.transaction { "ok" })
    }

    @Test fun manyFeaturesAreFast() {
        val layer = p.addLayer("Banyak", GeometryType.LINE, 1)
        val f = p.addField(layer.meta.uuid, "f", AttributeType.TEXT)
        val start = System.nanoTime()
        p.addFeatures(
            layer.meta.uuid,
            (0 until 20_000).asSequence().map { i ->
                NewFeature("F$i", "", List(5) { k -> v(-6.0 - i * 1e-5, 107.0 + k * 1e-5) }, mapOf(f.meta.uuid to "v$i"))
            },
        )
        val seconds = (System.nanoTime() - start) / 1e9
        assertEquals(20_000, p.features(layer.meta.uuid).size)
        assertTrue("took $seconds s", seconds < 30)
        println("addFeatures: 20000 features, 100000 vertices in $seconds s")
    }
}
