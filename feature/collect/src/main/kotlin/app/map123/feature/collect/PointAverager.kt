package app.map123.feature.collect

import app.map123.core.model.FixQuality
import app.map123.core.model.Vertex
import app.map123.gnss.nmea.PositionState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

/** When averaging stops: after a number of accepted epochs, or once accepted epochs span a duration. */
sealed interface AveragingTarget {
    data class Epochs(val count: Int) : AveragingTarget {
        init { require(count >= 1) { "count must be >= 1" } }
    }

    data class Duration(val millis: Long) : AveragingTarget {
        init { require(millis > 0) { "duration must be > 0" } }
    }
}

/**
 * Live averaging state for the UI. Heights are ground heights (antenna removed); standard deviations are sample
 * standard deviations of the accepted epochs, in metres.
 */
data class AveragingProgress(
    val accepted: Int,
    val rejected: Int,
    /** Time spanned by accepted epochs, ms. */
    val elapsedMs: Long,
    /** 0..1 towards the target. */
    val fraction: Float,
    val done: Boolean,
    val meanLat: Double?,
    val meanLon: Double?,
    val meanEllipsoidHeight: Double?,
    val meanOrthoHeight: Double?,
    val sdNorth: Double?,
    val sdEast: Double?,
    val sdUp: Double?,
) {
    val sdHorizontal: Double? get() = if (sdNorth != null && sdEast != null) hypot(sdNorth, sdEast) else null
}

/**
 * Point averaging (C-02). Feed every receiver epoch with [add]; epochs without a position or below [minFix] are
 * counted as rejected; further updates of the same receiver epoch are ignored. [result] gives one vertex flagged with the number of averaged epochs; it may be called
 * before the target is reached (user stops early). Not thread-safe.
 */
class PointAverager(
    private val target: AveragingTarget,
    private val ctx: GnssContext,
    private val minFix: FixQuality = FixQuality.NONE,
) {
    private val epochs = ArrayList<PositionState>()
    private val times = ArrayList<Long>()
    private var rejected = 0
    private var lastEpoch = 0L

    val done: Boolean
        get() = when (target) {
            is AveragingTarget.Epochs -> epochs.size >= target.count
            is AveragingTarget.Duration -> epochs.isNotEmpty() && elapsed() >= target.millis
        }

    /** Adds one epoch taken at [timeMs]; returns true when it was used. Ignored once [done]. */
    fun add(state: PositionState, timeMs: Long): Boolean {
        if (done) return false
        if (state.epoch != 0L && state.epoch == lastEpoch) return false // another sentence of an epoch already seen
        lastEpoch = state.epoch
        if (!state.hasPosition || !state.fix.isAtLeast(minFix)) {
            rejected++
            return false
        }
        epochs += state
        times += timeMs
        return true
    }

    fun progress(): AveragingProgress {
        val fraction = when (target) {
            is AveragingTarget.Epochs -> epochs.size.toFloat() / target.count
            is AveragingTarget.Duration -> elapsed().toFloat() / target.millis
        }.coerceIn(0f, 1f)
        val lat = mean(epochs.map { it.lat!! })
        val metresPerDegLat = EARTH_RADIUS_M * PI / 180
        return AveragingProgress(
            accepted = epochs.size,
            rejected = rejected,
            elapsedMs = elapsed(),
            fraction = fraction,
            done = done,
            meanLat = lat,
            meanLon = mean(epochs.map { it.lon!! }),
            meanEllipsoidHeight = mean(epochs.mapNotNull { it.ellipsoidHeight })?.minus(ctx.antennaHeight),
            meanOrthoHeight = mean(epochs.mapNotNull { it.altitudeMsl })?.minus(ctx.antennaHeight),
            sdNorth = sd(epochs.map { it.lat!! })?.times(metresPerDegLat),
            sdEast = lat?.let { sd(epochs.map { e -> e.lon!! })?.times(metresPerDegLat * cos(it * PI / 180)) },
            sdUp = sd(epochs.mapNotNull { it.ellipsoidHeight ?: it.altitudeMsl }),
        )
    }

    /**
     * The averaged vertex, or null before any epoch was accepted. Fix quality is the worst accepted one, satellites
     * the fewest, accuracies and DOPs the mean of what the receiver reported.
     */
    fun result(): Vertex? {
        if (epochs.isEmpty()) return null
        val mean = PositionState(
            fix = epochs.minBy { it.fix.rank }.fix,
            lat = mean(epochs.map { it.lat!! }),
            lon = mean(epochs.map { it.lon!! }),
            ellipsoidHeight = mean(epochs.mapNotNull { it.ellipsoidHeight }),
            altitudeMsl = mean(epochs.mapNotNull { it.altitudeMsl }),
            geoidSeparation = mean(epochs.mapNotNull { it.geoidSeparation }),
            accuracyH = mean(epochs.mapNotNull { it.accuracyH }),
            accuracyV = mean(epochs.mapNotNull { it.accuracyV }),
            satellitesUsed = epochs.mapNotNull { it.satellitesUsed }.minOrNull(),
            hdop = mean(epochs.mapNotNull { it.hdop }),
            pdop = mean(epochs.mapNotNull { it.pdop }),
            geoidName = epochs.map { it.geoidName }.distinct().singleOrNull(),
        )
        return Vertices.fromGnss(mean, ctx, times.last()).copy(startTime = times.first(), averagedEpochs = epochs.size)
    }

    private fun elapsed(): Long = if (times.isEmpty()) 0 else times.last() - times.first()

    private companion object {
        const val EARTH_RADIUS_M = 6_371_008.8

        fun mean(xs: List<Double>): Double? = if (xs.isEmpty()) null else xs.sum() / xs.size

        fun sd(xs: List<Double>): Double? {
            if (xs.isEmpty()) return null
            if (xs.size == 1) return 0.0
            val m = xs.sum() / xs.size
            return sqrt(xs.sumOf { (it - m) * (it - m) } / (xs.size - 1))
        }
    }
}
