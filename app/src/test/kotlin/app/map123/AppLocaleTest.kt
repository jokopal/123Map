package app.map123

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppLocaleTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun indonesianPhone(): Context =
        context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag("id")) })

    @Test fun javaAndBcpIndonesianAreTheSame() {
        assertEquals(AppLanguage.INDONESIAN, AppLanguage.of(Locale("in")))
        assertEquals(AppLanguage.INDONESIAN, AppLanguage.of(Locale.forLanguageTag("id-ID")))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.of(Locale.UK))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.of(null))
    }

    @Test fun englishByDefault() {
        context.getSharedPreferences("app", Context.MODE_PRIVATE).edit().clear().commit()
        assertEquals(AppLanguage.ENGLISH, AppLocale.stored(context))
    }

    /** Below Android 13 the wrapped context speaks the chosen language, whatever the phone speaks. */
    @Config(sdk = [28])
    @Test fun olderPhonesGetTheChosenLanguage() {
        val phone = indonesianPhone()
        assertEquals("Bahasa", phone.getString(R.string.set_language))
        phone.getSharedPreferences("app", Context.MODE_PRIVATE).edit().clear().commit()
        assertEquals("Language", AppLocale.wrap(phone).getString(R.string.set_language))
        phone.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString("language", "SYSTEM").commit()
        assertEquals("Bahasa", AppLocale.wrap(phone).getString(R.string.set_language))
        phone.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString("language", "INDONESIAN").commit()
        assertEquals("Bahasa", AppLocale.wrap(phone).getString(R.string.set_language))
        Locale.setDefault(Locale.US)
    }

    /** Android 13+: the first start hands English to the system; later the system's choice is what counts. */
    @Test fun firstStartTellsTheSystemEnglish() {
        context.getSharedPreferences("app", Context.MODE_PRIVATE).edit().clear().commit()
        assertEquals(AppLanguage.ENGLISH, AppLocale.sync(context))
        val manager = context.getSystemService(android.app.LocaleManager::class.java)
        assertEquals("en", manager.applicationLocales[0].language)
        manager.applicationLocales = android.os.LocaleList.forLanguageTags("id")
        assertEquals(AppLanguage.INDONESIAN, AppLocale.sync(context))
        assertEquals(AppLanguage.INDONESIAN, AppLocale.stored(context))
        manager.applicationLocales = android.os.LocaleList.getEmptyLocaleList()
    }
}
