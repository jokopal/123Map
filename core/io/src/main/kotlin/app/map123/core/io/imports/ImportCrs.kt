package app.map123.core.io.imports

import app.map123.core.geo.Crs

/** The CRSs an import can convert, for the "choose CRS" dialog (I-07); the conversion itself is [Crs]. */
object ImportCrs {
    data class Choice(val epsg: Int, val name: String)

    /** WGS84 first, then what Indonesian data uses: UTM 46–54, TM-3, SRGI2013, DGN95, web mercator. */
    val choices: List<Choice> by lazy { Crs.all.map { Choice(it.epsg, it.name) } }

    /** [x] is easting or longitude, [y] northing or latitude. Null when the CRS is unknown or the result is out of its range. */
    fun toWgs84(epsg: Int, x: Double, y: Double): ImportedPoint? = Crs.toWgs84(epsg, x, y)?.let { ImportedPoint(it.lat, it.lon) }
}
