package app.map123.core.io.imports

import app.map123.core.io.imports.swmaps.SwMapsReader
import java.io.File

/**
 * Reads survey files of other programs (I-03, I-05). Pure Kotlin, no GDAL. Run off the main thread. Any file that
 * cannot be read gives an [ImportException], whatever is wrong with it.
 */
object Importer {
    /** Looks at the content first and at the extension of [displayName] only where the content does not tell. */
    fun detect(file: File, displayName: String): ImportFormat? =
        try {
            FormatDetector.detect(file, displayName, Limits())
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }

    /** [displayName] is the name the user sees; [file] may be a copy with another name. */
    fun read(file: File, displayName: String, options: ImportOptions = ImportOptions()): ImportResult =
        read(file, displayName, options, Limits())

    internal fun read(file: File, displayName: String, options: ImportOptions, limits: Limits): ImportResult =
        try {
            if (!file.isFile) corrupt("no such file")
            if (file.length() == 0L) throw ImportException(ImportError.EMPTY)
            val format = FormatDetector.detect(file, displayName, limits) ?: throw ImportException(ImportError.UNKNOWN_FORMAT, displayName)
            // It has limits of its own: an archive with photos may be far larger.
            if (format == ImportFormat.SWMAPS) {
                SwMapsReader.read(file, displayName)
            } else {
                if (file.length() > limits.maxBytes) tooLarge("bytes")
                read(file, displayName, format, ImportContext(options, limits))
            }
        } catch (e: ImportException) {
            throw e
        } catch (e: OutOfMemoryError) {
            throw ImportException(ImportError.TOO_LARGE, "memory", cause = e)
        } catch (e: StackOverflowError) {
            corrupt("nesting", e)
        } catch (e: Exception) {
            corrupt(e.toString().take(200), e)
        }

    private fun read(file: File, displayName: String, format: ImportFormat, ctx: ImportContext): ImportResult {
        val base = displayName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').trim().ifEmpty { "Layer" }
        val raw = when (format) {
            ImportFormat.GEOJSON -> GeoJsonReader(ctx).read(file, base)
            ImportFormat.KML -> KmlReader(ctx).read(file, base)
            ImportFormat.KMZ -> KmlReader(ctx).readKmz(file, base)
            ImportFormat.GPX -> GpxReader(ctx).read(file, base)
            ImportFormat.SHAPEFILE -> ShapefileReader(ctx).let { if (FormatDetector.isZip(file)) it.readZip(file) else it.readLoose(file, base) }
            ImportFormat.GEOPACKAGE -> GeoPackageReader(ctx).read(file)
            ImportFormat.CSV -> CsvReader(ctx).read(file, base)
            ImportFormat.DXF -> DxfReader(ctx).read(file, base)
            ImportFormat.FLATGEOBUF -> FlatGeobufReader(ctx).read(file, base)
            ImportFormat.MAPINFO -> MifReader(ctx).let { if (FormatDetector.isZip(file)) it.readZip(file) else it.readLoose(file, base) }
            ImportFormat.SWMAPS -> error("read before")
        }
        val assembler = LayerAssembler(ctx)
        val layers = assembler.assemble(raw)
        return ImportResult(format, layers, assembler.crs, ctx.warnings.toList())
    }
}
