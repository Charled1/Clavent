package dev.clavent.chat

import dev.clavent.R
import dev.clavent.diag.ContentRedaction
import dev.clavent.diag.DiagLog
import dev.clavent.engine.TurnOutcome
import dev.clavent.engine.routeKey
import dev.clavent.engine.turnOutcome
import dev.clavent.mcp.clipToolResult
import dev.clavent.tools.files.AgentFolder
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** One dsh engine event. */
internal fun ChatRun.onStreamEvent(
    e: StreamEvent,
    toolKeys: HashMap<String, String>,
) {
    val quietEvent =
        when (e) {
            is StreamEvent.Init,
            is StreamEvent.UserText,
            is StreamEvent.UserMessageId,
            is StreamEvent.UserDelivered,
            is StreamEvent.Retrying,
            is StreamEvent.Pace,
            -> true
            else -> false
        }
    if (!quietEvent) hadActivity = true
    // UX bulgusu 1: a retry notice lives only until the next real event; it is never a chat row.
    retryingNow.value = e as? StreamEvent.Retrying
    when (e) {
        is StreamEvent.Init -> {
            sessionId = e.sessionId
            sessionKnown(e.sessionId)
            turnTrace.step("engine", "clavent", e.sessionId)
            if (chat.currentRun.value === this) chat.prefs.edit().putString("session", e.sessionId).apply()
            if (e.slashCommands.isNotEmpty()) chat.commandList.value = e.slashCommands.distinct().sorted()
            if (e.mcpServers.isNotEmpty()) chat.mcpServerList.value = e.mcpServers
        }
        is StreamEvent.UserText -> Unit
        is StreamEvent.UserMessageId -> {
            chat.threadTimes.edit().putLong(e.id, System.currentTimeMillis()).apply()
            itemList.update { assignMessageId(it, e.id) }
        }
        is StreamEvent.UserDelivered -> itemList.update { markDelivered(it, e.id) }
        is StreamEvent.Steps -> {
            stepState.value = e.takeIf { it.total > 0 }
            // The list often comes late in the work; the clock is that of the whole turn.
            if (e.total > 0 && taskSinceAt.value == 0L) taskSinceAt.value = turnStartedAt.takeIf { it > 0 } ?: System.currentTimeMillis()
        }
        is StreamEvent.Delta -> streamDelta(e.text)
        is StreamEvent.Text -> {
            // The finished block replaces what was streamed for it; without streaming it is new.
            val k = liveKey
            liveKey = null
            liveText.setLength(0)
            lastReplyText = e.text
            if (k != null) setAssistant(k, e.text) else add(ChatItem.Assistant(key(), e.text))
        }
        is StreamEvent.ToolUse -> {
            flushLive()
            // Item 1: a step follows the text just flushed — it was status, not the answer.
            itemList.update { markRepliesInterim(it) }
            val k = key()
            toolKeys[e.id] = k
            val summary = ContentRedaction.text(e.summary)
            turnTrace.toolStart(e.id, e.name.removePrefix("mcp__phone__"), summary)
            add(ChatItem.Tool(k, e.name.removePrefix("mcp__phone__"), summary))
        }
        is StreamEvent.ToolResult ->
            toolKeys[e.toolUseId]?.let { k ->
                val text = ContentRedaction.text(e.text)
                // Parse the written file from the RAW result: redaction
                // mangles hex-looking file names (chart-389368bc.png
                // becomes chart-[redacted:verification_code]bc.png),
                // which would point the card at a file that does not exist.
                // Only media/file tools produce cards; meta steps such as
                // task_done merely mention paths in their summary prose.
                val fileRefFor = { toolName: String -> if (toolName in MEDIA_FILE_TOOLS) toolFileFromText(e.text) else null }
                turnTrace.toolResult(e.toolUseId, text, e.isError)
                itemList.update { list ->
                    list.map {
                        if (it is ChatItem.Tool && it.key == k) {
                            val fileRef = fileRefFor(it.name)
                            it.copy(
                                result = clipToolResult(text, 4000),
                                isError = e.isError,
                                image = e.image,
                                filePath = fileRef?.first,
                                fileMime = fileRef?.second,
                            )
                        } else {
                            it
                        }
                    }.let(::evictImagesOverBudget)
                }
            }
        is StreamEvent.Reasoning -> {
            flushLive()
            itemList.update { markRepliesInterim(it) }
            add(ChatItem.Reasoning(key(), e.text))
        }
        is StreamEvent.Retrying -> Unit // shown from [retryingNow] while the turn chat.runs
        is StreamEvent.Pace -> {
            paceNow.value = e
            turnTrace.pace(e)
        }
        is StreamEvent.PlanMode -> planModeOn.value = e.active
        is StreamEvent.Job -> itemList.update { upsertJob(it, e.info, ::key).takeLast(ChatSession.WINDOW_CAP) }
        is StreamEvent.Done -> {
            itemList.update { clearQueued(it) }
            flushLive()
            finishTurn(e)
        }
    }
}

/** Grows the reply on screen as it is written, at most once per frame or so however fast the pieces arrive. */
internal fun ChatRun.streamDelta(piece: String) {
    liveText.append(piece)
    val now = System.nanoTime()
    if (liveKey != null && now - livePublishedAt < ChatSession.STREAM_FRAME_NS) return
    livePublishedAt = now
    val text = liveText.toString()
    val k = liveKey
    if (k == null) {
        key().let {
            liveKey = it
            add(ChatItem.Assistant(it, text))
        }
    } else {
        setAssistant(k, text)
    }
}

/** Shows whatever was streamed but not yet drawn, and closes the streamed block. */
internal fun ChatRun.flushLive() {
    val k = liveKey ?: return
    setAssistant(k, liveText.toString())
    liveKey = null
    liveText.setLength(0)
}

