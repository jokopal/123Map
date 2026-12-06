package app.map123.core.storage

import android.database.sqlite.SQLiteDatabase
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** P-01 (counts, duplicate) and P-07 (restore of untrusted zips). */
@RunWith(RobolectricTestRunner::class)
class DuplicateAndRestoreTest : StorageTestBase() {

    private fun sample(name: String = "Contoh"): ProjectDb = store.create(name, "uraian").also { p ->
        val id = p.addLayer("Patok", GeometryType.POINT, 0xFF112233.toInt()).meta.uuid
        val kode = p.addField(id, "Kode", AttributeType.TEXT)
        repeat(3) { i ->
            val f = p.newFeature(id, "P$i").meta.uuid
            p.appendVertex(id, f, v(-6.9 - i * 1e-4, 107.6))
            p.setAttribute(id, f, kode.meta.uuid, "K$i")
            if (i == 2) p.deleteFeature(id, f)
        }
        p.addLayer("Jalan", GeometryType.LINE, 0).meta.uuid.let { p.newFeature(it) }
        p.addLayer("Dihapus", GeometryType.POINT, 0).meta.uuid.let { p.newFeature(it); p.deleteLayer(it) }
        val t = p.startTrack("T", 0).meta.uuid
        repeat(2) { p.appendTrackVertex(t, v(-6.9, 107.6)) }
        p.startTrack("T2", 0).meta.uuid.let { p.deleteTrack(it) }
        p.saveProjectAttributes(listOf(attribute("Surveyor", "A")))
        File(p.file.parentFile, "$MEDIA_DIR/foto/a b.jpg").apply { parentFile!!.mkdirs(); writeText("jpg") }
    }

    private fun backup(p: ProjectDb, name: String = "b.zip") = File(dir, name).also { store.backup(p, it) }

    /** Everything of a project except its own row. */
    private fun content(p: ProjectDb): List<Any> =
        listOf(p.layers(), p.layers().map { p.fields(it.meta.uuid) }, p.layers().map { p.features(it.meta.uuid) }, p.tracks(), p.projectAttributes())

    private fun nothingLeft(vararg uuids: String) = assertEquals(uuids.toSet(), root.list()!!.toSet())

    // ---- counts ----

    @Test fun listCountsLiveFeaturesAndTracks() {
        sample().use {
            val s = store.list().single()
            assertEquals(3, s.featureCount)
            assertEquals(1, s.trackCount)
        }
        store.create("Kosong").close()
        assertEquals(mapOf("Contoh" to 3, "Kosong" to 0), store.list().associate { it.name to it.featureCount })
    }

    @Test fun listCountsProjectsOfAnOlderSchemaAndSkipsBrokenOnes() {
        sample().use { p ->
            p.db.execSQL("DROP TABLE m123_project_attributes")
            p.db.execSQL("UPDATE m123_project SET schema_version = 2")
        }
        File(root, "rusak").mkdirs()
        File(root, "rusak/$PROJECT_FILE").writeText("bukan basis data")
        assertEquals(listOf(3), store.list().map { it.featureCount })
    }

    // ---- duplicate ----

    @Test fun duplicateOfTheOpenProjectUsesItsHandle() {
        sample().use { p ->
            val d = store.duplicate(p, "Salinan")
            p.startTrack("Baru", 0) // still writable
            store.open(d.uuid).use { copy -> assertEquals(content(p).take(4).dropLast(1), content(copy).take(4).dropLast(1)) }
            assertTrue(File(root, d.uuid + "/$MEDIA_DIR/foto/a b.jpg").exists())
            assertEquals(setOf(p.project.meta.uuid, d.uuid), root.list()!!.toSet())
        }
    }

    @Test fun backupFromASnapshotRestores() {
        sample().use { p ->
            val snap = File(dir, "s.gpkg")
            store.snapshot(p, snap)
            val zip = File(dir, "s.zip")
            store.backup(snap, store.mediaDir(p.project.meta.uuid), zip)
            val r = store.restore(zip)
            store.open(r.uuid).use { assertEquals(content(p), content(it)) }
        }
    }

