package app.map123

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.ProjectStore
import app.map123.core.storage.ProjectTooNewException
import app.map123.core.storage.RestoreError
import app.map123.core.storage.RestoreException
import app.map123.core.storage.TemplateStore
import app.map123.core.storage.TemplateSummary
import app.map123.core.io.imports.importTemplate
import app.map123.feature.collect.CollectController
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * Duplicate, back up, restore and templates (P-01, P-05, P-07) in the process scope: they finish when the projects
 * screen closes or the activity is recreated, and report through [events]. Only the database snapshot runs in the
 * collection queue; the media copy does not hold up collecting.
 */
internal class ProjectWork(
    private val collect: CollectController,
    private val templates: TemplateStore,
    private val cache: File,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    /** Opens a picked document and gives its display name. */
    private val documents: (Uri) -> Pair<InputStream, String>,
) {
    sealed interface Event {
        data class Say(@StringRes val text: Int, val arg: String? = null) : Event
        data class Share(val files: List<File>) : Event
        data class ToFolder(val files: List<File>) : Event
    }

    private val _events = Channel<Event>(Channel.BUFFERED)

    /** Each event is delivered once, also to a screen that comes back after a rotation. */
    val events: Flow<Event> = _events.receiveAsFlow()

    private val _busy = MutableStateFlow(0)

    /** Jobs running. */
    val busy: StateFlow<Int> = _busy.asStateFlow()

    private val _templates = MutableStateFlow(emptyList<TemplateSummary>())
    val templateList: StateFlow<List<TemplateSummary>> = _templates.asStateFlow()

    /** Files waiting for the user to pick a folder. */
    @Volatile var forFolder: List<File> = emptyList()

    fun refreshTemplates() = job(quiet = true) { _templates.value = withContext(io) { templates.list() } }

    fun duplicate(uuid: String, name: String) = job {
        say(R.string.msg_working)
        val (store, snap, media) = snapshot(uuid)
        try {
            val copy = withContext(io) { store.duplicate(snap, media, name) }
            collect.refreshProjects()
            say(R.string.msg_duplicated, copy.name)
        } finally {
            drop(snap)
        }
    }

    fun backup(uuid: String, toFolder: Boolean) = job {
        say(R.string.msg_working)
        val (store, snap, media) = snapshot(uuid)
        try {
            val name = collect.onStore { s, open -> nameOf(s, open, uuid) }.getOrThrow()
            val zip = withContext(io) { File(newExportDir(cache), backupName(name)).also { store.backup(snap, media, it) } }
            deliver(listOf(zip), toFolder)
        } finally {
            drop(snap)
        }
    }

    fun restore(uri: Uri) = job(failure = ::restoreFailure) {
        say(R.string.msg_working)
        val project = withCopy(uri) { f, _ -> collect.onStore { s, _ -> s }.getOrThrow().let { s -> withContext(io) { s.restore(f) } } }
        collect.refreshProjects()
        say(R.string.msg_restored, project.name)
    }

    fun saveTemplate(uuid: String, name: String) = job {
        val saved = collect.onStore { s, open -> if (open?.project?.meta?.uuid == uuid) templates.save(open, name, "") else s.open(uuid).use { templates.save(it, name, "") } }
            .getOrThrow()
        _templates.value = withContext(io) { templates.list() }
        say(R.string.msg_template_saved, saved.name)
    }

    fun importTemplate(uri: Uri, color: Int) = job(failure = { Event.Say(R.string.msg_not_a_template) }) {
        val r = withCopy(uri) { f, name -> withContext(io) { templates.importTemplate(f, name, color) } }
        _templates.value = withContext(io) { templates.list() }
        say(R.string.msg_template_saved, r.summary.name)
    }

    fun shareTemplate(id: String) = job {
        val f = withContext(io) { File(newExportDir(cache), safeFile(templates.read(id).name) + ".m123t.json").also { templates.export(id, it) } }
        _events.send(Event.Share(listOf(f)))
    }

    /** For [CollectController.createProject]; runs in its queue. */
    fun createFromTemplate(s: ProjectStore, id: String, name: String): ProjectDb = templates.create(s, id, name)

    fun deleteTemplate(id: String) = job(quiet = true) {
        withContext(io) { templates.delete(id) }
        _templates.value = withContext(io) { templates.list() }
    }

    /** After an export: share, or keep for the folder picker. */
    suspend fun deliver(files: List<File>, toFolder: Boolean) {
        if (toFolder) forFolder = files
        _events.send(if (toFolder) Event.ToFolder(files) else Event.Share(files))
    }

    private data class Snapshot(val store: ProjectStore, val file: File, val media: File)

    /** Quick: only the database, in order with the collection writes. */
    private suspend fun snapshot(uuid: String): Snapshot {
        val file = withContext(io) { File(cache, "snapshots").apply { mkdirs() }.let { File.createTempFile("p", ".gpkg", it) } }
        try {
            return collect.onStore { s, open ->
                if (open?.project?.meta?.uuid == uuid) s.snapshot(open, file) else s.open(uuid).use { s.snapshot(it, file) }
                Snapshot(s, file, s.mediaDir(uuid))
            }.getOrThrow()
        } catch (e: Throwable) {
            drop(file)
            throw e
        }
    }

    private fun drop(f: File) {
        for (suffix in listOf("", "-journal", "-wal", "-shm")) File(f.path + suffix).delete()
    }

    private fun nameOf(s: ProjectStore, open: ProjectDb?, uuid: String) =
        if (open?.project?.meta?.uuid == uuid) open.project.name else s.list().firstOrNull { it.uuid == uuid }?.name ?: "123map"

    /** The document as a file in the cache, deleted afterwards whatever happens. */
    private suspend fun <T> withCopy(uri: Uri, use: suspend (File, String) -> T): T {
        val tmp = withContext(io) {
            val dir = File(cache, "restore").apply { mkdirs() }
            // Left by a killed process.
            dir.listFiles().orEmpty().filter { System.currentTimeMillis() - it.lastModified() > STALE_MS }.forEach { it.delete() }
            File.createTempFile("in", null, dir)
        }
        try {
            val name = withContext(io) {
                val (input, name) = documents(uri)
                input.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                name
            }
            return use(tmp, name)
        } finally {
            tmp.delete()
        }
    }

    private suspend fun say(@StringRes text: Int, arg: String? = null) = _events.send(Event.Say(text, arg))

    private fun restoreFailure(e: Throwable): Event = Event.Say(
        when {
            e is ProjectTooNewException -> R.string.msg_project_too_new
            e is RestoreException && e.error == RestoreError.NOT_A_PROJECT -> R.string.msg_not_a_backup
            e is RestoreException && e.error != RestoreError.NO_SPACE -> R.string.msg_backup_damaged
            else -> R.string.msg_project_failed
        },
    )

    private fun job(
        quiet: Boolean = false,
        failure: (Throwable) -> Event = { Event.Say(R.string.msg_project_failed) },
        block: suspend () -> Unit,
    ) = scope.launch {
        if (!quiet) _busy.update { it + 1 }
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (!quiet) _events.send(failure(e))
        } finally {
            if (!quiet) _busy.update { it - 1 }
        }
    }

    companion object {
        private const val STALE_MS = 24 * 3600_000L
    }
}

/** A folder of its own in the export cache, so one share never deletes the files of another; old ones are removed. */
internal fun newExportDir(cache: File): File {
    val root = File(cache, "export")
    root.listFiles().orEmpty().filter { System.currentTimeMillis() - it.lastModified() > 24 * 3600_000L }.forEach { it.deleteRecursively() }
    var dir: File
    do dir = File(root, System.currentTimeMillis().toString(36) + "-" + (0..9999).random()) while (dir.exists())
    dir.mkdirs()
    return dir
}

