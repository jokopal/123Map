package app.map123

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.map123.core.model.PhotoPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A photo point (C-09): the picture, where it was taken, remarks; stake out to it or delete it. */
@Composable
internal fun PhotoPointDialog(
    photo: PhotoPoint, media: File?, onSave: (remarks: String) -> Unit, onDelete: () -> Unit, onStakeout: (name: String) -> Unit, onClose: () -> Unit,
) {
    var remarks by rememberSaveable(photo.meta.uuid) { mutableStateOf(photo.remarks) }
    var confirmDelete by remember { mutableStateOf(false) }
    val is360 = isPhoto360(photo.fileName)
    val image by produceState<Bitmap?>(null, photo.fileName, media) {
        value = withContext(Dispatchers.IO) { media?.let { File(it, photo.fileName) }?.takeIf { it.isFile }?.let { if (is360) panorama(it) else thumbnail(it) } }
    }
    val name = photo.fileName.substringAfterLast('/')
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(if (is360) R.string.photo_point_360 else R.string.photo_point)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val shown = image
                if (shown != null && is360) {
                    Panorama360(shown, Modifier.fillMaxWidth().height(240.dp))
                    Text(stringResource(R.string.photo_360_hint), style = MaterialTheme.typography.bodySmall)
                } else if (shown != null) {
                    Image(shown.asImageBitmap(), name, Modifier.fillMaxWidth().heightIn(max = 280.dp).testTag("photo_image"), contentScale = ContentScale.Fit)
                } else {
                    Text(stringResource(R.string.photo_missing), style = MaterialTheme.typography.bodySmall)
                }
                Text(vertexLine(photo.location, LocalPrefs.current), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    remarks, { remarks = it }, Modifier.fillMaxWidth().testTag("photo_remarks"), label = { Text(stringResource(R.string.form_remarks)) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ onStakeout(name) }, Modifier.testTag("photo_stakeout")) { Text(stringResource(R.string.stakeout)) }
                    TextButton({ confirmDelete = true }, Modifier.testTag("photo_delete")) { Text(stringResource(R.string.photo_delete), color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = { TextButton({ onSave(remarks.trim()) }, Modifier.testTag("photo_save")) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.action_close)) } },
    )
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.photo_delete_confirm)) },
            confirmButton = { TextButton({ confirmDelete = false; onDelete() }, Modifier.testTag("photo_delete_yes")) { Text(stringResource(R.string.photo_delete)) } },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
