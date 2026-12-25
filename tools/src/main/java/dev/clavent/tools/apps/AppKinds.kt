package dev.clavent.tools.apps

import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import java.util.Locale

/**
 * What people call an app by its use, whatever its maker calls it: "Hesap Makinesi" is "Hesaplayıcı" on one phone and
 * "Calculator" on another. Android itself knows which app does it, so no brand or package is written down here.
 */
internal object AppKinds {
    private class Kind(
        val names: Set<String>,
        val opens: () -> Intent,
    )

    private fun category(category: String) = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category).selector ?: Intent()

    private val kinds =
        listOf(
            Kind(setOf("hesap makinesi", "hesaplayici", "calculator")) { category(Intent.CATEGORY_APP_CALCULATOR) },
            Kind(setOf("takvim", "ajanda", "calendar")) { category(Intent.CATEGORY_APP_CALENDAR) },
            Kind(setOf("rehber", "kisiler", "contacts")) { category(Intent.CATEGORY_APP_CONTACTS) },
            Kind(setOf("e-posta", "eposta", "posta", "email", "e-mail", "mail")) { category(Intent.CATEGORY_APP_EMAIL) },
            Kind(setOf("galeri", "fotograflar", "gallery", "photos")) { category(Intent.CATEGORY_APP_GALLERY) },
            Kind(setOf("harita", "haritalar", "maps")) { category(Intent.CATEGORY_APP_MAPS) },
            Kind(setOf("mesajlar", "sms", "messages")) { category(Intent.CATEGORY_APP_MESSAGING) },
            Kind(setOf("muzik", "music")) { category(Intent.CATEGORY_APP_MUSIC) },
            Kind(setOf("dosyalar", "dosya yoneticisi", "files", "file manager")) { category(Intent.CATEGORY_APP_FILES) },
            Kind(setOf("tarayici", "internet", "browser")) { Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE) },
            Kind(setOf("saat", "alarm", "clock")) { Intent(AlarmClock.ACTION_SHOW_ALARMS) },
            Kind(setOf("kamera", "camera")) { Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA) },
            Kind(setOf("telefon", "arama", "phone", "dialer")) { Intent(Intent.ACTION_DIAL) },
            Kind(setOf("ayarlar", "settings")) { Intent(Settings.ACTION_SETTINGS) },
        )

    /** An intent that only the app of that kind answers, or null when [name] is no such word. */
    fun intentFor(name: String): Intent? {
        val word = fold(name).removeSuffix(" uygulamasi").removeSuffix(" app").trim()
        return kinds.firstOrNull { word in it.names }?.opens?.invoke()
    }

    /** Lower case without the letters a hurried writer leaves out: "Müzik" and "muzik" are the same word. */
    fun fold(text: String): String =
        text.trim().lowercase(Locale("tr", "TR")).map { FOLDED[it] ?: it }.joinToString("")

    private val FOLDED = mapOf('ı' to 'i', 'ş' to 's', 'ğ' to 'g', 'ü' to 'u', 'ö' to 'o', 'ç' to 'c', 'â' to 'a', 'î' to 'i', 'û' to 'u')
}
