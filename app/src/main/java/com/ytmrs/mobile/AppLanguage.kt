package com.ytmrs.mobile

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import java.util.Locale

/**
 * The language of everything the app shows: English (`values/`) or Spanish, from Spain
 * (`values-es-rES/`) or Mexico (`values-es-rMX/`).
 * Logs and internal errors stay in English.
 *
 * It follows the phone unless one is chosen: in the system's per-app language settings from
 * Android 13, or through [set], which is ready for a selector of the app's own.
 */
object AppLanguage {
    private const val PREFS = "ytm_language"
    private const val KEY = "tag"

    private var app: Context? = null
    private var localized: Context? = null

    fun init(context: Context) {
        app = context
        refresh()
    }

    /**
     * Chooses "en", "es-ES" or "es-MX", or null to follow the phone again. From Android 13 the system
     * recreates the activities by itself; before it, the caller has to recreate its own.
     */
    fun set(context: Context, tag: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                tag?.let { LocaleList.forLanguageTags(it) } ?: LocaleList.getEmptyLocaleList()
        } else {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, tag).apply()
            refresh()
        }
    }

    /** Rebuilds the texts after the choice or the phone's configuration changes. */
    fun refresh() {
        val context = app ?: return
        // From Android 13 the system already applies the choice to the app's resources.
        val tag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            null
        } else {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        }
        localized = if (tag == null) {
            context
        } else {
            val configuration = Configuration(context.resources.configuration)
            configuration.setLocale(Locale.forLanguageTag(tag))
            context.createConfigurationContext(configuration)
        }
    }

    /** Empty before [init], as in unit tests, which have no resources. */
    internal fun text(@StringRes id: Int, args: Array<out Any?>): String {
        val context = localized ?: return ""
        return if (args.isEmpty()) context.getString(id) else context.getString(id, *args)
    }
}

/** A text of the app in the current language. */
fun str(@StringRes id: Int, vararg args: Any?): String = AppLanguage.text(id, args)
