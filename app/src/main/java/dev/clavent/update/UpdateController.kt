package dev.clavent.update

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class DownloadResult { OK, NETWORK_ERROR, TOO_LARGE }

/** The network seam (ADR-0077 §1): plain HTTPS GETs, no body or token is ever logged. */
interface UpdateFetcher {
    /** The response body on HTTP 2xx, null on any failure. */
    suspend fun fetchText(url: String): String?

    /** Streams [url] into [dest], refusing more than [sizeLimitBytes]; [onProgress] gets 0..100 or stays silent. */
    suspend fun downloadTo(
        url: String,
        dest: File,
        sizeLimitBytes: Long,
        onProgress: (Int) -> Unit,
    ): DownloadResult
}

/** What PackageManager reports about a downloaded APK file. */
data class ArchiveInfo(
    val packageName: String,
    val versionCode: Int,
    val signingCertSha256: String,
)

/** The archive seam: reads the downloaded file and the installed app's signing certificate (ADR-0077 §3). */
interface ApkArchiveReader {
    fun readArchive(file: File): ArchiveInfo?

    fun installedSigningCertSha256(): String?
}

/** Why an update flow stopped, shown to the user as one short line in About. */
enum class UpdateFailure {
    NETWORK,
    MALFORMED_RELEASE,
    MISSING_APK,
    MISSING_SHA256,
    TOO_LARGE,
    MALFORMED_SHA256_FILE,
    WRONG_PACKAGE,
    NOT_NEWER,
    SHA256_MISMATCH,
    SIGNING_MISMATCH,
    UNREADABLE_APK,
    POLICY_DENIED,
}

sealed interface UpdateUiState {
    /** The channel constant is empty: no check is offered and no network call is made (ADR-0077 §1). */
    data object ChannelClosed : UpdateUiState

    data object Idle : UpdateUiState

    data object Checking : UpdateUiState

    data object UpToDate : UpdateUiState

    data class Available(val candidate: ReleaseCandidate) : UpdateUiState

    /** [percent] is 0..100, or -1 while the total size is unknown. */
    data class Downloading(
        val candidate: ReleaseCandidate,
        val percent: Int,
    ) : UpdateUiState

    /** All four ADR-0077 §3 checks passed; the verified file waits for the user's install tap. */
    data class Ready(
        val candidate: ReleaseCandidate,
        val file: File,
    ) : UpdateUiState

    /** Verified and policy-approved, but "install unknown apps" is off for us — the settings page is the way. */
    data class NeedsInstallPermission(
        val candidate: ReleaseCandidate,
        val file: File,
    ) : UpdateUiState

    data class Failed(val reason: UpdateFailure) : UpdateUiState
}

/** What the About screen should open after [UpdateController.prepareInstall]. */
sealed interface InstallPreparation {
    data class OpenInstaller(val file: File) : InstallPreparation

    data object OpenUnknownAppsSettings : InstallPreparation

    data object Denied : InstallPreparation
}

/** Who we are and what is installed: the yardstick every downloaded APK is measured against (ADR-0077 §3). */
data class InstalledAppInfo(
    val packageName: String,
    val versionCode: Int,
    val versionName: String,
)

/** The channel as [UpdateController] sees it; by default the [UpdateChannel] constant, empty = closed. */
data class UpdateChannelState(
    val enabled: Boolean = UpdateChannel.isEnabled,
    val latestReleaseUrl: String? = UpdateChannel.latestReleaseUrl(),
)

/** The outside world the flow talks to: network, archive reader and the two install gates (ADR-0077 §3/§4). */
data class UpdateDependencies(
    val fetcher: UpdateFetcher,
    val archiveReader: ApkArchiveReader,
    val policyCheck: suspend (String) -> Boolean,
    val canInstall: () -> Boolean,
)

/**
 * The manual update flow (ADR-0077): check → offer → download → verify → PolicyEngine confirm → installer.
 * Looking and downloading may also be started by [UpdateWatch] (ADR-0126); installing only by a tap in About.
 * A rejected download is deleted before the state flips to [UpdateUiState.Failed].
 */
