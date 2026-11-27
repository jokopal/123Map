package app.map123.core.geo

import java.util.Locale

object CoordinateFormat {
    fun decimal(value: Double, digits: Int = 8): String =
        String.format(Locale.ROOT, "%.${digits}f", value)

    /** Format D°MM'SS.ss" H. Rounding is done on total seconds so carries propagate. */
    fun dms(value: Double, isLat: Boolean, secondDigits: Int = 2): String {
        val hemi = if (isLat) (if (value < 0) "S" else "N") else (if (value < 0) "W" else "E")
        var scale = 1L
        repeat(secondDigits) { scale *= 10 }
        val total = Math.round(Math.abs(value) * 3600.0 * scale)
        val deg = total / (3600 * scale)
        val rem = total % (3600 * scale)
        val min = rem / (60 * scale)
        val secUnits = rem % (60 * scale)
        val secInt = secUnits / scale
        val sec = if (secondDigits > 0) {
            "%d.%0${secondDigits}d".format(Locale.ROOT, secInt, secUnits % scale)
        } else {
            secInt.toString()
        }
        return String.format(Locale.ROOT, "%d°%02d'%s%s\" %s", deg, min, if (secInt < 10) "0" else "", sec, hemi)
    }
}
