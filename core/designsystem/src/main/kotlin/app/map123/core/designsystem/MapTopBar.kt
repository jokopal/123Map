package app.map123.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Top bar: 123Map mark, title + active project, then Layers · Record track · Menu ([menu] hosts its dropdown). Paints behind the status bar. */
@Composable
fun MapTopBar(
    title: String,
    subtitle: String,
    onLayers: () -> Unit,
    onRecord: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    recording: Boolean = false,
    menu: @Composable () -> Unit = {},
) {
    val fg = Color(Tokens.onTopBar)
    val rec = if (recording) Color(Tokens.recording) else fg
    Row(
        modifier = modifier
            .testTag("map_top_bar")
            .fillMaxWidth()
            .background(Color(Tokens.topBar))
            .drawBehind {
                // Hairline closing the bar, in place of a shadow.
                drawLine(Color(Tokens.hairlineOnDark), Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1f)
            }
            .windowInsetsPadding(WindowInsets.statusBars)
            .heightIn(min = 64.dp)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_123map_mark), contentDescription = null, tint = fg, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = fg, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                color = fg.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onLayers) {
            Icon(Icons.Outlined.Layers, contentDescription = stringResource(R.string.cd_layers), tint = fg)
        }
        IconButton(onClick = onRecord) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.Timeline, contentDescription = stringResource(R.string.cd_record_track), tint = rec)
                Text(stringResource(R.string.rec_label), color = rec, fontSize = 9.sp, lineHeight = 9.sp)
            }
        }
        // The Box anchors a DropdownMenu passed in [menu] to the menu button.
        Box {
            IconButton(onClick = onMenu) {
                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.cd_menu), tint = fg)
            }
            menu()
        }
    }
}
