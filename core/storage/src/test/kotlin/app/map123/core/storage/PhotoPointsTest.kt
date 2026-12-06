package app.map123.core.storage

import app.map123.core.model.GeometryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** C-09 storage: photo points, schema 4. */
@RunWith(RobolectricTestRunner::class)
class PhotoPointsTest : StorageTestBase() {

    @Test fun addListUpdateDeleteRestore() {
        store.create("P").use { p ->
            assertTrue(p.photos().isEmpty())
            val a = p.addPhoto("foto/a.jpg", "pagar", v(-6.9, 107.6, time = 100))
            val b = p.addPhoto("b.jpg", "", v(-6.91, 107.61, time = 50))
            assertEquals(listOf(a, b), p.photos()) // in the order taken, newest last
            assertEquals("foto/a.jpg", a.fileName)
            assertEquals(a.meta.uuid, a.location.featureUuid)
            assertEquals(675.0, p.photos()[0].location.orthoHeight!!, 0.0)
            assertEquals(100L, p.photos()[0].location.time)
            assertEquals("device-A", a.meta.deviceId)

            p.updatePhoto(b.meta.uuid, "sudut barat")
            assertEquals("sudut barat", p.photos()[1].remarks)
            assertTrue(p.photos()[1].meta.updatedAt > b.meta.updatedAt)

            p.deletePhoto(a.meta.uuid)
            assertEquals(listOf(b.meta.uuid), p.photos().map { it.meta.uuid })
            assertEquals(1, p.db.int("SELECT COUNT(*) FROM m123_photos WHERE deleted = 1")) // kept for sync and undo
            p.restorePhoto(a.meta.uuid)
            assertEquals(listOf(a.meta.uuid, b.meta.uuid), p.photos().map { it.meta.uuid })
        }
    }

    @Test fun photoIsAGeoPackagePoint() {
        store.create("P").use { p ->
            p.addPhoto("a.jpg", "", v(-6.9, 107.6))
            assertEquals("POINT", p.db.strings("SELECT geometry_type_name FROM gpkg_geometry_columns WHERE table_name = 'm123_photos'").single())
            assertEquals("Foto", p.db.strings("SELECT identifier FROM gpkg_contents WHERE table_name = 'm123_photos'").single())
            assertEquals(1, p.db.int("SELECT COUNT(*) FROM m123_photos WHERE geom IS NOT NULL AND path = 'a.jpg' AND name = 'a.jpg'"))
        }
    }

    @Test fun pathMustStayInsideMedia() {
        store.create("P").use { p ->
            for (bad in listOf("", " ", "../a.jpg", "foto/../../a.jpg", "/etc/a.jpg", "a\\b.jpg", "foto//a.jpg", "./a.jpg", "a\u0000.jpg")) {
                assertThrows(bad, IllegalArgumentException::class.java) { p.addPhoto(bad, "", v(-6.9, 107.6)) }
            }
            assertThrows(IllegalArgumentException::class.java) { p.addPhoto("a.jpg", "", v(91.0, 107.6)) }
            assertTrue(p.photos().isEmpty())
            assertThrows(IllegalArgumentException::class.java) { p.updatePhoto("tidak-ada", "x") }
        }
    }

    @Test fun migratesVersion3() {
        val uuid = store.create("P").use { p ->
            p.db.execSQL("DROP TABLE m123_photos")
            p.db.execSQL("DELETE FROM gpkg_geometry_columns WHERE table_name = 'm123_photos'")
            p.db.execSQL("DELETE FROM gpkg_contents WHERE table_name = 'm123_photos'")
            p.db.execSQL("UPDATE m123_project SET schema_version = 3")
            p.addLayer("Foto", GeometryType.POINT, 0) // takes the identifier "Foto"
            p.project.meta.uuid
        }
        store.open(uuid).use { p ->
            assertEquals(4, p.schemaVersion)
            assertEquals(SCHEMA_VERSION, p.schemaVersion)
            assertEquals("Foto_2", p.db.strings("SELECT identifier FROM gpkg_contents WHERE table_name = 'm123_photos'").single())
            p.addPhoto("a.jpg", "", v(-6.9, 107.6))
            assertEquals(1, p.photos().size)
            store.create("Baru").use { n -> assertEquals(n.db.columns("m123_photos"), p.db.columns("m123_photos")) }
        }
    }

    @Test fun duplicateAndRestoreCarryPhotos() {
        val p = store.create("P")
        val uuid = p.project.meta.uuid
        val photo = p.addPhoto("foto/a.jpg", "x", v(-6.9, 107.6))
        p.deletePhoto(p.addPhoto("foto/b.jpg", "", v(-6.9, 107.6)).meta.uuid)
        File(p.file.parentFile, "$MEDIA_DIR/foto/a.jpg").apply { parentFile!!.mkdirs(); writeText("jpg") }
        val d = store.duplicate(uuid, "Salinan")
        store.open(d.uuid).use { assertEquals(listOf(photo), it.photos()) }
        val zip = File(dir, "b.zip").also { store.backup(p, it) }
        p.close()
        store.delete(uuid)
        val r = store.restore(zip)
        store.open(r.uuid).use { assertEquals(listOf(photo), it.photos()) }
        assertEquals("jpg", File(r.dir, "$MEDIA_DIR/foto/a.jpg").readText())
    }

    @Test fun restoreRefusesAPhotoPathOutsideMedia() {
        val gpkg = store.create("P").use { p ->
            p.addPhoto("a.jpg", "", v(-6.9, 107.6))
            p.db.execSQL("UPDATE m123_photos SET path = '../../x.jpg'")
            File(dir, "p.gpkg").also { p.checkpoint(); p.file.copyTo(it) }
        }
        val zip = File(dir, "bad.zip")
        ZipOutputStream(FileOutputStream(zip)).use { z -> z.putNextEntry(ZipEntry(PROJECT_FILE)); gpkg.inputStream().use { it.copyTo(z) } }
        store.list().forEach { store.delete(it.uuid) }
        assertEquals(RestoreError.CORRUPT, assertThrows(RestoreException::class.java) { store.restore(zip) }.error)
    }

    @Test fun cleanCopyFollowsTimeCrsAndChoice() {
        store.create("P").use { p ->
            p.addPhoto("a.jpg", "", v(-6.9, 107.6, time = 100))
            p.addPhoto("b.jpg", "", v(-6.9, 107.6, time = 300))
            p.deletePhoto(p.addPhoto("c.jpg", "", v(-6.9, 107.6, time = 100)).meta.uuid)
            val out = File(dir, "c.gpkg")
            p.writeCleanCopy(out)
            sql(out) { assertEquals(listOf("a.jpg", "b.jpg"), it.strings("SELECT path FROM m123_photos ORDER BY fid")) }
            p.writeCleanCopy(out, from = 200)
            sql(out) {
                assertEquals(listOf("b.jpg"), it.strings("SELECT path FROM m123_photos"))
                assertEquals(1, it.int("SELECT COUNT(*) FROM m123_vertices WHERE owner_kind = 'photo'"))
            }
            p.writeCleanCopy(out, epsg = 32748)
            sql(out) { assertEquals(32748, it.int("SELECT srs_id FROM gpkg_geometry_columns WHERE table_name = 'm123_photos'")) }
            p.writeCleanCopy(out, includePhotos = false)
            sql(out) {
                assertEquals(0, it.int("SELECT COUNT(*) FROM m123_photos"))
                assertEquals(0, it.int("SELECT COUNT(*) FROM m123_vertices WHERE owner_kind = 'photo'"))
            }
        }
    }
}