internal fun ChatRun.outcome(
    stopped: Boolean,
    isError: Boolean,
    error: String?,
): TurnOutcome? {
    return turnOutcome(
        dshChat,
        stopped,
        isError,
        error,
        routeKey(turnRoute ?: route().route),
    )
}

/**
 * The turn's last tool image/file (chart, document, video) moves onto the final
 * reply so it stays visible after the step cards fold (the grouped job card above it
 * keeps its own). Without a media tool, an existing /sdcard file named in the reply
 * is promoted instead (promoteLastToolMediaToReply). Step cards keep their own.
 */
internal fun ChatRun.promoteLastToolMedia() {
    itemList.update { list ->
        promoteLastToolMediaToReply(list) { path -> AgentFolder.current(File(path)).isFile }.let(::evictImagesOverBudget)
    }
}

internal fun ChatRun.finishTurn(e: StreamEvent.Done) {
    parkedTurn.clear()
    // Item 1: settle the turn's shape — only its last reply is the answer.
    itemList.update { markInterimReplies(it) }
    e.sessionId?.let {
        sessionId = it
        sessionKnown(it)
    }
    val lastSteps = stepState.value
    val taskStarted = taskSinceAt.value
    stepState.value = null
    taskSinceAt.value = 0L
    // G1/D1: this Done finishes the stopped turn when one is pending, else the
    // current turn; busy clears only when no newer turn is active.
    val stopped = finishTurnFromEvent()?.second ?: false
    // The usage meter (M-8): one row per turn.
    val used = turnRoute ?: route().route
    chat.onTurnEnd(used.provider, used.model, e.costUsd, e.tokens)
    estimate?.let { expected ->
        if (!stopped) add(ChatItem.Notice(key(), context.getString(R.string.route_actual, expected, e.costUsd?.let { "USD $it" } ?: context.getString(R.string.route_no_price))))
    }
    estimate = null
    turnTrace.finish(e.tokens, e.costUsd, e.isError, stopped = stopped)
    val evidence = turnEvidence(itemList.value)
    val uncertain = evidence.needsCheck
    val unconfirmed = evidence.selfCheck?.unconfirmed
    val doubt =
        listOfNotNull(context.getString(R.string.task_result_check), unconfirmed).joinToString("\n")
    val summary = taskSummary(key(), lastSteps, taskStarted, System.currentTimeMillis(), stopped)
    summary
        ?.copy(needsCheck = uncertain || e.isError, checked = evidence.selfCheck != null, unconfirmed = unconfirmed)
        ?.let(::add)
    if (uncertain && summary == null && !stopped && !e.isError) {
        val refused = onlyRefused(itemList.value)
        add(ChatItem.Notice(key(), if (refused) context.getString(R.string.task_result_not_run) else doubt, isError = !refused))
    }
    endRoute(!e.isError && !stopped && !uncertain)
    val errorText = e.failure?.let(context::getString) ?: e.text
    chat.onTurnOutcome(outcome(stopped, e.isError, errorText))
    if (e.models.isNotEmpty()) DiagLog.log(ChatSession.TAG, "Turn done on ${e.models.joinToString()}")
    promoteLastToolMedia()
    // E9: a skill_propose this turn saved a draft: say so where the user is, with an Open action.
    skillDraftsSavedInLastTurn(itemList.value).forEach { name ->
        add(
            ChatItem.Notice(
                key(),
                context.getString(R.string.skill_draft_saved_notice, name),
                action = NoticeAction.OPEN_SKILL_DRAFT,
                actionArg = name,
            ),
        )
    }
    gapsWrittenInLastTurn(itemList.value).forEach { (id, name) ->
        add(ChatItem.Notice(key(), context.getString(R.string.gap_notice, name), action = NoticeAction.OPEN_GAP, actionArg = id))
    }
    toolsProposedInLastTurn(itemList.value).forEach { (id, name) ->
        add(ChatItem.Notice(key(), context.getString(R.string.own_notice, name), action = NoticeAction.OPEN_TOOL, actionArg = id))
    }
    // G1/D5: compute (and always clear) the reply here, before the stopped
    // branch returns — a stopped turn's streamed text must not leak into the
    // next turn's announcement.
    chat.endsOut.tryEmit(turnEnd(stopped, e.isError, uncertain, itemList.value))
    val reply = turnReply(e.text, lastReplyText, stopped)
    lastReplyText = null
    if (stopped) {
        maybeWrapUp()
        add(ChatItem.Notice(key(), context.getString(R.string.chat_stopped)))
        speakNext = false
        return
    }
    wrappingUp = false
    if (e.isError) {
        val (text, action) = providerErrorMessage(context, e)
        add(ChatItem.Notice(key(), text, isError = true, action = action))
    }
    val announcement = if (uncertain) doubt else reply
    if (announcement.isNotBlank()) chat.repliesOut.tryEmit(announcement)
    if (speakNext && announcement.isNotBlank() && chat.speakEnabled()) chat.speak(announcement)
    speakNext = false
    if (!e.isError && !uncertain) learning.maybeExtract(reply)
    // A background chat that finished its task no longer needs its run.
    if (chat.currentRun.value !== this) {
        end()
        release()
        chat.runList.update { list -> list.filter { it !== this } }
    }
}

/** M-10: a stopped turn that had done something gets a one-line wrap-up — the anchor a later "continue" uses. */
internal fun ChatRun.maybeWrapUp() {
    if (wrappingUp) {
        wrappingUp = false
    } else if (wrapsUpAfterStop(dshChat, hadActivity)) {
        wrappingUp = true
        scope.launch {
            delay(400)
            send(context.getString(R.string.chat_wrapup_prompt), emptyList(), emptyList(), speak = false)
        }
    }
}
