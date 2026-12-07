package app.map123

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class UpdateCheckTest {
    private val json = """
        {"tag_name":"v1.1.0","name":"123Map 1.1.0","html_url":"https://github.com/o/r/releases/tag/v1.1.0","body":"Fixes",
         "draft":false,"prerelease":false,
         "assets":[{"name":"notes.txt","browser_download_url":"https://x/notes.txt"},{"name":"123Map-1.1.0.apk","browser_download_url":"https://x/123Map-1.1.0.apk"}]}
    """.trimIndent()

    private val store = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("update-test", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
    private var clock = 1_000_000_000L

    private fun checker(current: String = "1.0.0", fetch: suspend () -> String? = { json }) = UpdateChecker(store, current, { clock }, fetch)

    @Test fun versionsCompareByNumber() {
        assertTrue(isNewer("v1.0.1", "1.0.0"))
        assertTrue(isNewer("1.10.0", "1.9.9"))
        assertTrue(isNewer("v2", "1.99.99"))
        assertFalse(isNewer("v1.0.0", "1.0.0"))
        assertFalse(isNewer("1.0.0", "1.0.0-beta"))
        assertFalse(isNewer("0.9.0", "1.0.0"))
    }

    @Test fun releaseIsReadWithItsApk() {
        val r = parseRelease(json)!!
        assertEquals("1.1.0", r.version)
        assertEquals("https://x/123Map-1.1.0.apk", r.apk)
        assertEquals("Fixes", r.notes)
        assertNull(parseRelease(json.replace("\"draft\":false", "\"draft\":true")))
        assertNull(parseRelease("not json"))
    }

    @Test fun newerReleaseIsOffered() = runBlocking {
        val r = checker().check(manual = false)
        assertEquals("v1.1.0", (r as UpdateResult.Available).release.tag)
    }

    @Test fun automaticCheckRunsOncePerDay() = runBlocking {
        var calls = 0
        val c = checker { calls++; json }
        c.check(manual = false)
        assertNull(c.check(manual = false))
        assertEquals(1, calls)
        clock += 25 * 60 * 60 * 1000L
        c.check(manual = false)
        assertEquals(2, calls)
        // From the settings it always asks.
        c.check(manual = true)
        assertEquals(3, calls)
    }

    @Test fun skippedVersionStaysQuietUntilAskedFor() = runBlocking {
        val c = checker()
        c.skip(parseRelease(json)!!)
        assertNull(c.check(manual = false))
        assertTrue(c.check(manual = true) is UpdateResult.Available)
    }

    @Test fun answersWhenUpToDateOrOffline() = runBlocking {
        assertEquals(UpdateResult.UpToDate, checker(current = "1.1.0").check(manual = true))
        assertNull(checker(current = "1.1.0").check(manual = false).also { clock += 1 })
        assertEquals(UpdateResult.UpToDate, checker { null }.check(manual = true))
        assertEquals(UpdateResult.Failed, checker { throw IOException("offline") }.check(manual = true))
        clock += 25 * 60 * 60 * 1000L
        assertNull(checker { throw IOException("offline") }.check(manual = false))
    }
}
