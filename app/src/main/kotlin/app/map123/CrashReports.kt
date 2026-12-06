package app.map123

import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Opt-in local crash reports (U-05): the last crash is kept as a text file that the user may read and share, or delete.
 * Nothing is sent by the app.
 */
class CrashReports(private val dir: File, private val enabled: () -> Boolean) {
    private val file get() = File(dir, "crash.txt")

    fun install() {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { if (enabled()) write(thread.name, e) }
            next?.uncaughtException(thread, e)
        }
    }

    internal fun write(thread: String, e: Throwable) {
        dir.mkdirs()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(Date())
        file.writeText(
            "123Map ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n$time\n" +
                "Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}\n" +
                "Thread $thread\n\n" + e.stackTraceToString().take(MAX_CHARS),
        )
    }

    /** The report to show at start; one shared in an earlier session is removed now. */
    fun pending(): String? {
        File(dir, SHARED).delete()
        return runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()
    }

    /** Kept until the next start, so a cancelled share sheet loses nothing. */
    fun shared() {
        File(dir, SHARED).delete()
        file.renameTo(File(dir, SHARED))
    }

    fun delete() {
        file.delete()
    }

    private companion object {
        const val MAX_CHARS = 16_000
        const val SHARED = "crash-shared.txt"
    }
}
