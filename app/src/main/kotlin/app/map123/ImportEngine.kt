package app.map123

import app.map123.core.io.imports.ImportOptions
import app.map123.core.io.imports.ImportResult
import app.map123.core.io.imports.ImportWarning
import app.map123.core.io.imports.ImportedLayer
import app.map123.core.io.imports.ImportedPoint
import app.map123.core.storage.ProjectDb
import java.io.File

data class CrsChoice(val epsg: Int, val name: String)

/** The import functions of core:io as the app uses them; a seam for tests. */
interface ImportEngine {
    val crsChoices: List<CrsChoice>

    /** Null = out of range for that CRS. */
    fun toWgs84(epsg: Int, x: Double, y: Double): ImportedPoint?

    fun read(file: File, displayName: String, options: ImportOptions): ImportResult

    fun writeOverlay(layer: ImportedLayer, out: File)

    /** All or nothing. */
    fun importInto(db: ProjectDb, result: ImportResult, layers: Set<Int>, defaultColor: Int): List<ImportWarning>
}
