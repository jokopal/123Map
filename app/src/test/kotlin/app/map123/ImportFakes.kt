package app.map123

import android.net.Uri
import app.map123.core.io.imports.ImportOptions
import app.map123.core.io.imports.ImportResult
import app.map123.core.io.imports.ImportWarning
import app.map123.core.io.imports.ImportFormat
import app.map123.core.io.imports.ImportedFeature
import app.map123.core.io.imports.ImportedField
import app.map123.core.io.imports.ImportedGeometry
import app.map123.core.io.imports.ImportedLayer
import app.map123.core.io.imports.ImportedPoint
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import app.map123.core.storage.ProjectDb
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

internal class FakeEngine(var reader: (File, String, ImportOptions) -> ImportResult) : ImportEngine {
    val reads = mutableListOf<Triple<String, String, ImportOptions>>()
    var importer: (ProjectDb, ImportResult, Set<Int>) -> List<ImportWarning> = { db, r, set ->
        set.forEach { db.addLayer(r.layers[it].name, r.layers[it].geometryType, 1) }
        emptyList()
    }
    var writer: (ImportedLayer, File) -> Unit = { layer, out -> out.writeText(layer.name) }

    override val crsChoices = listOf(
        CrsChoice(4326, "WGS 84"), CrsChoice(32748, "WGS 84 / UTM zone 48S"), CrsChoice(23834, "DGN95 / Indonesia TM-3 zone 49.1"),
    )

    /** Zone 48S around Bandung is all the tests need. */
    override fun toWgs84(epsg: Int, x: Double, y: Double): ImportedPoint? =
        if (epsg == 32748) ImportedPoint(-6.9 + (y - 9_237_000) / 110_574.0, 107.6 + (x - 787_000) / 110_000.0) else null

    override fun read(file: File, displayName: String, options: ImportOptions): ImportResult {
        reads += Triple(file.readText(), displayName, options)
        return reader(file, displayName, options)
    }

    /** Converts a "raster": a file whose text starts with RASTER. */
    var converter: (epsg: Int?, dest: File, progress: (Float) -> Unit, cancelled: () -> Boolean) -> List<String> = { _, _, _, _ -> emptyList() }

    override fun isGeoRaster(file: File) = file.readText().startsWith("RASTER")

    override fun convertRaster(file: File, name: String, dest: File, epsg: Int?, progress: (Float) -> Unit, cancelled: () -> Boolean) =
        converter(epsg, dest, progress, cancelled)

    override fun writeOverlay(layer: ImportedLayer, out: File) = writer(layer, out)

    override fun importInto(db: ProjectDb, result: ImportResult, layers: Set<Int>, defaultColor: Int, source: File?) = importer(db, result, layers)
}

internal class FakeDocuments : DocumentSource {
    class Doc(val name: String, val bytes: ByteArray, val mime: String? = null, val size: Long? = null)

    val docs = HashMap<Uri, Doc>()
    var stream: ((Uri) -> InputStream)? = null

    fun add(name: String, text: String, mime: String? = null, size: Long? = null) = add(name, text.toByteArray(), mime, size)

    fun add(name: String, bytes: ByteArray, mime: String? = null, size: Long? = null): Uri =
        Uri.parse("content://test/${docs.size}").also { docs[it] = Doc(name, bytes, mime, size) }

    override fun info(uri: Uri): DocumentInfo = docs[uri]?.let { DocumentInfo(it.name, it.size, it.mime) } ?: throw SecurityException("no grant")

    override fun open(uri: Uri): InputStream = stream?.invoke(uri) ?: docs[uri]?.bytes?.inputStream() ?: throw FileNotFoundException("$uri")
}

internal fun point(lat: Double, lon: Double, name: String = "P") = ImportedFeature(name, "", ImportedGeometry.Points(listOf(ImportedPoint(lat, lon))))

internal fun line(vararg at: Pair<Double, Double>) =
    ImportedFeature("L", "", ImportedGeometry.Lines(listOf(at.map { ImportedPoint(it.first, it.second) })))

internal val patok = ImportedLayer(
    "Patok", GeometryType.POINT, listOf(ImportedField("nib", AttributeType.TEXT)), listOf(point(-6.9, 107.6), point(-6.8, 107.7)), 0x00E53935,
)
internal val jalan = ImportedLayer("Jalan", GeometryType.LINE, emptyList(), listOf(line(-7.0 to 107.5, -6.95 to 107.65)))

internal fun result(vararg layers: ImportedLayer, warnings: List<ImportWarning> = emptyList()) =
    ImportResult(ImportFormat.KML, layers.toList(), "EPSG:4326", warnings)
