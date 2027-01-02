package dev.clavent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * How the agent's real work is read and summed up (ADR-0084). The engine writes `performance.jsonl`;
 * `engine/test/performance.test.mjs` checks that it writes exactly the fixture read here.
 */
class AgentPerformanceTest {
    @get:Rule val temp = TemporaryFolder()

    private val from = 1_766_200_000_000L
    private val minute = 60_000L
    private val day = 24 * 60 * minute
    private val fixture = File("../engine/test/fixtures/performance/performance.jsonl").readText()

    private fun read(
        text: String?,
        now: Long = from + day,
        older: String? = null,
    ): List<AgentWork> {
        text?.let { File(temp.root, "performance.jsonl").writeText(it) }
        older?.let { File(temp.root, "performance.old.jsonl").writeText(it) }
        return AgentPerformanceStore(temp.root) { now }.work()
    }

    @Test fun `the engine's lines are read as pieces of work`() {
        val work = read(fixture)
        assertEquals(
            listOf("OK", "FAILED", "FAILED", "OK", "USER", "DOUBT"),
            work.map { it.outcome.name },
        )
        val first = work.first()
        assertEquals("acme/big", "${first.provider}/${first.model}")
        val times = with(first) { listOf(ms, thinkMs, toolMs, userMs) }
        assertEquals(listOf(20_000L, 11_000L, 4_000L, 5_000L), times)
        assertEquals(listOf(2, 1, 0), listOf(first.calls, first.failed, first.repeated))
        assertEquals(20_300L, work.last().tokens)
    }

    @Test fun `work that was cut off counts as failed, unless the app took it up again`() {
        val work = read(fixture)
        val cut = work.single { it.why == "cut" }
        assertTrue(cut.task)
        assertNull(cut.ms)
        assertEquals(1, work.count { it.at in (from + 3 * minute)..(from + 5 * minute) })
    }

    @Test fun `work that may still be running is not counted yet`() {
        val start = fixture.lines()[2]
        assertTrue(read(start, now = from + 5 * minute).isEmpty())
        assertEquals(1, read(start, now = from + day).size)
        val laterTurn = fixture.lines()[1].replace("-1\"", "-2\"").replace("6b6e7f77762c", "cd01e82400d0")
        val ended = read("$start\n$laterTurn", now = from + 5 * minute)
        assertEquals("a later turn of the same conversation proves it ended", 2, ended.size)
    }

    @Test fun `both files are read, broken and unknown lines are skipped`() {
        val lines = fixture.trim().lines()
        val older = lines.take(2).joinToString("\n") + "\n{\"v\":1,\"id\":"
        val work = read(lines.drop(2).joinToString("\n"), older = older)
        assertEquals(6, work.size)
        assertTrue(read("{\"v\":2,\"id\":\"a-1\",\"outcome\":\"ok\",\"at\":$from}\nnot json\n", older = "").isEmpty())
        assertEquals(emptyList<AgentWork>(), AgentPerformanceStore(File(temp.root, "missing")).work())
    }

    @Test fun `a job of the exam is no work the user asked for`() {
        val line = fixture.lines()[1]
        assertEquals(1, read(line).size)
        assertEquals(0, read(line.replace(Regex("\"run\":\"\\w+\""), "\"run\":\"exam\"")).size)
    }

    private var seq = 0

    @Suppress("LongParameterList") // Every test names only what it is about.
    private fun done(
        outcome: WorkOutcome = WorkOutcome.OK,
        at: Long = from,
        model: String = "big",
        ms: Long = 10_000,
        calls: Int = 4,
        failed: Int = 0,
        repeated: Int = 0,
        why: String? = null,
    ) = AgentWork(
        id = "w${++seq}-1", at = at, task = false, provider = "acme", model = model, outcome = outcome, why = why,
        ms = ms, thinkMs = ms / 2, toolMs = ms / 4, userMs = 0,
        calls = calls, failed = failed, repeated = repeated, tokens = 1_000,
    )

    private fun many(
        count: Int,
        ok: Int,
        at: Long = from,
        model: String = "big",
    ) = List(count) { done(if (it < ok) WorkOutcome.OK else WorkOutcome.FAILED, at, model) }

    @Test fun `the share of finished work leaves out what the user ended`() {
        val report =
            AgentReport.of(
                many(3, ok = 2) + done(WorkOutcome.DOUBT) + done(WorkOutcome.USER, failed = 3, calls = 9) +
                    done(WorkOutcome.FAILED, at = from - 31 * day),
                now = from,
            )
        assertEquals(listOf(4, 2, 1, 1, 1), listOf(report.total, report.ok, report.doubt, report.failed, report.user))
        assertEquals(50, report.okPercent)
        assertEquals("the user's own stops say nothing about wasted calls", 0, report.wastedPerHundred)
    }