    @Test fun newLayersGoOnTop() {
        store.create("Z").use { p ->
            val a = p.addLayer("A", GeometryType.POINT, 0)
            val b = p.addLayer("B", GeometryType.POINT, 0)
            p.updateLayer(a.copy(zIndex = 1)); p.updateLayer(b.copy(zIndex = 0))
            p.addLayer("C", GeometryType.POINT, 0)
            assertEquals(listOf("B", "A", "C"), p.layers().map { it.name })
        }
    }

    @Test fun duplicateCopiesEverythingUnderANewUuid() {
        val p = sample() // stays open
        val uuid = p.project.meta.uuid
        val d = store.duplicate(uuid, "  Salinan ")
        assertEquals("Salinan", d.name)
        assertNotEquals(uuid, d.uuid)
        assertEquals(3 to 1, d.featureCount to d.trackCount)
        assertEquals(File(root, d.uuid), d.dir)
        assertEquals(d, store.list().single { it.uuid == d.uuid })
        assertEquals("jpg", File(d.dir, "$MEDIA_DIR/foto/a b.jpg").readText())
        store.open(d.uuid).use { c ->
            assertEquals(content(p), content(c)) // the same uuids inside
            assertEquals("uraian", c.project.description)
            val layer = c.layers().first().meta.uuid
            c.newFeature(layer)
            assertEquals(2, p.features(layer).size) // independent of the original
        }
        assertEquals("Contoh", p.project.name)
        p.newFeature(p.layers().first().meta.uuid)
        p.close()
        nothingLeft(uuid, d.uuid)
    }

    @Test fun duplicateOfNothingFails() {
        assertThrows(IOException::class.java) { store.duplicate("tidak-ada", "X") }
        assertThrows(IllegalArgumentException::class.java) { store.duplicate("../x", "X") }
        val uuid = sample().use { it.project.meta.uuid }
        assertThrows(IllegalArgumentException::class.java) { store.duplicate(uuid, "  ") }
        sql(File(root, "$uuid/$PROJECT_FILE")) { it.execSQL("UPDATE m123_project SET schema_version = 99") }
        assertThrows(ProjectTooNewException::class.java) { store.duplicate(uuid, "X") }
        nothingLeft(uuid)
    }

    // ---- restore ----

    @Test fun restoreAfterDeleteBringsTheProjectBack() {
        val p = sample()
        val uuid = p.project.meta.uuid
        val expected = content(p)
        val project = p.project
        val zip = backup(p)
        p.close()
        store.delete(uuid)
        val s = store.restore(zip)
        assertEquals(uuid, s.uuid)
        assertEquals("Contoh", s.name)
        assertEquals(3 to 1, s.featureCount to s.trackCount)
        assertEquals("jpg", File(s.dir, "$MEDIA_DIR/foto/a b.jpg").readText())
        store.open(uuid).use { r ->
            assertEquals(expected, content(r))
            assertEquals(project, r.project)
            r.db.rawQuery("PRAGMA journal_mode", null).use { it.moveToFirst(); assertEquals("wal", it.getString(0)) }
        }
        nothingLeft(uuid)
    }

    @Test fun restoreNextToTheOriginalMakesNumberedCopies() {
        val p = sample()
        val zip = backup(p)
        val expected = content(p)
        val two = store.restore(zip)
        val three = store.restore(zip)
        assertEquals(listOf("Contoh (2)", "Contoh (3)"), listOf(two.name, three.name))
        assertEquals(3, setOf(two.uuid, three.uuid, p.project.meta.uuid).size)
        store.open(two.uuid).use { assertEquals(expected, content(it)) }
        val again = store.open(two.uuid).use { store.restore(backup(it, "c.zip")) }
        assertEquals("Contoh (4)", again.name)
        assertEquals("Contoh", p.project.name)
        p.close()
    }

