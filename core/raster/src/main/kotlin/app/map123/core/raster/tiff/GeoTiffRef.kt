package app.map123.core.raster.tiff

import app.map123.core.raster.Affine
import app.map123.core.raster.CrsNames
import app.map123.core.raster.GeoRaster
import app.map123.core.raster.Pt
import app.map123.core.raster.RasterCrs
import app.map123.core.raster.RasterError
import app.map123.core.raster.RasterException
import app.map123.core.raster.guarded
import kotlin.math.abs

/** Position of a GeoTIFF: model tags to an affine, GeoKeys to an EPSG code. */
internal object GeoTiffRef {
    private const val PIXEL_SCALE = 33550
    private const val TIEPOINTS = 33922
    private const val TRANSFORMATION = 34264
    private const val KEYS = 34735
    private const val KEY_DOUBLES = 34736
    private const val KEY_ASCII = 34737

    fun locate(tiff: GeoTiff, crs: RasterCrs, chosenEpsg: Int?): GeoRaster = guarded("GeoTIFF tags") {
        val keys = Keys(tiff.ifd)
        val warnings = ArrayList(tiff.warnings)
        val toCrs = transform(tiff.ifd, keys, warnings)
        if (!toCrs.isUsable) throw RasterException(RasterError.NO_GEOREF, "the georeferencing is degenerate")
        GeoRaster(tiff, toCrs, epsg(keys, crs, chosenEpsg, warnings), warnings)
    }

    private fun transform(ifd: Ifd, keys: Keys, warnings: MutableList<String>): Affine {
        val m = ifd[TRANSFORMATION]?.doubles()
        val scale = ifd[PIXEL_SCALE]?.doubles()
        val ties = ifd[TIEPOINTS]?.doubles()
        val t = when {
            m != null && m.size >= 8 -> Affine(m[0], m[4], m[1], m[5], m[3], m[7])
            scale != null && scale.size >= 2 && ties != null && ties.size >= 6 -> {
                // A negative y scale means the same as a positive one (GDAL does this too): rows go south.
                val sx = scale[0]
                val sy = -abs(scale[1])
                Affine(sx, 0.0, 0.0, sy, ties[3] - ties[0] * sx, ties[4] - ties[1] * sy)
            }
            ties != null && ties.size >= 18 -> {
                val n = ties.size / 6
                val px = List(n) { Pt(ties[6 * it], ties[6 * it + 1]) }
                val model = List(n) { Pt(ties[6 * it + 3], ties[6 * it + 4]) }
                val fit = Affine.fit(px, model) ?: throw RasterException(RasterError.NO_GEOREF, "the control points do not define a position")
                val error = fit.inverse().residual(model, px)
                if (error > 1) warnings += "the control points are approximated with an error of up to ${"%.1f".format(java.util.Locale.ROOT, error)} pixels"
                fit
            }
            else -> throw RasterException(RasterError.NO_GEOREF, "no GeoTIFF position tags")
        }
        // PixelIsPoint: the tags place pixel centres; everything here is corner-based.
        return if (keys.int(Keys.RASTER_TYPE) == 2) Affine(1.0, 0.0, 0.0, 1.0, -0.5, -0.5).then(t) else t
    }

    private fun epsg(keys: Keys, crs: RasterCrs, chosen: Int?, warnings: MutableList<String>): Int {
        val (found, name) = keys.epsg(warnings)
        val epsg = chosen ?: found ?: throw RasterException(RasterError.CRS_NEEDED, name ?: "the file names no CRS")
        if (!crs.knows(epsg)) throw RasterException(RasterError.CRS_UNSUPPORTED, "EPSG:$epsg" + if (name != null && chosen == null) " ($name)" else "")
        if (chosen != null && found != null && chosen != found) warnings += "EPSG:$chosen is used instead of EPSG:$found of the file"
        return epsg
    }

    private class Keys(ifd: Ifd) {
        private val ints = HashMap<Int, Int>()
        private val doubles = HashMap<Int, Double>()
        private val strings = HashMap<Int, String>()

        init {
            val dir = ifd[KEYS]?.ints()
            val ds = ifd[KEY_DOUBLES]?.doubles()
            val text = ifd[KEY_ASCII]?.bytes()?.let { String(it, Charsets.ISO_8859_1) }
            if (dir != null && dir.size >= 4) {
                for (i in 1..minOf(dir[3], dir.size / 4 - 1)) {
                    val (id, location, count, value) = dir.copyOfRange(4 * i, 4 * i + 4)
                    when (location) {
                        0 -> ints[id] = value
                        KEY_DOUBLES -> ds?.getOrNull(value)?.let { doubles[id] = it }
                        KEY_ASCII -> if (text != null && value in text.indices) strings[id] = text.substring(value, minOf(text.length, value + count)).trimEnd('|', '\u0000', ' ')
                    }
                }
            }
        }

        fun int(id: Int): Int? = ints[id]

        /** Code and name of the CRS. A user-defined CRS is recognised when it is a WGS84 UTM zone. */
        fun epsg(warnings: MutableList<String>): Pair<Int?, String?> {
            val name = strings[PCS_CITATION] ?: strings[CITATION]
            val geographic = ints[GEOGRAPHIC]
            val projected = ints[PROJECTED]
            if (ints[MODEL_TYPE] == 2 || (projected == null && ints[MODEL_TYPE] == null && geographic != null)) {
                val code = geographic?.takeIf { it in CODES }
                    ?: if (ints[DATUM] == 6326 || ints[ELLIPSOID] == 7030 || (doubles[SEMI_MAJOR] == 6378137.0 && ints[DATUM] == USER)) 4326 else null
                return code to (strings[GEOG_CITATION] ?: name)
            }
            projected?.takeIf { it in CODES }?.let { return it to name }
            val wgs84 = geographic == 4326 || ints[DATUM] == 6326
            if (wgs84) {
                ints[PROJECTION]?.let { if (it in 16001..16060) return it - 16000 + 32600 to name else if (it in 16101..16160) return it - 16100 + 32700 to name }
                utm()?.let { return it to name }
            }
            return name?.let { CrsNames.epsg(it, warnings) } to name
        }

        /** Transverse Mercator parameters of a UTM zone. */
        private fun utm(): Int? {
            if (ints[COORD_TRANS] != 1 || (ints[LINEAR_UNITS] ?: 9001) != 9001) return null
            val lon = doubles[NAT_ORIGIN_LONG] ?: return null
            return CrsNames.utm(lon, doubles[NAT_ORIGIN_LAT] ?: 0.0, doubles[SCALE] ?: return null, doubles[FALSE_EASTING] ?: return null, doubles[FALSE_NORTHING] ?: 0.0)
        }

        companion object {
            const val MODEL_TYPE = 1024
            const val RASTER_TYPE = 1025
            const val CITATION = 1026
            const val GEOGRAPHIC = 2048
            const val GEOG_CITATION = 2049
            const val DATUM = 2050
            const val ELLIPSOID = 2056
            const val SEMI_MAJOR = 2057
            const val PROJECTED = 3072
            const val PCS_CITATION = 3073
            const val PROJECTION = 3074
            const val COORD_TRANS = 3075
            const val LINEAR_UNITS = 3076
            const val NAT_ORIGIN_LONG = 3080
            const val NAT_ORIGIN_LAT = 3081
            const val FALSE_EASTING = 3082
            const val FALSE_NORTHING = 3083
            const val SCALE = 3092
            const val USER = 32767
            val CODES = 1024..32766
        }
    }
}
