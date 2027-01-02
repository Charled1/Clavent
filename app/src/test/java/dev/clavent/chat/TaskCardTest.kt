package dev.clavent.chat

import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunRequest
import dev.clavent.automation.TaskRunState
import dev.clavent.policy.Refusal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** I/8: the task card, its end-of-turn summary and the work tray. */
class TaskCardTest {
    /** Seen on the phone 2026-12-26: a list written at the end of a 34-second job said the job took five. */
    @Test fun theClockIsThatOfTheTurnAndTheListIsReadable() {
        assertTrue("taskSinceAt.value = turnStartedAt" in File("src/main/java/dev/clavent/chat/ChatRunEvents.kt").readText())
        val list = Json.parseToJsonElement("""{"todos":[{"content":"Aç","status":"completed"},{"content":"Hesapla","status":"pending"}]}""").jsonObject
        assertEquals("Aç › Hesapla", StreamParser.summarize(list))
    }

    private fun needsCheck(vararg items: ChatItem) = turnEvidence(items.toList()).needsCheck

    @Test fun uncertainWriteOverridesCompletedStepsOnlyWithinItsTurn() {
        val tool = ChatItem.Tool("1", "write", "", "ran\neffect: UNKNOWN, verification: CONTRADICTED")
        val next = ChatItem.User("2", "next")
        assertEquals(true, needsCheck(tool, next.copy(queued = true)))
        assertEquals(false, needsCheck(tool, next))
        assertEquals(false, needsCheck(ChatItem.Assistant("3", "effect: UNKNOWN")))
        assertEquals(false, needsCheck(tool.copy(result = "effect: CHANGED, verification: VERIFIED")))
        assertEquals(true, needsCheck(tool.copy(result = "effect: CHANGED, verification: UNVERIFIED")))
        val summary = ChatItem.TaskSummary("4", emptyList(), 2, 2, false, 0, needsCheck = true)
        assertEquals(SummaryKind.CHECK, summary.kind)
        assertEquals(SummaryKind.STOPPED, summary.copy(stopped = true).kind)
    }

    @Test fun failedAttemptsAndMissingResultsCannotCompleteAList() {
        val failed = ChatItem.Tool("1", "open", "", "effect: FAILED", isError = true)
        val recovered = ChatItem.Tool("2", "open", "", "effect: SWITCHED_APP, verification: VERIFIED")
        assertEquals(true, needsCheck(failed))
        assertEquals(true, needsCheck(recovered.copy(result = null)))
        assertEquals(false, needsCheck(failed, recovered))
        assertEquals(true, needsCheck(recovered, failed))
        assertEquals(true, needsCheck(failed, recovered.copy(name = "read")))
        assertEquals(true, needsCheck(failed.copy(result = "effect: UNKNOWN"), recovered))
    }

    @Test fun aCallThatNeverRanLeavesNoResultToCheck() {
        val look = ChatItem.Tool("1", "web_fetch", "", "Nil 6650 km")
        val refused = ChatItem.Tool("2", "bash", "", "Error: The call to \"bash\" was not run: only this call was refused by a fixed safety rule", isError = true)
        val broken = ChatItem.Tool("3", "write", "", "disk full", isError = true)
        assertEquals(true, onlyRefused(listOf(look, refused)))
        assertEquals(false, onlyRefused(listOf(look)))
        val unanswered = ChatItem.Tool("4", "sms_send", "", Refusal.NOT_ANSWERED.message("sms_send") + "\n\neffect: NEEDS_USER", isError = true)
        assertEquals("a question nobody answered did nothing", true, onlyRefused(listOf(look, unanswered)))
        assertEquals("a real failure keeps its warning", false, onlyRefused(listOf(refused, broken)))
        assertEquals("words of a tool that ran prove nothing", false, onlyRefused(listOf(refused.copy(result = "exit 1: " + refused.result))))
    }

    @Test fun theAgentsOwnCheckClosesTheQuestionAndShowsItsDoubts() {
        val doubt = ChatItem.Tool("1", "radio_set", "", "on\n\neffect: CHANGED, verification: UNVERIFIED")
        val lost = ChatItem.Tool("2", "screen_tap", "")
        val done = ChatItem.Tool("3", "task_done", "", "Task closed as done (on).\n\nself-check: confirmed")
        assertEquals(false, needsCheck(doubt, lost, done))
        assertEquals(true, needsCheck(doubt, done, lost))
        val open = turnEvidence(listOf(doubt, done.copy(result = "Task closed.\n\nself-check: unconfirmed: Wi-Fi")))
        assertEquals(true, open.needsCheck)
        assertEquals("Wi-Fi", open.selfCheck?.unconfirmed)
    }

