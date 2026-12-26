package dev.clavent.ui.settings

import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.backup.BackupContent
import dev.clavent.backup.BackupContentState
import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.CapabilityPicks
import dev.clavent.settings.AppSettings
import dev.clavent.support.CoffeeCard
import dev.clavent.support.CoffeeView
import dev.clavent.support.StarCard
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.update.ReleaseAsset
import dev.clavent.update.ReleaseCandidate
import dev.clavent.update.UpdateUiState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pages about the app itself, with invented versions, components and values. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "tr-w390dp-h2000dp-xhdpi",
)
class AppPagesScreenshotTest {
    @Test fun appearance() =
        SettingsShots.shots("settings-appearance") {
            LookView(LookUi(AppSettings.Theme.DARK, preview = true, backupAt = 0L), LookActs())
        }

    @Test fun theme() = SettingsShots.shots("settings-theme") { AskBody(stringResource(R.string.set_appearance)) { ThemeChoiceRow(AppSettings.Theme.DARK) {} } }

    @Test fun about() =
        SettingsShots.shots("settings-about") {
            val asset = ReleaseAsset("app.apk", "https://example.com/app.apk", 1)
            val candidate = ReleaseCandidate("v9.1.0", "9.1.0", "Ana sayfa yenilendi, balon hızlandı.", asset, asset)
            AboutView("9.0.0-abc1234", 90, {
                UpdateView(UpdateUiState.Available(candidate), {}, {}, {}, {})
                UpdateModePick(AppSettings.UpdateMode.DOWNLOAD) {}
            }, {}, {}, {}) {}
        }

    @Test fun coffee() = SettingsShots.shots("settings-coffee") { CoffeeView(given = false, {}, {}) }

    @Test fun coffeeGiven() = SettingsShots.shots("settings-coffee-given") { CoffeeView(given = true, {}, {}) }

    @Test fun coffeeCard() = SettingsShots.shots("chat-coffee-card") { CoffeeCard({}, {}, {}) }

    @Test fun starCard() = SettingsShots.shots("chat-star-card") { StarCard({}) {} }

    @Test fun export() =
        SettingsShots.shots("settings-export") {
            ExportCentreContent(ExportCentreState(setOf(ExportKind.BUDGET, ExportKind.DOCTOR)), "Aralık 2026", {}) {}
        }

    @Test fun backup() =
        SettingsShots.shots("settings-backup") {
            BackupContent(BackupContentState(busy = false, includeSecrets = true, message = "Yedek yazıldı (4,2 MB)."), {}, {}) {}
        }

    @Test fun privacy() =
        SettingsShots.shots("settings-privacy") {
            val status =
                privacyStatus(
                    PrivacySnapshot(
                        screenMemoryOn = true,
                        screenLookPreviewOn = true,
                        modelProvider = "ornek",
                        modelModel = "ornek-model",
                        picks = CapabilityPicks(textToSpeech = CapabilityPick("ornek", "ses-1")),
                    ),
                )
            PrivacyContent(status, {}, {}) {}
        }

    @Test fun licences() =
        SettingsShots.shots("settings-licences") {
            LicensesContent(
                listOf(
                    LicenseEntry("Örnek Sunucu", "3.1.3", "Apache-2.0", "https://example.com/sunucu"),
                    LicenseEntry("Örnek Köprü", "5.14.0", "LGPL-2.1-or-later", "https://example.com/kopru"),
                    LicenseEntry("Örnek Motor", "24.2.1", "MIT", "https://example.com/motor"),
                    LicenseEntry("Örnek Çizgi", "1.0.0", "MIT", "https://example.com/cizgi"),
                ),
            ) {}
        }

    @Test fun feedback() =
        SettingsShots.shots("settings-feedback") {
            FeedbackContent(
                listOf(
                    stringResource(R.string.feedback_label_app) to "9.0.0 · yapı 90",
                    stringResource(R.string.feedback_label_android) to "15 (API 35)",
                    stringResource(R.string.feedback_label_device) to "Örnek Telefon",
                    stringResource(R.string.feedback_label_engine) to stringResource(R.string.diag_active),
                ),
                preparing = false,
            ) {}
        }

    @Test fun releaseNotes() =
        SettingsShots.shots("settings-release-notes") {
            ReleaseNotesView(
                parseReleaseNotes(
                    listOf(
                        "2.0.0|2026-12-20|new|Ayarlar yeni dilinde",
                        "2.0.0|2026-12-20|new|Ana sayfa günü anlatıyor",
                        "2.0.0|2026-12-20|fixed|Balon artık kapanmıyor",
                        "2.0.0|2026-12-20|security|Döngü koruması",
                        "1.1.0|2026-12-13|new|Tam ekran harita",
                    ),
                ),
                "2.0.0-abc1234",
            )
        }
}
