package dev.clavent.ui.home

import android.content.Context
import android.text.format.DateFormat
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.memory.DigestSlot
import dev.clavent.memory.WrittenDigestEntry
import dev.clavent.proactive.HabitDrafts
import dev.clavent.proactive.Kinds
import dev.clavent.proactive.ProactiveCard
import java.time.LocalDate
import java.util.Date

/** Today's written digest as its card; entries from other days (or none) show no card. */
fun todayDigestCard(
    entry: WrittenDigestEntry?,
    today: LocalDate,
    title: (DigestSlot) -> String,
): TodayDigestCard? {
    return entry?.takeIf { it.date == today.toString() }
        ?.let { TodayDigestCard(title(it.digestSlot()), it.text.trim()) }
}

/** The feed's habit card as its Today card; a card without a decodable draft shows nothing here. */
fun todayHabitCard(card: ProactiveCard?): TodayHabitCard? {
    val draft = card?.action?.takeIf { it.startsWith(HabitDrafts.ACTION_PREFIX) }
    return if (card == null || draft == null) {
        null
    } else {
        TodayHabitCard(
            cardId = card.id,
            kind = card.kind,
            patternKey = card.kind.removePrefix(Kinds.HABIT_PREFIX),
            title = card.title,
            body = card.body,
            draftJson = draft.removePrefix(HabitDrafts.ACTION_PREFIX),
        )
    }
}

/** Today's digest card from the written-digest store; the feed may not exist yet on a cold start. */
fun todayDigestFor(
    app: ClaventApp,
    context: Context,
    today: LocalDate,
): TodayDigestCard? {
    val entry = runCatching { app.writtenDigest.store.latest() }.getOrNull()
    val card =
        todayDigestCard(entry, today) { slot ->
            context.getString(
                if (slot == DigestSlot.MORNING) R.string.digest_morning_title else R.string.digest_evening_title,
            )
        }
    if (entry == null || card == null) return null
    val time = DateFormat.getTimeFormat(context).format(Date(entry.createdAt))
    val method = context.getString(if (entry.usedModel) R.string.field_assisted else R.string.field_local)
    val details = listOf(time, method) + entry.sourceTitles
    return card.copy(feedbackKey = entry.date + "/" + entry.slot, provenance = details.joinToString(" · "))
}

/** The pending habit proposal from the Proactive feed, when one waits there. */
fun todayHabitFor(app: ClaventApp): TodayHabitCard? =
    runCatching {
        val memory = app.habits.memory()
        val today = LocalDate.now().toString()
        val muted = app.proactiveFeed.muted()
        app.proactiveFeed.cards.value.asSequence()
            .filter { it.kind.startsWith(Kinds.HABIT_PREFIX) && it.kind !in muted }
            .mapNotNull(::todayHabitCard)
            .firstOrNull {
                it.patternKey !in memory.neverKeys && it.patternKey !in memory.acceptedKeys &&
                    memory.snoozedUntil[it.patternKey].orEmpty() <= today
            }
    }.getOrNull()
