package dev.clavent.ui

import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunRequest
import dev.clavent.automation.TaskRunState
import dev.clavent.automation.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Stitch 48 (Clavent'un hatırlatmaları): the pure list/grouping behind the Automation screen's cards. */
class RemindersLogicTest {
    private fun task(
        id: String = "t-${++idCounter}",
        name: String,
        enabled: Boolean = true,
        prompt: String = "",
    ): AgentTask =
        AgentTask(
            id = id,
            name = name,
            prompt = prompt,
            trigger = Trigger("daily", time = "08:00"),
            enabled = enabled,
        )

    private companion object {
        var idCounter = 0
    }

    @Test fun `enabled tasks come first by name, paused after, fill-in copies hidden`() {
        val tasks =
            listOf(
                task(name = "Zeytin", enabled = true),
                task(name = "armut", enabled = false),
                task(id = "fill-123", name = "Aaa gizli", enabled = true),
                task(name = "Biber", enabled = true),
                task(name = "Çilek", enabled = false),
            )
        val sections = reminderSections(tasks)
        assertEquals(listOf(ReminderGroup.ACTIVE, ReminderGroup.PAUSED), sections.map { it.group })
        assertEquals(listOf("Biber", "Zeytin"), sections[0].tasks.map { it.name })
        assertEquals(listOf("armut", "Çilek"), sections[1].tasks.map { it.name })
    }

    @Test fun `empty and paused-only lists drop the empty section`() {
        assertEquals(emptyList<ReminderSection>(), reminderSections(emptyList()))
        val pausedOnly = listOf(task(name = "Bir", enabled = false))
        val sections = reminderSections(pausedOnly)
        assertEquals(listOf(ReminderGroup.PAUSED), sections.map { it.group })
        assertEquals(listOf("Bir"), sections.single().tasks.map { it.name })
    }

    @Test fun `active count counts enabled visible tasks only`() {
        val tasks =
            listOf(
                task(name = "A", enabled = true),
                task(name = "B", enabled = true),
                task(name = "C", enabled = false),
                task(id = "fill-9", name = "D", enabled = true),
            )
        assertEquals(2, reminderActiveCount(tasks))
        assertEquals(0, reminderActiveCount(emptyList()))
    }

    @Test fun `checks today counts ledger runs created on that date in the zone`() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 13)

        fun run(
            id: String,
            at: String,
        ): QueuedTaskRun =
            QueuedTaskRun(
                id = id,
                taskId = "t1",
                request = TaskRunRequest(id = "t1", name = "Görev", prompt = "Yap", model = ""),
                state = TaskRunState.SUCCEEDED,
                createdAt = Instant.parse(at).toEpochMilli(),
            )
        val runs =
            listOf(
                run("r1", "2026-12-13T00:00:00Z"),
                run("r2", "2026-12-13T23:59:59Z"),
                run("r3", "2026-12-12T23:59:59Z"),
                run("r4", "2026-12-14T00:00:00Z"),
            )
        assertEquals(2, reminderChecksToday(runs, today, zone))
        assertEquals(0, reminderChecksToday(emptyList(), today, zone))
        // 22:00 UTC on the 12th is already 01:00 on the 13th in Istanbul (UTC+3).
        val lateRun = listOf(run("r5", "2026-12-12T22:00:00Z"))
        assertEquals(1, reminderChecksToday(lateRun, today, ZoneId.of("Europe/Istanbul")))
        assertEquals(0, reminderChecksToday(lateRun, today, zone))
    }

    @Test fun `card footnote texts are the first non-blank lines, trimmed`() {
        val task =
            task(
                name = "Görev",
                prompt = "\n  İlk satır  \nİkinci satır",
            ).copy(condition = "  fiyat düşerse  ", lastResult = "96.420$\nönceki")
        assertEquals("İlk satır", reminderPromptLine(task))
        assertEquals("fiyat düşerse", reminderConditionText(task))
        assertEquals("96.420$", reminderLastText(task))
        val bare = task(name = "Boş", prompt = "  ").copy(condition = " ", lastResult = "\n")
        assertNull(reminderPromptLine(bare))
        assertNull(reminderConditionText(bare))
        assertNull(reminderLastText(bare))
    }

    @Test fun `agent tasks list separately from user tasks`() {
        val tasks =
            listOf(
                task(name = "Kendi işim", enabled = true),
                task(name = "Ajan işi", enabled = true).copy(origin = "agent"),
                task(name = "Ajan durağan", enabled = false).copy(origin = "agent"),
                task(name = "Benim durağan", enabled = false),
            )
        val sections = reminderSections(tasks)
        assertEquals(
            listOf(ReminderGroup.ACTIVE, ReminderGroup.AGENT, ReminderGroup.PAUSED),
            sections.map { it.group },
        )
        assertEquals(listOf("Kendi işim"), sections[0].tasks.map { it.name })
        assertEquals(listOf("Ajan durağan", "Ajan işi"), sections[1].tasks.map { it.name })
        assertEquals(listOf("Benim durağan"), sections[2].tasks.map { it.name })
        assertEquals(dev.clavent.R.string.auto_agent_section, reminderSectionHeaderRes(ReminderGroup.AGENT))
        assertEquals(dev.clavent.R.string.reminders_paused, reminderSectionHeaderRes(ReminderGroup.PAUSED))
        assertNull(reminderSectionHeaderRes(ReminderGroup.ACTIVE))
    }

    @Test fun `skip reason codes map to localized strings`() {
        assertEquals(dev.clavent.R.string.wake_skip_budget_runs, reminderSkipReasonRes("budget_runs"))
        assertEquals(dev.clavent.R.string.wake_skip_budget_alarms, reminderSkipReasonRes("budget_alarms"))
        assertEquals(dev.clavent.R.string.wake_skip_min_gap, reminderSkipReasonRes("min_gap"))
        assertEquals(dev.clavent.R.string.wake_skip_quiet, reminderSkipReasonRes("quiet"))
        assertEquals(dev.clavent.R.string.wake_skip_battery, reminderSkipReasonRes("battery"))
        assertEquals(dev.clavent.R.string.wake_skip_screen_off, reminderSkipReasonRes("screen_off"))
        assertEquals(dev.clavent.R.string.wake_skip_expired, reminderSkipReasonRes("expired"))
        assertNull(reminderSkipReasonRes(null))
        assertNull(reminderSkipReasonRes("bilinmeyen"))
    }
}