    @Test fun olderBackupIsMigrated() {
        val p = sample()
        val uuid = p.project.meta.uuid
        p.db.execSQL("DROP TABLE m123_project_attributes")
        p.db.execSQL("DELETE FROM gpkg_contents WHERE table_name = 'm123_project_attributes'")
        p.db.execSQL("DROP TABLE m123_photos")
        p.db.execSQL("DELETE FROM gpkg_geometry_columns WHERE table_name = 'm123_photos'")
        p.db.execSQL("DELETE FROM gpkg_contents WHERE table_name = 'm123_photos'")
        p.db.execSQL("ALTER TABLE m123_vertices DROP COLUMN averaged_epochs")
        p.db.execSQL("UPDATE m123_project SET schema_version = 1")
        val zip = backup(p)
        p.close()
        store.delete(uuid)
        store.restore(zip)
        store.open(uuid).use { assertEquals(SCHEMA_VERSION, it.schemaVersion); assertEquals(2, it.features(it.layers().first().meta.uuid).size) }
    }

    @Test fun emptyProjectIsRestored() {
        val p = store.create("Kosong")
        val zip = backup(p)
        p.close()
        store.delete(p.file.parentFile!!.name)
        assertEquals(0, store.restore(zip).featureCount)
    }

    // ---- hostile zips ----

