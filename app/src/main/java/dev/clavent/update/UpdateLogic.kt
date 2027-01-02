package dev.clavent.update

import dev.clavent.BuildConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.security.MessageDigest

/**
 * The release channel (ADR-0077 §1). [REPO] is the single source of truth (`<owner>/<repo>`); the user opened
 * the channel on 2026-12-24. A fork empties it (the About row then says so and no network call is made) or names its own.
 */
object UpdateChannel {
    const val REPO: String = "Charled1/Clavent"

    /** This trial stands beside the real Clavent and must not put its releases over itself. */
    private val trial = BuildConfig.APPLICATION_ID.endsWith(".yeni")

    val isEnabled: Boolean get() = REPO.isNotBlank() && !trial

    fun latestReleaseUrl(): String? = if (!isEnabled) null else "https://api.github.com/repos/$REPO/releases/latest"
}

/** One downloadable release asset. [sizeBytes] is -1 when the release JSON carried no size. */
data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

/** A newer release worth offering: the APK plus its `.apk.sha256` companion (ADR-0077 §2). */
data class ReleaseCandidate(
    val tag: String,
    val title: String,
    val notes: String,
    val apk: ReleaseAsset,
    val sha256: ReleaseAsset,
)

enum class InvalidRelease { MALFORMED_JSON, MISSING_APK_ASSET, MISSING_SHA256_ASSET }

/** What the latest-release JSON means for this install. [ChannelClosed] is the controller's, not the parser's. */
sealed interface ReleaseDecision {
    data object UpToDate : ReleaseDecision

    data class Available(val candidate: ReleaseCandidate) : ReleaseDecision

    data class Invalid(val reason: InvalidRelease) : ReleaseDecision
}

/** Cap on the release notes shown in About, so a huge body cannot flood the screen. */
const val MAX_NOTES_CHARS = 4000

/** Hard ceiling for a downloaded APK (ADR-0077 §3); a larger asset is refused before and during download. */
const val MAX_APK_BYTES: Long = 512L * 1024 * 1024

private const val SHA256_HEX_LENGTH = 64
private const val HASH_BUFFER_SIZE = 8192
private val WHITESPACE = Regex("\\s+")

/**
 * Parses the GitHub `releases/latest` payload (ADR-0077 §2). A malformed payload, a missing APK asset or a
 * missing `.apk.sha256` companion yields [ReleaseDecision.Invalid] — never an offer. The tag comparison is
 * presentation only ("already on it?"); the binding newer-check is the downloaded APK's versionCode (§3.1).
 */
fun parseLatestRelease(
    jsonText: String,
    installedVersionName: String,
): ReleaseDecision {
    val root =
        runCatching { Json.parseToJsonElement(jsonText).jsonObject }.getOrNull()
            ?: return ReleaseDecision.Invalid(InvalidRelease.MALFORMED_JSON)
    val tag = root.stringOrNull("tag_name")?.takeIf { it.isNotBlank() }
    val assets = parseAssets(root)
    // The installable asset: an `.apk` (a `.apk.sha256` never ends in `.apk`); a "release" name wins ties.
    val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
    val apk = apks.firstOrNull { "release" in it.name.lowercase() } ?: apks.sortedBy { it.name }.firstOrNull()
    val sha = apk?.let { chosen -> assets.firstOrNull { it.name == "${chosen.name}.sha256" } }
    return when {
        tag == null -> ReleaseDecision.Invalid(InvalidRelease.MALFORMED_JSON)
        apk == null -> ReleaseDecision.Invalid(InvalidRelease.MISSING_APK_ASSET)
        sha == null -> ReleaseDecision.Invalid(InvalidRelease.MISSING_SHA256_ASSET)
        !isNewerTag(tag, installedVersionName) -> ReleaseDecision.UpToDate
        else -> {
            val notes = root.stringOrNull("body").orEmpty().trim().take(MAX_NOTES_CHARS)
            val title = root.stringOrNull("name")?.takeIf { it.isNotBlank() } ?: tag
            ReleaseDecision.Available(ReleaseCandidate(tag, title, notes, apk, sha))
        }
    }
}

private fun JsonObject.stringOrNull(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return primitive.contentOrNull
}

