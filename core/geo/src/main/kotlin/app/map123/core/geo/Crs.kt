package app.map123.core.geo

import app.map123.core.model.LatLon
import java.math.BigDecimal
import kotlin.math.floor

/** Easting and northing in metres, or longitude and latitude in degrees for a geographic CRS. */
data class XY(val x: Double, val y: Double)

/**
 * Conversion between WGS84 and the CRSs known without PROJ (K-02). DGN95 and SRGI2013 are taken as identical to
 * WGS84: no datum or epoch transformation is applied.
 */
object Crs {
    data class Def(val epsg: Int, val name: String, val geographic: Boolean) {
        /** True for DGN95 and SRGI2013, whose difference from WGS84 is ignored. */
        val datumAssumed: Boolean get() = CrsRegistry.byEpsg(epsg)?.datumAssumed ?: false
    }

    /** What to offer: WGS84 first, then what Indonesian data uses: UTM 46–54, TM-3, SRGI2013, DGN95, web mercator. */
    val all: List<Def> by lazy {
        (listOf(4326) + (32746..32754) + (32646..32654) + CrsRegistry.DGN95_TM3 + listOf(9470) + CrsRegistry.SRGI2013_UTM_N + CrsRegistry.SRGI2013_UTM_S +
            listOf(4755) + CrsRegistry.DGN95_UTM_N + CrsRegistry.DGN95_UTM_S + listOf(3857)).map { byEpsg(it)!! }
    }

    /** Every code of [all] and all other WGS84 UTM zones. */
    fun byEpsg(epsg: Int): Def? = CrsRegistry.byEpsg(epsg)?.let { Def(epsg, it.name, it.projection == Projection.Geographic) }

    /** Null when the CRS is unknown or the position is outside its range. Geographic: x = longitude, y = latitude. */
    fun fromWgs84(epsg: Int, lat: Double, lon: Double): XY? = CrsRegistry.byEpsg(epsg)?.fromWgs84(lat, lon)

    /** Null when the CRS is unknown or the coordinates are outside its range. */
    fun toWgs84(epsg: Int, x: Double, y: Double): LatLon? = CrsRegistry.byEpsg(epsg)?.toWgs84(x, y)

    /** EPSG code of the WGS84 UTM zone of a position (326xx or 327xx), with the exceptions for Norway and Svalbard. */
    fun utmZoneFor(lat: Double, lon: Double): Int {
        require(lat.isFinite() && lon.isFinite()) { "position must be finite" }
        val l = ((lon + 180) % 360 + 360) % 360 - 180
        val zone = when {
            lat >= 56 && lat < 64 && l >= 3 && l < 12 -> 32
            lat >= 72 && lat <= 84 && l >= 0 && l < 42 -> when {
                l < 9 -> 31
                l < 21 -> 33
                l < 33 -> 35
                else -> 37
            }
            else -> floor((l + 180) / 6).toInt().coerceIn(0, 59) + 1
        }
        return (if (lat < 0) 32700 else 32600) + zone
    }

    /** OGC WKT1 with EPSG authority codes, for gpkg_spatial_ref_sys. */
    fun wkt(epsg: Int): String {
        val crs = require(epsg)
        val base = BASES.getValue(crs.datum)
        val geographic = "GEOGCS[\"${base.name}\",DATUM[\"${base.datum}\",SPHEROID[\"WGS 84\",6378137,298.257223563,AUTHORITY[\"EPSG\",\"7030\"]]," +
            "AUTHORITY[\"EPSG\",\"${base.datumCode}\"]],PRIMEM[\"Greenwich\",0,AUTHORITY[\"EPSG\",\"8901\"]]," +
            "UNIT[\"degree\",0.0174532925199433,AUTHORITY[\"EPSG\",\"9122\"]],"
        val code = "AUTHORITY[\"EPSG\",\"$epsg\"]]"
        val metre = "UNIT[\"metre\",1,AUTHORITY[\"EPSG\",\"9001\"]],AXIS[\"Easting\",EAST],AXIS[\"Northing\",NORTH],"
        val inner = "PROJCS[\"${crs.name}\",$geographic" + "AUTHORITY[\"EPSG\",\"${base.code}\"]],"
        return when (val p = crs.projection) {
            Projection.Geographic -> geographic + "AXIS[\"Latitude\",NORTH],AXIS[\"Longitude\",EAST]," + code
            Projection.WebMercator -> inner + "PROJECTION[\"Mercator_1SP\"],PARAMETER[\"central_meridian\",0],PARAMETER[\"scale_factor\",1]," +
                "PARAMETER[\"false_easting\",0],PARAMETER[\"false_northing\",0],$metre" +
                "EXTENSION[\"PROJ4\",\"+proj=merc +a=6378137 +b=6378137 +lat_ts=0 +lon_0=0 +x_0=0 +y_0=0 +k=1 +units=m +nadgrids=@null +wktext +no_defs\"],$code"
            is Projection.TransverseMercator -> inner + "PROJECTION[\"Transverse_Mercator\"],PARAMETER[\"latitude_of_origin\",0]," +
                "PARAMETER[\"central_meridian\",${number(p.lon0)}],PARAMETER[\"scale_factor\",${number(p.k0)}]," +
                "PARAMETER[\"false_easting\",${number(p.falseEasting)}],PARAMETER[\"false_northing\",${number(p.falseNorthing)}],$metre$code"
        }
    }

