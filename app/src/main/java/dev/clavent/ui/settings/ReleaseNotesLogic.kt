package dev.clavent.ui.settings

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Release-notes data (Stitch 39). The bundled `release_notes_lines` resource carries one line per note:
 * `version|yyyy-MM-dd|category|text` (the date may be empty; the text may hold more pipes). Entries stay
 * in the resource's order (newest first); inside an entry the category cards follow [ReleaseNoteCategory]
 * order, whatever order the lines arrived in. Malformed lines are skipped, never shown half-parsed.
 */
enum class ReleaseNoteCategory(
    val token: String,
) {
    NEW("new"),
    FIXED("fixed"),
    SECURITY("security"),
}

/** One category card of a release: its notes, in resource order. */
data class ReleaseNoteGroup(
    val category: ReleaseNoteCategory,
    val notes: List<String>,
)

/** One release: its version, its date (null when the resource carries none) and its category groups. */
data class ReleaseEntry(
    val version: String,
    val date: LocalDate?,
    val groups: List<ReleaseNoteGroup>,
)

private data class ParsedLine(
    val version: String,
    val date: LocalDate?,
    val category: ReleaseNoteCategory,
    val text: String,
)

private const val LINE_PARTS = 4
private const val VERSION_INDEX = 0
private const val DATE_INDEX = 1
private const val CATEGORY_INDEX = 2
private const val TEXT_INDEX = 3

/** Parses and groups the bundled release-note lines; see the file note for the line shape. */
fun parseReleaseNotes(lines: List<String>): List<ReleaseEntry> {
    val grouped = LinkedHashMap<String, MutableMap<ReleaseNoteCategory, MutableList<String>>>()
    val dates = HashMap<String, LocalDate?>()
    lines.forEach { line ->
        val parsed = parseReleaseLine(line) ?: return@forEach
        val byCategory = grouped.getOrPut(parsed.version) { mutableMapOf() }
        byCategory.getOrPut(parsed.category) { mutableListOf() }.add(parsed.text)
        if (parsed.version !in dates) dates[parsed.version] = parsed.date
    }
    return grouped.map { (version, byCategory) ->
        ReleaseEntry(
            version = version,
            date = dates[version],
            groups =
                ReleaseNoteCategory.entries.mapNotNull { category ->
                    byCategory[category]?.takeIf { it.isNotEmpty() }?.let { ReleaseNoteGroup(category, it.toList()) }
                },
        )
    }
}

private fun parseReleaseLine(line: String): ParsedLine? {
    val parts = line.split('|', limit = LINE_PARTS)
    val version = parts.getOrNull(VERSION_INDEX)?.trim().orEmpty()
    val dateText = parts.getOrNull(DATE_INDEX)?.trim().orEmpty()
    val date =
        if (dateText.isEmpty()) {
            null
        } else {
            runCatching { LocalDate.parse(dateText, DateTimeFormatter.ISO_LOCAL_DATE) }.getOrNull()
        }
    val category = ReleaseNoteCategory.entries.firstOrNull { it.token == parts.getOrNull(CATEGORY_INDEX)?.trim() }
    val text = parts.getOrNull(TEXT_INDEX)?.trim().orEmpty()
    return category?.let { cat ->
        val shaped =
            parts.size == LINE_PARTS && version.isNotEmpty() && text.isNotEmpty() &&
                (date != null || dateText.isEmpty())
        if (shaped) ParsedLine(version, date, cat, text) else null
    }
}

/** The release a build belongs to: [versionName] without its `-hash` suffix ("1.1.0-8596593" -> "1.1.0"). */
fun installedBaseVersion(versionName: String): String = versionName.trim().substringBefore('-').trim()

/** The bundled entry for the installed build, or null when the resource has no entry for it. */
fun releaseEntryForInstalled(
    entries: List<ReleaseEntry>,
    versionName: String,
): ReleaseEntry? = entries.firstOrNull { it.version == installedBaseVersion(versionName) }

/** A release date in full ("13 Aralık 2026" / "13 December 2026"). */
fun formatReleaseDate(
    date: LocalDate,
    locale: Locale,
): String = DateTimeFormatter.ofPattern(DATE_LONG_PATTERN, locale).format(date)

/** A release date without the year, for the timeline ("13 Aralık" / "13 December"). */
fun formatReleaseDateShort(
    date: LocalDate,
    locale: Locale,
): String = DateTimeFormatter.ofPattern(DATE_SHORT_PATTERN, locale).format(date)

private const val DATE_LONG_PATTERN = "d MMMM yyyy"
private const val DATE_SHORT_PATTERN = "d MMMM"
