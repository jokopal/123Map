package app.map123

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.core.content.edit
import java.util.Locale

/** The language 123Map speaks. English unless the user picks another one. */
enum class AppLanguage(val tag: String, @StringRes val label: Int) {
    ENGLISH("en", R.string.lang_english),
    INDONESIAN("id", R.string.lang_indonesian),
    /** Whatever the phone is set to. */
    SYSTEM("", R.string.lang_system);

    companion object {
        /** Java still calls Indonesian "in". */
        fun of(locale: Locale?): AppLanguage = when (locale?.language) {
            null, "" -> SYSTEM
            "in", "id" -> INDONESIAN
            else -> ENGLISH
        }
    }
}

/**
 * The standard per-app language. Android 13 and later keep it themselves (it can also be changed in the phone's
 * Settings > Apps > 123Map > Language), so there the system is the record. Older phones get it by wrapping each
 * context in [wrap]. The first start sets English.
 */
internal object AppLocale {
    private const val PREFS = "app"
    private const val KEY = "language"
    private const val KEY_SYSTEM_SET = "language_system_set"

    fun stored(context: Context): AppLanguage =
        AppLanguage.entries.firstOrNull { it.name == context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) } ?: AppLanguage.ENGLISH

    /** Below Android 13: the context in the chosen language. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val language = stored(base)
        if (language == AppLanguage.SYSTEM) return base
        val locale = Locale.forLanguageTag(language.tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
        return base.createConfigurationContext(config)
    }

    /**
     * Android 13 and later: on the first start the system is told English; afterwards whatever the system holds
     * (also a change made in the phone's settings) is what the settings screen shows. Returns the language in force.
     */
    fun sync(context: Context): AppLanguage {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return stored(context)
        val manager = context.getSystemService(LocaleManager::class.java) ?: return stored(context)
        if (!prefs.getBoolean(KEY_SYSTEM_SET, false)) {
            val wanted = stored(context)
            prefs.edit { putBoolean(KEY_SYSTEM_SET, true) }
            manager.applicationLocales = localesOf(wanted)
            return wanted
        }
        val now = AppLanguage.of(manager.applicationLocales.takeUnless { it.isEmpty }?.get(0))
        prefs.edit { putString(KEY, now.name) }
        return now
    }

    /** Switches the language; the screen is rebuilt in it. */
    fun set(activity: Activity, language: AppLanguage) {
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY, language.name) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.getSystemService(LocaleManager::class.java)?.applicationLocales = localesOf(language)
        } else {
            activity.recreate()
        }
    }

    private fun localesOf(language: AppLanguage): LocaleList =
        if (language == AppLanguage.SYSTEM) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(language.tag)
}
