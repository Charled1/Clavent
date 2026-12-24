package dev.clavent.settings

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList

/**
 * Tasarım 5 · Ayarlar "Uygulama dili": the app's own language, apart from the phone's (Android 13+; the system keeps the
 * choice). "" follows the phone. Older phones do not show the row.
 */
object AppLanguage {
    val CHOICES = listOf("", "tr", "en")

    fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun current(context: Context): String {
        if (!supported()) return ""
        val tags = context.getSystemService(LocaleManager::class.java)?.applicationLocales?.toLanguageTags().orEmpty()
        return CHOICES.firstOrNull { it.isNotEmpty() && tags.startsWith(it) } ?: ""
    }

    fun set(
        context: Context,
        tag: String,
    ) {
        if (!supported()) return
        context.getSystemService(LocaleManager::class.java)?.applicationLocales =
            if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
    }
}
