package dev.clavent.ui.search

import dev.clavent.chat.ChatHistory
import dev.clavent.memory.ArchiveFileEntry
import dev.clavent.memory.ArchiveFileKind
import dev.clavent.memory.ArchiveFileSearch
import dev.clavent.memory.SavedHit
import dev.clavent.memory.SavedKind
import dev.clavent.memory.SavedSearch
import dev.clavent.memory.VaultStore
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * "Kişisel arşiv araması" (Stitch 49): one result list over the stores that already exist on the phone — the saved
 * search ([SavedSearch]: memory, lists, screen memory, daily summaries), chat titles ([ChatHistory] listing), the
 * files the agent's forge/doc tools wrote in the agent folders of Download, and the opt-in personal file index (ADR-0073,
 * [ArchiveFileSearch]: the user's chosen photos, PDFs and receipts, OCR'd on device). Matching everywhere is the
 * saved search's rule (every query word at the start of a word, Turkish letters folded).
 */
internal enum class ArchiveKind { CHAT, SCREEN, DOCUMENT, NOTE, PHOTO, RECEIPT }

/** The mockup's filter chips, over the kinds above. */
internal enum class ArchiveFilter { ALL, CHATS, SCREENS, DOCUMENTS, NOTES }

/**
 * One archive result. [ref] opens it: a chat id, a memory/list id, or a file path; null (screens, summaries) only
 * expands the text. [detail] is the owning place where the mockup shows one (the file's folder).
 */
internal data class ArchiveHit(
    val kind: ArchiveKind,
    val title: String,
    val snippet: String,
    val at: LocalDate?,
    val ref: String?,
    val detail: String = "",
    /** Sub-kind of a saved-search hit, so a tap opens the right screen; null for chats and files. */
    val savedKind: SavedKind? = null,
)

/** One file the agent wrote into its folder in Download, as the page read it from disk. */
internal data class ArchiveFile(
    val name: String,
    val path: String,
    val modifiedMs: Long,
)

/** One labelled block of results ("Belgeler … 1 sonuç"), in the mockup's group order. */
internal data class ArchiveGroup(
    val kind: ArchiveKind,
    val hits: List<ArchiveHit>,
)

private const val TITLE_CAP = 60
internal const val SNIPPET_RADIUS = 28
private const val ELLIPSIS = "…"
private val WORD_SPLIT = Regex("""[^\p{L}\p{N}]+""")
private val WORD = Regex("""[\p{L}\p{N}]+""")

/** Group order from the mockup (documents, screens, chats), notes last; indexed photos/receipts follow documents. */
private val GROUP_ORDER =
    listOf(
        ArchiveKind.DOCUMENT,
        ArchiveKind.PHOTO,
        ArchiveKind.RECEIPT,
        ArchiveKind.SCREEN,
        ArchiveKind.CHAT,
        ArchiveKind.NOTE,
    )

/** Saved-search hits become screen hits and notes; a summary has no title, so its first line stands in. */
internal fun archiveHitsFromSaved(hits: List<SavedHit>): List<ArchiveHit> =
    hits.map { h ->
        when (h.kind) {
            SavedKind.SCREEN -> ArchiveHit(ArchiveKind.SCREEN, h.title, h.snippet, h.at, h.id, savedKind = h.kind)
            SavedKind.SUMMARY ->
                ArchiveHit(
                    ArchiveKind.NOTE,
                    h.snippet.lineSequence().first().take(TITLE_CAP),
                    h.snippet,
                    h.at,
                    h.id,
                    savedKind = h.kind,
                )
            else -> ArchiveHit(ArchiveKind.NOTE, h.title, h.snippet, h.at, h.id, savedKind = h.kind)
        }
    }

/** Chats whose title matches: pinned first (the drawer's order), then newest. System chats have no title to match. */
internal fun searchChats(
    query: String,
    entries: List<ChatHistory.Entry>,
    zone: ZoneId,
    limit: Int = 20,
): List<ArchiveHit> {
    if (limit <= 0) return emptyList()
    return entries
        .filter { !it.system && SavedSearch.matches(query, it.title) }
        .sortedWith(compareByDescending<ChatHistory.Entry> { it.pinned }.thenByDescending { it.modified })
        .take(limit)
        .map {
            ArchiveHit(
                ArchiveKind.CHAT,
                it.title,
                it.title,
                Instant.ofEpochMilli(it.modified).atZone(zone).toLocalDate(),
                it.id,
            )
        }
}

