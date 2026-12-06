package app.map123

import app.map123.core.io.imports.ImportOptions
import app.map123.core.io.imports.ImportResult
import app.map123.core.io.imports.ImportWarning
import app.map123.core.io.imports.ImportedLayer
import app.map123.core.io.imports.ImportedPoint
import app.map123.core.raster.RasterError
import app.map123.core.raster.RasterException
import app.map123.core.storage.ProjectDb
import java.io.File

data class CrsChoice(val epsg: Int, val name: String)

/** The import functions of core:io as the app uses them; a seam for tests. */
interface ImportEngine {
    val crsChoices: List<CrsChoice>

    /** Null = out of range for that CRS. */
    fun toWgs84(epsg: Int, x: Double, y: Double): ImportedPoint?

    fun read(file: File, displayName: String, options: ImportOptions): ImportResult

    /** GeoTIFF or PDF, by content. */
    fun isGeoRaster(file: File): Boolean = false

    /** Writes a tile archive and returns warnings. [epsg] when the file names no usable CRS. Throws [RasterException]. */
    fun convertRaster(file: File, name: String, dest: File, epsg: Int?, progress: (Float) -> Unit, cancelled: () -> Boolean): List<String> =
        throw RasterException(RasterError.UNKNOWN_FORMAT)

    fun writeOverlay(layer: ImportedLayer, out: File)

    /** All or nothing. */
    /** [source] is the file [result] was read from; a SW Maps archive brings its photos from it. */
    fun importInto(db: ProjectDb, result: ImportResult, layers: Set<Int>, defaultColor: Int, source: File? = null): List<ImportWarning>
}