    private fun zip(vararg entries: Pair<String, ByteArray>): File = File(dir, "evil.zip").also { f ->
        ZipOutputStream(f.outputStream()).use { z -> for ((name, data) in entries) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() } }
    }

    private fun refused(zip: File, error: RestoreError, limits: RestoreLimits = RestoreLimits()) {
        val before = root.list().orEmpty().toSet()
        val e = assertThrows(RestoreException::class.java) { store.restore(zip, limits) }
        assertEquals(e.message, error, e.error)
        assertEquals(before, root.list().orEmpty().toSet())
    }

    private fun gpkg(change: (SQLiteDatabase) -> Unit = {}): ByteArray {
        val p = sample("Uji")
        val f = File(dir, "g.gpkg")
        p.snapshotTo(f)
        p.close()
        store.delete(p.file.parentFile!!.name)
        sql(f) { change(it) }
        return f.readBytes()
    }

    @Test fun entriesOutsideTheProjectAreRefused() {
        val db = gpkg()
        for (name in listOf(
            "../evil.txt", "media/../../evil.txt", "media/../project.gpkg", "/etc/evil", "media//x", "media\\..\\..\\evil", "media/./x", "media/a\u0000b", "..",
        )) {
            val e = assertThrows(name, RestoreException::class.java) { store.restore(zip(PROJECT_FILE to db, name to byteArrayOf(1))) }
            // Some zip implementations refuse such names themselves.
            assertTrue(name, e.error == RestoreError.UNSAFE || e.error == RestoreError.CORRUPT)
            nothingLeft()
            assertFalse(File(dir, "evil.txt").exists())
            assertFalse(File(dir.parentFile, "evil.txt").exists())
        }
    }

    @Test fun otherEntriesAreIgnored() {
        val s = store.restore(zip("readme.txt" to byteArrayOf(1), PROJECT_FILE to gpkg(), "media/x.jpg" to byteArrayOf(2), "media/" to ByteArray(0)))
        assertEquals(setOf(PROJECT_FILE, MEDIA_DIR), s.dir.list()!!.toSet())
        assertEquals(listOf("x.jpg"), File(s.dir, MEDIA_DIR).list()!!.toList())
    }

    @Test fun mediaFileAndFolderOfTheSameNameIsRefused() =
        refused(zip(PROJECT_FILE to gpkg(), "media/a" to byteArrayOf(1), "media/a/b" to byteArrayOf(1)), RestoreError.CORRUPT)

    @Test fun notAProject() {
        refused(File(dir, "a.zip").apply { writeText("teks biasa") }, RestoreError.NOT_A_PROJECT)
        refused(File(dir, "e.zip").apply { writeBytes(ByteArray(0)) }, RestoreError.NOT_A_PROJECT)
        refused(zip("lain.gpkg" to gpkg()), RestoreError.NOT_A_PROJECT)
        refused(zip("sub/$PROJECT_FILE" to gpkg()), RestoreError.NOT_A_PROJECT)
        refused(zip(PROJECT_FILE to "bukan basis data".toByteArray()), RestoreError.NOT_A_PROJECT)
        refused(zip(PROJECT_FILE to ByteArray(0)), RestoreError.NOT_A_PROJECT)
        val other = File(dir, "o.db")
        SQLiteDatabase.openOrCreateDatabase(other, null).use { it.execSQL("CREATE TABLE x (a)") }
        refused(zip(PROJECT_FILE to other.readBytes()), RestoreError.NOT_A_PROJECT)
        refused(zip(PROJECT_FILE to gpkg { it.execSQL("DELETE FROM m123_project") }), RestoreError.NOT_A_PROJECT)
        refused(zip(PROJECT_FILE to gpkg { it.execSQL("UPDATE m123_project SET schema_version = 0") }), RestoreError.NOT_A_PROJECT)
        assertThrows(IOException::class.java) { store.restore(File(dir, "missing.zip")) }
    }

    @Test fun damagedFilesAreRefused() {
        val p = sample()
        val good = backup(p).readBytes()
        val uuid = p.project.meta.uuid
        p.close()
        store.delete(uuid)
        refused(File(dir, "t.zip").apply { writeBytes(good.copyOf(good.size / 2)) }, RestoreError.CORRUPT)
        val db = gpkg()
        refused(zip(PROJECT_FILE to db.copyOf(db.size / 2)), RestoreError.CORRUPT)
        val holes = db.copyOf()
        java.util.Random(7).let { r -> for (i in 5000 until holes.size) if (r.nextInt(3) == 0) holes[i] = r.nextInt().toByte() }
        refused(zip(PROJECT_FILE to holes), RestoreError.CORRUPT)
    }

    /** Any truncation gives a typed exception and leaves nothing. */
    @Test fun everyTruncationIsHandled() {
        val p = sample()
        val good = backup(p).readBytes()
        p.close()
        store.delete(p.file.parentFile!!.name)
        for (n in 0 until good.size step (good.size / 60)) {
            assertThrows("$n", IOException::class.java) { store.restore(File(dir, "t.zip").apply { writeBytes(good.copyOf(n)) }) }
        }
        nothingLeft()
    }

    @Test fun newerSchemaIsRefused() {
        val z = zip(PROJECT_FILE to gpkg { it.execSQL("UPDATE m123_project SET schema_version = ${SCHEMA_VERSION + 1}") })
        assertThrows(ProjectTooNewException::class.java) { store.restore(z) }
        nothingLeft()
    }

    @Test fun bombsAreRefused() {
        val db = gpkg()
        refused(zip(PROJECT_FILE to db, "media/a" to ByteArray(200_000)), RestoreError.TOO_LARGE, RestoreLimits(bytes = 200_000))
        refused(zip(PROJECT_FILE to db, "media/a" to ByteArray(50_000_000)), RestoreError.TOO_LARGE, RestoreLimits(ratioFrom = 10_000_000))
        refused(zip(PROJECT_FILE to db, "media/a" to ByteArray(1), "media/b" to ByteArray(1)), RestoreError.TOO_LARGE, RestoreLimits(entries = 2))
        refused(zip(PROJECT_FILE to db), RestoreError.NO_SPACE, RestoreLimits(freeBytes = Long.MAX_VALUE / 2))
        // 80 MB of zeros, above the real ratio limit.
        val bomb = File(dir, "bomb.zip")
        ZipOutputStream(bomb.outputStream()).use { z ->
            z.putNextEntry(ZipEntry(PROJECT_FILE))
            val block = ByteArray(1_000_000)
            repeat(80) { z.write(block) }
            z.closeEntry()
        }
        refused(bomb, RestoreError.TOO_LARGE)
    }

    @Test fun encryptedZipIsRefused() {
        val f = zip(PROJECT_FILE to gpkg())
        val bytes = f.readBytes()
        bytes[6] = (bytes[6].toInt() or 1).toByte() // general purpose flag of the local header …
        val central = (bytes.size - 4 downTo 0).first { bytes[it] == 'P'.code.toByte() && bytes[it + 1] == 'K'.code.toByte() && bytes[it + 2].toInt() == 1 && bytes[it + 3].toInt() == 2 }
        bytes[central + 8] = (bytes[central + 8].toInt() or 1).toByte() // … and of the directory
        f.writeBytes(bytes)
        refused(f, RestoreError.CORRUPT)
    }

    /** A crafted database must not reach the app: each of these would crash it or make it write where it must not. */
    @Test fun manipulatedDatabasesAreRefused() {
        val changes = listOf(
            "CREATE TRIGGER t AFTER INSERT ON Patok BEGIN DELETE FROM m123_vertices; END",
            "CREATE VIEW w AS SELECT 1",
            "CREATE VIRTUAL TABLE ft USING fts4(a)",
            "UPDATE m123_project SET uuid = '../../evil'",
            "UPDATE m123_project SET uuid = ''",
            "UPDATE m123_project SET name = ' '",
            "UPDATE m123_project SET info_json = 'x'",
            "INSERT INTO m123_project_attributes (uuid, name, value, type, ord, created_at, updated_at, device_id) VALUES ('u', 'n', '', 'WARNA', 0, 0, 0, '')",
            "UPDATE m123_project_attributes SET choices_json = '{'",
            "UPDATE m123_layers SET geometry_type = 'SURFACE'",
            "UPDATE m123_layers SET point_shape = 'STAR'",
            "UPDATE m123_layers SET table_name = 'm123_vertices' WHERE name = 'Patok'",
            "UPDATE m123_layers SET table_name = 'tracks' WHERE name = 'Patok'",
            "UPDATE m123_layers SET table_name = 'tidak_ada' WHERE name = 'Patok'",
            "UPDATE m123_fields SET type = 'WARNA'",
            "UPDATE m123_fields SET choices_json = '1'",
            "UPDATE m123_fields SET column_name = 'uuid'",
            "UPDATE m123_fields SET column_name = 'tidak_ada'",
            "UPDATE m123_vertices SET lat = 91",
            "UPDATE m123_vertices SET lon = 'x'",
            "UPDATE m123_vertices SET fix_quality = 'BAGUS'",
            "UPDATE m123_vertices SET height_source = ''",
            "UPDATE m123_vertices SET owner_kind = 'lain'",
            "UPDATE m123_vertices SET source = 'x'",
            "DROP TABLE m123_fields",
            "DROP TABLE tracks",
            "ALTER TABLE m123_vertices DROP COLUMN raw_position",
            "ALTER TABLE Patok DROP COLUMN remarks",
            "INSERT INTO gpkg_spatial_ref_sys VALUES ('x', 32748, 'EPSG', 32748, 'x', ''); UPDATE gpkg_geometry_columns SET srs_id = 32748",
        )
        for (change in changes) {
            val bytes = gpkg { db -> change.split("; U").let { parts -> parts.take(1) + parts.drop(1).map { "U$it" } }.forEach { db.execSQL(it) } }
            val e = assertThrows(change, RestoreException::class.java) { store.restore(zip(PROJECT_FILE to bytes)) }
            assertEquals(change, RestoreError.CORRUPT, e.error)
            nothingLeft()
        }
    }

    @Test fun staleStagingFoldersAreRemovedAndNeverListed() {
        val old = File(root, ".staging-old").apply { mkdirs(); setLastModified(System.currentTimeMillis() - 3 * 24 * 3600 * 1000L) }
        val fresh = File(root, ".staging-new").apply { mkdirs() }
        val p = sample()
        p.file.copyTo(File(fresh, PROJECT_FILE))
        store.duplicate(p.project.meta.uuid, "X")
        p.close()
        assertFalse(old.exists())
        assertTrue(fresh.exists())
        assertEquals(2, store.list().size)
    }

    /** A read that fails midway (full disk, pulled card) is an IOException, and nothing is left. */
    @Test fun readErrorsLeaveNothing() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry(PROJECT_FILE)); z.write(gpkg()); z.closeEntry() }
        val f = File(dir, "crc.zip")
        val bytes = out.toByteArray()
        for (i in 2000 until 2040) bytes[i] = (bytes[i].toInt() xor 0x5A).toByte() // inside the deflated data
        f.writeBytes(bytes)
        val stream: InputStream = f.inputStream()
        stream.close()
        assertThrows(IOException::class.java) { store.restore(f) }
        nothingLeft()
    }
}
