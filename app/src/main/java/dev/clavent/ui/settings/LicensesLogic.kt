package dev.clavent.ui.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Open-source licences (About > Licences): the bundled `assets/licenses.json` list, parsed and grouped
 * by licence for the page. [LicenseEntry.coordinate] is the build coordinate the entry accounts for
 * (a Maven `group:name`, an npm name, a vendored file path), so the drift test can fail when a shipped
 * dependency has no entry here. Entries with a blank name, version, licence or URL are dropped.
 */
@Serializable
data class LicenseEntry(
    val name: String,
    val version: String,
    val license: String,
    val url: String,
    val coordinate: String = "",
)

/** One licence block of the page: its SPDX id and the components under it, name-sorted. */
data class LicenseGroup(
    val license: String,
    val entries: List<LicenseEntry>,
)

@Serializable
private data class LicensesFile(
    val licenses: List<LicenseEntry> = emptyList(),
)

private val licensesJson = Json { ignoreUnknownKeys = true }

/** Parses the bundled licences JSON; an unreadable file yields no entries, never a half-shown list. */
fun parseLicenses(json: String): List<LicenseEntry> {
    val file =
        runCatching { licensesJson.decodeFromString(LicensesFile.serializer(), json) }.getOrNull()
            ?: return emptyList()
    return file.licenses.filter { entry ->
        entry.name.isNotBlank() && entry.version.isNotBlank() &&
            entry.license.isNotBlank() && entry.url.isNotBlank()
    }
}

/** Groups entries by licence id (sorted), each group name-sorted; the page's display order. */
fun groupLicenses(entries: List<LicenseEntry>): List<LicenseGroup> =
    entries.groupBy { it.license.removeSurrounding("(", ")") }
        .entries
        .sortedBy { it.key.lowercase() }
        .map { (license, group) ->
            LicenseGroup(license, group.sortedWith(compareBy({ it.name.lowercase() }, { it.version })))
        }
