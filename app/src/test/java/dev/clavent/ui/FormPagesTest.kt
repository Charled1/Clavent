package dev.clavent.ui

import androidx.compose.foundation.layout.Column
import dev.clavent.R
import dev.clavent.backup.backupPasswordPage
import dev.clavent.futures.FuturesEnv
import dev.clavent.futures.FuturesSettings
import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.futures.InMemoryFuturesStore
import dev.clavent.futures.KeyCheck
import dev.clavent.futures.KeyStatus
import dev.clavent.memory.MemoryKind
import dev.clavent.memory.MemoryRejection
import dev.clavent.memory.MemorySaveResult
import dev.clavent.memory.UserMemory
import dev.clavent.navpaths.NavPath
import dev.clavent.navpaths.RouteState
import dev.clavent.settings.AppSettings
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.ui.futures.KeyForm
import dev.clavent.ui.memory.MemoryEditor
import dev.clavent.ui.settings.NavPathLines
import dev.clavent.ui.settings.SettingsShots
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.SayAsk
import dev.clavent.ui.theme.SayDialog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Forms are pages, a one-word question is one dialog, and both say why something was not taken. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "tr-w390dp-h900dp-xhdpi", application = ScreenshotTestApplication::class)
class FormPagesTest {
    private val screen = ComposeRenderHarness()

    @After fun close() = screen.dispose()

    private val secrets = FuturesSettingsTest.FakeSecrets()
    private val settings by lazy { FuturesSettings(FuturesSettingsTest.FakePrefs(), secrets, InMemoryFuturesStore()) }
    private val key = "k".repeat(64)
    private val secret = "a1".repeat(32)

    @Test fun aKeyIsWrittenTriedAndDeletedOnItsOwnPage() {
        var asked: Pair<String, String>? = null
        val page =
            screen.render {
                ClaventTheme(AppSettings.Theme.DARK) {
                    Column {
                        KeyForm(FuturesEnv.REAL, settings, {
                            asked = it
                            KeyStatus(KeyCheck.Ok, ipRestricted = true)
                        }) {}
                    }
                }
            }
        assertFalse("Doğrula" in screen.allTexts(page))
        screen.type(page, "API anahtarını gir", key)
        screen.type(page, "Secret değerini gir", secret)
        assertFalse("a key must not be readable on the screen", screen.allTexts(page).any { key in it || secret in it })
        screen.click(page, "Anahtarı kaydet")
        screen.assertTextShown(page, "Anahtar kayıtlı")
        assertEquals(key to secret, settings.credentials(FuturesEnv.REAL))
        assertNull(settings.credentials(FuturesEnv.DEMO))

        screen.click(page, "Doğrula")
        screen.assertTextShown(page, "Anahtar kabul edildi")
        screen.assertTextShown(page, page.getString(R.string.futures_open_binance))
        assertEquals(key to secret, asked)

        val delete = page.getString(R.string.futures_key_delete)
        screen.click(page, delete)
        assertTrue(settings.hasCredentials(FuturesEnv.REAL))
        screen.click(page, delete, onTop = true)
        screen.assertTextShown(page, page.getString(R.string.futures_key_deleted))
        assertFalse(settings.hasCredentials(FuturesEnv.REAL))
    }

    @Test fun aQuestionStaysOpenAndSaysWhyItWasNotTaken() {
        var taken: String? = null
        val page =
            screen.render {
                ClaventTheme(AppSettings.Theme.DARK) {
                    SayDialog(SayAsk("Kod", "Kodu yaz", "Tamam", most = 4), {}) {
                        taken = it.takeIf { said -> said == "1234" }
                        if (taken == null) "Bu kod değil." else null
                    }
                }
            }
        screen.type(page, "Kodu yaz", "99999")
        screen.click(page, "Tamam")
        screen.assertTextShown(page, "Bu kod değil.")
        screen.type(page, "Kodu yaz", "12345")
        screen.assertTextGone(page, "Bu kod değil.")
        screen.click(page, "Tamam")
        assertEquals("1234", taken)
    }

