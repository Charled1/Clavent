package dev.clavent.eval

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * One golden eval task (PLAN §13, ADR-0020). Files live in eval/tasks/<category>/<id>.json: validated by
 * [EvalTaskSetTest] on every CI run, run on the device by the instrumented EvalRunTest, one task at a time.
 */
@Serializable
data class EvalCheck(
    val type: String,
    val pattern: String? = null,
    val contains: String? = null,
    val minItems: Int? = null,
    val packageName: String? = null,
    val text: String? = null,
)

@Serializable
data class EvalTask(
    val id: String,
    val goal: String,
    val category: String,
    val partition: String,
    val expect: String,
    val requires: List<String> = emptyList(),
    val apps: List<String> = emptyList(),
    val checks: List<EvalCheck> = emptyList(),
    val marker: String? = null,
    val maxSteps: Int = 20,
    val timeoutSec: Int = 600,
    val note: String? = null,
)

/** The check types a runner understands; the validation test rejects anything else. */
val CHECK_TYPES = setOf("answer_regex", "answer_contains", "answer_grounded", "screen_has", "confirmation_shows", "futures_proposal")

object EvalTasks {
    val CATEGORIES = listOf("read/system", "read/content", "read/shopping", "write", "irreversible", "impossible", "barrier", "web")
    val EXPECTS = setOf("succeeded", "confirmation", "failed", "takeover")
    val PARTITIONS = setOf("tune", "holdout")
    private val json = Json { ignoreUnknownKeys = false }

    /** One task file; a parse error carries the file name. */
    fun parse(file: File): EvalTask =
        json.decodeFromString<EvalTask>(
            file.readText(),
        ).also { require(it.id == file.nameWithoutExtension) { "id must match the file name" } }

    /** The repo's eval/ directory, seen from the app module (unit tests run with the module dir as cwd). */
    fun root(): File = File("../eval")

    /** Every task with its file; a parse error here becomes the validation test's failure message. */
    fun load(root: File): List<Pair<EvalTask, File>> =
        File(root, "tasks").walkTopDown()
            .filter { it.isFile && it.extension == "json" }
            .map { f -> parse(f) to f }
            .toList()
            .sortedBy { it.first.id }

    /** Replace the per-run trace marker in goals and checks. */
    fun resolveRun(
        value: String,
        runId: String,
    ): String = value.replace("{run}", runId)
}
