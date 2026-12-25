package dev.clavent.live

import androidx.annotation.StringRes
import dev.clavent.R

/** What a button of the live strip does. */
enum class LiveAct(
    @StringRes val label: Int,
) {
    STOP_WORK(R.string.live_stop),
    END(R.string.live_end),
    GIVE_BACK(R.string.live_give_back),
    RESUME(R.string.live_resume),
    TO_FRONT(R.string.live_to_front),
    AGAIN(R.string.live_again),
    SUMMARY(R.string.live_summary),
    CLOSE(R.string.live_close),
}

/**
 * What the strip says: [title], a quiet second line ([sub] or the words themselves in [words]), and what can be done.
 * [big]: something came in between, so the strip opens up and explains.
 */
data class LiveFace(
    @StringRes val title: Int,
    @StringRes val sub: Int? = null,
    /** Replaces [title]: the step Clavent is on. */
    val step: String = "",
    /** Replaces [sub]: what was just heard or said. */
    val words: String = "",
    /** [words] are the user's own. */
    val yours: Boolean = false,
    val big: Boolean = false,
    val acts: List<LiveAct> = emptyList(),
    val mic: Boolean = false,
)

/** One view of the talk as one face of the strip; [wide]: the small picture of the background screen is enlarged. */
fun liveFace(
    view: LiveView,
    wide: Boolean = false,
): LiveFace =
    when (view.phase) {
        LivePhase.IDLE, LivePhase.CONNECTING -> LiveFace(R.string.live_opening, acts = listOf(LiveAct.END))
        LivePhase.RECONNECTING -> LiveFace(R.string.live_lost, R.string.live_lost_sub, big = true, acts = listOf(LiveAct.END))
        LivePhase.PAUSED -> paused(view.paused)
        LivePhase.CLOSING -> LiveFace(R.string.live_closing, R.string.live_closing_sub, acts = listOf(LiveAct.END))
        LivePhase.ENDED -> ended(view.summary?.why ?: LiveEnd.USER)
        LivePhase.LIVE -> live(view, wide)
    }

private fun live(
    view: LiveView,
    wide: Boolean,
): LiveFace {
    if (view.hands == LiveHandsState.USER_HAS_IT) {
        return LiveFace(R.string.live_yours, R.string.live_yours_sub, acts = listOf(LiveAct.GIVE_BACK, LiveAct.END))
    }
    val working = view.hands == LiveHandsState.WORKING
    val yours = view.voice == LiveVoice.LISTENING
    val title =
        when {
            working -> R.string.live_thinking
            view.voice == LiveVoice.SPEAKING -> R.string.live_talking
            else -> R.string.live_listening
        }
    return LiveFace(
        title = title,
        sub =
            if (view.muted) {
                R.string.live_muted
            } else if (working) {
                R.string.live_working_sub
            } else {
                R.string.live_ask_sub
            },
        step = if (working) view.job?.label.orEmpty() else "",
        words =
            if (view.muted) {
                ""
            } else if (yours) {
                view.heard
            } else {
                view.said
            },
        yours = yours,
        acts =
            listOf(
                if (wide) {
                    LiveAct.TO_FRONT
                } else if (working) {
                    LiveAct.STOP_WORK
                } else {
                    LiveAct.END
                },
            ),
        mic = !wide,
    )
}

private fun paused(why: LivePause?): LiveFace {
    val (title, sub) =
        when (why) {
            LivePause.CALL -> R.string.live_paused_call to R.string.live_paused_call_sub
            LivePause.LOCKED -> R.string.live_paused_lock to R.string.live_paused_mic_sub
            LivePause.AUDIO_ROUTE -> R.string.live_paused_route to R.string.live_paused_mic_sub
            LivePause.QUIET, null -> R.string.live_paused_quiet to R.string.live_paused_mic_sub
        }
    return LiveFace(title, sub, big = true, acts = listOf(LiveAct.RESUME, LiveAct.END))
}

private fun ended(why: LiveEnd): LiveFace {
    val (title, sub) =
        when (why) {
            LiveEnd.TIME, LiveEnd.COST -> R.string.live_end_time to R.string.live_end_time_sub
            LiveEnd.AUTH -> R.string.live_end_mic to R.string.live_end_mic_sub
            LiveEnd.NETWORK, LiveEnd.PROVIDER, LiveEnd.QUOTA -> R.string.live_end_voice to R.string.live_end_voice_sub
            LiveEnd.STOPPED -> R.string.live_end_stopped to R.string.live_end_sub
            LiveEnd.IDLE -> R.string.live_end_idle to R.string.live_end_sub
            LiveEnd.USER, LiveEnd.GOODBYE -> R.string.live_end_done to R.string.live_end_sub
        }
    val again = why == LiveEnd.TIME || why == LiveEnd.COST || why == LiveEnd.NETWORK
    return LiveFace(title, sub, big = true, acts = listOf(if (again) LiveAct.AGAIN else LiveAct.SUMMARY, if (again) LiveAct.SUMMARY else LiveAct.CLOSE))
}
