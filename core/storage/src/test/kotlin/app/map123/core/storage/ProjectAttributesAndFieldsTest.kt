package app.map123.core.storage

import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import app.map123.core.model.ProjectAttributeType
import app.map123.core.model.SyncMeta
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** P-04, field editing, K-02 and the clean copy that follows them. */
@RunWith(RobolectricTestRunner::class)
class ProjectAttributesAndFieldsTest : StorageTestBase() {

    // ---- project attributes ----

    @Test fun attributesKeepOrderTypeAndUuid() {
        store.create("P").use { p ->
            assertEquals(emptyList<Any>(), p.projectAttributes())
            p.saveProjectAttributes(
                listOf(
                    attribute("Surveyor", "A, \"B\"\nC", required = true, maxLength = 40),
                    attribute("Skala", "1000", ProjectAttributeType.NUMERIC),
                    attribute("Tahap", "dua", ProjectAttributeType.OPTIONS, listOf("satu", "dua")),
                ),
            )
            val (surveyor, skala, tahap) = p.projectAttributes()
            assertEquals("A, \"B\"\nC", surveyor.value)
            assertTrue(surveyor.required)
            assertEquals(40, surveyor.maxLength)
            assertEquals(ProjectAttributeType.NUMERIC, skala.type)
            assertEquals(listOf("satu", "dua"), tahap.choices)
            assertEquals(3, p.projectAttributes().map { it.meta.uuid }.filter { it.isNotBlank() }.distinct().size)
            assertEquals("device-A", tahap.meta.deviceId)

            // Reordered, one changed, one removed, one new with a uuid of its own.
            val fresh = attribute("Catatan", uuid = SyncMeta.new("x", 0).uuid)
            p.saveProjectAttributes(listOf(tahap, surveyor.copy(value = "D"), fresh))
            val after = p.projectAttributes()
            assertEquals(listOf("Tahap", "Surveyor", "Catatan"), after.map { it.name })
            assertEquals(listOf(tahap.meta.uuid, surveyor.meta.uuid, fresh.meta.uuid), after.map { it.meta.uuid })
            assertEquals(surveyor.meta.createdAt, after[1].meta.createdAt)
            assertTrue(after[1].meta.updatedAt > surveyor.meta.updatedAt)
            assertEquals(1, p.db.int("SELECT COUNT(*) FROM m123_project_attributes WHERE deleted = 1 AND name = 'Skala'")) // kept for sync

            p.saveProjectAttributes(p.projectAttributes())
            assertEquals(after, p.projectAttributes()) // nothing changed, so no updated_at either
        }
    }

    @Test fun removedAttributeCanComeBack() {
        store.create("P").use { p ->
            p.saveProjectAttributes(listOf(attribute("A", "1")))
            val a = p.projectAttributes().single()
            p.saveProjectAttributes(emptyList())
            assertTrue(p.projectAttributes().isEmpty())
            p.saveProjectAttributes(listOf(a))
            assertEquals(a.meta.uuid, p.projectAttributes().single().meta.uuid)
            assertThrows(IllegalArgumentException::class.java) { p.saveProjectAttributes(listOf(a, a)) }
            assertEquals(1, p.projectAttributes().size)
        }
    }

    @Test fun migratesVersion2() {
        val uuid = store.create("P").use { p ->
            p.db.execSQL("DROP TABLE m123_project_attributes")
            p.db.execSQL("DELETE FROM gpkg_contents WHERE table_name = 'm123_project_attributes'")
            p.db.execSQL("DROP TABLE m123_photos")
            p.db.execSQL("DELETE FROM gpkg_geometry_columns WHERE table_name = 'm123_photos'")
            p.db.execSQL("DELETE FROM gpkg_contents WHERE table_name = 'm123_photos'")
            p.db.execSQL("UPDATE m123_project SET schema_version = 2")
            p.addLayer("Patok", GeometryType.POINT, 0)
            p.project.meta.uuid
        }
        store.open(uuid).use { p ->
            assertEquals(SCHEMA_VERSION, p.schemaVersion)
            assertEquals("Patok", p.layers().single().name)
            p.saveProjectAttributes(listOf(attribute("A", "1")))
            assertEquals("1", p.projectAttributes().single().value)
            assertEquals(1, p.db.int("SELECT COUNT(*) FROM gpkg_contents WHERE table_name = 'm123_project_attributes' AND data_type = 'attributes'"))
            // The same table as in a new project.
            store.create("Baru").use { n -> assertEquals(n.db.columns("m123_project_attributes"), p.db.columns("m123_project_attributes")) }
        }
        store.open(uuid).use { assertEquals("1", it.projectAttributes().single().value) }
    }

