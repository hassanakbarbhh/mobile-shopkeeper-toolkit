package com.shopkeeper.mobileshop.utils

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

object LanguageManager {
    const val LANG_ENGLISH = "en"
    const val LANG_URDU = "ur"

    fun applySavedLanguage(context: Context) {
        val code = AppPreferences.getAppLanguage(context)
        applyLanguage(code)
    }

    fun setLanguage(context: Context, languageCode: String) {
        val normalized = if (languageCode == LANG_URDU) LANG_URDU else LANG_ENGLISH
        AppPreferences.setAppLanguage(context, normalized)
        applyLanguage(normalized)
    }

    fun applyLanguage(languageCode: String) {
        val tag = if (languageCode == LANG_URDU) LANG_URDU else LANG_ENGLISH
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
    }

    fun getDisplayName(languageCode: String): String {
        return when (languageCode) {
            LANG_URDU -> "اردو (Urdu)"
            else -> "English"
        }
    }
}
