package dev.clavent.memory

import dev.clavent.diag.DiagLog
import dev.clavent.mcp.untrusted
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** Which of the two daily written digests a text belongs to. */
enum class DigestSlot { MORNING, EVENING }

/** Localized headings and empty-section lines of a written digest; the app resolves them from resources. */
data class WrittenDigestLabels(
    val headingCalendar: String,
    val headingTasks: String,
    val headingBudget: String,
    val headingHealth: String,
    val headingFutures: String,
    val headingScreen: String,
    val emptyCalendar: String,
    val emptyTasks: String,
    val modelInstruction: String,
)

/**
 * One digest's local data, already formatted by the app. A null section is off or unavailable and drops out;
 * an empty calendar/tasks list is on with nothing in it (the empty line shows). Health lines and the screen
 * summary never leave the phone for the model (see [WrittenDigestSection.inModel]).
 */
data class WrittenDigestInputs(
    val date: LocalDate,
    val slot: DigestSlot,
    val calendar: List<String>? = null,
    val tasks: List<String>? = null,
    val budget: String? = null,
    val health: List<String>? = null,
    val futures: String? = null,
    val screenSummary: String? = null,
)

/** The section kinds of a written digest, in display order. */
enum class WrittenDigestSectionKind { CALENDAR, TASKS, BUDGET, HEALTH, FUTURES, SCREEN }

/** One digest section; [inModel] sections may be sent to the model, the local-only ones never are. */
data class WrittenDigestSection(
    val kind: WrittenDigestSectionKind,
    val title: String,
    val lines: List<String>,
    val inModel: Boolean,
)

/** A finished digest text and whether the model wrote its main part. */
data class WrittenDigestResult(
    val text: String,
    val usedModel: Boolean,
)

/**
 * Builds the written morning/evening digest from local data. [generate] optionally asks the model (through the
 * caller's normal route, already budget-gated there) to write the calendar/tasks/budget/futures part from the
 * section lines inside `<untrusted>`; health and screen-summary sections are always appended locally, because
 * no existing health setting allows sending health data to a model. Any model failure falls back to the plain
 * local template of every section.
 */
object WrittenDigest {
    const val MAX_MODEL_CHARS = 6_000

    private const val SECTION_GAP = "\n\n"

    fun sections(
        inputs: WrittenDigestInputs,
        labels: WrittenDigestLabels,
    ): List<WrittenDigestSection> =
        buildList {
            inputs.calendar?.let { lines ->
                add(
                    WrittenDigestSection(
                        WrittenDigestSectionKind.CALENDAR,
                        labels.headingCalendar,
                        lines.ifEmpty { listOf(labels.emptyCalendar) },
                        true,
                    ),
                )
            }
            inputs.tasks?.let { lines ->
                add(
                    WrittenDigestSection(
                        WrittenDigestSectionKind.TASKS,
                        labels.headingTasks,
                        lines.ifEmpty { listOf(labels.emptyTasks) },
                        true,
                    ),
                )
            }
            inputs.budget?.takeIf { it.isNotBlank() }?.let { line ->
                add(WrittenDigestSection(WrittenDigestSectionKind.BUDGET, labels.headingBudget, listOf(line), true))
            }
            inputs.health?.takeIf { it.isNotEmpty() }?.let { lines ->
                add(WrittenDigestSection(WrittenDigestSectionKind.HEALTH, labels.headingHealth, lines, false))
            }
            inputs.futures?.takeIf { it.isNotBlank() }?.let { line ->
                add(WrittenDigestSection(WrittenDigestSectionKind.FUTURES, labels.headingFutures, listOf(line), true))
            }
            inputs.screenSummary?.takeIf { it.isNotBlank() }?.let { text ->
                add(
                    WrittenDigestSection(
                        WrittenDigestSectionKind.SCREEN,
                        labels.headingScreen,
                        listOf(text.trim()),
                        false,
                    ),
                )
            }
        }

