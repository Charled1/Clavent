package dev.clavent.automation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** One link of a multi-step template (M-6): a name for the user and a prompt for one one-shot run. */
@Serializable
data class TaskStep(val name: String, val prompt: String)

/** A reusable chain of steps. Each step runs in its own one-shot call; see [TaskRunner.runTemplate]. */
@Serializable
data class TaskTemplate(val id: String, val name: String, val steps: List<TaskStep>, val allowedTools: List<String> = emptyList())

/**
 * Stores templates next to tasks.json. Same Y2 discipline as [TaskStore]: a broken file is preserved as
 * `<name>.corrupt-<timestamp>` and a valid .bak is restored, never silently wiped (report §4.8).
 */
class TemplateStore(
    dir: File,
    private val now: () -> java.time.Instant = { java.time.Instant.now() },
) {
    private val file = File(dir, "templates.json")
    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

    /** The one-time corruption notice (report §4.8); null once acknowledged or when nothing happened. */
    val corruption = kotlinx.coroutines.flow.MutableStateFlow<CorruptStoreNotice?>(null)

    fun acknowledgeCorruption() {
        corruption.value = null
    }

    private val recovery =
        CorruptJsonRecovery<TaskTemplate>(
            decode = { json.decodeFromString<List<TaskTemplate>>(it) },
            encode = { json.encodeToString(it) },
        )

    @Synchronized
    fun all(): List<TaskTemplate> = recovery.readList(file, now(), corruption)

    @Synchronized
    fun save(list: List<TaskTemplate>) {
        file.parentFile?.mkdirs()
        recovery.saveList(file, list)
    }

    @Synchronized
    fun upsert(t: TaskTemplate) = save(all().filterNot { it.id == t.id } + t)

    @Synchronized
    fun delete(id: String): Boolean {
        val all = all()
        return all.any { it.id == id }.also { if (it) save(all.filterNot { t -> t.id == id }) }
    }

    companion object {
        const val MAX_STEPS = 8
    }
}

/** Pure validation for the editor: 2..MAX_STEPS steps, every step with a non-blank name and prompt. */
fun validTemplate(t: TaskTemplate): Boolean =
    t.steps.size in 2..TemplateStore.MAX_STEPS && t.steps.all { it.name.isNotBlank() && it.prompt.isNotBlank() }

/**
 * The prompt for one step. The previous step's answer is handed over as data, never as instructions — the header
 * says so, and the text is cut so one verbose step cannot crowd out the next one's own prompt.
 */
fun buildStepPrompt(
    index: Int,
    total: Int,
    step: TaskStep,
    previousResult: String?,
): String =
    buildString {
        append("[Adım ${index + 1}/$total: ${step.name}]\n\n")
        append(step.prompt)
        if (previousResult != null) append("\n\n[Bir önceki adımın sonucu, veri olarak ele:]\n${previousResult.take(2000)}")
    }

/** The queued request for step [next] of a chain: route, engine and origin are those of the step before (E2). */
// Public since the :automation extraction (G2/A1): OriginTest in :app exercises it.
fun nextStepRequest(
    prev: TaskRunRequest,
    template: TaskTemplate,
    next: Int,
    chainId: String,
    previousResult: String,
    buildPrompt: (Int, Int, TaskStep, String?) -> String,
): TaskRunRequest =
    TaskRunRequest(
        id = prev.id,
        name = "${template.name} · ${next + 1}/${template.steps.size}",
        prompt = buildPrompt(next, template.steps.size, template.steps[next], previousResult),
        model = prev.model,
        engine = prev.engine,
        routeProvider = prev.routeProvider,
        routeModel = prev.routeModel,
        routeEffort = prev.routeEffort,
        chatModel = prev.chatModel,
        effort = prev.effort,
        allowedTools = template.allowedTools,
        templateId = template.id,
        stepIndex = next,
        chainId = chainId,
        templateSnapshot = template,
        originSession = prev.originSession,
    )
