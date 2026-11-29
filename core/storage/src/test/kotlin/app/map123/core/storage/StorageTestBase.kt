package app.map123.core.storage

import android.database.sqlite.SQLiteDatabase
import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.HeightSource
import app.map123.core.model.ProjectAttribute
import app.map123.core.model.ProjectAttributeType
import app.map123.core.model.SyncMeta
import app.map123.core.model.Vertex
import org.junit.After
import org.junit.Before
import java.io.File
import java.nio.file.Files

abstract class StorageTestBase {
    protected lateinit var dir: File
    protected lateinit var root: File
    protected lateinit var store: ProjectStore
    protected var now = 1_764_300_000_000L

    @Before fun openStore() {
        dir = Files.createTempDirectory("storage").toFile()
        root = File(dir, "projects")
        store = ProjectStore(root, "device-A") { now++ }
    }

    @After fun removeFiles() {
        dir.deleteRecursively()
    }

    protected fun v(lat: Double, lon: Double, time: Long = now) = Vertex(
        meta = SyncMeta("ignored", 0, 0, "x"), featureUuid = "ignored", seq = -1, lat = lat, lon = lon,
        ellipsoidHeight = 700.0, geoidSeparation = 25.0, orthoHeight = 675.0, heightSource = HeightSource.RECEIVER,
        speed = null, bearing = null, time = time, startTime = null, accuracyH = 0.01, accuracyV = 0.02,
        fixQuality = FixQuality.RTK_FIX, antennaHeight = 1.8, satellites = 20, hdop = 0.7, pdop = 1.2, source = CoordinateSource.GNSS,
    )

    protected fun attribute(
        name: String, value: String = "", type: ProjectAttributeType = ProjectAttributeType.TEXT, choices: List<String> = emptyList(),
        required: Boolean = false, maxLength: Int = 0, uuid: String = "",
    ) = ProjectAttribute(SyncMeta(uuid, 0, 0, ""), name, value, type, choices, required, maxLength)

    protected fun <T> sql(file: File, block: (SQLiteDatabase) -> T): T = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use(block)

    protected fun SQLiteDatabase.strings(sql: String): List<String?> = rawQuery(sql, null).use { c -> List(c.count) { c.moveToNext(); c.getString(0) } }
    protected fun SQLiteDatabase.int(sql: String): Int = rawQuery(sql, null).use { it.moveToFirst(); it.getInt(0) }
    protected fun SQLiteDatabase.columns(table: String): List<String> = rawQuery("PRAGMA table_info(\"$table\")", null).use { c -> List(c.count) { c.moveToNext(); c.getString(1) } }
}
