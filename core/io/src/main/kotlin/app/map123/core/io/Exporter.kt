package app.map123.core.io

import app.map123.core.geo.Crs
import app.map123.core.storage.MEDIA_DIR
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.WGS84_SRS_ID
import java.io.File
import java.time.ZoneId
import java.io.IOException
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
    /** One .dxf (R12) for CAD, in a projected CRS: layers, points, polylines and the feature names as text. */
    DXF,
    /** One .pdf survey report (E-05): per layer a table of coordinates, height, fix, accuracy and attributes. */
    PDF,
}

/**
 * [layerUuids] null exports every live layer. With [includeMedia], formats that cannot embed media get a
 * `<project>_media.zip` next to them (media/ paths as stored in the attributes); KMZ embeds them instead.
 *
 * [epsg] is the target CRS of SHAPEFILE, GEOPACKAGE, CSV and DXF, which needs a projected one; the other formats are
 * WGS84 by definition. CSV keeps its
 * lat/lon columns and gets x/y columns next to them. [from] and [to] (epoch milliseconds, inclusive) choose the
 * features and tracks whose first vertex lies in that range, whole; without vertices the creation time counts.
 * With [includePhotos] the photo points become a point table "Foto" (a unique name next to the layers), chosen by the
 * time of their position like everything else.
 */
data class ExportOptions(
    val layerUuids: Set<String>? = null,
    val includeTracks: Boolean = true,
    val includeMedia: Boolean = false,
    val epsg: Int = WGS84_SRS_ID,
    val from: Long? = null,
    val to: Long? = null,
    val includePhotos: Boolean = true,
)

enum class ExportError {
    /** The chosen CRS is not one [Crs] knows. */
    CRS_UNSUPPORTED,

    /** [ExportException.count] features or tracks have vertices outside the range of the chosen CRS. Nothing was written. */
    OUTSIDE_CRS,

    /** The format needs a projected CRS (DXF) and the chosen one is in degrees. */
    CRS_NOT_PROJECTED,
}

class ExportException(val error: ExportError, val detail: String, val count: Int = 0) : IOException("$error $detail $count")

/**
 * Export of one project (E-01, E-03). Soft-deleted layers, features, vertices, fields and values are never exported.
 * Pure Kotlin, no GDAL. Run off the main thread.
 */
object Exporter {
    private val PROJECTED_FORMATS = setOf(ExportFormat.SHAPEFILE, ExportFormat.GEOPACKAGE, ExportFormat.CSV, ExportFormat.DXF, ExportFormat.PDF)

    /**
     * Writes the export into [outDir] (created if needed, same-named files replaced) and returns the files to share.
     * Throws [ExportException] when the target CRS cannot be used.
     */
    fun export(db: ProjectDb, format: ExportFormat, options: ExportOptions, outDir: File): List<File> {
        val epsg = if (format in PROJECTED_FORMATS) options.epsg else WGS84_SRS_ID
        val crs = Crs.byEpsg(epsg) ?: throw ExportException(ExportError.CRS_UNSUPPORTED, "EPSG:$epsg")
        if (format == ExportFormat.DXF && crs.geographic) throw ExportException(ExportError.CRS_NOT_PROJECTED, "EPSG:$epsg")
        val tables by lazy { loadTables(db, options, epsg) }
        if (epsg != WGS84_SRS_ID) {
            val outside = tables.sumOf { t -> t.rows.count { r -> r.vertices.any { Crs.fromWgs84(epsg, it.lat, it.lon) == null } } }
            if (outside > 0) throw ExportException(ExportError.OUTSIDE_CRS, "EPSG:$epsg", outside)
        }
        outDir.mkdirs()
        val base = safeFileName(db.project.name, "project")
        val usedNames = mutableSetOf<String>()
        fun fileFor(name: String, ext: String) = File(outDir, uniqueIn(safeFileName(name, "layer"), usedNames) + ".$ext")

        if (format == ExportFormat.GEOPACKAGE) {
            val out = fileFor(base, "gpkg")
            db.writeCleanCopy(out, options.layerUuids, options.includeTracks, options.from, options.to, epsg, options.includePhotos)
            val media = if (options.includeMedia) mediaZip(tables, fileFor("${base}_media", "zip")) else null
            return listOfNotNull(out, media)
        }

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
            ExportFormat.DXF -> listOf(fileFor(base, "dxf").also { f -> f.writer(Charsets.ISO_8859_1).buffered().use { DxfWriter.write(tables, it) } })
            ExportFormat.PDF -> listOf(
                fileFor(base, "pdf").also { f ->
                    f.outputStream().buffered().use { PdfReportWriter.write(db.project.name, tables, epsg, System.currentTimeMillis(), ZoneId.systemDefault(), it) }
                },
            )
            ExportFormat.GEOPACKAGE -> error("handled above")
        }
        val media = if (options.includeMedia && format != ExportFormat.KMZ) mediaZip(tables, fileFor("${base}_media", "zip")) else null
        val note = if (epsg != WGS84_SRS_ID && format != ExportFormat.PDF) fileFor("${base}_crs", "txt").also { it.writeText(crsNote(epsg)) } else null
        return files + listOfNotNull(note, media)
    }

    /** What was done to the coordinates (K-05); a GeoPackage carries it inside. */
    private fun crsNote(epsg: Int): String {
        val crs = Crs.byEpsg(epsg)!!
        val datum = if (crs.datumAssumed) "\nThe datum was taken as WGS 84: no datum or epoch transformation was applied.\n" else "\n"
        return "EPSG:$epsg ${crs.name}\nConverted from WGS 84 (EPSG:4326) as stored by 123Map.$datum\n${Crs.wkt(epsg)}\n"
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
