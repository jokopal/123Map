package app.map123.core.raster

import app.map123.core.model.LatLon

/** CRS maths injected by the app, so this module needs neither PROJ nor core:geo. null = outside the CRS range. */
interface RasterCrs {
    fun knows(epsg: Int): Boolean
    /** [x] is easting or longitude, [y] northing or latitude. */
    fun toWgs84(epsg: Int, x: Double, y: Double): LatLon?
    /** x, y in the same order as [toWgs84]. */
    fun fromWgs84(epsg: Int, lat: Double, lon: Double): DoubleArray?
}

enum class RasterKind { GEOTIFF, GEOPDF }

/**
 * [epsg] is the CRS to use when the file names none (or a wrong one: it wins over the file). [page] counts from 0
 * (PDF page, or full-size image of a multi-page TIFF). [maxZoom] lowers the zoom chosen from the native resolution.
 */
data class RasterOptions(val epsg: Int? = null, val page: Int = 0, val maxZoom: Int? = null)

data class RasterResult(
    val west: Double,
    val south: Double,
    val east: Double,
    val north: Double,
    val minZoom: Int,
    val maxZoom: Int,
    val warnings: List<String>,
)

enum class RasterError {
    UNKNOWN_FORMAT,
    NO_GEOREF,
    /** Georeferenced but the CRS is not named: ask the user and pass [RasterOptions.epsg]. */
    CRS_NEEDED,
    CRS_UNSUPPORTED,
    /** Any pixel encoding this reader does not decode: compression, colour space, sample type. */
    UNSUPPORTED_COMPRESSION,
    TOO_LARGE,
    CORRUPT,
    ENCRYPTED,
    CANCELLED,
}

class RasterException(val error: RasterError, val detail: String = "", cause: Throwable? = null) :
    Exception(if (detail.isEmpty()) error.name else "$error: $detail", cause)

internal fun corrupt(detail: String, cause: Throwable? = null): Nothing = throw RasterException(RasterError.CORRUPT, detail, cause)
internal fun unsupported(detail: String): Nothing = throw RasterException(RasterError.UNSUPPORTED_COMPRESSION, detail)

/** Malformed input that slips past the explicit checks must still be a [RasterException]. */
internal inline fun <T> guarded(what: String, block: () -> T): T = try {
    block()
} catch (e: RasterException) {
    throw e
} catch (e: java.io.IOException) {
    corrupt("$what: ${e.message}", e)
} catch (e: IndexOutOfBoundsException) {
    corrupt("$what: ${e.message}", e)
} catch (e: IllegalArgumentException) {
    corrupt("$what: ${e.message}", e)
} catch (e: ArithmeticException) {
    corrupt("$what: ${e.message}", e)
} catch (e: NegativeArraySizeException) {
    corrupt("$what: ${e.message}", e)
}