class UpdateController(
    private val deps: UpdateDependencies,
    private val installed: InstalledAppInfo,
    private val updateDir: File,
    private val channel: UpdateChannelState = UpdateChannelState(),
) {
    private val _state =
        MutableStateFlow<UpdateUiState>(
            if (channel.enabled) UpdateUiState.Idle else UpdateUiState.ChannelClosed,
        )
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    suspend fun checkForUpdate() {
        val url = channel.latestReleaseUrl
        if (!channel.enabled || url == null) {
            _state.value = UpdateUiState.ChannelClosed
            return
        }
        _state.value = UpdateUiState.Checking
        val json = deps.fetcher.fetchText(url)
        if (json == null) {
            _state.value = UpdateUiState.Failed(UpdateFailure.NETWORK)
            return
        }
        _state.value =
            when (val decision = parseLatestRelease(json, installed.versionName)) {
                ReleaseDecision.UpToDate -> {
                    keepOnly(null)
                    UpdateUiState.UpToDate
                }
                is ReleaseDecision.Available -> UpdateUiState.Available(decision.candidate)
                is ReleaseDecision.Invalid -> UpdateUiState.Failed(decision.reason.toFailure())
            }
    }

    /** Forgets how a look nobody asked for ended. */
    fun rest() {
        if (channel.enabled) _state.value = UpdateUiState.Idle
    }

    /** Back to the offer after a download that broke off. */
    fun offer(candidate: ReleaseCandidate) {
        _state.value = UpdateUiState.Available(candidate)
    }

    /** A file of this name is already here; whether it is whole is checked before it is used. */
    fun holds(candidate: ReleaseCandidate): Boolean = target(candidate).isFile

    /** The version is part of the name: every release calls its file the same or not, an old one must not pass for the new. */
    private fun target(candidate: ReleaseCandidate): File = File(updateDir, "${candidate.tag}-${candidate.apk.name}".replace(UNSAFE, "_"))

    suspend fun downloadAndVerify(candidate: ReleaseCandidate) {
        _state.value =
            if (candidate.apk.sizeBytes > MAX_APK_BYTES) {
                UpdateUiState.Failed(UpdateFailure.TOO_LARGE)
            } else {
                downloadVerified(candidate)
            }
    }

    private suspend fun downloadVerified(candidate: ReleaseCandidate): UpdateUiState {
        _state.value = UpdateUiState.Downloading(candidate, -1)
        val shaText = deps.fetcher.fetchText(candidate.sha256.downloadUrl)
        val expectedSha = shaText?.let { parseSha256File(it, candidate.apk.name) }
        return if (expectedSha == null) {
            UpdateUiState.Failed(
                if (shaText == null) UpdateFailure.NETWORK else UpdateFailure.MALFORMED_SHA256_FILE,
            )
        } else {
            downloadFile(candidate, expectedSha)
        }
    }

    private suspend fun downloadFile(
        candidate: ReleaseCandidate,
        expectedSha: String,
    ): UpdateUiState {
        updateDir.mkdirs()
        val dest = target(candidate)
        keepOnly(dest)
        if (dest.isFile && runCatching { sha256Hex(dest) }.getOrNull() == expectedSha) return verifyDownloaded(candidate, dest, expectedSha)
        val result =
            deps.fetcher.downloadTo(candidate.apk.downloadUrl, dest, MAX_APK_BYTES) { percent ->
                _state.value = UpdateUiState.Downloading(candidate, percent)
            }
        return if (result != DownloadResult.OK) {
            dest.delete()
            UpdateUiState.Failed(
                if (result == DownloadResult.TOO_LARGE) UpdateFailure.TOO_LARGE else UpdateFailure.NETWORK,
            )
        } else {
            verifyDownloaded(candidate, dest, expectedSha)
        }
    }

    /** Downloads are over 100 MB; the ones that are no longer needed go. */
    private fun keepOnly(file: File?) {
        updateDir.listFiles().orEmpty().filter { it != file }.forEach { it.delete() }
    }

    private fun verifyDownloaded(
        candidate: ReleaseCandidate,
        dest: File,
        expectedSha: String,
    ): UpdateUiState {
        val archive = deps.archiveReader.readArchive(dest)
        val installedCert = deps.archiveReader.installedSigningCertSha256()
        val fileSha = runCatching { sha256Hex(dest) }.getOrNull()
        return if (archive == null || installedCert == null || fileSha == null) {
            dest.delete()
            UpdateUiState.Failed(UpdateFailure.UNREADABLE_APK)
        } else {
            val downloaded =
                DownloadedApk(
                    packageName = archive.packageName,
                    versionCode = archive.versionCode,
                    signingCertSha256 = archive.signingCertSha256,
                    fileSha256 = fileSha,
                )
            when (
                val outcome =
                    verifyDownload(
                        downloaded,
                        installed.packageName,
                        installed.versionCode,
                        installedCert,
                        expectedSha,
                    )
            ) {
                VerifyOutcome.Ready -> UpdateUiState.Ready(candidate, dest)
                is VerifyOutcome.Rejected -> {
                    dest.delete()
                    UpdateUiState.Failed(outcome.reason.toFailure())
                }
            }
        }
    }

    /**
     * The install gate (ADR-0077 §4): PolicyEngine must allow [UpdateInstallTool] first — in the Android
     * wiring that ask is wrapped in `TaskCalls.UserOnly`, so no approval mode answers it silently. Only then
     * may the caller open the system installer (or, without the install permission, its settings page).
     */
    suspend fun prepareInstall(): InstallPreparation {
        val current = _state.value
        val ready = current as? UpdateUiState.Ready
        val waiting = current as? UpdateUiState.NeedsInstallPermission
        val candidate = ready?.candidate ?: waiting?.candidate
        val file = ready?.file ?: waiting?.file
        return when {
            candidate == null || file == null -> InstallPreparation.Denied
            !deps.policyCheck(candidate.tag) -> {
                _state.value = UpdateUiState.Failed(UpdateFailure.POLICY_DENIED)
                InstallPreparation.Denied
            }
            deps.canInstall() -> InstallPreparation.OpenInstaller(file)
            else -> {
                _state.value = UpdateUiState.NeedsInstallPermission(candidate, file)
                InstallPreparation.OpenUnknownAppsSettings
            }
        }
    }

    private companion object {
        val UNSAFE = Regex("[^A-Za-z0-9._-]")
    }

    private fun InvalidRelease.toFailure(): UpdateFailure =
        when (this) {
            InvalidRelease.MALFORMED_JSON -> UpdateFailure.MALFORMED_RELEASE
            InvalidRelease.MISSING_APK_ASSET -> UpdateFailure.MISSING_APK
            InvalidRelease.MISSING_SHA256_ASSET -> UpdateFailure.MISSING_SHA256
        }

    private fun VerifyRejection.toFailure(): UpdateFailure =
        when (this) {
            VerifyRejection.NOT_NEWER -> UpdateFailure.NOT_NEWER
            VerifyRejection.WRONG_PACKAGE -> UpdateFailure.WRONG_PACKAGE
            VerifyRejection.SHA256_MISMATCH -> UpdateFailure.SHA256_MISMATCH
            VerifyRejection.SIGNING_CERT_MISMATCH -> UpdateFailure.SIGNING_MISMATCH
        }
}