    @Test fun cleanCopyHoldsLiveProjectAttributes() {
        store.create("P").use { p ->
            p.saveProjectAttributes(listOf(attribute("A", "1"), attribute("B", "rahasia")))
            p.saveProjectAttributes(p.projectAttributes().take(1))
            val out = File(dir, "c.gpkg")
            p.writeCleanCopy(out)
            sql(out) { assertEquals(listOf("A"), it.strings("SELECT name FROM m123_project_attributes")) }
        }
    }

    // ---- fields ----

    @Test fun updateFieldChangesNameChoicesAndOrder() {
        store.create("P").use { p ->
            val layer = p.addLayer("Patok", GeometryType.POINT, 0).meta.uuid
            val a = p.addField(layer, "A", AttributeType.OPTIONS, listOf("x"))
            val b = p.addField(layer, "B", AttributeType.NUMERIC)
            val f = p.newFeature(layer)
            p.setAttribute(layer, f.meta.uuid, a.meta.uuid, "x")
            p.updateField(a.copy(name = "Jenis Baru", choices = listOf("x", "y"), order = 5))
            assertEquals(listOf("B", "Jenis Baru"), p.fields(layer).map { it.name })
            val updated = p.fields(layer)[1]
            assertEquals(listOf("x", "y"), updated.choices)
            assertEquals(a.meta.uuid, updated.meta.uuid)
            assertTrue(updated.meta.updatedAt > a.meta.updatedAt)
            p.setAttribute(layer, f.meta.uuid, a.meta.uuid, "y")
            assertEquals("y", p.features(layer).single().attributes.single { it.fieldUuid == a.meta.uuid }.value)

            assertThrows(IllegalArgumentException::class.java) { p.updateField(b.copy(type = AttributeType.TEXT)) }
            assertThrows(IllegalArgumentException::class.java) { p.updateField(b.copy(meta = SyncMeta.new("x", 0))) }
            val other = p.addLayer("Lain", GeometryType.POINT, 0).meta.uuid
            assertThrows(IllegalArgumentException::class.java) { p.updateField(b.copy(layerUuid = other)) }
        }
    }

    @Test fun deletedFieldIsHiddenAndItsNameCanBeUsedAgain() {
        store.create("P").use { p ->
            val layer = p.addLayer("Patok", GeometryType.POINT, 0)
            val id = layer.meta.uuid
            val kode = p.addField(id, "Kode", AttributeType.TEXT)
            p.updateLayer(layer.copy(labelFieldUuid = kode.meta.uuid))
            val f = p.newFeature(id)
            p.setAttribute(id, f.meta.uuid, kode.meta.uuid, "lama")
            p.deleteField(id, kode.meta.uuid)
            assertTrue(p.fields(id).isEmpty())
            assertNull(p.layers().single().labelFieldUuid)
            assertThrows(IllegalArgumentException::class.java) { p.deleteField(id, kode.meta.uuid) }
            assertThrows(IllegalArgumentException::class.java) { p.updateField(kode) }
            val again = p.addField(id, "Kode", AttributeType.NUMERIC)
            p.setAttribute(id, f.meta.uuid, again.meta.uuid, "7,5")
            assertEquals(listOf("lama", "7,5"), p.features(id).single().attributes.map { it.value }) // kept for sync
        }
    }

    @Test fun deleteFieldOfAnotherLayerIsRefused() {
        store.create("P").use { p ->
            val a = p.addLayer("A", GeometryType.POINT, 0).meta.uuid
            val b = p.addLayer("B", GeometryType.POINT, 0).meta.uuid
            val f = p.addField(a, "X", AttributeType.TEXT)
            assertThrows(IllegalArgumentException::class.java) { p.deleteField(b, f.meta.uuid) }
            assertEquals(1, p.fields(a).size)
        }
    }

