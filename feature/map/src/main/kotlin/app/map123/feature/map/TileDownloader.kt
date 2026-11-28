package app.map123.feature.map

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.net.URI
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resumeWithException

data class DownloadRequest(val source: MapSource, val bounds: Bounds, val minZoom: Int, val maxZoom: Int, val name: String)

data class DownloadProgress(val done: Long, val total: Long, val failed: Long = 0, val bytes: Long = 0) {
    val fraction: Float get() = if (total == 0L) 1f else done.toFloat() / total
}

/** OSM's tile usage policy forbids bulk downloading (spec D-4). */
class DownloadForbiddenException : Exception("bulk download from this source is not allowed")

class TooManyTilesException(val count: Long, val max: Long) : Exception("$count tiles > $max")

/**
 * Downloads an area of a user-added XYZ/WMS/WMTS source into an MBTiles file.
 * Resumable: tiles already in [out] are skipped. Cancel by cancelling the calling coroutine.
 */
class TileDownloader(
    private val client: OkHttpClient,
    private val maxTiles: Long = MAX_TILES,
    private val parallel: Int = 4,
    private val retries: Int = 3,
    private val retryDelayMs: Long = 500,
) {
    /** Tile count for [r]; throws when the source may not be downloaded or the area is too big. */
    fun check(r: DownloadRequest): Long {
        if (!r.source.kind.canDownload || isOsmTileServer(r.source)) throw DownloadForbiddenException()
        val n = TileMath.count(TileMath.ranges(r.bounds, r.minZoom, r.maxZoom))
        if (n > maxTiles) throw TooManyTilesException(n, maxTiles)
        return n
    }

    suspend fun download(r: DownloadRequest, out: File, onProgress: (DownloadProgress) -> Unit = {}): DownloadProgress = withContext(Dispatchers.IO) {
        val total = check(r)
        MbtilesWriter(out).use { writer ->
            writer.setMetadata(
                mapOf(
                    "name" to r.name, "type" to "baselayer", "version" to "1.0", "description" to "123Map: ${r.source.name}",
                    "format" to guessFormat(r.source), "bounds" to r.bounds.toCsv(),
                    "minzoom" to r.minZoom.toString(), "maxzoom" to r.maxZoom.toString(), "attribution" to r.source.attribution,
                ),
            )
            val existing = writer.existingTiles()
            var done = 0L
            var failed = 0L
            var bytes = 0L
            var formatWritten = false
            val todo = Channel<Tile>(parallel * 16)
            val results = Channel<Pair<Tile, ByteArray?>>(parallel * 16)
            coroutineScope {
                launch {
                    for (range in TileMath.ranges(r.bounds, r.minZoom, r.maxZoom)) {
                        for (t in range.tiles()) if (t !in existing) todo.send(t)
                    }
                    todo.close()
                }
                val workers = List(parallel) { launch { for (t in todo) results.send(t to fetch(r.source, t)) } }
                launch { workers.joinAll(); results.close() }

                done = existing.size.toLong().coerceAtMost(total)
                onProgress(DownloadProgress(done, total))
                val batch = ArrayList<Pair<Tile, ByteArray>>(BATCH)
                fun flush() {
                    if (batch.isEmpty()) return
                    writer.put(batch)
                    batch.clear()
                    onProgress(DownloadProgress(done, total, failed, bytes))
                }
                for ((t, data) in results) {
                    done++
                    when {
                        data == null -> failed++
                        data.isEmpty() -> Unit // server has no tile here (404/204): fine, nothing to store
                        else -> {
                            if (!formatWritten) {
                                writer.setMetadata(mapOf("format" to TileFormat.extension(TileFormat.sniff(data))))
                                formatWritten = true
                            }
                            batch += t to data
                            bytes += data.size
                        }
                    }
                    if (batch.size >= BATCH) flush()
                }
                flush()
            }
            DownloadProgress(done, total, failed, bytes).also(onProgress)
        }
    }

    /** Tile bytes; empty array when the server has no tile; null when it kept failing or sent no image. */
    private suspend fun fetch(source: MapSource, t: Tile): ByteArray? {
        val request = Request.Builder().url(LayerStyle.tileUrl(source, t)).build()
        repeat(retries + 1) { attempt ->
            coroutineContext.ensureActive()
            val outcome: Result<ByteArray>? = try {
                client.newCall(request).await().use { resp ->
                    when {
                        resp.code == 404 || resp.code == 204 -> Result.success(ByteArray(0))
                        resp.isSuccessful -> {
                            val body = runInterruptible { resp.body?.bytes() } ?: ByteArray(0)
                            // WMS servers answer errors with 200 + XML: only images count.
                            if (TileFormat.sniff(body).isRaster) Result.success(body) else Result.failure(IOException("not an image"))
                        }
                        resp.code == 429 || resp.code >= 500 -> Result.failure(IOException("HTTP ${resp.code}"))
                        else -> null // 4xx other than 404/429: retrying will not help
                    }
                }
            } catch (e: IOException) {
                coroutineContext.ensureActive() // a cancelled call surfaces as IOException: report cancellation instead
                Result.failure(e)
            }
            if (outcome == null) return null
            outcome.getOrNull()?.let { return it }
            if (attempt < retries) delay(retryDelayMs shl attempt)
        }
        return null
    }

    private fun guessFormat(s: MapSource): String {
        val u = LayerStyle.onlineTemplate(s).lowercase()
        return when {
            ".jpg" in u || ".jpeg" in u || "image/jpeg" in u || "image%2fjpeg" in u -> "jpg"
            ".webp" in u -> "webp"
            else -> "png"
        }
    }

    companion object {
        const val MAX_TILES = 30_000L
        private const val BATCH = 64

        /** Average raster tile, for the size estimate shown before download. */
        const val AVG_TILE_BYTES = 20_000L

        fun isOsmTileServer(s: MapSource): Boolean {
            if (s.kind == SourceKind.OSM) return true
            val host = runCatching { URI(s.url.replace(Regex("\\{[^}]*}"), "x")).host }.getOrNull()?.lowercase() ?: return false
            return host == "tile.openstreetmap.org" || host.endsWith(".tile.openstreetmap.org") || host == "tile.osm.org" || host.endsWith(".tile.osm.org")
        }
    }
}

/** Suspends on an OkHttp call; cancelling the coroutine cancels the call, so Cancel never waits on a slow socket. */
private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) {
                cont.resume(response) { _, _, _ -> response.close() }
            }

            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWithException(e)
            }
        },
    )
    cont.invokeOnCancellation { cancel() }
}
