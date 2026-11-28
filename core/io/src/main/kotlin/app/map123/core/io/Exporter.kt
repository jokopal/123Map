package app.map123.core.io

import app.map123.core.storage.MEDIA_DIR
import app.map123.core.storage.ProjectDb
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ExportFormat {
    /** One .geojson per layer (and tracks). */
    GEOJSON,
    /** One .gpx with all chosen layers and tracks. */
    GPX,
    /** One .kml with all chosen layers and tracks, styled from the layer colours. */
    KML,
    /** One .kmz: the KML plus, with media, the photos and other media files under files/. */
    KMZ,
    /** One .csv per layer (and tracks). */
    CSV,
    /** One .zip per layer (and tracks), each holding .shp/.shx/.dbf/.prj/.cpg. */
    SHAPEFILE,
    /** A clean copy of the project GeoPackage without soft-deleted rows. */
    GEOPACKAGE,
}

/**
 * [layerUuids] null exports every live layer. With [includeMedia], formats that cannot embed media get a
 * `<project>_media.zip` next to them (media/ paths as stored in the attributes); KMZ embeds them instead.
 */
data class ExportOptions(
    val layerUuids: Set<String>? = null,
    val includeTracks: Boolean = true,
    val includeMedia: Boolean = false,
)

/**
 * Export of one project (E-01, E-03) in WGS84 (EPSG:4326). Soft-deleted layers, features, vertices and values are
 * never exported. Pure Kotlin, no GDAL. Run off the main thread.
 */
object Exporter {
    /** Writes the export into [outDir] (created if needed, same-named files replaced) and returns the files to share. */
    fun export(db: ProjectDb, format: ExportFormat, options: ExportOptions, outDir: File): List<File> {
        outDir.mkdirs()
        val base = safeFileName(db.project.name, "project")
        val usedNames = mutableSetOf<String>()
        fun fileFor(name: String, ext: String) = File(outDir, uniqueIn(safeFileName(name, "layer"), usedNames) + ".$ext")

        if (format == ExportFormat.GEOPACKAGE) {
            val out = fileFor(base, "gpkg")
            db.writeCleanCopy(out, options.layerUuids, options.includeTracks)
            val media = if (options.includeMedia) mediaZip(loadTables(db, options.layerUuids, false), fileFor("${base}_media", "zip")) else null
            return listOfNotNull(out, media)
        }

        val tables = loadTables(db, options.layerUuids, options.includeTracks)
        val files = when (format) {
            ExportFormat.GEOJSON -> tables.map { t -> fileFor(t.name, "geojson").also { f -> f.bufferedWriter().use { GeoJsonWriter.write(t, it) } } }
            ExportFormat.CSV -> tables.map { t -> fileFor(t.name, "csv").also { f -> f.bufferedWriter().use { CsvWriter.write(t, it) } } }
            ExportFormat.SHAPEFILE -> tables.map { t ->
                val name = uniqueIn(safeFileName(t.name, "layer"), usedNames)
                File(outDir, "$name.zip").also { ShapefileWriter.writeZip(t, name, it) }
            }
            ExportFormat.GPX -> listOf(fileFor(base, "gpx").also { f -> f.bufferedWriter().use { GpxWriter.write(db.project.name, tables, it) } })
            ExportFormat.KML -> listOf(fileFor(base, "kml").also { f -> f.bufferedWriter().use { KmlWriter.write(db.project.name, tables, it) } })
            ExportFormat.KMZ -> listOf(fileFor(base, "kmz").also { writeKmz(db.project.name, tables, options.includeMedia, it) })
            ExportFormat.GEOPACKAGE -> error("handled above")
        }
        val media = if (options.includeMedia && format != ExportFormat.KMZ) mediaZip(tables, fileFor("${base}_media", "zip")) else null
        return files + listOfNotNull(media)
    }

    private fun writeKmz(projectName: String, tables: List<ExportTable>, includeMedia: Boolean, dest: File) {
        fun href(m: MediaRef) = "files/" + m.path
        ZipOutputStream(dest.outputStream().buffered()).use { zip ->
            // doc.kml first: readers take the first .kml entry as the document.
            zip.putNextEntry(ZipEntry("doc.kml"))
            val w = zip.bufferedWriter()
            KmlWriter.write(projectName, tables, w, if (includeMedia) ::href else null)
            w.flush()
            zip.closeEntry()
            if (includeMedia) {
                for (m in tables.flatMap { t -> t.rows.flatMap { it.media } }.distinctBy { it.path }) {
                    zip.putNextEntry(ZipEntry(href(m)))
                    m.file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    /** Zip of the media files the exported rows reference; null when there are none. */
    private fun mediaZip(tables: List<ExportTable>, dest: File): File? {
        val media = tables.flatMap { t -> t.rows.flatMap { it.media } }.distinctBy { it.path }
        if (media.isEmpty()) return null
        ZipOutputStream(dest.outputStream().buffered()).use { zip ->
            for (m in media) {
                zip.putNextEntry(ZipEntry("$MEDIA_DIR/${m.path}"))
                m.file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return dest
    }
}
