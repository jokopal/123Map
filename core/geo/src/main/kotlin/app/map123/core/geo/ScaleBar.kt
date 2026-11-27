package app.map123.core.geo

import java.util.Locale
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** A map scale bar: a round ground length and how many screen pixels it spans. */
data class ScaleBarSpec(val lengthMeters: Double, val widthPx: Int, val label: String)

object ScaleBar {
    private const val MIN_METERS = 0.1

    /**
     * Picks the largest {1, 2, 5} x 10^n metres that fits in [maxWidthPx] at [metersPerPixel].
     * Returns null for non-finite or non-positive input, or when even 0.1 m does not fit.
     */
    fun compute(metersPerPixel: Double, maxWidthPx: Int): ScaleBarSpec? {
        if (!metersPerPixel.isFinite() || metersPerPixel <= 0.0 || maxWidthPx <= 0) return null
        val maxMeters = metersPerPixel * maxWidthPx
        if (!maxMeters.isFinite() || maxMeters < MIN_METERS) return null
        val exponent = floor(log10(maxMeters)).toInt()
        val base = 10.0.pow(exponent)
        val length = listOf(5, 2, 1).map { it * base }.first { it <= maxMeters }
        if (length < MIN_METERS) return null
        return ScaleBarSpec(length, (length / metersPerPixel).roundToInt(), label(length))
    }

    private fun label(meters: Double): String = when {
        meters >= 1000.0 -> "${(meters / 1000.0).roundToInt()} km"
        meters >= 1.0 -> "${meters.roundToInt()} m"
        else -> String.format(Locale.ROOT, "%.1f m", meters)
    }
}
