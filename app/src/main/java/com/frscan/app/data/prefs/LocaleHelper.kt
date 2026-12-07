package com.frscan.app.data.prefs

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale

object LocaleHelper {
    private const val PREFS_NAME = "frscan_locale_sync"
    private const val KEY_LANGUAGE = "language"

    fun saveLanguageSync(context: Context, language: AppLanguage) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, language.name)
            .commit()
    }

    fun getSavedLanguageSync(context: Context): AppLanguage {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, AppLanguage.SYSTEM.name)
        return raw?.let { runCatching { AppLanguage.valueOf(it) }.getOrNull() } ?: AppLanguage.SYSTEM
    }

    fun wrapContext(base: Context): Context {
        val lang = getSavedLanguageSync(base)
        if (lang == AppLanguage.SYSTEM) {
            val systemLocale = Resources.getSystem().configuration.locales.let { list ->
                if (!list.isEmpty) list[0] else Locale.getDefault()
            }
            Locale.setDefault(systemLocale)
            return base
        }

        val locale = when (lang) {
            AppLanguage.AR -> Locale("ar")
            AppLanguage.EN -> Locale("en")
            AppLanguage.SYSTEM -> return base
        }
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
            setLayoutDirection(locale)
        }
        return base.createConfigurationContext(config)
    }
}