    @Test fun cleanCopyColumnsFollowTheFields() {
        store.create("P").use { p ->
            val id = p.addLayer("Patok", GeometryType.POINT, 0).meta.uuid
            val lama = p.addField(id, "Kode", AttributeType.TEXT)
            val tinggi = p.addField(id, "Tinggi", AttributeType.NUMERIC)
            val f = p.newFeature(id, "P1", "ket")
            p.newFeature(id, "hapus").let { p.deleteFeature(id, it.meta.uuid) }
            p.appendVertex(id, f.meta.uuid, v(-6.9, 107.6))
            p.setAttribute(id, f.meta.uuid, lama.meta.uuid, "rahasia")
            p.setAttribute(id, f.meta.uuid, tinggi.meta.uuid, "1,25")
            p.deleteField(id, lama.meta.uuid)
            val baru = p.addField(id, "Kode", AttributeType.TEXT)
            p.setAttribute(id, f.meta.uuid, baru.meta.uuid, "B")
            p.updateField(p.fields(id).first { it.meta.uuid == tinggi.meta.uuid }.copy(name = "Elevasi", order = 9))
            val before = p.db.strings("SELECT hex(geom) FROM Patok WHERE name = 'P1'").single()

            val out = File(dir, "c.gpkg")
            p.writeCleanCopy(out)
            sql(out) { db ->
                assertEquals(CORE_FEATURE_COLUMNS + listOf("Kode", "Elevasi"), db.columns("Patok").toSet())
                assertEquals(listOf("Kode", "Elevasi"), db.columns("Patok").takeLast(2))
                db.rawQuery("SELECT fid, uuid, name, remarks, hex(geom), Kode, Elevasi FROM Patok", null).use { c ->
                    assertEquals(1, c.count)
                    c.moveToFirst()
                    assertEquals(1, c.getInt(0))
                    assertEquals(listOf(f.meta.uuid, "P1", "ket", before, "B"), (1..5).map { c.getString(it) })
                    assertEquals(1.25, c.getDouble(6), 0.0)
                }
                assertEquals(listOf("Kode", "Elevasi"), db.strings("SELECT column_name FROM m123_fields ORDER BY ord"))
                assertEquals(0, db.int("SELECT COUNT(*) FROM m123_attribute_values WHERE value = 'rahasia'"))
                assertEquals(0, db.int("SELECT COUNT(*) FROM sqlite_master WHERE name = 'm123_old'"))
                assertEquals("ok", db.strings("PRAGMA integrity_check").single())
            }
            assertFalse(out.readBytes().decodeToString().contains("rahasia")) // vacuumed away as well
            // The live project keeps its columns and values.
            assertTrue(p.db.columns("Patok").containsAll(listOf("Kode", "Tinggi", "Kode_2")))
            assertEquals(3, p.features(id).single().attributes.size)
        }
    }

    // ---- clean copy: time range and CRS ----

    @Test fun cleanCopyTimeRangeUsesTheFirstVertex() {
        store.create("P").use { p ->
            val id = p.addLayer("v", GeometryType.LINE, 0).meta.uuid
            fun feature(name: String, vararg times: Long) = p.newFeature(id, name).meta.uuid.also { u -> times.forEach { p.appendVertex(id, u, v(-6.9, 107.6 + it * 1e-6, it)) } }
            feature("awal", 100, 900)
            feature("batas", 200, 201)
            feature("dalam", 250, 5)
            feature("akhir", 301, 250)
            val geser = feature("geser", 50, 220, 230) // its first vertex is deleted: 220 counts
            p.deleteVertex(id, geser, p.vertices(geser)[0].meta.uuid)
            p.newFeature(id, "tanpa vertex") // by creation time, far later
            val t1 = p.startTrack("T1", 0).meta.uuid
            for (t in listOf(199L, 250L)) p.appendTrackVertex(t1, v(-6.9, 107.6, t))
            val t2 = p.startTrack("T2", 0).meta.uuid
            for (t in listOf(300L, 999L)) p.appendTrackVertex(t2, v(-6.9, 107.6, t))

            fun names(from: Long?, to: Long?, table: String): List<String?> {
                val out = File(dir, "c.gpkg")
                p.writeCleanCopy(out, from = from, to = to)
                return sql(out) { db -> db.strings("SELECT name FROM \"$table\" ORDER BY fid") }
            }
            assertEquals(listOf("batas", "dalam", "geser"), names(200, 300, "v"))
            assertEquals(listOf("T2"), names(200, 300, "tracks"))
            assertEquals(listOf("awal", "batas", "dalam", "geser"), names(null, 300, "v"))
            assertEquals(listOf("akhir", "tanpa vertex"), names(301, null, "v"))
            assertEquals(6, names(null, null, "v").size)
            p.writeCleanCopy(File(dir, "c.gpkg"), from = 200, to = 300)
            sql(File(dir, "c.gpkg")) { db ->
                assertEquals(0, db.int("SELECT COUNT(*) FROM m123_vertices WHERE owner_uuid NOT IN (SELECT uuid FROM \"v\" UNION SELECT uuid FROM tracks)"))
            }
            assertEquals(6, p.features(id).size)
        }
    }

