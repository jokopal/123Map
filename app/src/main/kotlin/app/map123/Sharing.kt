package app.map123

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import app.map123.core.io.ExportFormat
import app.map123.core.io.ExportOptions
import app.map123.core.io.Exporter
import app.map123.core.storage.MEDIA_DIR
import app.map123.core.storage.ProjectDb
import java.io.File
import java.io.IOException

internal fun fileUri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

internal fun exportDir(context: Context) = File(context.cacheDir, "export")

/** Writes the export into a fresh cache folder. */
internal fun exportProject(context: Context, db: ProjectDb, format: ExportFormat, options: ExportOptions): List<File> {
    val dir = exportDir(context)
    dir.deleteRecursively()
    return Exporter.export(db, format, options, dir)
}

/** Android Share sheet for [files] (E-04). */
internal fun shareIntent(context: Context, files: List<File>): Intent {
    val uris = files.map { fileUri(context, it) }
    val send = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    send.type = "application/octet-stream"
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The chooser grants read access through the clip data.
    send.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    return Intent.createChooser(send, null)
}

/** Copies the last export into a folder the user picked; returns the number of files. */
internal fun saveToFolder(context: Context, tree: Uri): Int {
    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val files = exportDir(context).listFiles().orEmpty().filter { it.isFile }
    for (f in files) {
        val doc = DocumentsContract.createDocument(context.contentResolver, parent, "application/octet-stream", f.name)
            ?: throw IOException("cannot create ${f.name}")
        val out = context.contentResolver.openOutputStream(doc) ?: throw IOException("cannot write ${f.name}")
        out.use { o -> f.inputStream().use { it.copyTo(o) } }
    }
    return files.size
}

/** New, unique media file of the project: path relative to media/ and the file itself. */
internal fun newMediaFile(db: ProjectDb, folder: String, extension: String): Pair<String, File> {
    val relative = "$folder/${System.currentTimeMillis()}.$extension"
    val file = File(mediaDir(db), relative)
    file.parentFile!!.mkdirs()
    return relative to file
}

internal fun mediaDir(db: ProjectDb) = File(db.file.parentFile, MEDIA_DIR)
