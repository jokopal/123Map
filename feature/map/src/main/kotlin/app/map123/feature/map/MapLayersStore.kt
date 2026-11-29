package app.map123.feature.map

import java.io.File
import java.util.UUID

/**
 * Basemap/overlay configuration and the tile files it points at, under one folder
 * (`filesDir/maps`). The JSON is written atomically: temp file, then rename.
 */
class MapLayersStore(val dir: File) {
    private val file = File(dir, "layers.json")

    init {
        dir.mkdirs()
    }

    fun load(): MapLayers = runCatching { MapLayers.fromJson(file.readText()) }.getOrElse { MapLayers() }

    fun save(layers: MapLayers) {
        val tmp = File(dir, "layers.json.tmp")
        tmp.writeText(layers.toJson())
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "cannot write $file" }
        }
    }

    /** A fresh path for an imported or downloaded archive. */
    fun newArchiveFile(extension: String): File = File(dir, "${UUID.randomUUID()}.$extension")

    /** Deletes a tile file the store owns (never anything outside [dir]). */
    fun deleteArchive(source: MapSource) {
        if (source.kind.isFile) deleteFile(source.url)
    }

    fun deleteFile(path: String) {
        val f = File(path)
        if (f.parentFile?.canonicalFile == dir.canonicalFile) {
            for (suffix in listOf("", "-journal", "-wal", "-shm")) File(f.path + suffix).delete()
        }
    }
}
