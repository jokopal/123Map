package app.map123

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/** Files under assets/licenses, in the order shown. */
internal val LICENSE_FILES = listOf("NOTICE.txt", "third-party.txt", "OFL-AtkinsonHyperlegibleNext.txt", "OFL-AtkinsonHyperlegibleMono.txt", "GPL-3.0.txt")

private fun Context.license(name: String): String = runCatching { assets.open("licenses/$name").use { it.readBytes().decodeToString() } }.getOrDefault("")

@Composable
fun LicensesDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    // Paragraphs, because one Text with the whole GPL is too tall to draw.
    val parts = remember { LICENSE_FILES.map { it to context.license(it).replace("\r\n", "\n").split("\n\n").filter(String::isNotBlank) } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("123Map ${BuildConfig.VERSION_NAME}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("licenses"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                parts.forEach { (name, paragraphs) ->
                    Text(name.removeSuffix(".txt"), style = MaterialTheme.typography.titleMedium)
                    paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.action_close)) } },
    )
}

/** Shows exactly what would be shared. */
@Composable
fun CrashDialog(report: String, onShare: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.crash_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.crash_text))
                Text(report.take(4000), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onShare, Modifier.testTag("crash_share")) { Text(stringResource(R.string.crash_share)) } },
        dismissButton = { TextButton(onDelete, Modifier.testTag("crash_delete")) { Text(stringResource(R.string.crash_delete)) } },
    )
}