    private fun step(
        text: String,
        state: StepState,
    ) = Step(text, state)

    private val five =
        listOf(
            step("WhatsApp'ı aç", StepState.DONE),
            step("Sohbeti bul", StepState.DONE),
            step("Mesajı yaz", StepState.ACTIVE),
            step("Gönder", StepState.PENDING),
            step("Kontrol et", StepState.PENDING),
        )

    @Test fun `todo write carries the step texts and states`() {
        val ev =
            Json.parseToJsonElement(
                """{"type":"todo/write","data":{"todos":[{"content":"a","status":"completed"},""" +
                    """{"content":"b","status":"in_progress"},{"content":"c","status":"pending"}]}}""",
            ).jsonObject
        val steps = DshEventMapper.map("s", ev).single() as StreamEvent.Steps
        assertEquals(1, steps.done)
        assertEquals(3, steps.total)
        assertEquals(listOf(step("a", StepState.DONE), step("b", StepState.ACTIVE), step("c", StepState.PENDING)), steps.items)
    }

    @Test fun `the active step is the one in progress, else the first pending`() {
        assertEquals("Mesajı yaz", activeStep(five))
        assertEquals("Gönder", activeStep(five.map { if (it.state == StepState.ACTIVE) it.copy(state = StepState.DONE) else it }))
        assertNull(activeStep(five.map { it.copy(state = StepState.DONE) }))
    }

    @Test fun `a short list shows every step`() {
        assertEquals(FoldedSteps(0, five), foldSteps(five))
    }

    @Test fun `a long list folds finished steps into one count`() {
        val long = (1..5).map { step("d$it", StepState.DONE) } + step("a", StepState.ACTIVE) + step("p", StepState.PENDING)
        val folded = foldSteps(long, max = 6)
        assertEquals(5, folded.doneHidden)
        assertEquals(listOf(step("a", StepState.ACTIVE), step("p", StepState.PENDING)), folded.shown)
    }

    @Test fun `a finished turn with a list leaves a summary`() {
        val s = taskSummary("k", StreamEvent.Steps(2, 5, five), startedAt = 1_000, now = 101_000, stopped = true)!!
        assertEquals(five, s.items)
        assertEquals(true, s.stopped)
        assertEquals(100_000, s.elapsedMs)
    }

    @Test fun `a summary is done only when every step finished and nobody stopped it`() {
        fun kind(
            done: Int,
            stopped: Boolean,
        ) = taskSummary("k", StreamEvent.Steps(done, 5, five), 0, 1, stopped)!!.kind
        assertEquals(SummaryKind.DONE, kind(5, false))
        assertEquals(SummaryKind.PARTIAL, kind(3, false))
        assertEquals(SummaryKind.STOPPED, kind(3, true))
        assertEquals(SummaryKind.STOPPED, kind(5, true))
    }

    @Test fun `a turn without a list leaves no summary`() {
        assertNull(taskSummary("k", null, 0, 10, false))
        assertNull(taskSummary("k", StreamEvent.Steps(0, 0), 0, 10, false))
    }

    private fun run(
        name: String,
        state: TaskRunState,
        started: Long,
    ) = QueuedTaskRun("r-$name", "t", TaskRunRequest("t", name, "p", "m"), state, 0, startedAt = started)

    @Test fun `the tray lists other working chats and running tasks, newest first, at most three`() {
        val chats =
            listOf(
                TrayChat("c1", "Fatura", StreamEvent.Steps(3, 4, five), 10),
                TrayChat("c2", "Hisse", null, 40),
                TrayChat("c3", "Hava", null, 30),
            )
        val tasks = listOf(run("Gündem", TaskRunState.RUNNING, 20), run("Eski", TaskRunState.SUCCEEDED, 50))
        val tray = trayEntries(chats, tasks, limit = 3)
        assertEquals(listOf("c2", "c3", "r-Gündem"), tray.entries.map { it.key })
        assertEquals(1, tray.more)
        assertEquals(TrayKind.TASK, tray.entries[2].kind)
    }

    @Test fun `a chat entry carries its progress and current step`() {
        val e = trayEntries(listOf(TrayChat("c1", "Fatura", StreamEvent.Steps(2, 5, five), 10)), emptyList()).entries.single()
        assertEquals(TrayEntry("c1", TrayKind.CHAT, "Fatura", 2, 5, "Mesajı yaz", 10), e)
    }
}
