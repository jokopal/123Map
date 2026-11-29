package app.map123.feature.map

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

enum class ImportError { NOT_AN_ARCHIVE, VECTOR_TILES, IO }

class ImportException(val reason: ImportError, cause: Throwable? = null) : Exception(reason.name, cause)

enum class DownloadStatus { RUNNING, DONE, CANCELLED, FAILED }

data class DownloadState(val request: DownloadRequest, val file: File, val progress: DownloadProgress, val status: DownloadStatus)

/**
 * Process-wide owner of the map layer configuration and of the one running area download,
 * so a download survives the screen that started it.
 */
class MapLayersRepository(
    private val store: MapLayersStore,
    private val downloader: TileDownloader,
    private val scope: CoroutineScope,
) {
    private val _layers = MutableStateFlow(store.load())
    val layers: StateFlow<MapLayers> = _layers.asStateFlow()
    private val _download = MutableStateFlow<DownloadState?>(null)
    val download: StateFlow<DownloadState?> = _download.asStateFlow()
    private var downloadJob: Job? = null

    /** [persist] = false for live slider drags; the final value is saved on release. */
    fun update(persist: Boolean = true, transform: (MapLayers) -> MapLayers) {
        val next = _layers.updateAndGet(transform)
        if (persist) synchronized(store) { store.save(next) }
    }

    fun selectBasemap(id: String) = update { it.copy(basemapId = id) }

    fun addSource(source: MapSource, asOverlay: Boolean) = update {
        if (asOverlay) it.copy(overlays = it.overlays + OverlayLayer(source)) else it.copy(userSources = it.userSources + source, basemapId = source.id)
    }

    fun setOpacity(id: String, opacity: Float, persist: Boolean) = update(persist) { l ->
        val value = opacity.coerceIn(0f, 1f)
        l.copy(
            overlays = l.overlays.map { if (it.source.id == id) it.copy(opacity = value) else it },
            vectors = l.vectors.map { if (it.id == id) it.copy(opacity = value) else it },
        )
    }

    fun setVisible(id: String, visible: Boolean) = update { l ->
        l.copy(
            overlays = l.overlays.map { if (it.source.id == id) it.copy(visible = visible) else it },
            vectors = l.vectors.map { if (it.id == id) it.copy(visible = visible) else it },
        )
    }

    fun setColor(id: String, color: Int) = update { l -> l.copy(vectors = l.vectors.map { if (it.id == id) it.copy(color = color) else it }) }

    /** [delta] +1 = one step up (drawn above), -1 = down. Raster and vector overlays each have their own order. */
    fun moveOverlay(id: String, delta: Int) = update { l ->
        l.copy(
            overlays = l.overlays.moved(l.overlays.indexOfFirst { it.source.id == id }, delta),
            vectors = l.vectors.moved(l.vectors.indexOfFirst { it.id == id }, delta),
        )
    }

    private fun <T> List<T>.moved(i: Int, delta: Int): List<T> =
        if (i < 0 || i + delta !in indices) this else toMutableList().apply { add(i + delta, removeAt(i)) }

    /** Writes the GeoJSON files and adds them on top, all or none. Blocking: call off the main thread. */
    fun addVectors(vectors: List<NewVector>): List<VectorOverlay> {
        val written = ArrayList<VectorOverlay>()
        var current: File? = null
        try {
            for (v in vectors) {
                val file = store.newArchiveFile("geojson").also { current = it }
                v.write(file)
                written += VectorOverlay(UUID.randomUUID().toString(), v.name, file.absolutePath, v.color, bounds = v.bounds, fields = v.fields)
            }
            update { it.copy(vectors = it.vectors + written) }
        } catch (e: Throwable) {
            current?.delete()
            written.forEach { store.deleteFile(it.path) }
            throw e
        }
        return written
    }

    fun removeOverlay(id: String) {
        _layers.value.vectors.firstOrNull { it.id == id }?.let { gone ->
            update { l -> l.copy(vectors = l.vectors.filterNot { it.id == id }) }
            return store.deleteFile(gone.path)
        }
        val gone = _layers.value.overlays.firstOrNull { it.source.id == id }?.source ?: return
        update { l -> l.copy(overlays = l.overlays.filterNot { it.source.id == id }) }
        store.deleteArchive(gone)
    }

    fun removeSource(id: String) {
        val gone = _layers.value.userSources.firstOrNull { it.id == id } ?: return
        update { l -> l.copy(userSources = l.userSources.filterNot { it.id == id }, basemapId = if (l.basemapId == id) MapLayers.OSM_ID else l.basemapId) }
        store.deleteArchive(gone)
    }

    /** Copies an MBTiles/PMTiles file into the store and adds it; raster tiles only (vector needs a style, later). */
    fun importArchive(input: InputStream, displayName: String, asOverlay: Boolean): MapSource {
        val tmp = store.newArchiveFile("part")
        try {
            input.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
            val (kind, info) = try {
                TileArchives.inspect(tmp)
            } catch (e: UnsupportedArchiveException) {
                throw ImportException(ImportError.NOT_AN_ARCHIVE, e)
            } catch (e: Exception) {
                throw ImportException(ImportError.NOT_AN_ARCHIVE, e)
            }
            if (info.format == TileFormat.PBF) throw ImportException(ImportError.VECTOR_TILES)
            val file = store.newArchiveFile(if (kind == SourceKind.PMTILES) "pmtiles" else "mbtiles")
            if (!tmp.renameTo(file)) throw ImportException(ImportError.IO)
            val source = MapSource(
                id = UUID.randomUUID().toString(),
                name = info.name?.takeIf { it.isNotBlank() } ?: displayName.substringBeforeLast('.'),
                kind = kind,
                url = file.absolutePath,
                attribution = info.attribution.orEmpty(),
                minZoom = info.minZoom,
                maxZoom = info.maxZoom,
                bounds = info.bounds,
            )
            addSource(source, asOverlay)
            return source
        } catch (e: IOException) {
            throw ImportException(ImportError.IO, e)
        } finally {
            tmp.delete()
        }
    }

    /** Starts (or, with the same request after a cancel, resumes) an area download. */
    fun startDownload(request: DownloadRequest) {
        if (_download.value?.status == DownloadStatus.RUNNING) return
        val previous = _download.value
        val file = if (previous != null && previous.request == request && previous.status != DownloadStatus.DONE) previous.file else store.newArchiveFile("mbtiles")
        val total = downloader.check(request)
        _download.value = DownloadState(request, file, DownloadProgress(0, total), DownloadStatus.RUNNING)
        downloadJob = scope.launch {
            try {
                val result = downloader.download(request, file) { p -> _download.update { it?.copy(progress = p) } }
                addSource(
                    MapSource(
                        UUID.randomUUID().toString(), request.name, SourceKind.MBTILES, file.absolutePath, request.source.attribution,
                        request.minZoom, request.maxZoom, bounds = request.bounds,
                    ),
                    asOverlay = false,
                )
                _download.update { it?.copy(progress = result, status = DownloadStatus.DONE) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _download.update { it?.copy(status = DownloadStatus.FAILED) }
            }
        }.also { job ->
            // Also covers a cancel that lands before the coroutine body starts (the try above never runs then).
            job.invokeOnCompletion { cause ->
                if (cause is CancellationException) {
                    _download.update { if (it?.status == DownloadStatus.RUNNING) it.copy(status = DownloadStatus.CANCELLED) else it }
                }
            }
        }
    }

    companion object {
        /** The app instance: config in [dir], downloads over the shared 123Map HTTP client. */
        fun create(dir: File, scope: CoroutineScope) =
            MapLayersRepository(MapLayersStore(dir), TileDownloader(MapLibreSetup.httpClient), scope)
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    /** Hides the finished/cancelled card; a cancelled partial file is deleted then. */
    fun dismissDownload() {
        val d = _download.value ?: return
        if (d.status == DownloadStatus.RUNNING) return
        if (d.status != DownloadStatus.DONE) store.deleteArchive(MapSource("", "", SourceKind.MBTILES, d.file.path))
        _download.value = null
    }
}

private fun <T> MutableStateFlow<T>.updateAndGet(f: (T) -> T): T {
    while (true) {
        val prev = value
        val next = f(prev)
        if (compareAndSet(prev, next)) return next
    }
}
