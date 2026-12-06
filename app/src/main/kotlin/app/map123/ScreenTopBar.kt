package app.map123

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.map123.core.designsystem.Tokens

/** The plum bar every full screen opens with: back, then the title. It runs under the status bar. */
@Composable
internal fun ScreenTopBar(title: String, onBack: () -> Unit, backTag: String? = null) {
    Row(
        Modifier.fillMaxWidth().background(Color(Tokens.topBar)).statusBarsPadding().height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onBack, backTag?.let { Modifier.testTag(it) } ?: Modifier) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back), tint = Color(Tokens.onTopBar))
        }
        Text(title, color = Color(Tokens.onTopBar), style = MaterialTheme.typography.titleLarge)
    }
}
