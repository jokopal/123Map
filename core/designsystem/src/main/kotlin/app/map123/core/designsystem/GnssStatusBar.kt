package app.map123.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.SatelliteAlt
import androidx.compose.material.icons.outlined.SettingsInputAntenna
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.map123.core.model.FixQuality
import java.util.Locale

data class GnssBadgeState(
    val fix: FixQuality,
    val accuracyH: Double?,
    val accuracyV: Double?,
    val satellites: Int?,
    val satellitesInView: Int? = null,
    val receiverConnected: Boolean = false,
    val ntripConnected: Boolean = false,
    /** Age of the last RTK correction the receiver applied (GGA field 13). */
    val correctionAgeS: Double? = null,
)

private const val DASH = "—"

private fun fixLabelRes(fix: FixQuality): Int = when (fix) {
    FixQuality.RTK_FIX -> R.string.gnss_fix_rtk
    FixQuality.RTK_FLOAT -> R.string.gnss_fix_float
    FixQuality.DGPS, FixQuality.PPS -> R.string.gnss_fix_dgps
    FixQuality.SINGLE, FixQuality.ESTIMATED -> R.string.gnss_fix_single
    else -> R.string.gnss_none
}

/** Accuracy in metres: centimetre detail below 1 m (RTK), decimetres above. */
internal fun formatAccuracy(v: Double?): String = when {
    v == null || !v.isFinite() || v < 0.0 -> DASH
    v < 1.0 -> String.format(Locale.ROOT, "%.3f m", v)
    else -> String.format(Locale.ROOT, "%.1f m", v)
}

/** Corrections older than this are stale: an RTK FIX will soon degrade. */
const val CORRECTION_STALE_S = 30.0

/** Whole seconds, "—" when unknown. */
internal fun formatAge(age: Double?): String? = when {
    age == null || !age.isFinite() || age < 0.0 -> null
    age < 100 -> String.format(Locale.ROOT, "%.0f s", age)
    else -> "99+ s"
}

/** "inView(used)" like a receiver display; whichever count is known otherwise. */
internal fun formatSatellites(inView: Int?, used: Int?): String = when {
    inView != null && used != null -> "$inView($used)"
    used != null -> "$used"
    inView != null -> "$inView"
    else -> DASH
}

/** GNSS strip under the top bar: receiver · NTRIP · satellites + fix · accuracy. */
@Composable
fun GnssStatusBar(state: GnssBadgeState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val muted = Color(Tokens.fixNone)
    val ink = Color(Tokens.onSurface)
    Row(
        modifier = modifier
            .testTag("gnss_status_bar")
            .background(Color(Tokens.glassStrip))
            .height(IntrinsicSize.Min)
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconCell {
            Icon(
                Icons.Outlined.SettingsInputAntenna,
                contentDescription = stringResource(
                    if (state.receiverConnected) R.string.gnss_cd_receiver_on else R.string.gnss_cd_receiver_off,
                ),
                tint = if (state.receiverConnected) ink else muted,
            )
        }
        StripDivider()
        IconCell {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    if (state.ntripConnected) Icons.Outlined.Cloud else Icons.Outlined.CloudOff,
                    contentDescription = stringResource(
                        if (state.ntripConnected) R.string.gnss_cd_ntrip_on else R.string.gnss_cd_ntrip_off,
                    ),
                    tint = if (state.ntripConnected) ink else muted,
                )
                formatAge(state.correctionAgeS)?.let { age ->
                    val stale = (state.correctionAgeS ?: 0.0) > CORRECTION_STALE_S
                    Text(
                        age,
                        Modifier.testTag("gnss_correction_age"),
                        color = if (stale) MaterialTheme.colorScheme.error else ink,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
        StripDivider()
        Row(
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            Icon(Icons.Outlined.SatelliteAlt, contentDescription = null, tint = fixColor(state.fix))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    formatSatellites(state.satellitesInView, state.satellites),
                    color = ink,
                    style = NumberType.coordMedium,
                )
                val badge = RoundedCornerShape(6.dp)
                Box(
                    Modifier
                        .background(fixColor(state.fix), badge)
                        .then(
                            // Amber alone is 2.1:1 on the light strip; the outline keeps the badge edge visible.
                            if (state.fix == FixQuality.RTK_FLOAT) Modifier.border(1.dp, Color(Tokens.fixFloatOutline), badge) else Modifier,
                        )
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = stringResource(fixLabelRes(state.fix)),
                        color = onFixColor(state.fix),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        StripDivider()
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(stringResource(R.string.gnss_dh, formatAccuracy(state.accuracyH)), color = ink, style = NumberType.coordMedium)
            Text(stringResource(R.string.gnss_dv, formatAccuracy(state.accuracyV)), color = ink, style = NumberType.coordMedium)
        }
    }
}

@Composable
private fun IconCell(content: @Composable () -> Unit) {
    Box(Modifier.width(52.dp).fillMaxHeight(), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun StripDivider() {
    // Hairline that stops short of the edges, so the cells read as one instrument panel.
    Box(Modifier.width(hairline()).fillMaxHeight().padding(vertical = 10.dp).background(Color(Tokens.hairline)))
}