/** Agent-written files whose name matches, newest first; the mockup's folder line is the real folder. */
internal fun searchFiles(
    query: String,
    files: List<ArchiveFile>,
    zone: ZoneId,
    limit: Int = 20,
): List<ArchiveHit> {
    if (limit <= 0) return emptyList()
    return files
        .filter { SavedSearch.matches(query, it.name) }
        .sortedByDescending { it.modifiedMs }
        .take(limit)
        .map {
            ArchiveHit(
                ArchiveKind.DOCUMENT,
                it.name,
                it.name,
                Instant.ofEpochMilli(it.modifiedMs).atZone(zone).toLocalDate(),
                it.path,
                detail = File(it.path).parentFile?.let { dir -> "Download/" + dir.name }.orEmpty(),
            )
        }
}

/**
 * Indexed personal files become photo, document and receipt hits in the index search's ranking (ADR-0073);
 * the snippet is the indexed text (the page windows and highlights it), [ArchiveHit.ref] is the file's
 * content uri, opened with ACTION_VIEW on tap.
 */
internal fun archiveHitsFromFiles(
    entries: List<ArchiveFileEntry>,
    query: String,
    zone: ZoneId,
    limit: Int = 20,
): List<ArchiveHit> =
    ArchiveFileSearch.search(query, entries, limit).map { hit ->
        val entry = hit.entry
        val kind =
            when (entry.kind) {
                ArchiveFileKind.PHOTO -> ArchiveKind.PHOTO
                ArchiveFileKind.PDF -> ArchiveKind.DOCUMENT
                ArchiveFileKind.RECEIPT -> ArchiveKind.RECEIPT
            }
        ArchiveHit(
            kind,
            entry.title,
            entry.text,
            Instant.ofEpochMilli(entry.dateMs).atZone(zone).toLocalDate(),
            entry.uri,
            detail = entry.path?.substringBeforeLast('/')?.substringAfterLast('/').orEmpty(),
        )
    }

/** The hits of one chip, grouped in mockup order; a group with no hits is left out entirely. */
internal fun groupArchiveHits(
    hits: List<ArchiveHit>,
    filter: ArchiveFilter,
): List<ArchiveGroup> {
    val wanted =
        when (filter) {
            ArchiveFilter.ALL -> GROUP_ORDER
            ArchiveFilter.CHATS -> listOf(ArchiveKind.CHAT)
            ArchiveFilter.SCREENS -> listOf(ArchiveKind.SCREEN)
            ArchiveFilter.DOCUMENTS -> listOf(ArchiveKind.DOCUMENT, ArchiveKind.PHOTO, ArchiveKind.RECEIPT)
            ArchiveFilter.NOTES -> listOf(ArchiveKind.NOTE)
        }
    return wanted.mapNotNull { kind ->
        hits.filter { it.kind == kind }.takeIf { it.isNotEmpty() }?.let { ArchiveGroup(kind, it) }
    }
}

/**
 * The snippet the mockup prints: the text windowed around the first matched word (cuts marked "…"), plus the ranges
 * of matched words inside that window, ready to highlight. Folding keeps offsets (see VaultStore.fold), so a folded
 * match lands on the original letters. Without a match the head of the text stands in, nothing highlighted.
 */
internal fun highlightedSnippet(
    text: String,
    query: String,
    radius: Int = SNIPPET_RADIUS,
): Pair<String, List<IntRange>> {
    val flat = text.replace('\n', ' ')
    val queryWords = VaultStore.fold(query).split(WORD_SPLIT).filter { it.isNotEmpty() }
    val tokens = WORD.findAll(flat).toList()

    fun matched(m: MatchResult): Boolean = queryWords.any { w -> VaultStore.fold(m.value).startsWith(w) }
    val first = tokens.firstOrNull(::matched)
    if (first == null || queryWords.isEmpty()) {
        val head = flat.take(2 * radius)
        return (head + if (flat.length > head.length) ELLIPSIS else "") to emptyList()
    }
    val start = maxOf(0, first.range.first - radius)
    val end = minOf(flat.length, first.range.last + 1 + radius)
    val prefix = if (start > 0) ELLIPSIS else ""
    val suffix = if (end < flat.length) ELLIPSIS else ""
    val shift = prefix.length - start
    val ranges =
        tokens
            .filter { matched(it) && it.range.first >= start && it.range.last < end }
            .map { (it.range.first + shift)..(it.range.last + shift) }
    return (prefix + flat.substring(start, end) + suffix) to ranges
}

/** "14 Kasım" — the mockup's day-and-month date line. */
internal fun formatArchiveDate(
    date: LocalDate,
    locale: Locale,
): String = DateTimeFormatter.ofPattern("d MMMM", locale).format(date)
