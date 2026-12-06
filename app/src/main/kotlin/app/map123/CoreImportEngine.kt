package app.map123

import app.map123.core.geo.Crs
import app.map123.core.io.imports.ImportCrs
import app.map123.core.io.imports.ImportOptions
import app.map123.core.io.imports.ImportResult
import app.map123.core.io.imports.ImportedLayer
import app.map123.core.io.imports.Importer
import app.map123.core.io.imports.OverlayWriter
import app.map123.core.io.imports.ProjectImporter
import app.map123.core.raster.RasterCrs
import app.map123.core.raster.RasterImporter
import app.map123.core.raster.RasterOptions
import app.map123.core.storage.ProjectDb
import java.io.File

/** The real engine: core:io. */
internal object CoreImportEngine : ImportEngine {
    override val crsChoices by lazy { ImportCrs.choices.map { CrsChoice(it.epsg, it.name) } }

    override fun toWgs84(epsg: Int, x: Double, y: Double) = ImportCrs.toWgs84(epsg, x, y)

    override fun read(file: File, displayName: String, options: ImportOptions) = Importer.read(file, displayName, options)

    private val rasters by lazy { RasterImporter(GeoRasterCrs) }

    override fun isGeoRaster(file: File) = rasters.canRead(file) != null

    override fun convertRaster(file: File, name: String, dest: File, epsg: Int?, progress: (Float) -> Unit, cancelled: () -> Boolean) =
        rasters.toMbtiles(file, name, dest, RasterOptions(epsg), progress, cancelled).warnings

    override fun writeOverlay(layer: ImportedLayer, out: File) = OverlayWriter.write(layer, out)

    override fun importInto(db: ProjectDb, result: ImportResult, layers: Set<Int>, defaultColor: Int, source: File?) =
        ProjectImporter.import(db, result, layers, defaultColor, media = source)
}

/** The app's CRS maths for core:raster. */
internal object GeoRasterCrs : RasterCrs {
    override fun knows(epsg: Int) = Crs.byEpsg(epsg) != null

    override fun toWgs84(epsg: Int, x: Double, y: Double) = Crs.toWgs84(epsg, x, y)

    override fun fromWgs84(epsg: Int, lat: Double, lon: Double) = Crs.fromWgs84(epsg, lat, lon)?.let { doubleArrayOf(it.x, it.y) }
}
