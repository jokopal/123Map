package app.map123

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.GnssStatusBar

@Composable
fun MainScreen(gnss: GnssBadgeState, mapContent: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        GnssStatusBar(state = gnss, onClick = {}, modifier = Modifier.fillMaxWidth())
        Box(Modifier.weight(1f).fillMaxWidth()) { mapContent() }
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.no_active_layer), style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.action_add_point))
                }
                Button(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.action_average))
                }
                Button(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.action_track))
                }
            }
        }
    }
}
