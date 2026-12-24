package dev.clavent.trace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TraceStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun recordsStepsDurationsAndFinishSummary() {
        val store = TraceStore(tmp.root)
        val run = store.start("dsh", "Test")
        store.step(run.id, TraceStep(1, "tool_start", "bash", "ls"))
        store.step(run.id, TraceStep(2, "tool_result", "bash", "a.txt", durationMs = 10))
        val done = store.finish(run.id, tokens = 42, costUsd = 0.1)!!
        assertEquals(2, done.steps.size)
        assertEquals(10L, done.steps.last().durationMs)
        assertEquals(42L, done.tokens)
        assertTrue(done.endedAt != null)
        assertEquals(listOf(run.id), store.list().map { it.id })
    }

    @Test fun redactsSecretsBeforeWritingOrListing() {
        val store = TraceStore(tmp.root)
        val run = store.start("dsh", "password: hunter2")
        store.step(run.id, TraceStep(1, "tool_result", detail = "Bearer abcdefghijklmnop"))
        store.finish(run.id)
        val file = File(tmp.root, "${run.id}.json").readText()
        assertFalse(file.contains("hunter2"))
        assertFalse(file.contains("abcdefghijklmnop"))
        assertTrue(store.get(run.id)!!.steps.single().detail!!.contains("[redacted:"))
        assertTrue(store.list().single().steps.isEmpty())
    }

    @Test fun detailFilesStayByteBounded() {
        val store = TraceStore(tmp.root)
        val run =
            store.create("dsh", "large").copy(
                steps =
                    (0 until 600).map {
                        TraceStep(it.toLong(), "tool_result", detail = "x".repeat(TraceStore.MAX_DETAIL))
                    },
            )
        store.put(run)
        assertTrue(File(tmp.root, "${run.id}.json").length() <= TraceStore.MAX_FILE_BYTES)
        assertTrue(store.get(run.id)!!.steps.size < 600)
    }

    @Test fun boundsRunsAndRejectsUnsafeIds() {
        val store = TraceStore(tmp.root)
        repeat(TraceStore.MAX_RUNS + 5) { store.start("dsh", "Run $it") }
        assertEquals(TraceStore.MAX_RUNS, store.list().size)
        assertNull(store.get("../escape"))
        assertFalse(File(tmp.root, "escape.json").exists())
    }

    // OpenCode audit P1.11: a stopped turn showed "done", and an unfinished run (app killed, or a turn that never
    // ended) kept counting from its start: "21285s".
    @Test fun aStoppedRunIsRecordedAsStopped() {
        val store = TraceStore(tmp.root)
        val run = store.start("dsh", "Stop me")
        val done = store.finish(run.id, stopped = true)!!
        assertTrue(done.stopped)
        assertTrue(store.list().single().stopped)
        assertEquals(dev.clavent.engine.R.string.trace_stopped, traceStatus(done))
    }

    @Test fun runsLeftOpenByAnEarlierProcessAreClosedAtTheirLastWrite() {
        val store = TraceStore(tmp.root)
        val run = store.create("dsh", "Killed").copy(startedAt = System.currentTimeMillis() - 3_600_000)
        store.put(run)
        store.step(run.id, TraceStep(1, "tool_start", "bash", "ls"))
        val last = System.currentTimeMillis() - 60_000
        File(tmp.root, "${run.id}.json").setLastModified(last)
        val reopened = TraceStore(tmp.root)
        reopened.closeOrphans()
        val closed = reopened.get(run.id)!!
        assertTrue(closed.stopped)
        assertTrue("ends at its last write, not now", closed.endedAt!! in (last - 2_000)..(last + 2_000))
        assertEquals(closed.endedAt, reopened.list().single().endedAt)
        assertEquals(1, closed.steps.size)
    }

    @Test fun statusLabels() {
        val base = TraceRun("r-1", "dsh", "t", 0)
        assertEquals(dev.clavent.engine.R.string.trace_running, traceStatus(base))
        assertEquals(dev.clavent.engine.R.string.trace_done, traceStatus(base.copy(endedAt = 1)))
        assertEquals(dev.clavent.engine.R.string.trace_failed, traceStatus(base.copy(endedAt = 1, isError = true)))
        assertEquals(dev.clavent.engine.R.string.trace_stopped, traceStatus(base.copy(endedAt = 1, stopped = true)))
    }

    /** G1/D9: concurrent steps must not lose each other in the recorder's live copy. */
    @Test fun concurrentStepsAreNotLostFromTheLiveRun() {
        val store = TraceStore(tmp.root)
        val recorder = TraceRecorder(store)
        val runId = recorder.start("dsh", "Concurrent")
        val threads = 16
        val perThread = 25
        val total = threads * perThread
        val start = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.CountDownLatch(threads)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
        repeat(threads) { t ->
            pool.submit {
                start.await()
                repeat(perThread) { i ->
                    recorder.step(runId, TraceStep((t * perThread + i).toLong(), "tool_result", "bash", "s-$t-$i"))
                }
                done.countDown()
            }
        }
        start.countDown()
        assertTrue(done.await(30, java.util.concurrent.TimeUnit.SECONDS))
        pool.shutdown()
        val live = recorder.runs.value.single { it.id == runId }
        assertEquals(total, live.steps.size)

        recorder.finish(runId)
        val deadline = System.currentTimeMillis() + 30_000
        var stored = store.get(runId)
        while (stored?.endedAt == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(25)
            stored = store.get(runId)
        }
        assertTrue("store never finished the run", stored?.endedAt != null)
        assertEquals(total, stored!!.steps.size)
    }

    @Test fun stepAfterFinishIsIgnored() {
        val store = TraceStore(tmp.root)
        val recorder = TraceRecorder(store)
        val runId = recorder.start("dsh", "Finished")
        recorder.step(runId, TraceStep(1, "tool_result", "bash", "kept"))
        recorder.finish(runId)
        recorder.step(runId, TraceStep(2, "tool_result", "bash", "late"))
        val live = recorder.runs.value.single { it.id == runId }
        assertEquals(listOf("kept"), live.steps.map { it.detail })
        assertTrue(live.endedAt != null)
    }

    @Test fun theStoppedLabelExistsInBothLanguages() {
        listOf("values", "values-tr").forEach {
            assertTrue(it, File("src/main/res/$it/strings_engine.xml").readText().contains("name=\"trace_stopped\""))
        }
    }
}
