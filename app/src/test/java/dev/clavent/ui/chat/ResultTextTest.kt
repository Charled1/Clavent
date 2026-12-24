package dev.clavent.ui.chat

import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunRequest
import dev.clavent.automation.TaskRunState
import dev.clavent.automation.Trigger
import dev.clavent.chat.ChatItem
import dev.clavent.chat.NoticeAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class ResultTextTest {
    @Test fun interrupted_results_map_friendly() {
        val raw = "interrupted: process ended before a result was recorded"
        assertEquals(ResultKind.INTERRUPTED, resultKind(raw))
        assertEquals(R.string.result_interrupted, friendlyResult(raw))
        assertEquals(ResultKind.INTERRUPTED, resultKind("cancelled: previous chain step was interrupted"))
    }

    @Test fun deleted_task_result_is_recognized_and_marked_stale() {
        assertEquals(ResultKind.TASK_GONE, resultKind("task no longer exists"))
        assertEquals(ResultKind.TASK_GONE, resultKind(" Task no longer exists. "))
        assertEquals(R.string.result_task_gone, friendlyResult("task no longer exists"))
        assertTrue(isDeletedTaskResult("task no longer exists"))
        assertFalse(isDeletedTaskResult("ran fine"))
    }

    @Test fun condition_unmet_maps_friendly() {
        assertEquals(ResultKind.CONDITION_UNMET, resultKind("koşul sağlanmadı"))
        assertEquals(ResultKind.CONDITION_UNMET, resultKind(" Koşul sağlanmadı. "))
        assertEquals(R.string.result_condition_unmet, friendlyResult("koşul sağlanmadı"))
    }

    @Test fun provider_5xx_maps_with_code() {
        val raw = "Upstream request failed: Endpoint is unavailable. SERVER 503"
        assertEquals(ResultKind.PROVIDER_UNAVAILABLE, resultKind(raw))
        assertEquals(503, providerErrorCode(raw))
        assertEquals(R.string.result_provider_unavailable_code, friendlyResult(raw))
        assertEquals(ResultKind.PROVIDER_UNAVAILABLE, resultKind("HTTP 500 Internal Server Error"))
        assertEquals(500, providerErrorCode("HTTP 500 Internal Server Error"))
    }

    @Test fun provider_without_code_uses_plain_string() {
        assertEquals(ResultKind.PROVIDER_UNAVAILABLE, resultKind("Upstream request failed"))
        assertNull(providerErrorCode("Upstream request failed"))
        assertEquals(R.string.result_provider_unavailable, friendlyResult("Upstream request failed"))
    }

    @Test fun rate_limit_maps_separately() {
        assertEquals(ResultKind.RATE_LIMITED, resultKind("Upstream request failed: HTTP 429 Too Many Requests"))
        assertEquals(ResultKind.RATE_LIMITED, resultKind("rate limit exceeded"))
        assertEquals(R.string.result_rate_limited, friendlyResult("HTTP 429"))
    }

    @Test fun auth_failures_map_separately() {
        assertEquals(ResultKind.AUTH_FAILED, resultKind("HTTP 401 Unauthorized"))
        assertEquals(ResultKind.AUTH_FAILED, resultKind("HTTP 403 Forbidden"))
        assertEquals(ResultKind.AUTH_FAILED, resultKind("invalid api key"))
        assertEquals(R.string.result_auth_failed, friendlyResult("HTTP 401 Unauthorized"))
    }

    @Test fun short_successful_reports_keep_their_text() {
        assertNull(friendlyResult("Bugün timeout uyarısı yok."))
        assertNull(friendlyResult("No timeout detected"))
    }

    @Test fun timeouts_map_separately() {
        assertEquals(ResultKind.TIMEOUT, resultKind("request timed out after 120s"))
        assertEquals(R.string.result_timeout, friendlyResult("gateway timeout"))
    }

    @Test fun unknown_text_passes_through_unchanged() {
        assertNull(resultKind("Fiyat 50 düştü, koşul sağlandı"))
        assertNull(friendlyResult("Bugün 3 bildirimin var"))
        assertNull(resultKind("429 adet hisseyi inceledim"))
        assertNull(resultKind("the meeting was interrupted briefly"))
        assertNull(resultKind(""))
        assertNull(resultKind(null))
        assertNull(friendlyResult(null))
        assertNull(providerErrorCode("plain result"))
    }

    @Test fun a_model_written_report_mentioning_errors_is_never_replaced() {
        val report =
            "Sunucu izleme özeti: dün gece api.example.com 503 error verdi, 02:10'da düzeldi. " +
                "Ödeme servisinde timeout uyarısı yok, giriş servisinde 401 hatası iki kez görüldü. " +
                "Yarın sabah tekrar kontrol edeceğim ve değişiklik olursa haber vereceğim."
        assertNull(resultKind(report))
        assertNull(friendlyResult(report))
    }

    @Test fun reasoning_markdown_is_stripped() {
        assertEquals("Revising trade input…", stripReasoningMarkdown("**Revising trade input**…"))
        assertEquals("important note", stripReasoningMarkdown("__important__ note"))
        assertEquals("Plan", stripReasoningMarkdown("## Plan"))
        assertEquals("Title\nbody", stripReasoningMarkdown("# Title\nbody"))
        assertEquals("a and b", stripReasoningMarkdown("**a** and __b__"))
        assertEquals("both", stripReasoningMarkdown("***both***"))
        assertEquals("plain *star* text", stripReasoningMarkdown("plain *star* text"))
    }

    private fun run(
        id: String,
        taskId: String,
        result: String? = "done",
        batchId: String? = null,
        attention: Boolean = false,
    ) = QueuedTaskRun(
        id,
        taskId,
        TaskRunRequest(taskId, "job", "prompt", "", batchId = batchId),
        TaskRunState.SUCCEEDED,
        createdAt = 10,
        endedAt = 20,
        result = result,
        attention = attention,
    )

    @Test fun thread_cards_hide_deleted_task_and_condition_results() {
        val task = AgentTask(id = "a", name = "job", prompt = "p", trigger = Trigger("daily", time = "08:00"))
        val gone = run("1", "a", "task no longer exists").copy(state = TaskRunState.FAILED)
        val stale = run("2", "deleted", result = "old news")
        val quiet = run("3", "a", result = "koşul sağlanmadı", attention = true)
        val batch = run("4", "deleted", result = "batch news", batchId = "b1")
        val kept = run("5", "a")
        val cards = backgroundCards(listOf(gone, stale, quiet, batch, kept), emptyList(), listOf(task))
        assertEquals(setOf("4", "5"), cards.map { it.id }.toSet())
    }

    @Test fun timeline_hides_runs_of_deleted_tasks_but_keeps_snapshots() {
        val now = LocalDateTime.of(2026, 12, 16, 10, 0)
        val time = now.toInstant(ZoneOffset.UTC).toEpochMilli()
        val task = AgentTask(id = "a", name = "daily", prompt = "p", trigger = Trigger("daily", time = "11:00"))

        fun at(
            id: String,
            taskId: String,
            batchId: String? = null,
            result: String = "boom",
        ) = run(id, taskId, result, batchId).copy(
            state = TaskRunState.FAILED,
            createdAt = time,
            endedAt = time,
        )
        val timeline =
            threadTimeline(
                listOf(task),
                listOf(at("1", "a"), at("2", "gone", result = "ran before deletion"), at("3", "gone", "b1")),
                now,
                ZoneOffset.UTC,
            )
        // Kept: today's own run and the batch snapshot run; dropped: the deleted task's stale run.
        assertEquals(listOf("job", "job", "daily"), timeline.map { it.name })
    }

    @Test fun providerUsageLimitsHaveTheirOwnMessage() {
        assertEquals(R.string.cl_quota, friendlyResult("Provider usage limit reached, try later"))
        assertEquals(R.string.cl_quota, friendlyResult("OpenCode Go usage limit reached. Resets in 3 days."))
        assertNull(friendlyResult("How do I handle a usage limit reached message?"))
    }

    @Test fun fixedOutcomeLinesInTheFlowBecomeNotices() {
        fun shown(text: String) = ChatItem.Assistant("a", text).inPlainWords { it.toString() }
        val unmet = shown("koşul sağlanmadı") as ChatItem.Notice
        assertEquals(R.string.result_condition_unmet.toString(), unmet.text)
        assertFalse(unmet.isError)
        val limit = shown("Weekly usage limit reached, try again later") as ChatItem.Notice
        assertEquals(R.string.cl_quota.toString(), limit.text)
        assertEquals(NoticeAction.CHANGE_MODEL, limit.action)
        // What the model wrote about errors stays its own answer.
        listOf("HTTP 500 means the server had an error.", "The request timed out", "Tamam.").forEach {
            assertEquals(ChatItem.Assistant("a", it), shown(it))
        }
    }
}
