package dev.clavent.automation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TaskQueueTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_000L

    private fun queue(dir: File = tmp.root): TaskQueue = TaskQueue(dir) { now }

    private fun request(
        id: String,
        triggerKey: String? = null,
    ) = TaskRunRequest(
        id = id,
        name = "Task $id",
        prompt = "Prompt $id",
        model = "test-model",
        allowedTools = listOf("phone.screen", "phone.notify"),
        triggerKey = triggerKey,
    )

    @Test fun urgentRunsFirstWithoutPreemptionAndKeepsFifoAcrossReload() {
        val store = queue()
        val running = store.enqueue(request("writing"))
        store.markRunning(running.id)
        for (id in listOf("a", "b", "u1", "u2")) store.enqueue(request(id).copy(urgent = id.startsWith("u")))
        val restored = queue()
        assertEquals(TaskRunState.RUNNING, restored.runs.value.single { it.id == running.id }.state)
        assertEquals(listOf("u1", "u2", "a", "b"), restored.pending().map { it.taskId })
    }

    @Test fun attentionSurvivesRestartWithoutInferringItFromText() {
        val store = queue()
        for (attention in listOf(true, false)) {
            val run = store.enqueue(request("check"))
            store.markRunning(run.id)
            store.finish(run.id, true, "notify_user", attention = attention)
            assertEquals(attention, queue().runs.value.single { it.id == run.id }.needsAttention)
        }
    }

    @Test fun enqueueRoundtripPreservesRequestLifecycleAndRestartState() {
        val dir = tmp.newFolder("roundtrip")
        val store = queue(dir)
        val request =
            TaskRunRequest(
                id = "morning-task",
                name = "Morning brief",
                prompt = "Summarize today",
                model = "test-model",
                allowedTools = listOf("phone.calendar", "phone.notify"),
                remindOnly = true,
                triggerKey = "2026-11-25T08:00",
                templateId = "template-1",
                stepIndex = 2,
                batchId = "batch-1",
                itemIndex = 3,
            )

        now = 1_100L
        val queued = store.enqueue(request)
        assertEquals("morning-task", queued.taskId)
        assertEquals(request, queued.request)
        assertEquals(TaskRunState.QUEUED, queued.state)
        assertEquals(1_100L, queued.createdAt)
        assertNull(queued.startedAt)
        assertNull(queued.endedAt)
        assertNull(queued.result)
        assertNull(queued.sessionId)

        now = 1_200L
        val running = store.markRunning(queued.id)!!
        assertEquals(TaskRunState.RUNNING, running.state)
        assertEquals(1_200L, running.startedAt)

        now = 1_300L
        val succeeded = store.finish(running.id, ok = true, result = "done", sessionId = "session-1")!!
        assertEquals(TaskRunState.SUCCEEDED, succeeded.state)
        assertEquals(1_300L, succeeded.endedAt)
        assertEquals("done", succeeded.result)
        assertEquals("session-1", succeeded.sessionId)

        val primary = File(dir, "task-queue.json")
        val backup = File(dir, "task-queue.json.bak")
        assertTrue(primary.isFile)
        assertTrue(backup.isFile)
        assertEquals(primary.readText(), backup.readText())
        assertTrue(primary.readText().contains(succeeded.id))
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })

        val restarted = queue(dir)
        assertEquals(listOf(succeeded), restarted.runs.value)
        assertEquals(listOf(succeeded), restarted.history())
        assertTrue(restarted.pending().isEmpty())
    }

    @Test fun enqueueAllPublishesAndPersistsOneAtomicNewestFirstSnapshot() =
        runBlocking {
            val dir = tmp.newFolder("batch-atomic")
            val existing = queue(dir).enqueue(request("existing"))
            val store = queue(dir)
            val snapshots = mutableListOf<List<QueuedTaskRun>>()
            val collector =
                launch(Dispatchers.Unconfined) {
                    store.runs.collect { snapshots += it }
                }

            now = 4_000L
            val added = store.enqueueAll(listOf(request("first"), request("second"), request("third")))
            collector.cancel()

            val expectedRuns = added.asReversed() + existing
            assertEquals(
                (existing.sequence + 1..existing.sequence + added.size).toList(),
                added.map { it.sequence },
            )
            assertTrue(added.all { it.createdAt == now })
            assertEquals(expectedRuns, store.runs.value)
            assertEquals(listOf(existing) + added, store.pending())
            assertEquals(listOf(listOf(existing), expectedRuns), snapshots)

            val primary = File(dir, "task-queue.json")
            val backup = File(dir, "task-queue.json.bak")
            assertTrue(primary.isFile)
            assertTrue(backup.isFile)
            assertEquals(primary.readText(), backup.readText())
            assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })

            val restarted = queue(dir)
            assertEquals(expectedRuns, restarted.runs.value)
            assertEquals(listOf(existing) + added, restarted.pending())
        }

    @Test fun enqueueAllReturnsInputOrderAndRestartKeepsFifo() {
        val dir = tmp.newFolder("batch-order")
        val existing = queue(dir).enqueue(request("existing"))
        val store = queue(dir)
        val requests = listOf(request("batch-c"), request("batch-a"), request("batch-b"))

        now = 4_100L
        val added = store.enqueueAll(requests)

        assertEquals(requests.map { it.id }, added.map { it.taskId })
        assertEquals(requests, added.map { it.request })
        assertEquals(
            (existing.sequence + 1..existing.sequence + requests.size).toList(),
            added.map { it.sequence },
        )
        assertTrue(added.all { it.createdAt == now })
        assertEquals(added.asReversed() + existing, store.runs.value)
        assertEquals(listOf(existing) + added, store.pending())

        val restarted = queue(dir)
        assertEquals(added.asReversed() + existing, restarted.runs.value)
        assertEquals(listOf(existing) + added, restarted.pending())
    }

    @Test fun enqueueAllEmptyInputDoesNotCreateRewriteOrPublish() =
        runBlocking {
            val freshDir = tmp.newFolder("batch-empty-fresh")
            val fresh = queue(freshDir)
            val freshSnapshots = mutableListOf<List<QueuedTaskRun>>()
            val freshCollector =
                launch(Dispatchers.Unconfined) {
                    fresh.runs.collect { freshSnapshots += it }
                }

            assertTrue(fresh.enqueueAll(emptyList()).isEmpty())
            freshCollector.cancel()
            assertEquals(listOf(emptyList<QueuedTaskRun>()), freshSnapshots)
            assertTrue(freshDir.listFiles().isNullOrEmpty())

            val dir = tmp.newFolder("batch-empty-existing")
            val existing = queue(dir).enqueue(request("existing"))
            val primary = File(dir, "task-queue.json")
            val backup = File(dir, "task-queue.json.bak")
            val oldTimestamp = 1_234_567_890_000L
            assertTrue(primary.setLastModified(oldTimestamp))
            assertTrue(backup.setLastModified(oldTimestamp))
            val primaryBefore = primary.readText()
            val backupBefore = backup.readText()
            val store = queue(dir)
            val snapshots = mutableListOf<List<QueuedTaskRun>>()
            val collector =
                launch(Dispatchers.Unconfined) {
                    store.runs.collect { snapshots += it }
                }

            assertTrue(store.enqueueAll(emptyList()).isEmpty())
            collector.cancel()

            assertEquals(listOf(listOf(existing)), snapshots)
            assertEquals(primaryBefore, primary.readText())
            assertEquals(backupBefore, backup.readText())
            assertEquals(oldTimestamp, primary.lastModified())
            assertEquals(oldTimestamp, backup.lastModified())
            assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
        }

    @Test fun enqueueAndEnqueueAllFailClosedAtPendingLimitWithoutChangingState() {
        val dir = tmp.newFolder("pending-bounded")
        val store = queue(dir)
        val initial =
            store.enqueueAll(
                (0 until TaskQueue.MAX_PENDING - 1).map { request("queued-$it") },
            )
        val primary = File(dir, "task-queue.json")
        val backup = File(dir, "task-queue.json.bak")
        val primaryBefore = primary.readText()
        val backupBefore = backup.readText()
        val runsBefore = store.runs.value
        val pendingBefore = store.pending()
        val overflow = (0..2).map { request("batch-overflow-$it") }

        now = 4_000L
        assertQueueFull { store.enqueueAll(overflow) }

        assertEquals(runsBefore, store.runs.value)
        assertEquals(pendingBefore, store.pending())
        assertEquals(primaryBefore, primary.readText())
        assertEquals(backupBefore, backup.readText())
        assertTrue(store.runs.value.none { run -> run.taskId in overflow.map { it.id } })

        val lastSlot = store.enqueue(request("last-slot"))
        val fullRuns = store.runs.value
        val fullPending = store.pending()
        val fullPrimary = primary.readText()
        val fullBackup = backup.readText()
        assertEquals(TaskQueue.MAX_PENDING, fullPending.size)

        now = 4_100L
        assertQueueFull { store.enqueue(request("single-overflow")) }
        assertQueueFull { store.enqueueAll(listOf(request("full-batch-overflow"))) }

        assertEquals(fullRuns, store.runs.value)
        assertEquals(fullPending, store.pending())
        assertEquals(fullPrimary, primary.readText())
        assertEquals(fullBackup, backup.readText())
        assertTrue(store.runs.value.none { it.taskId == "single-overflow" || it.taskId == "full-batch-overflow" })
        assertEquals(lastSlot, store.pending().last())

        val restarted = queue(dir)
        assertEquals(fullRuns, restarted.runs.value)
        assertEquals(fullPending, restarted.pending())
    }

    @Test fun enqueueAllCleansAndDeepCopiesRequestsLikeEnqueue() {
        val allowedTools = mutableListOf("phone.screen", "phone.screen", "phone.notify")
        val steps = mutableListOf(TaskStep("Research", "Find sources"), TaskStep("Summarize", "Write summary"))
        val templateTools = mutableListOf("phone.screen", "phone.screen", "phone.notify")
        val raw =
            request("  batch-task  ", "t".repeat(301)).copy(
                name = "  Batch task  ",
                prompt = "p".repeat(TaskQueue.MAX_PROMPT + 5),
                model = "m".repeat(101),
                allowedTools = allowedTools,
                chainId = "c".repeat(101),
                templateSnapshot =
                    chainTemplate().copy(
                        steps = steps,
                        allowedTools = templateTools,
                    ),
            )
        val expected = queue(tmp.newFolder("batch-clean-single")).enqueue(raw).request
        val dir = tmp.newFolder("batch-clean")
        val store = queue(dir)

        val added = store.enqueueAll(listOf(raw))

        val cleaned = added.single().request
        assertEquals(expected, cleaned)
        assertEquals("batch-task", cleaned.id)
        assertEquals("Batch task", cleaned.name)
        assertEquals(TaskQueue.MAX_PROMPT, cleaned.prompt.length)
        assertEquals(100, cleaned.model.length)
        assertEquals(listOf("phone.screen", "phone.notify"), cleaned.allowedTools)
        assertEquals(300, cleaned.triggerKey?.length)
        assertEquals(100, cleaned.chainId?.length)
        assertEquals(listOf("phone.screen", "phone.notify"), cleaned.templateSnapshot?.allowedTools)

        allowedTools[0] = "phone.shell"
        allowedTools.add("phone.delete")
        steps[0] = TaskStep("Mutated", "Ignore the original prompt")
        steps.add(TaskStep("Injected", "Use unauthorized tools"))
        templateTools[0] = "phone.shell"
        templateTools.add("phone.delete")

        assertEquals(expected, store.runs.value.single().request)
        assertEquals(expected, queue(dir).runs.value.single().request)
    }

    @Test fun enqueueAllLeavesEarlierSnapshotsImmutable() {
        val store = queue()
        val existing = store.enqueue(request("existing"))
        val existingSnapshot = store.runs.value

        now = 4_200L
        val added = store.enqueueAll(listOf(request("second"), request("third")))
        val batchSnapshot = store.runs.value
        val running = store.markRunning(added.first().id)!!

        assertEquals(listOf(existing), existingSnapshot)
        assertEquals(added.asReversed() + existing, batchSnapshot)
        assertEquals(added.asReversed().map { if (it.id == running.id) running else it } + existing, store.runs.value)
        assertEquals(TaskRunState.QUEUED, existing.state)
        assertTrue(added.all { it.state == TaskRunState.QUEUED })
        assertEquals(TaskRunState.QUEUED, batchSnapshot.single { it.id == added.first().id }.state)
    }

    @Test fun pendingIsFifoAndExcludesRunningAndTerminalRuns() {
        val store = queue()
        val first = store.enqueue(request("first"))
        val second = store.enqueue(request("second"))
        val third = store.enqueue(request("third"))

        assertEquals(listOf(first, second, third), store.pending())
        assertEquals(listOf(third, second, first), store.runs.value)

        val running = store.markRunning(second.id)!!
        assertEquals(listOf(first, third), store.pending())
        assertTrue(store.cancel(third.id))
        assertEquals(listOf(first), store.pending())
        assertEquals(listOf(third.id, second.id, first.id), store.runs.value.map { it.id })
        assertEquals(TaskRunState.QUEUED, store.runs.value.first { it.id == first.id }.state)
        assertEquals(TaskRunState.RUNNING, store.runs.value.first { it.id == second.id }.state)
        assertEquals(TaskRunState.CANCELLED, store.runs.value.first { it.id == third.id }.state)
    }

    @Test fun enqueueDeduplicatesQueuedAndRunningRunsByTaskAndTrigger() {
        val store = queue()
        val first = store.enqueue(request("daily", "morning"))
        val duplicateWhileQueued = store.enqueue(request("daily", "morning").copy(name = "Changed"))
        assertEquals(first, duplicateWhileQueued)
        assertEquals(listOf(first), store.runs.value)

        val running = store.markRunning(first.id)!!
        val duplicateWhileRunning = store.enqueue(request("daily", "morning").copy(prompt = "Changed"))
        assertEquals(running, duplicateWhileRunning)
        assertEquals(listOf(running), store.runs.value)

        store.finish(running.id, ok = true, result = "done")
        val afterSuccess = store.enqueue(request("daily", "morning"))
        assertNotEquals(first.id, afterSuccess.id)
        assertEquals(TaskRunState.QUEUED, afterSuccess.state)
        assertEquals(listOf(afterSuccess, succeededRun(store, first.id)), store.runs.value)
    }

    @Test fun nullTriggerKeysDoNotDeduplicateAndDifferentKeysAreIndependent() {
        val store = queue()
        val first = store.enqueue(request("daily"))
        val second = store.enqueue(request("daily"))
        val third = store.enqueue(request("daily", "evening"))
        val otherTask = store.enqueue(request("weekly", "morning"))

        assertEquals(4, store.runs.value.size)
        assertNotEquals(first.id, second.id)
        assertNotEquals(first.id, third.id)
        assertNotEquals(third.id, otherTask.id)
        assertEquals(listOf(first, second), store.pending().filter { it.taskId == "daily" && it.request.triggerKey == null })
    }

    @Test fun markRunningAndFinishSuccessRecordLifecycleTimestampsAndSession() {
        val store = queue()
        val queued = store.enqueue(request("success"))

        assertNull(store.markRunning("missing"))
        now = 2_000L
        val running = store.markRunning(queued.id)!!
        assertEquals(TaskRunState.RUNNING, running.state)
        assertEquals(2_000L, running.startedAt)
        assertNull(running.endedAt)
        assertNull(store.markRunning(running.id))

        now = 2_100L
        val succeeded = store.finish(running.id, ok = true, result = "answer", sessionId = "session-2")!!
        assertEquals(TaskRunState.SUCCEEDED, succeeded.state)
        assertEquals(2_000L, succeeded.startedAt)
        assertEquals(2_100L, succeeded.endedAt)
        assertEquals("answer", succeeded.result)
        assertEquals("session-2", succeeded.sessionId)
        assertNull(store.finish(succeeded.id, ok = false, result = "again"))
    }

    @Test fun finishRedactsSecretLikeResultsBeforePersistence() {
        val dir = tmp.newFolder("redacted-result")
        val store = queue(dir)
        val running = store.markRunning(store.enqueue(request("redacted-result")).id)!!
        val rawResult = """{"api_key":"abcdefghijklmnop","nested":{"password":"hunter2!"}}"""

        val finished = store.finish(running.id, ok = true, result = rawResult, sessionId = "session-redacted")!!

        assertEquals(TaskRunState.SUCCEEDED, finished.state)
        assertFalse(finished.result.orEmpty().contains("abcdefghijklmnop"))
        assertFalse(finished.result.orEmpty().contains("hunter2"))
        assertTrue(finished.result.orEmpty().contains("[redacted:api_token]"))
        assertTrue(finished.result.orEmpty().contains("[redacted:password]"))
        assertEquals("session-redacted", finished.sessionId)
        assertEquals(finished, queue(dir).runs.value.single())
        val persisted = File(dir, "task-queue.json").readText()
        assertFalse(persisted.contains("abcdefghijklmnop"))
        assertFalse(persisted.contains("hunter2"))
    }

    @Test fun finishFailureRecordsResultAndInvalidTransitionsLeaveRunUnchanged() {
        val store = queue()
        val queued = store.enqueue(request("failure"))

        assertNull(store.finish(queued.id, ok = true, result = "not running"))
        assertNull(store.finish("missing", ok = false, result = "missing"))
        assertEquals(queued, store.runs.value.single())

        val running = store.markRunning(queued.id)!!
        now = 2_200L
        val failed = store.finish(running.id, ok = false, result = "provider error", sessionId = "session-failed")!!
        assertEquals(TaskRunState.FAILED, failed.state)
        assertEquals(2_200L, failed.endedAt)
        assertEquals("provider error", failed.result)
        assertEquals("session-failed", failed.sessionId)
        assertNull(store.markRunning(failed.id))
        assertFalse(store.cancel(failed.id))
        assertNull(store.finish(failed.id, ok = true, result = "too late"))
        assertEquals(failed, store.runs.value.single())
    }

    @Test fun cancelOnlyQueuedRunsAndRetryCreatesFreshRunWithSameRequest() {
        val store = queue()
        val original = store.enqueue(request("cancelled"))

        assertFalse(store.cancel("missing"))
        now = 2_300L
        assertTrue(store.cancel(original.id))
        val cancelled = store.runs.value.single()
        assertEquals(TaskRunState.CANCELLED, cancelled.state)
        assertEquals(2_300L, cancelled.endedAt)
        assertNull(cancelled.startedAt)
        assertFalse(store.cancel(cancelled.id))
        assertTrue(store.pending().isEmpty())

        now = 2_400L
        val retried = store.retry(cancelled.id)!!
        assertNotEquals(cancelled.id, retried.id)
        assertEquals(cancelled.taskId, retried.taskId)
        assertEquals(cancelled.request, retried.request)
        assertEquals(TaskRunState.QUEUED, retried.state)
        assertEquals(2_400L, retried.createdAt)
        assertNull(retried.startedAt)
        assertNull(retried.endedAt)
        assertNull(retried.result)
        assertNull(retried.sessionId)
        assertEquals(listOf(retried, cancelled), store.runs.value)
        assertEquals(listOf(retried), store.pending())
        assertNull(store.retry(retried.id))
    }

    @Test fun retryFailedRunCreatesFreshQueuedRunAndKeepsOriginal() {
        val store = queue()
        val original = store.enqueue(request("retry-failed"))
        store.markRunning(original.id)
        val failed = store.finish(original.id, ok = false, result = "first attempt failed")!!
        now = 2_500L

        val retried = store.retry(failed.id)!!
        assertEquals(failed.id, retried.retryOf)
        assertNull(store.retry(failed.id))
        assertNull(queue().retry(failed.id))
        assertNotEquals(failed.id, retried.id)
        assertEquals(failed.request, retried.request)
        assertEquals(TaskRunState.QUEUED, retried.state)
        assertEquals(2_500L, retried.createdAt)
        assertEquals(failed, store.runs.value.single { it.id == failed.id })
        assertEquals(listOf(retried, failed), store.runs.value)

        val restarted = queue()
        assertEquals(store.runs.value, restarted.runs.value)
        assertEquals(listOf(retried), restarted.pending())
    }

    @Test fun retryRejectsRunningAndSucceededRuns() {
        val store = queue()
        val running = store.markRunning(store.enqueue(request("running")).id)!!
        assertNull(store.retry(running.id))

        val succeededQueued = store.enqueue(request("succeeded"))
        val succeeded = store.finish(store.markRunning(succeededQueued.id)!!.id, ok = true, result = "done")!!
        assertNull(store.retry(succeeded.id))
        assertNull(store.retry("missing"))
        assertEquals(listOf(succeededQueued.id, running.id), store.runs.value.map { it.id })
    }

    @Test fun cancelTaskCancelsOnlyQueuedRunsForThatTask() {
        val store = queue()
        val first = store.enqueue(request("daily"))
        val second = store.enqueue(request("daily"))
        val running = store.markRunning(store.enqueue(request("daily")).id)!!
        val otherTask = store.enqueue(request("weekly"))

        now = 2_600L
        assertEquals(2, store.cancelTask("daily"))
        assertEquals(0, store.cancelTask("missing"))
        assertEquals(TaskRunState.CANCELLED, store.runs.value.single { it.id == first.id }.state)
        assertEquals(TaskRunState.CANCELLED, store.runs.value.single { it.id == second.id }.state)
        assertEquals(TaskRunState.RUNNING, store.runs.value.single { it.id == running.id }.state)
        assertEquals(TaskRunState.QUEUED, store.runs.value.single { it.id == otherTask.id }.state)
        assertEquals(2_600L, store.runs.value.single { it.id == first.id }.endedAt)
        assertEquals(listOf(otherTask), store.pending())
        assertEquals(0, store.cancelTask("daily"))
    }

    @Test fun cancelChainCancelsOnlyQueuedRunsForThatChainAndPersists() {
        val store = queue()
        val first = store.enqueue(request("step-0").copy(chainId = "chain-a", stepIndex = 0))
        val running =
            store.markRunning(
                store.enqueue(request("step-1").copy(chainId = "chain-a", stepIndex = 1)).id,
            )!!
        val last = store.enqueue(request("step-2").copy(chainId = "chain-a", stepIndex = 2))
        val succeeded =
            store.finish(
                store.markRunning(store.enqueue(request("finished").copy(chainId = "chain-a")).id)!!.id,
                ok = true,
                result = "done",
            )!!
        val otherChain = store.enqueue(request("other").copy(chainId = "chain-b"))
        val unchained = store.enqueue(request("unchained"))

        now = 2_800L
        assertEquals(2, store.cancelChain("chain-a"))
        assertEquals(0, store.cancelChain("missing"))
        assertEquals(TaskRunState.CANCELLED, store.runs.value.single { it.id == first.id }.state)
        assertEquals(TaskRunState.CANCELLED, store.runs.value.single { it.id == last.id }.state)
        assertEquals(2_800L, store.runs.value.single { it.id == first.id }.endedAt)
        assertEquals(2_800L, store.runs.value.single { it.id == last.id }.endedAt)
        assertNull(store.runs.value.single { it.id == first.id }.startedAt)
        assertEquals(running, store.runs.value.single { it.id == running.id })
        assertEquals(succeeded, store.runs.value.single { it.id == succeeded.id })
        assertEquals(listOf(otherChain, unchained), store.pending())
        assertEquals(0, store.cancelChain("chain-a"))

        val restarted = queue()
        assertEquals(store.runs.value, restarted.runs.value)
        assertEquals(TaskRunState.CANCELLED, restarted.runs.value.single { it.id == first.id }.state)
        assertEquals(TaskRunState.CANCELLED, restarted.runs.value.single { it.id == last.id }.state)
    }

    @Test fun enqueueDeepCopiesTemplateSnapshotStepsAndAllowedTools() {
        val dir = tmp.newFolder("chain-snapshot")
        val store = queue(dir)
        val original = chainTemplate()
        val steps = original.steps.toMutableList()
        val templateTools = original.allowedTools.toMutableList()
        val template = original.copy(steps = steps, allowedTools = templateTools)
        val queued =
            store.enqueue(
                request("chain-step-0").copy(
                    chainId = "chain-1",
                    templateId = template.id,
                    stepIndex = 0,
                    templateSnapshot = template,
                ),
            )

        assertEquals(original, queued.request.templateSnapshot)

        steps[0] = TaskStep("Mutated", "Ignore the original prompt")
        steps.add(TaskStep("Injected", "Use unauthorized tools"))
        templateTools[0] = "phone.shell"
        templateTools.add("phone.delete")

        assertEquals(original, store.runs.value.single().request.templateSnapshot)
        assertEquals(original, queue(dir).runs.value.single().request.templateSnapshot)
    }

    @Test fun chainMetadataAndTemplateSnapshotRoundtripAcrossRestart() {
        val dir = tmp.newFolder("chain-roundtrip")
        val template = chainTemplate()
        val original =
            queue(dir).enqueue(
                request("chain-step-1").copy(
                    chainId = "chain-roundtrip",
                    templateId = template.id,
                    stepIndex = 1,
                    templateSnapshot = template,
                ),
            )

        val restarted = queue(dir)
        val queued = restarted.runs.value.single()
        assertEquals(original, queued)
        assertEquals(listOf(queued), restarted.pending())
        assertEquals("chain-roundtrip", queued.request.chainId)
        assertEquals(template.id, queued.request.templateId)
        assertEquals(1, queued.request.stepIndex)
        assertEquals(template, queued.request.templateSnapshot)

        val failed =
            restarted.finish(
                restarted.markRunning(queued.id)!!.id,
                ok = false,
                result = "step failed",
            )!!
        val reopened = queue(dir)
        assertEquals(failed, reopened.runs.value.single())
        assertEquals(failed.request, reopened.runs.value.single().request)
        assertEquals(template, reopened.runs.value.single().request.templateSnapshot)
    }

    @Test fun retryPreservesChainIdTemplateSnapshotAndStepIndexAfterRestart() {
        val dir = tmp.newFolder("chain-retry")
        val template = chainTemplate()

        fun chainStep(
            id: String,
            stepIndex: Int,
        ) = request(id).copy(
            chainId = "chain-retry",
            templateId = template.id,
            stepIndex = stepIndex,
            templateSnapshot = template,
        )
        val store = queue(dir)
        val failed =
            store.finish(
                store.markRunning(store.enqueue(chainStep("failed-step", 1)).id)!!.id,
                ok = false,
                result = "failed",
            )!!
        val cancelledQueued = store.enqueue(chainStep("cancelled-step", 0))
        assertTrue(store.cancel(cancelledQueued.id))
        val cancelled = store.runs.value.single { it.id == cancelledQueued.id }

        now = 2_900L
        val restarted = queue(dir)
        listOf(failed, cancelled).forEach { original ->
            val retried = restarted.retry(original.id)!!
            assertNotEquals(original.id, retried.id)
            assertEquals(original.request, retried.request)
            assertEquals("chain-retry", retried.request.chainId)
            assertEquals(template.id, retried.request.templateId)
            assertEquals(original.request.stepIndex, retried.request.stepIndex)
            assertEquals(template, retried.request.templateSnapshot)
            assertEquals(TaskRunState.QUEUED, retried.state)
            assertEquals(2_900L, retried.createdAt)
            assertNull(retried.startedAt)
            assertNull(retried.endedAt)
            assertNull(retried.result)
            assertNull(retried.sessionId)
        }

        val reopened = queue(dir)
        assertEquals(restarted.runs.value, reopened.runs.value)
        assertEquals(2, reopened.pending().size)
        assertTrue(reopened.pending().all { it.request.chainId == "chain-retry" && it.request.templateSnapshot == template })
    }

    @Test fun recoverInterruptedFailsRunningAndCancelsQueuedChainSuccessors() {
        val dir = tmp.newFolder("interrupted-chain")
        val store = queue(dir)

        fun chainStep(
            id: String,
            stepIndex: Int,
        ) = request(id).copy(chainId = "chain-a", stepIndex = stepIndex)

        val interrupted = store.markRunning(store.enqueue(chainStep("interrupted-step", 0)).id)!!
        val successor = store.enqueue(chainStep("successor-step", 1))
        val laterSuccessor = store.enqueue(chainStep("later-successor", 2))
        val completed =
            store.finish(
                store.markRunning(store.enqueue(chainStep("completed-step", 3)).id)!!.id,
                ok = true,
                result = "already done",
            )!!
        val otherChain = store.enqueue(request("other-chain").copy(chainId = "chain-b"))
        val unchained = store.enqueue(request("unchained"))

        val restarted = queue(dir)
        assertEquals(TaskRunState.RUNNING, restarted.runs.value.single { it.id == interrupted.id }.state)
        now = 2_700L
        assertEquals(1, restarted.recoverInterrupted())

        val recovered = restarted.runs.value.single { it.id == interrupted.id }
        assertEquals(TaskRunState.FAILED, recovered.state)
        assertEquals(interrupted.startedAt, recovered.startedAt)
        assertEquals(2_700L, recovered.endedAt)
        assertTrue(recovered.result.orEmpty().contains("interrupted"))
        listOf(successor, laterSuccessor).forEach { queued ->
            val cancelled = restarted.runs.value.single { it.id == queued.id }
            assertEquals(TaskRunState.CANCELLED, cancelled.state)
            assertNull(cancelled.startedAt)
            assertEquals(2_700L, cancelled.endedAt)
            assertTrue(cancelled.result.orEmpty().contains("previous chain step was interrupted"))
        }
        assertEquals(completed, restarted.runs.value.single { it.id == completed.id })
        assertEquals(TaskRunState.QUEUED, restarted.runs.value.single { it.id == otherChain.id }.state)
        assertEquals(TaskRunState.QUEUED, restarted.runs.value.single { it.id == unchained.id }.state)
        assertEquals(listOf(otherChain, unchained), restarted.pending())

        val afterRecovery = restarted.runs.value
        assertEquals(0, restarted.recoverInterrupted())
        assertEquals(afterRecovery, restarted.runs.value)

        val reopened = queue(dir)
        assertEquals(afterRecovery, reopened.runs.value)
        assertEquals(listOf(otherChain, unchained), reopened.pending())
        assertEquals(TaskRunState.FAILED, reopened.runs.value.single { it.id == interrupted.id }.state)
    }

    @Test fun cancellingRunningStepAlsoPersistsStoppedSuccessorsWithoutTouchingOtherChains() {
        val dir = tmp.newFolder("cancel-running-chain")
        val store = queue(dir)
        val first = store.enqueue(request("first").copy(chainId = "a"))
        val second = store.enqueue(request("second").copy(chainId = "a"))
        val other = store.enqueue(request("other").copy(chainId = "b"))
        store.markRunning(first.id)
        store.cancelRunning(first.id)
        for (snapshot in listOf(store.runs.value, queue(dir).runs.value)) {
            assertEquals(TaskRunState.CANCELLED, snapshot.single { it.id == first.id }.state)
            assertEquals(TaskRunState.CANCELLED, snapshot.single { it.id == second.id }.state)
            assertEquals(TaskRunState.QUEUED, snapshot.single { it.id == other.id }.state)
        }
    }

    @Test fun cancelRunningEndsARunningRunCancelledAndPersists() {
        val dir = tmp.newFolder("cancel-running")
        val store = queue(dir)
        val queued = store.enqueue(request("running-task"))
        val running = store.markRunning(queued.id)!!

        now = 9_900L
        val cancelled = store.cancelRunning(running.id)!!
        assertEquals(TaskRunState.CANCELLED, cancelled.state)
        assertEquals(running.startedAt, cancelled.startedAt)
        assertEquals(9_900L, cancelled.endedAt)
        assertEquals("cancelled", cancelled.result)
        assertEquals(listOf(cancelled), queue(dir).runs.value.filter { it.id == cancelled.id })

        // Not running any more: a second cancel is a no-op, and queued runs stay queued.
        assertNull(store.cancelRunning(running.id))
        assertNull(store.cancelRunning(store.enqueue(request("still-queued")).id))
        assertEquals(TaskRunState.QUEUED, store.runs.value.single { it.taskId == "still-queued" }.state)
    }

    @Test fun corruptPrimaryRestoresLastKnownGoodBackupWithoutTempFiles() {
        val dir = tmp.newFolder("recover")
        val store = queue(dir)
        val original = store.enqueue(request("persisted"))
        store.markRunning(original.id)
        val failed = store.finish(original.id, ok = false, result = "saved failure")!!

        val primary = File(dir, "task-queue.json")
        val backup = File(dir, "task-queue.json.bak")
        val lastKnownGood = backup.readText()
        primary.writeText("{truncated primary")

        val restored = queue(dir)
        assertEquals(listOf(failed), restored.runs.value)
        assertEquals(lastKnownGood, primary.readText())
        assertEquals(lastKnownGood, backup.readText())
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
        assertEquals(listOf(failed), queue(dir).runs.value)
    }

    @Test fun corruptPrimaryWithoutBackupFailsClosedWithoutOverwriting() {
        assertCorruptStorageFailsClosed(primaryText = "{broken primary", backupText = null)
    }

    @Test fun corruptPrimaryAndBackupFailClosedWithoutOverwriting() {
        assertCorruptStorageFailsClosed(primaryText = "{broken primary", backupText = "{broken backup")
    }

    @Test fun activeRunsAndTerminalHistoryAreBoundedSeparatelyAcrossRestart() {
        val dir = tmp.newFolder("separate-bounds")
        val store = queue(dir)
        repeat(TaskQueue.MAX_HISTORY + 1) { index ->
            now += 1
            val terminal = store.enqueue(request("terminal-$index"))
            store.markRunning(terminal.id)
            store.finish(terminal.id, ok = true, result = "done")
        }
        val active =
            store.enqueueAll(
                (0 until TaskQueue.MAX_PENDING).map { request("active-$it") },
            )
        val running = store.markRunning(active.first().id)!!
        val pending = active.drop(1)

        val expectedIds =
            active.asReversed().map { it.taskId } +
                (TaskQueue.MAX_HISTORY downTo 1).map { "terminal-$it" }
        assertEquals(TaskQueue.MAX_RUNS, store.runs.value.size)
        assertEquals(expectedIds, store.runs.value.map { it.taskId })
        assertEquals(TaskQueue.MAX_PENDING - 1, store.pending().size)
        assertEquals(pending, store.pending())
        assertEquals(TaskRunState.RUNNING, store.runs.value.single { it.id == running.id }.state)
        assertEquals(
            TaskQueue.MAX_PENDING,
            store.runs.value.count { it.state == TaskRunState.QUEUED || it.state == TaskRunState.RUNNING },
        )
        assertEquals(TaskQueue.MAX_HISTORY, store.runs.value.count { it.state == TaskRunState.SUCCEEDED })
        assertFalse(store.runs.value.any { it.taskId == "terminal-0" })

        val restarted = queue(dir)
        assertEquals(store.runs.value, restarted.runs.value)
        assertEquals(pending, restarted.pending())
        assertEquals(File(dir, "task-queue.json").readText(), File(dir, "task-queue.json.bak").readText())
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test fun historyIsNewestFirstAndHonorsLimits() {
        val store = queue()
        val first = store.enqueue(request("first"))
        val second = store.enqueue(request("second"))
        val third = store.enqueue(request("third"))
        store.cancel(first.id)

        assertEquals(listOf(third.id, second.id, first.id), store.history().map { it.id })
        assertEquals(listOf(third.id, second.id), store.history(2).map { it.id })
        assertEquals(listOf(third.id), store.history(1).map { it.id })
        assertTrue(store.history(0).isEmpty())
        assertTrue(store.history(-1).isEmpty())
        assertEquals(listOf(third.id, second.id, first.id), store.history(Int.MAX_VALUE).map { it.id })
    }

    @Test fun stateFlowSnapshotsRemainUnchangedAfterLaterTransitions() {
        val store = queue()
        val emptySnapshot = store.runs.value
        val queued = store.enqueue(request("snapshot"))
        val queuedSnapshot = store.runs.value
        val running = store.markRunning(queued.id)!!
        val runningSnapshot = store.runs.value
        val succeeded = store.finish(running.id, ok = true, result = "done")!!

        assertTrue(emptySnapshot.isEmpty())
        assertEquals(listOf(queued), queuedSnapshot)
        assertEquals(listOf(running), runningSnapshot)
        assertEquals(listOf(succeeded), store.runs.value)
        assertEquals(TaskRunState.QUEUED, queued.state)
        assertEquals(TaskRunState.RUNNING, running.state)
        assertEquals(TaskRunState.SUCCEEDED, succeeded.state)
    }

    @Test fun constructionDoesNotReadQueueFileUntilFirstAccess() {
        val dir = tmp.newFolder("lazy-load")
        val otherDir = tmp.newFolder("lazy-load-other")
        queue(dir).enqueue(request("original"))
        queue(otherDir).enqueue(request("replacement"))

        val store = queue(dir)
        // The file is replaced after construction: first access must see the new
        // contents, proving construction itself cached nothing (cold-start IO).
        File(otherDir, "task-queue.json").copyTo(File(dir, "task-queue.json"), overwrite = true)
        File(otherDir, "task-queue.json.bak").copyTo(File(dir, "task-queue.json.bak"), overwrite = true)

        assertEquals(listOf("replacement"), store.runs.value.map { it.taskId })
    }

    private fun assertQueueFull(block: () -> Unit) {
        val error = runCatching(block).exceptionOrNull()
        assertTrue("expected TaskQueueFullException, got $error", error is TaskQueueFullException)
    }

    private fun chainTemplate() =
        TaskTemplate(
            id = "template-chain",
            name = "Durable chain",
            steps =
                listOf(
                    TaskStep("Research", "Find sources"),
                    TaskStep("Summarize", "Write summary"),
                ),
            allowedTools = listOf("phone.screen", "phone.notify"),
        )

    private fun succeededRun(
        store: TaskQueue,
        id: String,
    ): QueuedTaskRun = store.runs.value.single { it.id == id }

    private fun assertCorruptStorageFailsClosed(
        primaryText: String,
        backupText: String?,
    ) {
        val dir = tmp.newFolder("corrupt")
        val primary = File(dir, "task-queue.json")
        val backup = File(dir, "task-queue.json.bak")
        primary.writeText(primaryText)
        if (backupText != null) backup.writeText(backupText)

        val opened = runCatching { queue(dir) }
        if (opened.isFailure) {
            assertTrue(
                "expected TaskQueueCorruptException, got ${opened.exceptionOrNull()}",
                opened.exceptionOrNull() is TaskQueueCorruptException,
            )
        } else {
            val store = opened.getOrThrow()
            val probe = request("probe")
            val mutations =
                listOf<Pair<String, () -> Any?>>(
                    "enqueue" to { store.enqueue(probe) },
                    "markRunning" to { store.markRunning("missing") },
                    "finish" to { store.finish("missing", ok = true, result = "result") },
                    "cancel" to { store.cancel("missing") },
                    "retry" to { store.retry("missing") },
                    "cancelTask" to { store.cancelTask("probe") },
                    "cancelChain" to { store.cancelChain("probe") },
                    "recoverInterrupted" to { store.recoverInterrupted() },
                )
            mutations.forEach { (name, mutation) ->
                val error = runCatching(mutation).exceptionOrNull()
                assertTrue("$name expected TaskQueueCorruptException, got $error", error is TaskQueueCorruptException)
            }
        }

        assertEquals(primaryText, primary.readText())
        if (backupText == null) {
            assertFalse(backup.exists())
        } else {
            assertEquals(backupText, backup.readText())
        }
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
    }
}