    @Test fun `getting past trouble, wasted calls and the time split are summed over the work`() {
        val report =
            AgentReport.of(
                listOf(
                    done(failed = 1, calls = 5, ms = 10_000),
                    done(WorkOutcome.DOUBT, failed = 1, repeated = 1, calls = 5, ms = 30_000),
                    done(ms = 20_000, calls = 10),
                ),
                now = from,
            )
        assertEquals(listOf(2, 1), listOf(report.troubled, report.recovered))
        assertEquals(15, report.wastedPerHundred)
        assertEquals(20_000L, report.medianMs)
        assertEquals(TimeSplit(think = 50, tools = 25, user = 0, app = 25), report.time)
        assertEquals(1_000L, report.medianTokens)
    }

    @Test fun `thinking is told apart into turns, the time of one and what it writes`() {
        val work =
            listOf(
                done(ms = 40_000).copy(steps = 4, tokens = 10_400, outTokens = 400, cachedTokens = 9_000),
                done(ms = 80_000).copy(steps = 6, tokens = 10_600, outTokens = 600, cachedTokens = 7_000),
                done(ms = 9_000),
            )
        assertEquals(ModelTurns(perWork = 4, ms = 6_000, written = 100, cachedPercent = 80), AgentReport.of(work, from).turns)
        assertNull(AgentReport.of(listOf(done()), from).turns)
        assertTrue("the engine's own lines say it", read(fixture).first().steps > 0)
    }

    @Test fun `reasons are counted most frequent first and nothing is invented without work`() {
        val failures = listOf("loop", "cut", "loop").map { done(WorkOutcome.FAILED, why = it) }
        assertEquals(listOf("loop" to 2, "cut" to 1), AgentReport.of(failures, from).reasons)
        val none = AgentReport.of(listOf(done(WorkOutcome.USER)), from)
        assertNull(none.okPercent)
        assertNull(none.medianMs)
        assertNull(none.wastedPerHundred)
    }

    @Test fun `each model is held to the same yardstick, the most used first`() {
        val rows = AgentReport.of(many(3, 3, model = "small") + many(4, 2, model = "big"), from).models
        assertEquals(listOf("big" to 50, "small" to 100), rows.map { it.model to it.okPercent })
        assertEquals("each model's own work, counted", listOf(Triple(2, 0, 2), Triple(3, 0, 0)), rows.map { Triple(it.ok, it.doubt, it.failed) })
    }

    // The week before [from] against the four weeks before that.
    private val week = from - day
    private val before = from - 14 * day

    @Test fun `a change of model is not mistaken for a change of the agent`() {
        // Each model did exactly as well as before; only the mix moved to the weaker one.
        val earlier = many(20, 18, before, "strong") + many(20, 10, before, "weak")
        val work = earlier + many(2, 2, week, "strong") + many(40, 20, week, "weak")
        assertEquals(AgentTrend.Same, AgentReport.of(work, from).trend)
    }

    @Test fun `the same models doing clearly better or worse is a change`() {
        val up = AgentReport.of(many(40, 20, before) + many(40, 34, week), from).trend
        assertEquals(AgentTrend.Changed(35), up)
        val down = AgentReport.of(many(40, 36, before) + many(40, 20, week), from).trend
        assertEquals(AgentTrend.Changed(-40), down)
        val oneMore = AgentReport.of(many(40, 30, before) + many(20, 16, week), from)
        assertEquals("one more or less is chance", AgentTrend.Same, oneMore.trend)
    }

    @Test fun `too little work, or none with the same model, gives no comparison`() {
        assertEquals(AgentTrend.TooLittle, AgentReport.of(many(40, 30, before) + many(9, 2, week), from).trend)
        val switched = AgentReport.of(many(40, 30, before, "old") + many(40, 10, week, "new"), from)
        assertEquals(AgentTrend.TooLittle, switched.trend)
    }

    @Test fun specialistResultsExcludeCancelledWorkAndDoNotDoubleCountParentTurns() {
        val rows = listOf("a:x:ok", "a:x:user", "a:y:doubt", "b:x:failed")
        File(temp.root, "performance.jsonl").writeText(
            rows.mapIndexed { i, row ->
                val (agent, area, outcome) = row.split(":")
                """{"v":1,"id":"s-$i","at":$from,"run":"specialist","specialist":"$agent","area":"$area","outcome":"$outcome","costUsd":${if (i == 0) "0.03" else "null"}}"""
            }.joinToString("\n"),
        )
        val store = AgentPerformanceStore(temp.root)
        assertTrue(store.work().isEmpty())
        val report = store.specialists()
        assertEquals(3, report.size)
        assertEquals(0.03, report.single { it.id == "a" && it.area == "x" }.costUsd!!, 0.00001)
        assertTrue(report.single { it.id == "b" }.costUsd == null)
        assertTrue(report.all { it.lastAt == from })
        assertTrue(report.all { it.limited && it.observations == 1 })
        assertEquals(1, report.single { it.id == "a" && it.area == "x" }.verified)
    }
}