private fun parseAssets(root: JsonObject): List<ReleaseAsset> =
    root["assets"]?.let { runCatching { it.jsonArray }.getOrNull() }.orEmpty()
        .mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj.stringOrNull("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val url =
                obj.stringOrNull("browser_download_url")?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
            val size = (obj["size"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: -1L
            ReleaseAsset(name, url, size)
        }

/** Numeric dot-part order for tags/names; build suffixes (`1.1.0-<hash>`) are ignored. */
fun isNewerTag(
    remoteTag: String,
    installedVersionName: String,
): Boolean {
    val remote = versionParts(remoteTag)
    val installed = versionParts(installedVersionName)
    var result = 0
    for (i in 0 until maxOf(remote.size, installed.size)) {
        val diff = remote.getOrElse(i) { 0 } - installed.getOrElse(i) { 0 }
        if (diff != 0) {
            result = diff
            break
        }
    }
    return result > 0
}

private fun versionParts(tagOrName: String): List<Int> =
    tagOrName.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        .split('.')
        .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

enum class VersionRelation { NEWER, EQUAL, OLDER }

fun compareVersionCodes(
    remote: Int,
    installed: Int,
): VersionRelation =
    when {
        remote > installed -> VersionRelation.NEWER
        remote == installed -> VersionRelation.EQUAL
        else -> VersionRelation.OLDER
    }

/**
 * Parses a `.sha256` companion in the format `scripts/user-test-build.ps1` writes into `dist/`:
 * `"<64 hex>  <apk file name>"` (ADR-0077 §2). Returns the lowercase hex digest, or null when the text is
 * malformed or names a different file. A lone digest and a `*`-prefixed (binary-mode) name are accepted.
 */
fun parseSha256File(
    text: String,
    apkFileName: String,
): String? {
    val tokens = text.trim().split(WHITESPACE).filter { it.isNotEmpty() }
    val hash = tokens.firstOrNull()?.lowercase()
    val hashOk =
        hash != null && hash.length == SHA256_HEX_LENGTH &&
            hash.all { it in '0'..'9' || it in 'a'..'f' }
    val nameOk = tokens.size == 1 || tokens.getOrNull(1)?.removePrefix("*") == apkFileName
    return if (hashOk && tokens.size in 1..2 && nameOk) hash else null
}

/** What the archive reader reports about the downloaded file (the file digest is computed separately). */
data class DownloadedApk(
    val packageName: String,
    val versionCode: Int,
    val signingCertSha256: String,
    val fileSha256: String,
)

enum class VerifyRejection { NOT_NEWER, WRONG_PACKAGE, SHA256_MISMATCH, SIGNING_CERT_MISMATCH }

sealed interface VerifyOutcome {
    data object Ready : VerifyOutcome

    data class Rejected(val reason: VerifyRejection) : VerifyOutcome
}

/**
 * ADR-0077 §3: every check must pass before the system installer may open. The signing certificate is
 * compared against the installed app's own certificate at runtime — no fingerprint is hard-coded.
 */
fun verifyDownload(
    downloaded: DownloadedApk,
    ownPackage: String,
    installedVersionCode: Int,
    installedCertSha256: String,
    expectedFileSha256: String,
): VerifyOutcome =
    when {
        compareVersionCodes(downloaded.versionCode, installedVersionCode) != VersionRelation.NEWER ->
            VerifyOutcome.Rejected(VerifyRejection.NOT_NEWER)
        downloaded.packageName != ownPackage ->
            VerifyOutcome.Rejected(VerifyRejection.WRONG_PACKAGE)
        !downloaded.fileSha256.equals(expectedFileSha256, ignoreCase = true) ->
            VerifyOutcome.Rejected(VerifyRejection.SHA256_MISMATCH)
        !downloaded.signingCertSha256.equals(installedCertSha256, ignoreCase = true) ->
            VerifyOutcome.Rejected(VerifyRejection.SIGNING_CERT_MISMATCH)
        else -> VerifyOutcome.Ready
    }

fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { "%02x".format(it) }
}

fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(HASH_BUFFER_SIZE)
        var read = input.read(buffer)
        while (read >= 0) {
            digest.update(buffer, 0, read)
            read = input.read(buffer)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
