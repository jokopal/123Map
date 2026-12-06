package app.map123

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import app.map123.core.io.imports.CsvColumns
import app.map123.core.io.imports.ImportError
import app.map123.core.io.imports.ImportException
import app.map123.core.io.imports.ImportOptions
import app.map123.core.io.imports.ImportResult
import app.map123.core.io.imports.ImportWarning
import app.map123.core.io.imports.ImportedGeometry
import app.map123.core.io.imports.ImportedLayer
import app.map123.core.io.imports.ImportedPoint
import app.map123.core.storage.ProjectDb
import app.map123.feature.collect.CollectMessage
import app.map123.feature.collect.ImportOutcome
import app.map123.feature.map.Bounds
import app.map123.feature.map.MapLayersRepository
import app.map123.feature.map.NewVector
import app.map123.feature.map.SourceKind
import app.map123.feature.map.TileArchives
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import app.map123.core.raster.RasterError as GeoRasterError
import app.map123.core.raster.RasterException as GeoRasterException
import app.map123.feature.map.ImportError as RasterError
import app.map123.feature.map.ImportException as RasterException

sealed interface ImportProblem {
    data class Read(val error: ImportError) : ImportProblem

    data class GeoRaster(val error: GeoRasterError) : ImportProblem

    enum class Host : ImportProblem { UNREADABLE, SEVERAL_FILES, NOT_ARCHIVE, VECTOR_TILES, NO_SPACE, SAVE_FAILED }
}

enum class ImportTarget { OVERLAY, PROJECT, RASTER }

sealed interface ImportState {
    data object Idle : ImportState

    data class Copying(val name: String, val done: Long, val total: Long?) : ImportState

    data class Reading(val name: String) : ImportState

    /** GeoTIFF or GeoPDF to tiles; can take minutes. */
    data class Converting(val name: String, val fraction: Float) : ImportState

    /** [x], [y]: a coordinate of the file, for the location preview (I-07). */
    data class NeedCrs(val name: String, val x: Double?, val y: Double?) : ImportState

    data class NeedColumns(val name: String, val columns: List<String>) : ImportState

    data class Review(val name: String, val result: ImportResult, val refused: CollectMessage? = null) : ImportState

    /** MBTiles/PMTiles: basemap or overlay? */
    data class Raster(val name: String) : ImportState

    data class Saving(val name: String) : ImportState

    data class Done(
        val name: String, val target: ImportTarget, val bounds: Bounds?, val warnings: List<ImportWarning> = emptyList(),
        val notes: List<String> = emptyList(),
    ) : ImportState

    data class Failed(val name: String, val problem: ImportProblem, val detail: String = "", val canGoBack: Boolean = false) : ImportState
}

/** Puts one write into the open project; CollectController.importLayers. */
internal typealias ProjectWrite = suspend (write: (ProjectDb) -> List<ImportWarning>) -> ImportOutcome<List<ImportWarning>>

/**
 * The one import in progress, from the chosen document to the added layers. Lives with the process, so it survives
 * rotation. File work runs on [dispatcher], one step at a time (the dispatcher needs more than one thread: cancelling
 * closes a stalled source from a second one).
 */
