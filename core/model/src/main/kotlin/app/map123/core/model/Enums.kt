package app.map123.core.model

enum class GeometryType { POINT, LINE, POLYGON }

enum class AttributeType {
    TEXT, NUMERIC, OPTIONS, CHECKLIST, PHOTO, AUDIO, VIDEO;

    val isMedia: Boolean get() = this == PHOTO || this == AUDIO || this == VIDEO
}

enum class ProjectAttributeType { TEXT, NUMERIC, OPTIONS }

enum class PointShape { CIRCLE, CIRCLE_FILL, TRIANGLE, SQUARE }

enum class FixQuality {
    NONE, SINGLE, DGPS, PPS, RTK_FIX, RTK_FLOAT, ESTIMATED, MANUAL, SIMULATION;

    companion object {
        /** Maps NMEA GGA quality indicator; unknown values yield NONE. */
        fun fromGga(q: Int): FixQuality = when (q) {
            1 -> SINGLE
            2 -> DGPS
            3 -> PPS
            4 -> RTK_FIX
            5 -> RTK_FLOAT
            6 -> ESTIMATED
            7 -> MANUAL
            8 -> SIMULATION
            else -> NONE
        }
    }
}

enum class CoordinateSource { GNSS, MANUAL }

enum class HeightSource { APP_GEOID, RECEIVER, NONE }

enum class OverlayKind { RASTER, VECTOR }
