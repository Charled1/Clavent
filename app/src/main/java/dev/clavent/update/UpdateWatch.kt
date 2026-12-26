package dev.clavent.update

import dev.clavent.settings.AppSettings.UpdateMode
import java.util.concurrent.TimeUnit

/** When the app may look for a new version of itself (ADR-0126). */
object UpdateRule {
    val EVERY_MS: Long = TimeUnit.HOURS.toMillis(12)
    val RETRY_MS: Long = TimeUnit.HOURS.toMillis(3)
    private val DAYTIME = 9..21

    /** Only by day, so nothing is told at night; a turn further away than any wait of ours means the clock was set back. */
    fun due(
        mode: UpdateMode,
        nextAt: Long,
        now: Long,
        hour: Int,
    ): Boolean = mode != UpdateMode.OFF && hour in DAYTIME && (nextAt <= now || nextAt > now + EVERY_MS)
}

/** What the watch keeps between runs. */
interface UpdateMemory {
    val mode: UpdateMode
    var nextAt: Long
    var told: String
}

data class UpdateNews(val version: String, val downloaded: Boolean)

/**
 * Looks for a new version by itself (ADR-0126): it tells about it once, or downloads and checks it first over a network
 * that is not metered. It goes no further: only the user's tap in About starts an install (ADR-0077 §4).
 */
class UpdateWatch(
    private val controller: UpdateController,
    private val memory: UpdateMemory,
    private val metered: () -> Boolean,
    private val tell: (UpdateNews) -> Unit,
) {
    suspend fun look(
        now: Long,
        hour: Int,
    ) {
        val idle = controller.state.value !is UpdateUiState.Checking && controller.state.value !is UpdateUiState.Downloading
        if (!idle || !UpdateRule.due(memory.mode, memory.nextAt, now, hour)) return
        controller.checkForUpdate()
        val failed = controller.state.value is UpdateUiState.Failed
        memory.nextAt = now + if (failed) UpdateRule.RETRY_MS else UpdateRule.EVERY_MS
        val found = (controller.state.value as? UpdateUiState.Available)?.candidate
        if (found == null) {
            controller.rest()
            return
        }
        fetch(found)
        news(found)?.let { news ->
            val word = news.version + if (news.downloaded) DOWNLOADED else ""
            if (memory.told != word) {
                memory.told = word
                tell(news)
            }
        }
    }

    /** About was opened after a restart: what was told about is found again, and a file that is here is not fetched twice. */
    suspend fun resume(installedVersion: String) {
        val told = memory.told.removeSuffix(DOWNLOADED)
        if (controller.state.value != UpdateUiState.Idle || told.isEmpty() || !isNewerTag(told, installedVersion)) return
        controller.checkForUpdate()
        val found = (controller.state.value as? UpdateUiState.Available)?.candidate ?: return controller.rest()
        if (controller.holds(found)) controller.downloadAndVerify(found)
    }

    private suspend fun fetch(found: ReleaseCandidate) {
        if (memory.mode != UpdateMode.DOWNLOAD || (metered() && !controller.holds(found))) return
        controller.downloadAndVerify(found)
        // The download broke off: the new version is still there to be told about. A file that failed a check stays refused.
        if (controller.state.value == UpdateUiState.Failed(UpdateFailure.NETWORK)) controller.offer(found)
    }

    private fun news(found: ReleaseCandidate): UpdateNews? =
        when (controller.state.value) {
            is UpdateUiState.Ready -> UpdateNews(found.tag, downloaded = true)
            is UpdateUiState.Available -> UpdateNews(found.tag, downloaded = false)
            else -> null
        }

    private companion object {
        const val DOWNLOADED = " downloaded"
    }
}