internal class ImportController(
    private val engine: ImportEngine,
    private val documents: DocumentSource,
    private val maps: () -> MapLayersRepository,
    private val project: ProjectWrite,
    private val cacheDir: File,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val limit: (name: String) -> Long = ::maxBytesFor,
    private val freeBytes: () -> Long = { cacheDir.usableSpace },
) {
    private val _state = MutableStateFlow<ImportState>(ImportState.Idle)
    val state: StateFlow<ImportState> = _state.asStateFlow()

    private val _busy = Channel<Unit>(Channel.CONFLATED)

    /** A second import was asked for while one is in progress. */
    val busy: Flow<Unit> = _busy.receiveAsFlow()

    val crsChoices get() = engine.crsChoices

    /** Where [x], [y] of the file would be in that CRS; null = not possible there. */
    fun preview(epsg: Int, x: Double, y: Double): ImportedPoint? = runCatching { engine.toWgs84(epsg, x, y) }.getOrNull()

    private inner class Session {
        val dir = File(cacheDir, UUID.randomUUID().toString())
        val file = File(dir, "document")
        @Volatile var name = ""
        @Volatile var options = ImportOptions()
        @Volatile var raster: (() -> InputStream)? = null
        @Volatile var notes: List<String> = emptyList()
        @Volatile var input: Closeable? = null

        /** Where "back" leads after a failure. */
        @Volatile var previous: ImportState? = null
        @Volatile var job: Job? = null
    }

    private val lock = Any()

    /** File work of one import ends before the next one starts, also when it was cancelled. */
    private val mutex = Mutex()
    private var session: Session? = null

    fun start(uris: List<Uri>) {
        val s = Session()
        synchronized(lock) {
            when (_state.value) {
                is ImportState.Idle, is ImportState.Done, is ImportState.Failed -> end()
                else -> {
                    _busy.trySend(Unit)
                    return
                }
            }
            session = s
            _state.value = ImportState.Copying("", 0, null)
        }
        step(s) {
            cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            s.dir.mkdirs()
            fetch(s, uris) ?: read(s)
        }
    }

    fun chooseCrs(epsg: Int) = again<ImportState.NeedCrs> { it.copy(epsg = epsg) }

    fun chooseColumns(columns: CsvColumns) = again<ImportState.NeedColumns> { it.copy(csvColumns = columns) }

    private inline fun <reified S : ImportState> again(change: (ImportOptions) -> ImportOptions) {
        val s = take<S> { session, _ ->
            session.options = change(session.options)
            ImportState.Reading(session.name)
        } ?: return
        step(s) { read(s) }
    }

    fun addOverlay(selected: Set<Int>) {
        var result: ImportResult? = null
        val s = take<ImportState.Review> { session, review ->
            result = review.result
            ImportState.Saving(session.name)
        } ?: return
        step(s) {
            val layers = result!!.chosen(selected)
            maps().addVectors(
                layers.map { (i, l) ->
                    NewVector(l.name.ifBlank { s.name.substringBeforeLast('.') }, opaque(l.color ?: LAYER_COLORS[i % LAYER_COLORS.size]), boundsOf(l.features()), l.fields.map { it.name }) { out ->
                        engine.writeOverlay(l, out)
                    }
                },
            )
            ImportState.Done(s.name, ImportTarget.OVERLAY, boundsOf(layers.asSequence().flatMap { it.value.features() }))
        }
    }

    fun addToProject(selected: Set<Int>) {
        var review: ImportState.Review? = null
        val s = take<ImportState.Review> { session, r ->
            review = r
            ImportState.Saving(session.name)
        } ?: return
        step(s) {
            val result = review!!.result
            when (val outcome = project { db -> engine.importInto(db, result, selected, LAYER_COLORS[0], s.file.takeIf { it.isFile }) }) {
                is ImportOutcome.Done ->
                    ImportState.Done(s.name, ImportTarget.PROJECT, boundsOf(result.chosen(selected).asSequence().flatMap { it.value.features() }), outcome.value)
                is ImportOutcome.Refused -> review!!.copy(refused = outcome.message)
                ImportOutcome.NoProject -> review!!.copy(refused = null)
            }
        }
    }

    fun addRaster(asOverlay: Boolean) {
        val s = take<ImportState.Raster> { session, _ -> ImportState.Saving(session.name) } ?: return
        step(s) {
            val open = s.raster ?: throw RasterException(RasterError.IO)
            val added = maps().importArchive(open(), s.name, asOverlay)
            ImportState.Done(added.name, ImportTarget.RASTER, added.bounds, notes = s.notes)
        }
    }

    /** From a failure back to the question or choice before it. */
    fun back() = synchronized(lock) {
        val previous = session?.previous
        if (_state.value !is ImportState.Failed) return
        if (previous != null) _state.value = previous else end()
    }

    /** Closes a dialog or cancels what is running. Saving cannot be cancelled. */
    fun dismiss() = synchronized(lock) { if (_state.value !is ImportState.Saving) end() }

    private fun end() {
        val s = session
        session = null
        _state.value = ImportState.Idle
        if (s == null) return
        s.job?.cancel()
        scope.launch(dispatcher) {
            runCatching { s.input?.close() } // unblocks a source that stalled
            mutex.withLock { s.dir.deleteRecursively() }
        }
    }

    /** Leaves state [S] for the one [next] gives; null when the import is no longer there. */
    private inline fun <reified S : ImportState> take(next: (Session, S) -> ImportState): Session? = synchronized(lock) {
        val s = session ?: return null
        val now = _state.value as? S ?: return null
        s.previous = if (now is ImportState.Review) now.copy(refused = null) else now
        _state.value = next(s, now)
        s
    }

    private fun publish(s: Session, next: ImportState) = synchronized(lock) { if (session === s) _state.value = next }

    private fun step(s: Session, block: suspend () -> ImportState) {
        s.job = scope.launch(dispatcher) {
            val next = mutex.withLock {
                try {
                    ensureActive()
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    ensureActive()
                    failed(s, e)
                }.also { if (it is ImportState.Done || it is ImportState.Failed && !it.canGoBack) s.dir.deleteRecursively() }
            }
            publish(s, next)
        }
    }

    private fun failed(s: Session, e: Throwable): ImportState {
        Log.w(TAG, "import failed", e)
        val saving = _state.value is ImportState.Saving
        val problem = when {
            e is ImportException -> ImportProblem.Read(e.error)
            e is GeoRasterException -> ImportProblem.GeoRaster(e.error)
            e is RasterException -> when (e.reason) {
                RasterError.NOT_AN_ARCHIVE -> ImportProblem.Host.NOT_ARCHIVE
                RasterError.VECTOR_TILES -> ImportProblem.Host.VECTOR_TILES
                RasterError.IO -> ImportProblem.Host.UNREADABLE
            }
            saving -> ImportProblem.Host.SAVE_FAILED
            e is OutOfMemoryError -> ImportProblem.Read(ImportError.TOO_LARGE)
            e is NoSpaceException -> ImportProblem.Host.NO_SPACE
            e is UnreadableException -> ImportProblem.Host.UNREADABLE
            else -> ImportProblem.Read(ImportError.CORRUPT)
        }
        // The other details are technical (exception texts, entry names).
        val detail = (e as? ImportException)?.takeIf { it.error in SHOWN_DETAILS }?.detail
            ?: (e as? GeoRasterException)?.takeIf { it.error in SHOWN_RASTER_DETAILS }?.detail.orEmpty()
        return ImportState.Failed(s.name, problem, detail, canGoBack = s.previous != null)
    }

    // ---- fetching ----

    private class UnreadableException(cause: Throwable?) : Exception(cause)

    private class NoSpaceException : Exception()

    /** How much may be copied: the limit of the format, and some storage must stay free. */
    private class Budget(val limit: Long, val space: Long) {
        fun check(bytes: Long) {
            if (bytes > limit) throw ImportException(ImportError.TOO_LARGE)
            if (bytes > space) throw NoSpaceException()
        }
    }

    private fun budget(name: String) = Budget(limit(name), freeBytes() - RESERVE_BYTES)

    /** Anything another app's provider throws. */
    private inline fun <T> fromProvider(block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: ImportException) {
        throw e
    } catch (e: NoSpaceException) {
        throw e
    } catch (e: Exception) {
        throw UnreadableException(e)
    }

    /** Copies the document(s) to the private cache; a state when that already settles it. */
    private suspend fun fetch(s: Session, uris: List<Uri>): ImportState? {
        // file: URIs could point into our own storage; every legitimate sender uses content:.
        if (uris.isEmpty() || uris.any { it.scheme != ContentResolver.SCHEME_CONTENT }) throw UnreadableException(null)
        if (uris.size > MAX_PARTS) return severalFiles(s)
        val infos = fromProvider { uris.map { documents.info(it) } }
        val names = infos.map(::safeName)
        s.name = names[0]
        val sizes = infos.map { it.size ?: 0 }
        val total = sizes.sum().takeIf { t -> t > 0 && infos.all { it.size != null } }
        if (uris.size > 1) {
            val base = shapefileBase(names) ?: return severalFiles(s)
            s.name = "$base.zip"
            val budget = budget(s.name).apply { check(sizes.sum()) }
            var done = 0L
            fromProvider {
                ZipOutputStream(s.file.outputStream().buffered()).use { zip ->
                    uris.forEachIndexed { i, uri ->
                        zip.putNextEntry(ZipEntry("$base.${extensionOf(names[i])}"))
                        done = open(s, uri).use { copy(s, it, zip, done, total, budget) }
                        zip.closeEntry()
                    }
                }
            }
            return null
        }
        publish(s, ImportState.Copying(s.name, 0, total))
        val head = ByteArray(HEADER)
        // A tile archive named as one skips the limits below, so its size is not judged yet.
        val budget = budget(s.name)
        if (extensionOf(s.name) !in TILE_EXTENSIONS) budget.check(total ?: 0)
        fromProvider {
            open(s, uris[0]).use { input ->
                var n = 0
                while (n < HEADER) {
                    val r = input.read(head, n, HEADER - n)
                    if (r < 0) break
                    n += r
                    currentCoroutineContext().ensureActive()
                }
                // Tile archives are routinely larger than any vector limit: straight from the source to the store.
                if (isPmtiles(head) || isSqlite(head) && extensionOf(s.name) == "mbtiles") {
                    s.raster = { documents.open(uris[0]) }
                    return ImportState.Raster(s.name)
                }
                budget.check(total ?: 0)
                s.file.outputStream().use { out ->
                    out.write(head, 0, n)
                    copy(s, input, out, n.toLong(), total, budget)
                }
            }
        }
        if (isSqlite(head)) {
            val raster = runCatching { TileArchives.inspect(s.file).first == SourceKind.MBTILES }.getOrDefault(false)
            if (raster) {
                s.raster = { s.file.inputStream() }
                return ImportState.Raster(s.name)
            }
            // Android deletes a database it finds corrupt.
            if (!s.file.exists()) throw ImportException(ImportError.CORRUPT)
        }
        return null
    }

    private fun severalFiles(s: Session) = ImportState.Failed(s.name, ImportProblem.Host.SEVERAL_FILES)

    private fun open(s: Session, uri: Uri): InputStream = documents.open(uri).also { s.input = it }

    private suspend fun copy(s: Session, input: InputStream, out: OutputStream, already: Long, total: Long?, budget: Budget): Long {
        val buffer = ByteArray(BUFFER)
        var done = already
        var report = done
        while (true) {
            budget.check(done)
            if (done >= report) {
                publish(s, ImportState.Copying(s.name, done, total))
                report = done + PROGRESS_STEP
            }
            val n = input.read(buffer)
            currentCoroutineContext().ensureActive()
            if (n < 0) return done
            done += n
            out.write(buffer, 0, n)
        }
    }

    // ---- reading ----

    private fun convert(s: Session): ImportState {
        val tiles = File(s.dir, "tiles.mbtiles")
        publish(s, ImportState.Converting(s.name, 0f))
        var shown = 0f
        s.notes = try {
            engine.convertRaster(
                s.file, s.name.substringBeforeLast('.'), tiles, s.options.epsg,
                progress = {
                    if (it >= shown + 0.01f) {
                        shown = it
                        publish(s, ImportState.Converting(s.name, it))
                    }
                },
                cancelled = { s.job?.isCancelled == true },
            )
        } catch (e: GeoRasterException) {
            if (e.error == GeoRasterError.CRS_NEEDED) return ImportState.NeedCrs(s.name, null, null)
            throw e
        } catch (e: IOException) {
            throw NoSpaceException() // the only file work left is writing the tiles
        }
        s.raster = { tiles.inputStream() }
        return ImportState.Raster(s.name)
    }

    private fun read(s: Session): ImportState {
        publish(s, ImportState.Reading(s.name))
        if (engine.isGeoRaster(s.file)) return convert(s)
        val result = try {
            engine.read(s.file, s.name, s.options)
        } catch (e: ImportException) {
            return when (e.error) {
                ImportError.CRS_NEEDED -> ImportState.NeedCrs(s.name, e.sampleX, e.sampleY)
                ImportError.CSV_COLUMNS_NEEDED -> ImportState.NeedColumns(s.name, e.detail.trimEnd('\n').split('\n').map { it.trim() })
                else -> throw e
            }
        }
        if (result.layers.isEmpty()) throw ImportException(ImportError.EMPTY)
        return ImportState.Review(s.name, result)
    }

    companion object {
        private const val TAG = "Import"
        private const val MAX_BYTES = 200L * 1024 * 1024

        /** A .swmz is mostly photos; only the database inside is unpacked. */
        private const val MAX_SWMZ_BYTES = 2_000_000_000L

        /** Storage left for the system and for recording while a copy is in the cache. */
        const val RESERVE_BYTES = 100L * 1024 * 1024

        private const val MAX_RASTER_BYTES = 2_000_000_000L
        private val RASTER_EXTENSIONS = setOf("tif", "tiff", "pdf")

        fun maxBytesFor(name: String) = when (extensionOf(name)) {
            "swmz" -> MAX_SWMZ_BYTES
            in RASTER_EXTENSIONS -> MAX_RASTER_BYTES
            else -> MAX_BYTES
        }

        private val TILE_EXTENSIONS = setOf("mbtiles", "pmtiles")
        private val SHOWN_DETAILS = setOf(ImportError.CRS_UNSUPPORTED, ImportError.VERSION_UNSUPPORTED)
        private val SHOWN_RASTER_DETAILS = setOf(GeoRasterError.CRS_UNSUPPORTED, GeoRasterError.UNSUPPORTED_COMPRESSION, GeoRasterError.TOO_LARGE)
        private const val MAX_PARTS = 12
        private const val HEADER = 16
        private const val BUFFER = 64 * 1024
        private const val PROGRESS_STEP = 512L * 1024
        private val SHAPE_PARTS = setOf("shp", "shx", "dbf", "prj", "cpg", "qpj", "sbn", "sbx", "qix", "fbn", "fbx", "xml")

        private fun isPmtiles(head: ByteArray) = String(head, 0, 7, Charsets.US_ASCII) == "PMTiles"
        private fun isSqlite(head: ByteArray) = String(head, 0, 15, Charsets.US_ASCII) == "SQLite format 3"

        private fun opaque(color: Int) = color or 0xFF000000.toInt()

        /** The common base name when the files are the parts of exactly one shapefile. */
        private fun shapefileBase(names: List<String>): String? {
            val lower = names.map { it.lowercase(Locale.ROOT) }
            val base = names[lower.indexOfFirst { it.endsWith(".shp") }.takeIf { it >= 0 } ?: return null].dropLast(4)
            val parts = lower.map { it.substringBeforeLast('.').removeSuffix(".shp") to extensionOf(it) }
            val ok = parts.distinct().size == parts.size && parts.all { it.first == base.lowercase(Locale.ROOT) && it.second in SHAPE_PARTS }
            return if (ok) base else null
        }

        private fun ImportResult.chosen(selected: Set<Int>) = layers.withIndex().filter { it.index in selected }

        private fun ImportedLayer.features() = features.asSequence().flatMap { f ->
            when (val g = f.geometry) {
                null -> emptySequence()
                is ImportedGeometry.Points -> g.points.asSequence()
                is ImportedGeometry.Lines -> g.lines.asSequence().flatten()
                is ImportedGeometry.Polygons -> g.polygons.asSequence().flatMap { it.firstOrNull().orEmpty() }
            }
        }

        private fun boundsOf(points: Sequence<ImportedPoint>): Bounds? {
            var w = Double.MAX_VALUE
            var s = Double.MAX_VALUE
            var e = -Double.MAX_VALUE
            var n = -Double.MAX_VALUE
            for (p in points) {
                if (!p.lat.isFinite() || !p.lon.isFinite()) continue
                w = minOf(w, p.lon); e = maxOf(e, p.lon); s = minOf(s, p.lat); n = maxOf(n, p.lat)
            }
            return if (w > e) null else Bounds(w, s, e, n)
        }
    }
}
