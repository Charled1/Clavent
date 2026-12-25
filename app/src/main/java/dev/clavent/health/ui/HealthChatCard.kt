package dev.clavent.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.chat.ChatItem
import dev.clavent.health.DangerStore
import dev.clavent.health.HealthCard
import dev.clavent.health.HealthDay
import dev.clavent.health.HealthFormat
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthRepo
import dev.clavent.health.Measurement
import dev.clavent.health.Reading
import dev.clavent.health.judged
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Reply key to the cards its turn asked for: they belong under the reply that ends the turn. */
internal fun healthCards(items: List<ChatItem>): Map<String, List<HealthCard.Ref>> {
    val out = mutableMapOf<String, List<HealthCard.Ref>>()
    val asked = LinkedHashSet<HealthCard.Ref>()
    var reply: String? = null

    fun flush() {
        reply?.takeIf { asked.isNotEmpty() }?.let { out[it] = asked.distinctBy { ref -> ref.metric } }
    }
    items.forEach { item ->
        when (item) {
            is ChatItem.User ->
                if (!item.queued) {
                    flush()
                    asked.clear()
                    reply = null
                }
            is ChatItem.Assistant -> if (!item.interim) reply = item.key
            is ChatItem.Tool -> HealthCard.read(item.name, item.result)?.let(asked::add)
            else -> Unit
        }
    }
    flush()
    return out
}

/** What a card shows, read at the moment the question was asked: an old chat keeps its old answer. */
internal data class CardData(
    val normals: Map<HealthMetric, Normal>,
    /** The latest record of what has no own range, such as blood sugar; water is the whole day. */
    val latest: List<Measurement>,
    /** A reading past the fixed limits is never told as a mere place in the range (ADR-0113). */
    val dangers: List<DangerNow> = emptyList(),
) {
    val lead: Normal? get() = leadingNormal(normals)
    val empty: Boolean get() = lead == null && latest.isEmpty()
}

internal suspend fun readCard(
    repo: HealthRepo,
    tracked: (HealthMetric) -> Boolean,
    ref: HealthCard.Ref,
    zone: ZoneId,
    store: DangerStore,
    now: Long,
): CardData {
    val asked = ref.metric?.let(::listOf) ?: HealthMetric.entries.filter(tracked)
    // The stamp is a whole minute; what was written inside that minute belongs to it.
    val at = ref.at + MINUTE - 1
    val rows = asked.associateWith { normalRows(repo, it, at) }
    val normals = rows.mapNotNull { (m, r) -> normalOf(m, r, at, zone)?.let { m to it } }.toMap()
    val latest = if (leadingNormal(normals) != null) emptyList() else rows.values.mapNotNull { latestOf(it, zone) }
    val dangers =
        dangersNow(store, now) { m -> rows[m]?.filter { it.judged }?.maxByOrNull { it.takenAt } }
            .filter { it.run.times.last() == it.last.takenAt }
    return CardData(normals, latest, dangers)
}

private fun latestOf(
    rows: List<Measurement>,
    zone: ZoneId,
): Measurement? {
    val last = rows.maxByOrNull { it.takenAt } ?: return null
    if (last.metric != HealthMetric.WATER) return last
    val day = HealthDay.byDay(rows, zone)[HealthDay.of(last.takenAt, zone)] ?: return last
    return last.copy(reading = Reading(day))
}

private fun latestText(
    m: Measurement,
    zone: ZoneId,
): String {
    val at = Instant.ofEpochMilli(m.takenAt).atZone(zone)
    val day = DateTimeFormatter.ofPattern(if (m.metric == HealthMetric.WATER) "d MMM" else "d MMM HH:mm").format(at)
    return HealthFormat.value(m.metric, m.reading) + " " + m.metric.unit + ", " + day
}

private const val MINUTE = 60_000L

@Composable
internal fun HealthChatCard(
    app: ClaventApp,
    ref: HealthCard.Ref,
    onOpen: (HealthMetric) -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val data by produceState<CardData?>(null, ref) {
        value = withContext(Dispatchers.IO) { runCatching { readCard(app.health, app.healthPrefs::tracked, ref, zone, app.healthDanger, System.currentTimeMillis()) }.getOrNull() }
    }
    data?.let { HealthCardView(it, zone, onOpen) }
}

@Composable
internal fun HealthCardView(
    data: CardData,
    zone: ZoneId,
    onOpen: (HealthMetric) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.sm).clip(Radius.panel).panelFill().panelLine(Radius.panel)
            .padding(horizontal = Space.lg, vertical = Space.sm).testTag("health-chat-card"),
    ) {
        if (data.empty) {
            MoneyNote(stringResource(R.string.health_card_gone), Modifier.padding(bottom = Space.sm))
            return@Column
        }
        data.dangers.forEach { d -> DangerCard(d) { onOpen(d.last.metric) } }
        if (data.lead != null) {
            OwnNormal(data.normals)
        } else {
            MoneyHeadline(stringResource(R.string.health_card_latest))
            data.latest.forEachIndexed { i, m ->
                val name = stringResource(HEALTH_METRIC_LABELS.getValue(m.metric))
                MoneyLine(name, latestText(m, zone), last = i == data.latest.lastIndex, onClick = { onOpen(m.metric) })
            }
        }
        MoneyNote(stringResource(R.string.health_card_kept))
        data.lead?.let { MoneyGo(stringResource(R.string.health_card_days), Modifier) { onOpen(it.metric) } }
    }
}
