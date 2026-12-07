package app.map123

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL

/** A published release on GitHub: its version tag, the page that describes it, and the APK to download. */
internal data class Release(val tag: String, val name: String, val page: String, val apk: String?, val notes: String) {
    val version: String get() = tag.removePrefix("v").removePrefix("V")
}

/** Reads GitHub's "latest release" answer; null when it is not one. */
internal fun parseRelease(json: String): Release? = runCatching {
    val o = JSONObject(json)
    if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
    val tag = o.getString("tag_name")
    val assets = o.optJSONArray("assets")
    val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
        .firstOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) }?.optString("browser_download_url")
    Release(tag, o.optString("name").ifBlank { tag }, o.getString("html_url"), apk, o.optString("body"))
}.getOrNull()

/** Is [candidate] (e.g. "v1.2.0") a later version than [current] ("1.1.3")? Text after "-" or "+" is ignored. */
internal fun isNewer(candidate: String, current: String): Boolean {
    fun parts(v: String) = v.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
        .split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(candidate)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}

/** What a check found. */
internal sealed interface UpdateResult {
    data class Available(val release: Release) : UpdateResult
    data object UpToDate : UpdateResult
    data object Failed : UpdateResult
}

/**
 * Asks GitHub for the latest release (S-update). The automatic check runs at most once a day and stays quiet about a
 * version the user chose to skip; a check from the settings always asks and always answers.
 */
internal class UpdateChecker(
    private val store: SharedPreferences,
    private val current: String = BuildConfig.VERSION_NAME,
    private val now: () -> Long = System::currentTimeMillis,
    private val fetch: suspend () -> String? = { download(BuildConfig.UPDATE_URL, current) },
) {
    suspend fun check(manual: Boolean): UpdateResult? {
        if (!manual && now() - store.getLong(KEY_LAST, 0) < DAY_MS) return null
        val json = runCatching { fetch() }.getOrElse { return if (manual) UpdateResult.Failed else null }
        store.edit { putLong(KEY_LAST, now()) }
        // No release published yet: nothing newer.
        if (json == null) return UpdateResult.UpToDate.takeIf { manual }
        val release = parseRelease(json) ?: return UpdateResult.Failed.takeIf { manual }
        if (!isNewer(release.tag, current)) return UpdateResult.UpToDate.takeIf { manual }
        if (!manual && store.getString(KEY_SKIP, null) == release.tag) return null
        return UpdateResult.Available(release)
    }

    /** Not again for this version, unless asked from the settings. */
    fun skip(release: Release) = store.edit { putString(KEY_SKIP, release.tag) }

    companion object {
        private const val KEY_LAST = "update_last_check"
        private const val KEY_SKIP = "update_skip"
        private const val DAY_MS = 24 * 60 * 60 * 1000L

        /** GET [url]; null for 404 (the repository has no release yet). */
        suspend fun download(url: String, version: String): String? = withContext(Dispatchers.IO) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000
                c.readTimeout = 10_000
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("User-Agent", "123Map/$version")
                when (c.responseCode) {
                    HttpURLConnection.HTTP_NOT_FOUND -> null
                    in 200..299 -> c.inputStream.use { it.readBytes().decodeToString() }
                    else -> throw FileNotFoundException("HTTP ${c.responseCode}")
                }
            } finally {
                c.disconnect()
            }
        }
    }
}

/** Unit tests run on Robolectric; they must not reach GitHub. */
internal fun isRobolectric() = Build.FINGERPRINT == "robolectric"

/** A newer version is out: download it now, later, or never for this version. */
@Composable
internal fun UpdateDialog(release: Release, current: String, onDownload: () -> Unit, onSkip: () -> Unit, onLater: () -> Unit) {
    AlertDialog(
        onDismissRequest = onLater,
        modifier = Modifier.testTag("update_dialog"),
        title = { Text(stringResource(R.string.update_title)) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.update_body, release.version, current))
                if (release.notes.isNotBlank()) {
                    Text(release.notes.take(NOTES_MAX), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { Button(onDownload, Modifier.testTag("update_download")) { Text(stringResource(R.string.update_download)) } },
        dismissButton = {
            Row {
                TextButton(onSkip, Modifier.testTag("update_skip")) { Text(stringResource(R.string.update_skip)) }
                TextButton(onLater, Modifier.testTag("update_later")) { Text(stringResource(R.string.update_later)) }
            }
        },
    )
}

private const val NOTES_MAX = 1200
