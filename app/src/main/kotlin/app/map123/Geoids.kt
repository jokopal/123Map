package app.map123

import app.map123.core.geo.GeoidGrid
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Where orthometric heights come from (K-03). */
enum class GeoidChoice { RECEIVER, EGM96, FILE }

/** Loads the chosen geoid; [grid] is null for the receiver's own, and while loading. */
class Geoids(private val dir: File, prefs: Flow<AppPrefs>, scope: CoroutineScope, private val io: CoroutineDispatcher) {
    private val _grid = MutableStateFlow<GeoidGrid?>(null)
    val grid: StateFlow<GeoidGrid?> = _grid.asStateFlow()
    private val imports = MutableStateFlow(0)
    private val _failed = MutableStateFlow(false)

    /** The chosen geoid could not be loaded; heights come from the receiver. */
    val failed: StateFlow<Boolean> = _failed.asStateFlow()
    private val file get() = File(dir, "custom")

    init {
        scope.launch {
            combine(prefs.map { it.geoid }.distinctUntilChanged(), imports) { choice, _ -> choice }.collect { choice ->
                val loaded = withContext(io) {
                    runCatching {
                        when (choice) {
                            GeoidChoice.RECEIVER -> null
                            GeoidChoice.EGM96 -> GeoidGrid.egm96()
                            GeoidChoice.FILE -> GeoidGrid.read(file)
                        }
                    }
                }
                _failed.value = loaded.isFailure
                val next = loaded.getOrNull()
                val old = _grid.value
                _grid.value = next
                old?.close()
            }
        }
    }

    /** Keeps a local geoid file (.gtx or GeographicLib .pgm) after checking it; returns its name. Blocking. */
    fun import(input: InputStream, name: String): String {
        dir.mkdirs()
        val tmp = File.createTempFile("import", null, dir)
        try {
            input.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            GeoidGrid.read(tmp).close()
            if (!tmp.renameTo(file)) throw IOException("cannot store the geoid")
            imports.value++
            return name
        } finally {
            tmp.delete()
        }
    }
}

/** Orthometric height from [grid] when it covers the position; the receiver's own height otherwise. */
internal fun PositionState.withGeoid(grid: GeoidGrid?): PositionState {
    val la = lat ?: return this
    val lo = lon ?: return this
    val h = ellipsoidHeight ?: return this
    // A grid being swapped may already be closed.
    val n = runCatching { grid?.undulation(la, lo) }.getOrNull() ?: return this
    return copy(altitudeMsl = h - n, geoidSeparation = n, geoidName = grid?.name)
}