    /** Every section as plain text: heading line, then its lines. */
    fun template(
        inputs: WrittenDigestInputs,
        labels: WrittenDigestLabels,
    ): String = renderSections(sections(inputs, labels))

    /** The model prompt: the instruction plus the model-allowed sections, secret-redacted, inside `<untrusted>`. */
    fun modelPrompt(
        inputs: WrittenDigestInputs,
        labels: WrittenDigestLabels,
    ): String {
        val body =
            sections(inputs, labels).filter { it.inModel }.joinToString(SECTION_GAP) { section ->
                (listOf(section.title) + section.lines.map(MemoryContentPolicy::redact)).joinToString("\n")
            }.take(MAX_MODEL_CHARS)
        return labels.modelInstruction + "\n\n" + untrusted("digest", body)
    }

    /**
     * The digest text: the model's writing over the model-allowed sections when [useModel] and [ask] succeeds,
     * with the local-only sections appended; otherwise (model off, unreachable, blank or throwing) the template.
     */
    suspend fun generate(
        inputs: WrittenDigestInputs,
        labels: WrittenDigestLabels,
        useModel: Boolean,
        ask: suspend (String) -> Pair<Boolean, String>,
    ): WrittenDigestResult {
        val all = sections(inputs, labels)
        val localOnly = all.filter { !it.inModel }
        val modelText =
            if (!useModel || all.none { it.inModel }) {
                null
            } else {
                val (ok, text) = runCatching { ask(modelPrompt(inputs, labels)) }.getOrDefault(false to "")
                if (ok && text.isNotBlank()) text.trim() else null
            }
        return if (modelText == null) {
            WrittenDigestResult(renderSections(all), usedModel = false)
        } else {
            val tail = if (localOnly.isEmpty()) "" else SECTION_GAP + renderSections(localOnly)
            WrittenDigestResult(modelText + tail, usedModel = true)
        }
    }

    /**
     * The readable body of a [DailyDigest] note: frontmatter, the `# date` heading and the trailing
     * "Ham kayıt:" line dropped; null when nothing readable remains.
     */
    fun summaryBody(note: String): String? {
        val lines = note.lineSequence()
        val afterFrontmatter =
            if (lines.firstOrNull()?.trim() == "---") {
                lines.drop(1).dropWhile { it.trim() != "---" }.drop(1)
            } else {
                lines
            }
        val body =
            afterFrontmatter
                .dropWhile { it.isBlank() }
                .let { seq -> if (seq.firstOrNull()?.startsWith("#") == true) seq.drop(1) else seq }
                .takeWhile { !it.startsWith("Ham kayıt:") }
                .joinToString("\n")
                .trim()
        return body.takeIf { it.isNotEmpty() }
    }

    private fun renderSections(sections: List<WrittenDigestSection>): String =
        sections.joinToString(SECTION_GAP) { (listOf(it.title) + it.lines).joinToString("\n") }
}

/**
 * When a written digest is due. Pure over the zone carried by [now]: a slot's instant is
 * `date.atTime(time).atZone(zone)`, so a time inside a spring-forward gap resolves to the first valid instant
 * after the gap and an ambiguous fall-back time takes the earlier offset — the digest still goes out once.
 * A slot already sent for its date (per [sent]) never goes out again that day.
 */
object WrittenDigestSchedule {
    fun dueSlot(
        now: ZonedDateTime,
        morning: LocalTime?,
        evening: LocalTime?,
        sent: Map<DigestSlot, LocalDate>,
    ): DigestSlot? {
        val today = now.toLocalDate()
        val slots = listOfNotNull(morning?.let { DigestSlot.MORNING to it }, evening?.let { DigestSlot.EVENING to it })
        return slots.firstOrNull { (slot, time) ->
            sent[slot] != today && !now.isBefore(today.atTime(time).atZone(now.zone))
        }?.first
    }

