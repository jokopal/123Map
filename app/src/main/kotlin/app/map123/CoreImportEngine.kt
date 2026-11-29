package app.map123

import app.map123.core.io.imports.ImportCrs
import app.map123.core.io.imports.ImportOptions
import app.map123.core.io.imports.ImportResult
import app.map123.core.io.imports.ImportedLayer
import app.map123.core.io.imports.Importer
import app.map123.core.io.imports.OverlayWriter
import app.map123.core.io.imports.ProjectImporter
import app.map123.core.storage.ProjectDb
import java.io.File

/** The real engine: core:io. */
internal object CoreImportEngine : ImportEngine {
    override val crsChoices by lazy { ImportCrs.choices.map { CrsChoice(it.epsg, it.name) } }

    override fun toWgs84(epsg: Int, x: Double, y: Double) = ImportCrs.toWgs84(epsg, x, y)

    override fun read(file: File, displayName: String, options: ImportOptions) = Importer.read(file, displayName, options)

    override fun writeOverlay(layer: ImportedLayer, out: File) = OverlayWriter.write(layer, out)

    override fun importInto(db: ProjectDb, result: ImportResult, layers: Set<Int>, defaultColor: Int) =
        ProjectImporter.import(db, result, layers, defaultColor)
}
