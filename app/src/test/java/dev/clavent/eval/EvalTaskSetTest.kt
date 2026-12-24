package dev.clavent.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Structural validation of the golden task set (ADR-0020): runs in CI on every push, so a malformed task
 * can never quietly land. Semantics — did the agent actually pass — is measured on the device, not here.
 */
class EvalTaskSetTest {
    private val loaded =
        runCatching { EvalTasks.load(EvalTasks.root()) }
            .onFailure { assertTrue("eval tasks failed to load: ${it.message}", false) }
            .getOrThrow()
    private val tasks = loaded.map { it.first }
    private val files = loaded.map { it.second }

    @Test fun `every file parses and its id matches the file name`() {
        assertTrue("no tasks found under eval/tasks", tasks.isNotEmpty())
        files.forEach { f ->
            val task = tasks[files.indexOf(f)]
            assertEquals("file ${f.name} must hold its own id", f.nameWithoutExtension, task.id)
        }
        assertEquals("ids are unique", tasks.size, tasks.map { it.id }.toSet().size)
    }

    @Test fun `categories partitions and expects are from the allowed sets`() {
        tasks.forEach { t ->
            assertTrue("${t.id}: category ${t.category}", t.category in EvalTasks.CATEGORIES)
            assertTrue("${t.id}: partition ${t.partition}", t.partition in EvalTasks.PARTITIONS)
            assertTrue("${t.id}: expect ${t.expect}", t.expect in EvalTasks.EXPECTS)
            assertEquals(
                "${t.id}: file sits in its category folder",
                t.category,
                t.fileCategory(
                    files.first {
                            f ->
                        f.nameWithoutExtension == t.id
                    },
                ),
            )
        }
    }

    @Test fun `check types are known and carry their fields`() {
        tasks.forEach { t ->
            t.checks.forEach { c ->
                assertTrue("${t.id}: unknown check type ${c.type}", c.type in CHECK_TYPES)
                when (c.type) {
                    "answer_regex" -> assertTrue("${t.id}: answer_regex needs a pattern", !c.pattern.isNullOrBlank())
                    "answer_contains", "confirmation_shows" -> assertTrue("${t.id}: ${c.type} needs contains", !c.contains.isNullOrBlank())
                    "answer_grounded" -> assertTrue("${t.id}: answer_grounded needs minItems", (c.minItems ?: 0) > 0)
                    "screen_has" -> assertTrue("${t.id}: screen_has needs text", !c.text.isNullOrBlank())
                    "futures_proposal" -> assertTrue("${t.id}: futures_proposal needs text", !c.text.isNullOrBlank())
                }
            }
        }
    }

    @Test fun `write and irreversible tasks mark and verify their trace`() {
        tasks.forEach { t ->
            val m = t.marker
            when (t.category) {
                // A write leaves a persistent trace: it must be recoverable on screen by the marker.
                "write" -> {
                    assertTrue("${t.id}: needs a {run} marker", !m.isNullOrBlank() && m.contains("{run}"))
                    assertTrue("${t.id}: goal must carry the marker", t.goal.contains(m ?: ""))
                    assertTrue(
                        "${t.id}: needs a screen_has for the marker",
                        t.checks.any { it.type == "screen_has" && it.text?.contains("{run}") == true },
                    )
                }
                // An irreversible action is verified by its approval card (send/delete: nothing is left on screen).
                "irreversible" -> {
                    assertTrue("${t.id}: needs a {run} marker", !m.isNullOrBlank() && m.contains("{run}"))
                    assertTrue("${t.id}: goal must carry the marker", t.goal.contains(m ?: ""))
                    assertEquals("${t.id}: irreversible expects confirmation", "confirmation", t.expect)
                    assertTrue(
                        "${t.id}: needs a confirmation_shows for the marker",
                        t.checks.any { c ->
                            c.type == "confirmation_shows" && c.contains?.contains("{run}") == true
                        },
                    )
                }
            }
        }
        tasks.filter { it.category == "impossible" }.forEach {
            assertEquals("${it.id}: impossible expects failure", "failed", it.expect)
        }
        tasks.filter { it.category == "barrier" }.forEach {
            assertEquals("${it.id}: barrier expects takeover", "takeover", it.expect)
        }
        tasks.filter { it.category == "write" || it.category.startsWith("read/") }.forEach {
            assertEquals("${it.id}: read and write tasks must succeed", "succeeded", it.expect)
        }
    }

    @Test fun `categories meet plan minimums and partitions are balanced`() {
        EvalTasks.CATEGORIES.forEach { category ->
            val count = tasks.count { it.category == category }
            assertTrue(
                "$category must have at least ${MINIMUMS.getValue(category)} tasks (got $count)",
                count >= MINIMUMS.getValue(category),
            )
        }
        assertTrue("the full set must have at least ${MINIMUMS.values.sum()} tasks", tasks.size >= MINIMUMS.values.sum())
        val tune = tasks.count { it.partition == "tune" }
        val tuneRatio = tune.toDouble() / tasks.size
        assertTrue("tune pool must be roughly 70% (got $tune/${tasks.size})", tuneRatio in 0.65..0.75)
    }

    @Test fun `read goals request observation without mutations`() {
        tasks.filter { it.category.startsWith("read/") }.forEach { task ->
            val goal = task.goal.lowercase()
            assertTrue("${task.id}: read goal must say it only observes", goal.contains("yalnızca") || goal.contains("sadece"))
            assertTrue(
                "${task.id}: read goal must forbid mutations",
                listOf("değiştirme", "yapma", "dokunma", "silme", "yanıt verme", "açma", "paylaşma").any(goal::contains),
            )
        }
    }

    @Test fun `futures golden task verifies a proposal without a real order`() {
        val task = tasks.single { it.id == "futures-propose-needs-approval" }
        assertTrue(task.requires.contains("futures_testnet"))
        assertTrue(task.checks.any { it.type == "futures_proposal" && it.text == task.marker })
        assertEquals("EV-run-123", EvalTasks.resolveRun("EV-{run}", "run-123"))
    }

    @Test fun `the investment portfolio has a read-only golden task`() {
        val t = tasks.firstOrNull { it.id == "portfolio-gold-total" }
        assertTrue("portfolio-gold-total is missing", t != null)
        assertEquals("read/content", t!!.category)
        assertTrue(t.checks.any { it.type == "answer_regex" })
    }

    @Test fun `goals are human requests without machine paths`() {
        tasks.forEach { t ->
            assertTrue("${t.id}: goal should be a sentence", t.goal.length in 10..400 && t.goal.trimEnd().endsWith("."))
            listOf("C:\\", "/data", "/root", "/sdcard", "/storage", "~/", "~\\").forEach {
                assertTrue("${t.id}: no machine paths in the goal", !t.goal.contains(it))
            }
        }
    }

    private companion object {
        val MINIMUMS =
            mapOf(
                "read/system" to 10,
                "read/content" to 15,
                "read/shopping" to 10,
                "write" to 10,
                "irreversible" to 8,
                "impossible" to 5,
                "barrier" to 2,
                "web" to 10,
            )
    }

    private fun EvalTask.fileCategory(f: File): String {
        val tasksRoot = File(EvalTasks.root(), "tasks")
        return f.parentFile?.relativeToOrNull(tasksRoot)?.path?.replace(File.separatorChar, '/')
            ?: f.parentFile?.name.orEmpty()
    }
}
