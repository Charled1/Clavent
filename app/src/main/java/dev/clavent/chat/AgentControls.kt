package dev.clavent.chat

import android.content.Context
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.crew.cardSettings
import dev.clavent.engine.Crew
import dev.clavent.engine.CrewAction
import dev.clavent.engine.CrewCard
import dev.clavent.engine.CrewState
import dev.clavent.engine.CrewStore
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

internal fun agentRequest(text: String): Pair<String, CrewAction>? {
    val parts = text.trim().split(Regex("\\s+"), limit = 3)
    if (parts.size != 3 || parts.first() != "/agent" || Crew.byId(parts[1]) == null) return null
    val action =
        when (parts[2].lowercase().trimEnd('?')) {
            "neden", "neden böyle ayarladın", "why" -> CrewAction.WHY
            "bunu değiştirme", "kilitle", "lock" -> CrewAction.LOCK
            "kilidi kaldır", "aç", "unlock" -> CrewAction.UNLOCK
            "eski haline dön", "geri al", "restore" -> CrewAction.RESTORE
            "bu işi duraklat", "duraklat", "pause" -> CrewAction.PAUSE
            else -> return null
        }
    return parts[1] to action
}

internal fun CrewAction.label() =
    when (this) {
        CrewAction.WHY -> R.string.agent_why
        CrewAction.LOCK -> R.string.agent_lock
        CrewAction.UNLOCK -> R.string.agent_unlock
        CrewAction.PAUSE -> R.string.agent_pause
        CrewAction.RESTORE -> R.string.agent_restore
    }

internal fun Context.describeAgent(
    id: String,
    state: CrewState,
): String {
    fun yes(value: Boolean) = getString(if (value) R.string.agent_yes else R.string.agent_no)

    fun describe(card: CrewCard) =
        getString(
            R.string.agent_summary,
            yes(!card.out),
            yes(card.paused(System.currentTimeMillis())),
            card.limitCents?.toString() ?: getString(R.string.agent_no_limit),
            card.model ?: getString(R.string.agent_auto),
        )
    val at = state.changedAt[id]
    val current = describe(state.card(id))
    val reason =
        if (at == null) {
            getString(R.string.agent_default) + "\n" + current
        } else {
            getString(R.string.agent_history, id, DateFormat.getDateTimeInstance().format(Date(at)), current)
        }
    return buildString {
        appendLine(reason)
        state.previous[id]?.let { appendLine(getString(R.string.agent_previous) + " · " + describe(it)) }
        if (id in state.locked) appendLine(getString(R.string.agent_unlock) + " · /agent $id unlock")
        append(getString(R.string.agent_help))
    }
}

internal suspend fun Context.handleAgent(
    text: String,
    current: () -> Boolean,
): String {
    val (id, action) = agentRequest(text) ?: return getString(R.string.agent_help)
    val app = applicationContext as ClaventApp
    val store = CrewStore(filesDir)
    val state = withContext(Dispatchers.IO) { store.state() }
    val own = withContext(Dispatchers.IO) { cardSettings(app.areaDesk.book, id) }
    val details = (listOf(describeAgent(id, state)) + own.map { listOfNotNull(it.line, it.why).joinToString("\n  ") } + withContext(Dispatchers.IO) { app.areaDesk.hand.more(id) }).joinToString("\n")
    if (action == CrewAction.WHY) return details
    val approved =
        withContext(TaskCalls.UserOnly()) {
            app.approvals.request("agent_settings", getString(R.string.agent_change), "$id · " + getString(action.label()) + "\n" + details)
        }
    if (!approved || !current()) return getString(R.string.agent_action_blocked)
    val saved =
        withContext(Dispatchers.IO) {
            current() &&
                if (action == CrewAction.RESTORE) app.areaDesk.hand.undo(id) == null else store.control(id, action, state, app.futuresSettings.hasCredentials()) == null
        }
    return getString(if (saved) R.string.agent_action_done else R.string.agent_action_blocked)
}
