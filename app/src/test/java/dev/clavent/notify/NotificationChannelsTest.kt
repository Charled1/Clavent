package dev.clavent.notify

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** E3: the Notifications page lists the app's real channels, as the notifiers create them (spec "Davranış"). */
class NotificationChannelsTest {
    private val kinds = NotificationChannels.kinds.associateBy { it.id }

    @Test
    fun `every user-facing channel is listed once`() {
        assertEquals(
            listOf("approvals", "tasks", "working", "reminders", "replies", "proactive", "suggestions", "futures_approval", "futures", "invest", "budget", "health", "health_danger", "sports", "sports_live"),
            NotificationChannels.kinds.map { it.id },
        )
        assertEquals(listOf("approvals", "tasks", "working", "reminders"), NotificationChannels.kinds.filter { it.task }.map { it.id })
    }

    @Test
    fun `quiet hours silence results, progress, proactive, suggestions, budget limits and sports only`() {
        assertEquals(setOf("tasks", "working", "proactive", "suggestions", "budget", "sports", "sports_live"), NotificationChannels.kinds.filter { it.quietable }.map { it.id }.toSet())
    }

    @Test
    fun `importance mirrors the notifiers`() {
        assertEquals(NotificationManager.IMPORTANCE_HIGH, kinds.getValue("approvals").importance)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, kinds.getValue("futures_approval").importance)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, kinds.getValue("health_danger").importance)
        assertEquals(NotificationManager.IMPORTANCE_LOW, kinds.getValue("working").importance)
        assertEquals(NotificationManager.IMPORTANCE_LOW, kinds.getValue("suggestions").importance)
        assertTrue(kinds.getValue("working").mute && !kinds.getValue("working").badge)
        assertTrue(kinds.getValue("suggestions").mute)
        assertEquals(NotificationManager.IMPORTANCE_LOW, kinds.getValue("sports_live").importance)
        assertTrue(kinds.getValue("sports_live").mute && !kinds.getValue("sports_live").badge)
        listOf("tasks", "reminders", "replies", "proactive", "futures", "invest", "budget", "health", "sports").forEach {
            assertEquals(it, NotificationManager.IMPORTANCE_DEFAULT, kinds.getValue(it).importance)
        }
    }

    @Test
    fun `each id is the one its notifier posts on`() {
        val src = "src/main/java/dev/clavent/"
        // approvals lives in :policy since the G2/A1 extraction.
        val approvalsSrc = File("../policy/src/main/java/dev/clavent/policy/ApprovalCenter.kt")
        assertTrue("approvals in :policy", approvalsSrc.readText().contains("= \"approvals\""))
        // tasks/reminders live in :automation since the extraction (G2/A1).
        val tasksSrc = File("../automation/src/main/java/dev/clavent/automation/TaskRunner.kt")
        assertTrue("tasks in :automation", tasksSrc.readText().contains("= \"tasks\""))
        assertTrue("reminders in :automation", tasksSrc.readText().contains("= \"reminders\""))
        // proactive lives in :proactive since the G2/A1 extraction.
        val proactiveSrc = File("../proactive/src/main/java/dev/clavent/proactive/ProactiveNotifier.kt")
        assertTrue("proactive in :proactive", proactiveSrc.readText().contains("= \"proactive\""))
        mapOf(
            "working" to "quick/WorkingNotifier.kt",
            "replies" to "quick/ReplyNotifier.kt",
            "suggestions" to "assistant/SuggestionNotifier.kt",
            "futures" to "futures/FuturesNotifier.kt",
            "futures_approval" to "futures/FuturesNotifier.kt",
            "invest" to "invest/InvestNotifier.kt",
            "budget" to "budget/BudgetNotifier.kt",
            "health" to "health/MedNotifier.kt",
            "sports" to "sports/SportsNotifier.kt",
            "sports_live" to "sports/SportsNotifier.kt",
        ).forEach { (id, file) -> assertTrue("$id in $file", File(src + file).readText().contains("= \"$id\"")) }
    }
}