    @Test fun cleanCopyInAnotherCrs() {
        store.create("P").use { p ->
            val titik = p.addLayer("Patok", GeometryType.POINT, 0).meta.uuid
            val bidang = p.addLayer("Bidang", GeometryType.POLYGON, 0).meta.uuid
            p.newFeature(titik).let { p.appendVertex(titik, it.meta.uuid, v(-6.9147, 107.6098)) }
            val b = p.newFeature(bidang).meta.uuid
            for ((la, lo) in listOf(-6.9147 to 107.6098, -6.9150 to 107.6102, -6.9155 to 107.6095)) p.appendVertex(bidang, b, v(la, lo))
            p.newFeature(bidang, "belum")
            val t = p.startTrack("T", 0).meta.uuid
            repeat(3) { p.appendTrackVertex(t, v(-6.9 - it * 1e-4, 107.6)) }
            val out = File(dir, "c.gpkg")
            p.writeCleanCopy(out, epsg = 32748)
            sql(out) { db ->
                assertEquals(listOf("32748", "32748", "32748", "32748"), db.strings("SELECT srs_id FROM gpkg_geometry_columns")) // with tracks and photos
                assertEquals(listOf("32748"), db.strings("SELECT DISTINCT srs_id FROM gpkg_contents WHERE data_type = 'features'"))
                assertEquals(1, db.int("SELECT COUNT(*) FROM gpkg_spatial_ref_sys WHERE srs_id = 32748 AND organization = 'EPSG' AND definition LIKE 'PROJCS[\"WGS 84 / UTM zone 48S\"%'"))
                val geom = db.rawQuery("SELECT geom FROM Patok", null).use { it.moveToFirst(); it.getBlob(0) }
                assertEquals(32748, java.nio.ByteBuffer.wrap(geom).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(4))
                val (_, xy) = GpkgGeometry.decode(geom)!!
                assertEquals(788404.624328204, xy[0].lon, 1e-6) // cs2cs
                assertEquals(9234889.54893421, xy[0].lat, 1e-6)
                assertEquals(1, db.int("SELECT COUNT(*) FROM Bidang WHERE geom IS NULL"))
                assertEquals(1, db.int("SELECT COUNT(*) FROM m123_vertices WHERE lat = -6.9155")) // the source of truth stays WGS84
            }
            val wgs = File(dir, "w.gpkg")
            p.writeCleanCopy(wgs)
            assertArrayEquals(
                p.db.rawQuery("SELECT geom FROM Bidang WHERE uuid = '$b'", null).use { it.moveToFirst(); it.getBlob(0) },
                sql(wgs) { db -> db.rawQuery("SELECT geom FROM Bidang WHERE uuid = '$b'", null).use { it.moveToFirst(); it.getBlob(0) } },
            )
            p.writeCleanCopy(out, epsg = 9489)
            sql(out) { db -> assertTrue(db.strings("SELECT description FROM gpkg_contents WHERE table_name = 'Patok'").single()!!.contains("no datum or epoch transformation")) }
            assertThrows(IllegalArgumentException::class.java) { p.writeCleanCopy(out, epsg = 23888) }
            assertThrows(IllegalArgumentException::class.java) { p.writeCleanCopy(out, epsg = 32654) } // 34° from its meridian
            assertFalse(out.exists())
        }
    }

    // ---- display CRS ----

    @Test fun displayCrs() {
        store.create("P").use { p ->
            assertEquals("EPSG:4326", p.project.displayCrs)
            val before = p.project.meta.updatedAt
            p.setDisplayCrs(23834)
            assertEquals("EPSG:23834", p.project.displayCrs)
            assertTrue(p.project.meta.updatedAt > before)
            assertThrows(IllegalArgumentException::class.java) { p.setDisplayCrs(23888) }
            assertEquals("EPSG:23834", p.project.displayCrs)
        }
    }
}
