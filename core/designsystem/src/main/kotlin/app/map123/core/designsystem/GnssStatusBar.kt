package app.map123.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.map123.core.model.FixQuality
import java.util.Locale

data class GnssBadgeState(
    val fix: FixQuality,
    val accuracyH: Double?,
    val accuracyV: Double?,
    val satellites: Int?,
)

private fun fixLabelRes(fix: FixQuality): Int = when (fix) {
    FixQuality.RTK_FIX -> R.string.gnss_fix_rtk
    FixQuality.RTK_FLOAT -> R.string.gnss_fix_float
    FixQuality.DGPS, FixQuality.PPS -> R.string.gnss_fix_dgps
    FixQuality.SINGLE, FixQuality.ESTIMATED -> R.string.gnss_fix_single
    else -> R.string.gnss_none
}

private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.3f", v)

@Composable
fun GnssStatusBar(state: GnssBadgeState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .testTag("gnss_status_bar")
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .background(fixColor(state.fix), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text = stringResource(fixLabelRes(state.fix)),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        state.accuracyH?.let { Text(stringResource(R.string.gnss_acc_h, fmt(it))) }
        state.accuracyV?.let { Text(stringResource(R.string.gnss_acc_v, fmt(it))) }
        state.satellites?.let { Text(stringResource(R.string.gnss_sats, it)) }
    }
}