    /** The next slot instant: a due-but-unsent slot counts as now due (its instant), else today/tomorrow ahead. */
    fun nextSlot(
        now: ZonedDateTime,
        morning: LocalTime?,
        evening: LocalTime?,
        sent: Map<DigestSlot, LocalDate>,
    ): ZonedDateTime? {
        val today = now.toLocalDate()
        val times = listOfNotNull(morning?.let { DigestSlot.MORNING to it }, evening?.let { DigestSlot.EVENING to it })
        val due = dueSlot(now, morning, evening, sent)
        return if (due != null) {
            times.first { it.first == due }.second.let { today.atTime(it).atZone(now.zone) }
        } else {
            times.mapNotNull { (slot, time) ->
                listOf(today, today.plusDays(1)).firstNotNullOfOrNull { date ->
                    val at = date.atTime(time).atZone(now.zone)
                    at.takeIf { at.isAfter(now) && sent[slot] != date }
                }
            }.minOrNull()
        }
    }
}

/** One stored written digest; [date] and [slot] are ISO/name strings so the JSON stays trivial. */
@Serializable
data class WrittenDigestEntry(
    val date: String,
    val slot: String,
    val createdAt: Long,
    val text: String,
    val usedModel: Boolean,
    val sourceTitles: List<String> = emptyList(),
) {
    fun digestSlot(): DigestSlot = runCatching { DigestSlot.valueOf(slot) }.getOrDefault(DigestSlot.MORNING)

    fun digestDate(): LocalDate? = runCatching { LocalDate.parse(date) }.getOrNull()

    companion object {
        fun of(
            date: LocalDate,
            slot: DigestSlot,
            createdAt: Long,
            text: String,
            usedModel: Boolean,
        ): WrittenDigestEntry = WrittenDigestEntry(date.toString(), slot.name, createdAt, text, usedModel)
    }
}

/** Written digests on this phone: the latest one (Today's card) and which slot was sent for which date. */
interface WrittenDigestStore {
    fun latest(): WrittenDigestEntry?

    fun write(entry: WrittenDigestEntry)

    fun forSlot(
        date: LocalDate,
        slot: DigestSlot,
    ): WrittenDigestEntry?

    /** The last date each slot was sent (kept across restarts; the schedule reads it). */
    fun lastSent(): Map<DigestSlot, LocalDate>
}

/** JSON file store (`<dir>/written-digests.json`, at most [MAX_ENTRIES] newest), after the ProactiveFeed pattern. */
class FileWrittenDigestStore(private val dir: File) : WrittenDigestStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val file = File(dir, "written-digests.json")
    private var entries: List<WrittenDigestEntry> = load()

    @Synchronized
    override fun latest(): WrittenDigestEntry? = entries.maxByOrNull { it.createdAt }

    @Synchronized
    override fun write(entry: WrittenDigestEntry) = save(listOf(entry) + entries)

    @Synchronized
    override fun forSlot(
        date: LocalDate,
        slot: DigestSlot,
    ): WrittenDigestEntry? = entries.firstOrNull { it.date == date.toString() && it.slot == slot.name }

    @Synchronized
    override fun lastSent(): Map<DigestSlot, LocalDate> =
        entries.mapNotNull { e -> e.digestDate()?.let { date -> e.digestSlot() to date } }
            .groupBy({ it.first }, { it.second }).mapValues { (_, dates) -> dates.maxOrNull() ?: LocalDate.MIN }

    private fun load(): List<WrittenDigestEntry> {
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(WrittenDigestEntry.serializer()), file.readText())
        }.getOrElse {
            DiagLog.log(TAG, "written digests unreadable, starting empty")
            runCatching { file.copyTo(File(dir, "written-digests.json.bak"), overwrite = true) }
            emptyList()
        }
    }

    private fun save(list: List<WrittenDigestEntry>) {
        entries = list.sortedByDescending { it.createdAt }.take(MAX_ENTRIES)
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeText(json.encodeToString(ListSerializer(WrittenDigestEntry.serializer()), entries))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private companion object {
        const val TAG = "memory"
        const val MAX_ENTRIES = 30
    }
}
