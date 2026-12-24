package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.Trigger
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Stitch 48 ("Clavent'un hatırlatmaları") visual lock (ADR-0060): the Automation screen's reminder
 * cards and summary pill with mockup-shaped fixture tasks, dark theme. Record:
 * ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class RemindersScreenshotTest {
    @Test fun remindersList() {
        captureRoboImage(java.io.File("src/test/screenshots/reminders-stitch48.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(390.dp).background(Cp.colors.bgBase)) {
                    Column {
                        CpTopBar(
                            stringResource(R.string.reminders_title),
                            subtitle = stringResource(R.string.reminders_subtitle),
                            leading = {
                                CpIconButton(
                                    CpIcons.ArrowBack,
                                    stringResource(R.string.back),
                                    {},
                                    tint = Cp.colors.labelPrimary,
                                )
                            },
                            actions = {
                                CpIconButton(
                                    CpIcons.Plus,
                                    stringResource(R.string.auto_new),
                                    {},
                                    tint = Cp.colors.labelPrimary,
                                )
                            },
                        )
                        Column(
                            Modifier.padding(Space.lg),
                            verticalArrangement = Arrangement.spacedBy(Space.lg),
                        ) {
                            fixtureTasks().forEach { task ->
                                ReminderCard(task, running = false, canRun = true, actions = noOpActions())
                            }
                            ReminderSummaryPill(
                                stringResource(
                                    R.string.reminders_summary,
                                    reminderActiveCount(fixtureTasks()),
                                    CHECKS_TODAY,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun noOpActions(): ReminderCardActions {
        return ReminderCardActions(onEdit = {}, onRun = {}, onDelete = {}, onToggle = {})
    }

    /** The mockup's four controls as stored tasks: name, prompt, trigger, last result, condition. */
    private fun fixtureTasks(): List<AgentTask> =
        listOf(
            AgentTask(
                id = "demo-btc",
                name = "BTC 100.000$'ı geçerse haber ver",
                prompt = "BTC 100 bin doları geçerse haber ver",
                trigger = Trigger("interval", minutes = 15),
                condition = "fiyat 100.000$'ın üstündeyse",
                lastResult = "96.420$",
            ),
            AgentTask(
                id = "demo-kargo",
                name = "Kargo teslim edilince bildir",
                prompt = "Kargom gelince haber ver",
                trigger = Trigger("interval", minutes = 60),
                lastResult = "\"Yolda\"",
            ),
            AgentTask(
                id = "demo-mac",
                name = "Fenerbahçe maçı başlamadan 30 dk önce özet",
                prompt = "Maçları kaçırmak istemiyorum",
                trigger = Trigger("weekly", time = "19:30", days = listOf(6)),
            ),
            AgentTask(
                id = "demo-fatura",
                name = "Elektrik faturası gelince bütçeye ekle",
                prompt = "Faturaları otomatik işle",
                trigger = Trigger("notification", contains = "fatura"),
            ),
        )

    private companion object {
        const val CHECKS_TODAY = 37
    }
}
