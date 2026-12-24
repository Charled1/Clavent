package dev.clavent.ui

import androidx.compose.foundation.layout.Column
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.Trigger
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/**
 * Reminder card behaviour (replaces the old source-text scans): an agent task's card shows the
 * agent badge, its prompt/condition footnotes and the localized skip reason; a screen built from
 * [reminderSections] shows every section's tasks; all reminder strings resolve in both languages.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class RemindersCardBehaviourTest {
    private val harness = ComposeRenderHarness()

    @After fun tearDown() = harness.dispose()

    private val actions = ReminderCardActions(onEdit = {}, onRun = {}, onDelete = {}, onToggle = {})

    private fun task(
        name: String,
        enabled: Boolean = true,
        origin: String = "user",
    ) = AgentTask(
        id = "t-$name",
        name = name,
        prompt = "İlk satır\nİkinci satır",
        trigger = Trigger("daily", time = "08:00"),
        enabled = enabled,
        origin = origin,
        condition = "fiyat düşerse",
        lastSkipReason = "budget_runs",
    )

    @Test fun `an agent task card shows the badge, footnotes and the skip reason`() {
        val context: android.content.Context = org.robolectric.RuntimeEnvironment.getApplication()
        val activity =
            harness.render {
                ReminderCard(task("Ajan işi", origin = "agent"), running = false, canRun = true, actions = actions)
            }
        harness.assertTextShown(activity, "Ajan işi")
        harness.assertTextShown(activity, context.getString(R.string.auto_agent_badge))
        harness.assertTextShown(
            activity,
            context.getString(R.string.reminders_last_skip, context.getString(R.string.wake_skip_budget_runs)),
        )
        harness.assertTextShown(activity, "İlk satır")
        harness.assertTextShown(activity, context.getString(R.string.reminders_condition, "fiyat düşerse"))
    }

    @Test fun `cards built from the reminder sections show the active, agent and paused tasks`() {
        val tasks =
            listOf(
                task("Benim işim"),
                task("Ajan işi", origin = "agent"),
                task("Durağan iş", enabled = false),
            )
        val sections = reminderSections(tasks)
        val activity =
            harness.render {
                Column {
                    sections.forEach { section ->
                        section.tasks.forEach { t ->
                            ReminderCard(t, running = false, canRun = true, actions = actions)
                        }
                    }
                }
            }
        harness.assertTextShown(activity, "Benim işim")
        harness.assertTextShown(activity, "Ajan işi")
        harness.assertTextShown(activity, "Durağan iş")
    }

    @Test fun `reminder strings resolve in both languages with different words`() {
        val en = localizedContext(Locale.ENGLISH)
        val tr = localizedContext(Locale("tr"))
        val names =
            listOf(
                "reminders_title",
                "reminders_subtitle",
                "reminders_paused",
                "reminders_last",
                "reminders_condition",
                "reminders_summary",
                "auto_agent_section",
                "auto_agent_badge",
                "reminders_last_skip",
                "wake_skip_budget_runs",
                "wake_skip_budget_alarms",
                "wake_skip_min_gap",
                "wake_skip_quiet",
                "wake_skip_battery",
                "wake_skip_screen_off",
                "wake_skip_expired",
            )
        names.forEach { name ->
            val id = R.string::class.java.getField(name).getInt(null)
            val e = en.getString(id)
            val t = tr.getString(id)
            assertTrue("blank en text for $name", e.isNotBlank())
            assertTrue("blank tr text for $name", t.isNotBlank())
            assertTrue("tr falls back to en for $name", t != e)
        }
    }
}
