package app.map123

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.edit
import app.map123.core.designsystem.MapTheme
import app.map123.gnss.ntrip.NtripConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HardeningTest {
    @get:Rule val rule = createComposeRule()

    @get:Rule val tmp = TemporaryFolder()

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("gnss", Context.MODE_PRIVATE)

    private fun key(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun box(k: SecretKey = key()) = SecretBox { k }

    @Test fun secretsRoundTripAndAreBoundToTheKey() {
        val k = key()
        val sealed = box(k).seal("rahasia é")!!
        assertFalse(sealed.contains("rahasia"))
        assertNotEquals(sealed, box(k).seal("rahasia é")) // fresh IV
        assertEquals("rahasia é", box(k).open(sealed))
        assertNull(box().open(sealed)) // other phone
        assertNull(box(k).open("bukan base64 !!"))
        assertNull(box(k).open(""))
        assertNull(SecretBox { error("no keystore") }.seal("x"))
    }

    private fun gnss(b: SecretBox) = GnssController(app, CoroutineScope(Dispatchers.Unconfined + Job()), b)

    @Test fun ntripPasswordIsNeverStoredPlain() {
        val b = box()
        gnss(b).connectNtrip(NtripConfig("caster", 2101, "MP", "u", "s3cret-pass"))
        assertFalse(prefs.all.values.any { it.toString().contains("s3cret-pass") })
        assertEquals("s3cret-pass", gnss(b).ntripProfile.value!!.password)
        assertEquals("", gnss(box()).ntripProfile.value!!.password)
        gnss(SecretBox { error("no keystore") }).connectNtrip(NtripConfig("caster", 2101, "MP", "u", "other-pass"))
        assertFalse(prefs.all.values.any { it.toString().contains("other-pass") })
    }

    @Test fun oldPlainPasswordIsMoved() {
        prefs.edit { putString("ntrip_host", "caster"); putString("ntrip_pass", "lama") }
        val b = box()
        assertEquals("lama", gnss(b).ntripProfile.value!!.password)
        assertNull(prefs.getString("ntrip_pass", null))
        assertEquals("lama", gnss(b).ntripProfile.value!!.password)
    }

    @Test fun antennaHeightIsKeptPerReceiver() {
        val p = ReceiverProfiles(app.getSharedPreferences("receivers", Context.MODE_PRIVATE))
        assertNull(p.antennaHeight("INTERNAL"))
        p.saveAntennaHeight("INTERNAL", 0.0)
        p.saveAntennaHeight("BLUETOOTH:AA", 2.015)
        assertEquals(0.0, p.antennaHeight("INTERNAL")!!, 0.0)
        assertEquals(2.015, p.antennaHeight("BLUETOOTH:AA")!!, 0.0)
    }

    @Test fun crashesAreKeptOnlyWhenAsked() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        try {
            var on = false
            val passed = mutableListOf<Throwable>()
            Thread.setDefaultUncaughtExceptionHandler { _, e -> passed += e }
            val reports = CrashReports(tmp.root) { on }
            reports.install()
            val boom = IllegalStateException("boom")
            fun crash() = Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), boom)
            crash()
            assertNull(reports.pending())
            on = true
            crash()
            assertTrue(reports.pending()!!.contains("IllegalStateException: boom"))
            assertEquals(listOf<Throwable>(boom, boom), passed) // the system still sees it
            reports.delete()
            assertNull(reports.pending())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test fun settingsSwitchAndLicences() {
        var prefs = AppPrefs()
        var licences = false
        rule.setContent { MapTheme { SettingsDialog(prefs, { prefs = it }, { licences = true }) {} } }
        rule.onNodeWithTag("set_crash").performScrollTo().performClick()
        assertTrue(prefs.crashReports)
        rule.onNodeWithTag("set_licenses").performScrollTo().performClick()
        assertTrue(licences)
        val store = app.getSharedPreferences("app", Context.MODE_PRIVATE)
        AppSettings(store).save(prefs)
        assertTrue(AppSettings(store).prefs.value.crashReports)
    }

    @Test fun everyLicenceTextIsInTheApp() {
        for (f in LICENSE_FILES) assertTrue(f, app.assets.open("licenses/$f").use { it.readBytes() }.size > 300)
        rule.setContent { MapTheme { LicensesDialog {} } }
        rule.onNodeWithTag("licenses").assertIsDisplayed()
    }

    @Test fun crashDialogShowsTheReport() {
        val log = mutableListOf<String>()
        rule.setContent { MapTheme { CrashDialog("Trace 42", { log += "share" }, { log += "delete" }) } }
        rule.onNodeWithText("Trace 42").assertExists()
        rule.onNodeWithTag("crash_share").performClick()
        rule.onNodeWithTag("crash_delete").performClick()
        assertEquals(listOf("share", "delete"), log)
    }
}
