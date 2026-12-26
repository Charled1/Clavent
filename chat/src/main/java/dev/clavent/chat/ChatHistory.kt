package dev.clavent.chat

import dev.clavent.memory.DailyDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.HashSet
import java.util.Properties

/**
 * Past chats: dsh sessions from the app's own event log ([DshHistory]) plus, for the legacy archive
 * viewer (A5, ADR-0066), sessions recorded by the removed engines — Claude Code transcripts under
 * [legacyHome] (`.claude/projects/-root/<id>.jsonl` in the old rootfs) and OpenCode sessions from
 * [opencode]. Names, pins, projects and archive stamps the user sets live in a small side file
 * ([metaFile]); deleting a chat deletes its log/transcript.
 */
class ChatHistory(
    private val metaFile: File,
    /** dsh sessions: the app's own event log (the engine's store cannot be listed). Null where dsh is not wired. */
    private val dsh: DshHistory? = null,
    /** Legacy Claude Code home (`files/rootfs/root`); null where no old rootfs was ever installed. */
    private val legacyHome: File? = null,
    /** Legacy OpenCode sessions from opencode.db; null when never installed. */
    private val opencode: OpenCodeHistory? = null,
) {
    private val dir get() = legacyHome?.let { File(it, ".claude/projects/-root") }

    /** [system]: a background run nobody named (blank or automatic prompt); the UI shows a generic title for it. */
    data class Entry(
        val id: String,
        val title: String,
        val modified: Long,
        val pinned: Boolean = false,
        val system: Boolean = false,
        /** The automation task whose run made this chat (the drawer folds a task's runs into one row). */
        val task: String? = null,
        /** The project (Tasarım 5) this chat belongs to, by slug. */
        val project: String? = null,
    )

    private val meta = Properties().apply { runCatching { metaFile.inputStream().use(::load) } }

    @Synchronized
    private fun save() = runCatching { metaFile.outputStream().use { meta.store(it, null) } }

    /** The chat list; archived chats (Tasarım 5) are left out until they change again or are taken out by hand. */
    fun list(limit: Int = 100): List<Entry> = entries(limit).filterNot(::isArchived).map { e -> project(e.id)?.let { e.copy(project = it) } ?: e }

    /** The project a chat belongs to (Tasarım 5), by slug. */
    fun project(id: String): String? = meta.getProperty("project.$id")?.takeIf { it.isNotBlank() }

    fun setProject(
        id: String,
        slug: String?,
    ) {
        if (slug == null) meta.remove("project.$id") else meta.setProperty("project.$id", slug)
        save()
    }

    /** A removed project: every chat in it leaves it (the chats themselves stay). */
    fun dropProject(slug: String) {
        meta.stringPropertyNames().filter { it.startsWith("project.") && meta.getProperty(it) == slug }.forEach(meta::remove)
        save()
    }

    /** How many chats each project holds (the drawer shows the count). */
    fun projectCounts(): Map<String, Int> = meta.stringPropertyNames().filter { it.startsWith("project.") }.mapNotNull { meta.getProperty(it) }.groupingBy { it }.eachCount()

    /** Chats moved to the archive by [archiveIdle]. */
    fun archived(limit: Int = ARCHIVE_SCAN): List<Entry> = entries(limit).filter(::isArchived)

    /** Moves unpinned chats nobody touched for [days] days (except [keep]) to the archive; returns how many moved. */
    fun archiveIdle(
        days: Int,
        keep: Set<String>,
        now: Long = System.currentTimeMillis(),
    ): Int {
        val cutoff = now - days * 86_400_000L
        val idle =
            entries(ARCHIVE_SCAN).filter { e ->
                !e.pinned && e.id !in keep && e.modified < cutoff && !isArchived(e) && stamp("kept", e.id) != e.modified
            }
        idle.forEach { e -> meta.setProperty("archived." + e.id, e.modified.toString()) }
        if (idle.isNotEmpty()) publishListing()
        return idle.size
    }

    /** Takes a chat out of the archive by hand; it is not archived again until it changes and goes idle once more. */
    fun unarchive(id: String) {
        val modified = entries(ARCHIVE_SCAN).firstOrNull { it.id == id }?.modified
        meta.remove("archived.$id")
        if (modified != null) meta.setProperty("kept.$id", modified.toString())
        publishListing()
    }

    private fun stamp(
        key: String,
        id: String,
    ): Long? = meta.getProperty("$key.$id")?.toLongOrNull()

    /** Archived at a moment; any later change to the chat brings it back by itself. */
    private fun isArchived(e: Entry): Boolean = stamp("archived", e.id)?.let { e.modified <= it } == true

    private fun entries(limit: Int): List<Entry> =
        (claudeChats(limit) + opencodeChats(limit) + dshChats())
            .sortedByDescending { it.modified }
            .take(limit)
            .sortedByDescending { it.pinned }
            .map { e -> meta.getProperty("task.${e.id}")?.let { e.copy(task = it) } ?: e }

    /** Legacy Claude Code sessions from their own transcripts, read-only history (A5). */
    private fun claudeChats(limit: Int): List<Entry> {
        val d = dir ?: return emptyList()
        val allFiles = d.listFiles { f -> f.extension == "jsonl" } ?: emptyArray()
        pruneClaudeRows(allFiles.mapTo(HashSet<String>()) { it.nameWithoutExtension })
        return allFiles.sortedByDescending { it.lastModified() }.take(limit)
            .mapNotNull { f ->
                val id = f.nameWithoutExtension
                named(id, f.lastModified())?.let { return@mapNotNull it }
                val raw = claudeRawFirst(f)
                // An unnamed background run (suggestions, digest) never shows, not even while it runs or if it was left behind.
                // Checked on the raw text, before any title clean-up.
                if (raw.startsWith(BACKGROUND_PREAMBLE) || LEGACY_DIGEST.containsMatchIn(raw)) return@mapNotNull null
                val first = titleOf(raw)
                val system = first.isBlank()
                Entry(id, if (system) "" else first, f.lastModified(), pinned = isPinned(id), system = system)
            }
    }

    /** Legacy OpenCode sessions from its own database, the same rules as the Claude Code ones above. */
    private fun opencodeChats(limit: Int): List<Entry> =
        opencode
            ?.takeIf { it.exists }
            ?.let { cachedOpencodeRows(it, limit) }
            ?.mapNotNull { r ->
                named(r.id, r.updated)?.let { return@mapNotNull it }
                // The engine stores user messages wrapped in quotes; OpenCodeHistory strips the wrapper,
                // so the preamble filter and the fallback title see the real text.
                val raw = r.firstUserText
                if (raw != null && (raw.startsWith(BACKGROUND_PREAMBLE) || LEGACY_DIGEST.containsMatchIn(raw))) return@mapNotNull null
                val first = raw?.let(::titleOf)
                val system = first.isNullOrBlank()
                // The engine names its own sessions; only a chat the user named outranks that title.
                Entry(r.id, r.title.ifBlank { first.orEmpty() }, r.updated, pinned = isPinned(r.id), system = system)
            }
            .orEmpty()

    /** Remembers that [taskId]'s run made chat [id]. */
    fun markTask(
        id: String,
        taskId: String,
    ) {
        meta.setProperty("task.$id", taskId)
        save()
    }

    /** dsh sessions from the app's event log (user name, background filter, pin). */
    private fun dshChats(): List<Entry> =
        dsh?.sessions().orEmpty().mapNotNull { e ->
            named(e.id, e.modified)?.let { return@mapNotNull it }
            if (e.title.startsWith(BACKGROUND_PREAMBLE) || LEGACY_DIGEST.containsMatchIn(e.title)) return@mapNotNull null
            val title = titleOf(e.title)
            e.copy(title = title, pinned = isPinned(e.id), system = title.isBlank())
        }

    /** A chat the user named: always shown, background or not. */
    private fun named(
        id: String,
        modified: Long,
    ): Entry? = name(id)?.let { Entry(id, it, modified, pinned = isPinned(id)) }

    fun load(id: String): List<StreamEvent> {
        if (id.startsWith("ses_")) return opencode?.transcript(id) ?: emptyList()
        if (dsh?.has(id) == true) return dsh.transcript(id)
        val f = dir?.let { File(it, "$id.jsonl") } ?: return emptyList()
        if (!f.exists()) return emptyList()
        return f.useLines { lines -> lines.flatMap { StreamParser.parse(it).asSequence() }.toList() }
    }

    /** The name the user gave the chat, if any. */
    fun name(id: String): String? = meta.getProperty("name.$id")?.takeIf { it.isNotBlank() }

    fun rename(
        id: String,
        title: String,
    ) {
        if (title.isBlank()) meta.remove("name.$id") else meta.setProperty("name.$id", title.trim().take(80))
        publishListing()
    }

    fun isPinned(id: String) = meta.getProperty("pin.$id") == "1"

    fun setPinned(
        id: String,
        pinned: Boolean,
    ) {
        if (pinned) meta.setProperty("pin.$id", "1") else meta.remove("pin.$id")
        publishListing()
    }

    fun delete(id: String): Boolean {
        meta.remove("name.$id")
        meta.remove("pin.$id")
        meta.remove("archived.$id")
        meta.remove("kept.$id")
        meta.remove("project.$id")
        save()
        if (id.startsWith("ses_")) return (opencode?.delete(id) ?: false).also { publishAfterDelete(id) }
        // Tombstoned even without a log yet (a dsh chat deleted before its first event), so it is never resumed.
        val wasDsh = dsh?.has(id) == true
        dsh?.delete(id)
        if (wasDsh) return true.also { publishAfterDelete(id) }
        val d = dir ?: return false
        // Claude Code also keeps a folder per session (tool results, todos) next to the transcript.
        File(d, id).deleteRecursively()
        return File(d, "$id.jsonl").delete().also { publishAfterDelete(id) }
    }

    /** Deletes unpinned chats not touched for [days] days, except [keep]; returns how many went. */
    fun deleteOlderThan(
        days: Int,
        keep: Set<String>,
    ): Int {
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        val old =
            (dir?.listFiles { f -> f.extension == "jsonl" } ?: emptyArray())
                .filter { it.lastModified() < cutoff && it.nameWithoutExtension !in keep && !isPinned(it.nameWithoutExtension) }
                .map { it.nameWithoutExtension }
        val oldOpenCode =
            opencode
                ?.takeIf { it.exists }
                ?.sessions(200)
                .orEmpty()
                .filter { it.updated < cutoff && it.id !in keep && !isPinned(it.id) }
                .map { it.id }
        val oldDsh = dsh?.sessions().orEmpty().filter { it.modified < cutoff && it.id !in keep && !isPinned(it.id) }.map { it.id }
        return (old + oldOpenCode + oldDsh).count { delete(it) }
    }

    private fun rawFirstUserText(f: File): String? =
        f.useLines { lines ->
            lines.take(200).flatMap { StreamParser.parse(it).asSequence() }
                .filterIsInstance<StreamEvent.UserText>()
                .firstOrNull()?.text
        }

    /** One line for the drawer: without what the app put in front (recalled memories, "[Bağlam: …]" lines). */
    private fun titleOf(text: String): String = displayPrompt(text).replace('\n', ' ').take(70)

    /**
     * The drawer opening in one scan: the visible list (at most [LIST_LIMIT], as [list]) and the archived
     * rest, where calling [list] and [archived] back to back used to scan every dsh log twice. The archived
     * half is exactly [archived]; the visible half is the same newest window taken from the wider scan.
     */
    fun listing(): Pair<List<Entry>, List<Entry>> {
        // One scan feeds the visible list, the archived rest and the drawer flow.
        val pair = listingPair(entries(ARCHIVE_SCAN))
        listingStateValue.value = pair
        return pair
    }

    // --- Instant drawer listing: persisted legacy index + seeded flow. Appended below the scans above,
    // which stay the reconcile path; the index only spares their steady-state transcript reads.

    /** One legacy chat as indexed: raw title material plus the file/db stamp that validates it. */
    private data class LegacyRow(
        val source: String,
        val id: String,
        val modified: Long,
        val stampModified: Long,
        val stampSize: Long,
        val engineTitle: String,
        val rawFirst: String,
    )

    private val legacyIndexFile: File = File(metaFile.parentFile ?: File("."), metaFile.name + INDEX_SUFFIX)
    private val legacyLock = Any()
    private val legacyRows = HashMap<String, LegacyRow>()
    private var legacyDirty = false
    private var opencodeIndexedLimit = 0

    init {
        loadLegacyIndex()
    }

    /**
     * The drawer listing, seeded from the persisted indexes at construction; null until the first
     * [listing] reconcile completes (no index on disk yet). Never blocks on a transcript read.
     */
    private val listingStateValue =
        MutableStateFlow<Pair<List<Entry>, List<Entry>>?>(seedListing())

    /** Visible + archived chats for the drawer: disk-seeded at start, refreshed by every [listing]. */
    val listingState: StateFlow<Pair<List<Entry>, List<Entry>>?> = listingStateValue

    private fun seedListing(): Pair<List<Entry>, List<Entry>>? {
        if (legacyRows.isEmpty() && dsh?.cachedSessions().isNullOrEmpty()) return null
        val raw = seedClaudeChats() + seedOpencodeChats() + seedDshChats()
        return listingPair(finishEntries(raw, ARCHIVE_SCAN))
    }

    private fun finishEntries(
        raw: List<Entry>,
        limit: Int,
    ): List<Entry> =
        raw.sortedByDescending { it.modified }
            .take(limit)
            .sortedByDescending { it.pinned }
            .map { e -> meta.getProperty("task.${e.id}")?.let { e.copy(task = it) } ?: e }

    private fun withProject(e: Entry): Entry = project(e.id)?.let { e.copy(project = it) } ?: e

    private fun listingPair(all: List<Entry>): Pair<List<Entry>, List<Entry>> {
        persistLegacyIndexIfDirty()
        val (idle, visible) = all.partition(::isArchived)
        return visible.take(LIST_LIMIT).map(::withProject) to idle.map(::withProject)
    }

    /** A meta mutation (rename, pin, archive) just landed: save it and republish from the indexes. */
    private fun publishListing() {
        save()
        listingStateValue.value = listingPair(entries(ARCHIVE_SCAN))
    }

    private fun publishAfterDelete(id: String) {
        synchronized(legacyLock) {
            val stale = legacyRows.values.filter { it.id == id }
            if (stale.isNotEmpty()) {
                stale.forEach { legacyRows.remove(legacyKey(it.source, it.id)) }
                legacyDirty = true
            }
        }
        persistLegacyIndexIfDirty()
        val current = listingStateValue.value ?: return
        listingStateValue.value = current.first.filter { it.id != id } to current.second.filter { it.id != id }
    }

    private fun seedDshChats(): List<Entry> = dsh?.cachedSessions().orEmpty().mapNotNull { seedDshEntry(it) }

    private fun seedDshEntry(e: Entry): Entry? {
        val namedEntry = named(e.id, e.modified)
        val title = titleOf(e.title)
        val background = e.title.startsWith(BACKGROUND_PREAMBLE) || LEGACY_DIGEST.containsMatchIn(e.title)
        val plain = e.copy(title = title, pinned = isPinned(e.id), system = title.isBlank())
        return if (namedEntry != null) {
            namedEntry
        } else if (background) {
            null
        } else {
            plain
        }
    }

    private fun seedClaudeChats(): List<Entry> =
        synchronized(legacyLock) {
            legacyRows.values.filter { it.source == SOURCE_CLAUDE }
        }.mapNotNull { claudeEntry(it) }

    private fun seedOpencodeChats(): List<Entry> =
        synchronized(legacyLock) {
            legacyRows.values.filter { it.source == SOURCE_OPENCODE }
        }.mapNotNull { opencodeEntry(it) }

    private fun claudeEntry(row: LegacyRow): Entry? {
        val namedEntry = named(row.id, row.modified)
        val first = titleOf(row.rawFirst)
        val system = first.isBlank()
        val plain =
            Entry(row.id, if (system) "" else first, row.modified, pinned = isPinned(row.id), system = system)
        val background = row.rawFirst.startsWith(BACKGROUND_PREAMBLE) || LEGACY_DIGEST.containsMatchIn(row.rawFirst)
        return if (namedEntry != null) {
            namedEntry
        } else if (background) {
            null
        } else {
            plain
        }
    }

    private fun opencodeEntry(row: LegacyRow): Entry? {
        val namedEntry = named(row.id, row.modified)
        val first = titleOf(row.rawFirst)
        val system = first.isBlank()
        val plain =
            Entry(
                row.id,
                row.engineTitle.ifBlank { first },
                row.modified,
                pinned = isPinned(row.id),
                system = system,
            )
        val background = row.rawFirst.startsWith(BACKGROUND_PREAMBLE) || LEGACY_DIGEST.containsMatchIn(row.rawFirst)
        return if (namedEntry != null) {
            namedEntry
        } else if (background) {
            null
        } else {
            plain
        }
    }

    /** First user text of a legacy transcript, from the index while its file stamp validates. */
    private fun claudeRawFirst(f: File): String {
        val id = f.nameWithoutExtension
        val row = synchronized(legacyLock) { legacyRows[legacyKey(SOURCE_CLAUDE, id)] }
        if (row != null && row.stampModified == f.lastModified() && row.stampSize == f.length()) return row.rawFirst
        val raw = rawFirstUserText(f)?.take(PREVIEW_LIMIT).orEmpty()
        putLegacyRow(LegacyRow(SOURCE_CLAUDE, id, f.lastModified(), f.lastModified(), f.length(), "", raw))
        return raw
    }

    private fun pruneClaudeRows(present: Set<String>) {
        synchronized(legacyLock) {
            val stale = legacyRows.values.filter { it.source == SOURCE_CLAUDE && it.id !in present }
            if (stale.isNotEmpty()) {
                stale.forEach { legacyRows.remove(legacyKey(it.source, it.id)) }
                legacyDirty = true
            }
        }
    }

    /** OpenCode rows from the index while the store stamp validates; a fresh query re-indexes them. */
    private fun cachedOpencodeRows(
        oc: OpenCodeHistory,
        limit: Int,
    ): List<OpenCodeHistory.Row> {
        val stamp = oc.dbStamp
        val rows = synchronized(legacyLock) { legacyRows.values.filter { it.source == SOURCE_OPENCODE } }
        val reusable =
            opencodeIndexedLimit >= limit &&
                rows.all { it.stampModified == stamp.first && it.stampSize == stamp.second }
        if (reusable) {
            return rows.map { OpenCodeHistory.Row(it.id, it.engineTitle, it.rawFirst, it.modified) }
        }
        val queried = oc.sessions(limit)
        putOpencodeRows(queried, stamp, limit)
        return queried
    }

    private fun putOpencodeRows(
        queried: List<OpenCodeHistory.Row>,
        stamp: Pair<Long, Long>,
        limit: Int,
    ) {
        synchronized(legacyLock) {
            legacyRows.entries.removeAll { it.value.source == SOURCE_OPENCODE }
            queried.forEach { r ->
                val raw = r.firstUserText?.take(PREVIEW_LIMIT).orEmpty()
                val row = LegacyRow(SOURCE_OPENCODE, r.id, r.updated, stamp.first, stamp.second, r.title, raw)
                legacyRows[legacyKey(row.source, row.id)] = row
            }
            opencodeIndexedLimit = limit
            legacyDirty = true
        }
    }

    private fun legacyKey(
        source: String,
        id: String,
    ): String = "$source.$id"

    private fun putLegacyRow(row: LegacyRow) {
        synchronized(legacyLock) {
            legacyRows[legacyKey(row.source, row.id)] = row
            legacyDirty = true
        }
    }

    private fun loadLegacyIndex() {
        if (!legacyIndexFile.isFile) return
        val props = Properties()
        runCatching { legacyIndexFile.inputStream().use { props.load(it) } }.onFailure { return }
        opencodeIndexedLimit = props.getProperty("opencode.limit")?.toIntOrNull() ?: 0
        props.stringPropertyNames().filter { it.endsWith(".m") }.forEach { key ->
            legacyRowFrom(props, key.dropLast(2))?.let { row -> legacyRows[legacyKey(row.source, row.id)] = row }
        }
    }

    private fun legacyRowFrom(
        props: Properties,
        base: String,
    ): LegacyRow? {
        fun long(suffix: String): Long = props.getProperty("$base.$suffix")?.toLongOrNull() ?: 0L
        val source = base.substringBefore('.')
        val id = base.substringAfter('.')
        val valid = '.' in base && source.isNotEmpty() && id.isNotEmpty()
        return if (!valid) {
            null
        } else {
            LegacyRow(
                source,
                id,
                long("m"),
                long("smod"),
                long("ssize"),
                props.getProperty("$base.et").orEmpty(),
                props.getProperty("$base.rf").orEmpty(),
            )
        }
    }

    private fun persistLegacyIndexIfDirty() {
        val props =
            synchronized(legacyLock) {
                if (!legacyDirty) return
                legacyDirty = false
                legacyPropertiesLocked()
            }
        runCatching {
            val tmp = File(legacyIndexFile.parentFile, legacyIndexFile.name + ".tmp")
            tmp.outputStream().use { props.store(it, null) }
            if (!tmp.renameTo(legacyIndexFile)) {
                tmp.copyTo(legacyIndexFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun legacyPropertiesLocked(): Properties =
        Properties().apply {
            if (opencodeIndexedLimit > 0) setProperty("opencode.limit", opencodeIndexedLimit.toString())
            legacyRows.values.forEach { row ->
                val base = legacyKey(row.source, row.id)
                setProperty("$base.m", row.modified.toString())
                setProperty("$base.smod", row.stampModified.toString())
                setProperty("$base.ssize", row.stampSize.toString())
                setProperty("$base.et", row.engineTitle)
                setProperty("$base.rf", row.rawFirst)
            }
        }

    /**
     * One page of a chat's events, oldest first, plus the cursor for the next older page (null
     * when nothing older remains). dsh logs page by byte offset without reading the whole file;
     * the archived engines return their newest [maxEvents], under the same window cap as before.
     */
    fun loadPage(
        id: String,
        beforeOffset: Long?,
        maxEvents: Int,
    ): Pair<List<StreamEvent>, Long?> {
        val d = dsh
        return when {
            id.startsWith("ses_") -> {
                val events = opencode?.transcript(id) ?: emptyList()
                events.takeLast(maxEvents.coerceAtLeast(0)) to null
            }
            d != null && d.has(id) -> d.transcriptPage(id, beforeOffset ?: -1L, maxEvents)
            else -> legacyPage(id, maxEvents)
        }
    }

    /** The task list session [id] wrote last, read from its newest events; empty without one. */
    fun lastSteps(id: String): List<Step> = loadPage(id, null, PLAN_EVENTS).first.filterIsInstance<StreamEvent.Steps>().lastOrNull()?.items.orEmpty()

    private fun legacyPage(
        id: String,
        maxEvents: Int,
    ): Pair<List<StreamEvent>, Long?> {
        val file = dir?.let { File(it, "$id.jsonl") }?.takeIf { it.exists() }
        val f = file ?: return emptyList<StreamEvent>() to null
        val all = f.useLines { lines -> lines.flatMap { StreamParser.parse(it).asSequence() }.toList() }
        return all.takeLast(maxEvents.coerceAtLeast(0)) to null
    }

    companion object {
        const val LIST_LIMIT = 100
        private const val PLAN_EVENTS = 1000
        private const val ARCHIVE_SCAN = 500

        /** First line of every background run (TaskRunner.oneShot); such runs are left out of [list] unless named. */
        const val BACKGROUND_PREAMBLE = "claude-phone:background-run"

        /** The digest prompt before the preamble existed: "Aşağıda kullanıcının 2026-11-14 günü …". */
        private val LEGACY_DIGEST =
            Regex("^" + Regex.escape(DailyDigest.PROMPT_PREFIX) + """ \d{4}-\d{2}-\d{2} günü""")

        /** Suffix of the persisted legacy-row index sitting next to the meta file. */
        const val INDEX_SUFFIX = ".index.properties"
        private const val SOURCE_CLAUDE = "claude"
        private const val SOURCE_OPENCODE = "opencode"
        private const val PREVIEW_LIMIT = 2048
    }
}