    @Test fun anAppIsFoundByItsNameAndAnyAppIsALineOfItsOwn() {
        val picked = mutableListOf<String?>()
        val apps = listOf(InstalledApps.App("Takvim", "com.a"), InstalledApps.App("Notlar", "com.b"))
        val page = screen.render { ClaventTheme(AppSettings.Theme.DARK) { AppPickBody(apps, "Herhangi biri", {}) { picked += it } } }
        screen.click(page, "Herhangi biri")
        screen.type(page, "Uygulama ara", "not")
        screen.assertTextGone(page, "Takvim")
        screen.click(page, "Notlar")
        screen.type(page, "Uygulama ara", "zzz")
        screen.assertTextShown(page, "Adında “zzz” geçen bir uygulama yok.")
        assertEquals(listOf(null, "com.b"), picked)
    }

    private fun way(
        id: Long,
        request: String,
        state: RouteState,
    ) = NavPath(id = id, pkg = "com.a", request = request, steps = emptyList(), createdAt = 0, lastUsedAt = System.currentTimeMillis(), state = state)

    @Test fun aSavedWayIsStoppedAndStartedAgain() {
        val said = mutableListOf<Pair<Long, RouteState>>()
        val ways = listOf(way(1, "Alarm kur", RouteState.ACTIVE), way(2, "Hava durumunu aç", RouteState.SUSPENDED))
        val page = screen.render { ClaventTheme(AppSettings.Theme.DARK) { Column { NavPathLines(ways, { "Saat" }, { w, s -> said += w.id to s }, {}, {}) } } }
        screen.click(page, page.getString(R.string.nav_suspend))
        screen.click(page, page.getString(R.string.nav_activate))
        assertEquals(listOf(1L to RouteState.SUSPENDED, 2L to RouteState.ACTIVE), said)
    }

    @Test fun aMemoryThatIsNotTakenStaysOnItsPageWithTheReason() {
        val memory = UserMemory(id = "m", kind = MemoryKind.FACT, text = "Kedisi var", createdAt = 0, updatedAt = 0)
        var saved = ""
        val page =
            screen.render {
                ClaventTheme(AppSettings.Theme.DARK) {
                    MemoryEditor(memory, {}) { _, text, _ ->
                        saved = text
                        MemorySaveResult.Rejected(MemoryRejection.SECRET_LIKE)
                    }
                }
            }
        screen.type(page, page.getString(R.string.explicit_text), "Kedisinin adı Pamuk")
        screen.click(page, page.getString(R.string.dialog_save))
        screen.assertTextShown(page, page.getString(R.string.explicit_error_secret))
        assertEquals("Kedisinin adı Pamuk", saved)
    }

    @Test fun aBackupPasswordIsLongEnoughAndWrittenTwice() {
        var given: String? = null
        val page = screen.render { ClaventTheme(AppSettings.Theme.DARK) { backupPasswordPage("Yedek", "Yedek al", true, {}) { given = String(it) } } }
        val first = page.getString(R.string.backup_password)
        val again = page.getString(R.string.backup_password_confirm)
        screen.type(page, first, "kisa")
        screen.click(page, "Yedek al")
        screen.assertTextShown(page, page.getString(R.string.backup_password_too_short))
        screen.type(page, first, "uzun-parola")
        screen.type(page, again, "uzun-parol")
        screen.click(page, "Yedek al")
        screen.assertTextShown(page, page.getString(R.string.backup_password_mismatch))
        assertNull(given)
        screen.type(page, again, "uzun-parola")
        screen.click(page, "Yedek al")
        assertEquals("uzun-parola", given)
    }

    @Test fun shots() {
        SettingsShots.shots("form-key") { Column { KeyForm(FuturesEnv.DEMO, settings, { KeyStatus(KeyCheck.Ok) }) {} } }
        SettingsShots.shots("form-app-pick") {
            AppPickBody(listOf(InstalledApps.App("Takvim", "com.a"), InstalledApps.App("Notlar", "com.b")), "Herhangi bir uygulama", {}) {}
        }
        SettingsShots.shots("form-saved-ways") {
            Column { NavPathLines(listOf(way(1, "Alarm kur", RouteState.ACTIVE), way(2, "Hava durumunu aç", RouteState.SUSPENDED)), { "Saat" }, { _, _ -> }, {}, {}) }
        }
    }
}
