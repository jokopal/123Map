package app.map123

import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
    val image by produceState<Bitmap?>(null, photo.fileName, media) {
        value = withContext(Dispatchers.IO) { media?.let { File(it, photo.fileName) }?.takeIf { it.isFile }?.let(::thumbnail) }
    }
    val ubst = isUbst(photo.fileName)
    val winds by produceState<List<Pair<Wind, Bitmap?>>>(emptyList(), photo.fileName, media) {
        value = if (!ubst || media == null) emptyList() else withContext(Dispatchers.IO) {
            ubstPictures(photo.fileName).map { (w, path) -> w to File(media, path).takeIf { it.isFile }?.let(::thumbnail) }
        }
    }
    var enlarged by remember { mutableStateOf<Pair<Wind, String>?>(null) }
    val name = photo.fileName.substringAfterLast('/')
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(if (ubst) R.string.photo_point_ubst else R.string.photo_point)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val shown = image
                if (winds.any { it.second != null }) {
                    WindGrid(winds) { w -> enlarged = w to ubstPictures(photo.fileName).first { it.first == w }.second }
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
    enlarged?.let { (w, path) -> WindPhoto(w, media?.let { File(it, path) }) { enlarged = null } }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.photo_delete_confirm)) },
            confirmButton = { TextButton({ confirmDelete = false; onDelete() }, Modifier.testTag("photo_delete_yes")) { Text(stringResource(R.string.photo_delete)) } },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
internal fun windName(w: Wind): String = stringResource(
    when (w) { Wind.NORTH -> R.string.wind_north; Wind.EAST -> R.string.wind_east; Wind.SOUTH -> R.string.wind_south; Wind.WEST -> R.string.wind_west },
)

/** The four winds of a UBST point, 2×2 in taking order, each with its name on top; a tap opens it large. */
@Composable
private fun WindGrid(winds: List<Pair<Wind, Bitmap?>>, onOpen: (Wind) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("ubst_grid")) {
        winds.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { (w, bmp) ->
                    Box(Modifier.weight(1f).aspectRatio(4f / 3f).background(Color.Black).clickable { onOpen(w) }.testTag("ubst_${w.file}")) {
                        bmp?.let { Image(it.asImageBitmap(), windName(w), Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        Text(
                            windName(w), Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0xB8000000)).padding(vertical = 2.dp),
                            color = Color.White, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

/** One wind's picture, large. */
@Composable
private fun WindPhoto(w: Wind, file: File?, onClose: () -> Unit) {
    val big by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { file?.takeIf { it.isFile }?.let { panoramaSafe(it) } } }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onClose).testTag("ubst_large")) {
            big?.let { Image(it.asImageBitmap(), windName(w), Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        }
    }
}

/** Decoded at most 2048 px wide: enough for the screen. */
private fun panoramaSafe(f: File): Bitmap? = runCatching {
    val b = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(f.path, b)
    var sample = 1
    while (b.outWidth / sample > 2048) sample *= 2
    android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