    /** ESRI WKT1, for the .prj of a shapefile: ESRI software expects its own names and no authority codes. */
    fun esriWkt(epsg: Int): String {
        val crs = require(epsg)
        val base = BASES.getValue(crs.datum)
        val geographic = "GEOGCS[\"${base.esriName}\",DATUM[\"${base.esriDatum}\",SPHEROID[\"WGS_1984\",6378137.0,298.257223563]]," +
            "PRIMEM[\"Greenwich\",0.0],UNIT[\"Degree\",0.0174532925199433]]"
        return when (val p = crs.projection) {
            Projection.Geographic -> geographic
            Projection.WebMercator -> "PROJCS[\"WGS_1984_Web_Mercator_Auxiliary_Sphere\",$geographic,PROJECTION[\"Mercator_Auxiliary_Sphere\"]," +
                "PARAMETER[\"False_Easting\",0.0],PARAMETER[\"False_Northing\",0.0],PARAMETER[\"Central_Meridian\",0.0]," +
                "PARAMETER[\"Standard_Parallel_1\",0.0],PARAMETER[\"Auxiliary_Sphere_Type\",0.0],UNIT[\"Meter\",1.0]]"
            is Projection.TransverseMercator -> "PROJCS[\"${esriName(crs)}\",$geographic,PROJECTION[\"Transverse_Mercator\"]," +
                "PARAMETER[\"False_Easting\",${p.falseEasting}],PARAMETER[\"False_Northing\",${BigDecimal(p.falseNorthing).toPlainString()}.0]," +
                "PARAMETER[\"Central_Meridian\",${p.lon0}],PARAMETER[\"Scale_Factor\",${p.k0}],PARAMETER[\"Latitude_Of_Origin\",0.0],UNIT[\"Meter\",1.0]]"
        }
    }

    /** SRGI2013 keeps its EPSG name in the ESRI form: GDAL is not sure of "GCS_SRGI2013". */
    private class Base(val code: Int, val name: String, val datum: String, val datumCode: Int, val esriName: String, val esriDatum: String)

    private val BASES = mapOf(
        Datum.WGS84 to Base(4326, "WGS 84", "WGS_1984", 6326, "GCS_WGS_1984", "D_WGS_1984"),
        Datum.DGN95 to Base(4755, "DGN95", "Datum_Geodesi_Nasional_1995", 6755, "GCS_DGN_1995", "D_Datum_Geodesi_Nasional_1995"),
        Datum.SRGI2013 to Base(9470, "SRGI2013", "Sistem_Referensi_Geospasial_Indonesia_2013", 1293, "SRGI2013", "Sistem_Referensi_Geospasial_Indonesia_2013"),
    )

    private fun require(epsg: Int): HorizontalCrs = requireNotNull(CrsRegistry.byEpsg(epsg)) { "unknown CRS EPSG:$epsg" }

    /** Name as GDAL writes it for ESRI. */
    private fun esriName(crs: HorizontalCrs): String {
        val underscored = crs.name.replace(" / ", "_").replace(' ', '_')
        return when (crs.datum) {
            Datum.WGS84 -> underscored.replace("WGS_84", "WGS_1984").replace("_zone_", "_Zone_")
            Datum.DGN95 -> underscored.replace("DGN95", "DGN_1995").replace("_zone_", "_Zone_")
            Datum.SRGI2013 -> underscored
        }
    }

    private fun number(v: Double): String = BigDecimal(v.toString()).stripTrailingZeros().toPlainString()
}
