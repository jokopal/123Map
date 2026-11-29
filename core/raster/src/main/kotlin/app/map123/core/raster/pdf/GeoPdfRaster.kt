package app.map123.core.raster.pdf

import app.map123.core.raster.GeoRaster
import app.map123.core.raster.RasterCrs
import app.map123.core.raster.RasterOptions
import java.io.File

internal object GeoPdfRaster {
    fun open(file: File, options: RasterOptions, crs: RasterCrs, renderers: PdfRendererFactory): GeoRaster = TODO()
}
