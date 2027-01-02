package dev.clavent.ui.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.sp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.memory.LearningMemoryAuto
import dev.clavent.memory.MemoryProvenance
import dev.clavent.memory.UserMemory
import dev.clavent.memory.ridesAlong
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.DottedText
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A paragraph longer than this is a wall. */
private const val SENTENCES = 5

/** Sentences with words to tap need air between their lines. */
internal val SAY_LINE = 30.sp

/** The page's clock, for dates and for what has ended. */
internal data class MemoryClock(
    val nowMs: Long,
    val zone: ZoneId,
    val locale: Locale,
) {
    fun day(at: Long): String = DateTimeFormatter.ofPattern("d MMMM", locale).format(Instant.ofEpochMilli(at).atZone(zone))
}

internal class NoteActs(
    val source: (String) -> Unit = {},
    val fix: (UserMemory) -> Unit = {},
    val back: (UserMemory) -> Unit = {},
    val forget: (UserMemory) -> Unit = {},
)

/**
 * The records as one piece of writing (maketler-8). A tapped sentence is marked and says under itself where it came
 * from and what can be done about it; one that may have gone old is dotted in amber.
 */
@Composable
internal fun AboutYouText(
    memories: List<UserMemory>,
    fading: Set<String>,
    clock: MemoryClock,
    open: String?,
    onOpen: (String?) -> Unit,
    acts: NoteActs,
) {
    memories.chunked(SENTENCES).forEach { part ->
        val at = part.indexOfFirst { it.id == open }
        Paragraph(part.take(if (at < 0) part.size else at + 1), fading, clock.locale, open, onOpen)
        if (at >= 0) {
            WhereFrom(part[at], part[at].id in fading, clock, acts)
            if (at < part.lastIndex) Paragraph(part.drop(at + 1), fading, clock.locale, open, onOpen)
        }
    }
}

@Composable
private fun Paragraph(
    memories: List<UserMemory>,
    fading: Set<String>,
    locale: Locale,
    open: String?,
    onOpen: (String?) -> Unit,
) {
    val c = Cp.colors
    val marks = mutableListOf<IntRange>()
    val text =
        buildAnnotatedString {
            memories.forEachIndexed { i, m ->
                if (i > 0) append(' ')
                val start = length
                val style = if (m.id == open) SpanStyle(color = c.labelPrimary, background = c.accent.copy(alpha = 0.26f)) else SpanStyle(color = c.labelPrimary)
                withLink(LinkAnnotation.Clickable(m.id, TextLinkStyles(style)) { onOpen(m.id.takeIf { it != open }) }) { append(asSentence(m.text, locale)) }
                if (m.id in fading) marks += start until length
            }
        }
    DottedText(
        text,
        marks,
        c.warn,
        MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 30.sp),
        Modifier.fillMaxWidth().padding(top = Space.sm),
        c.labelPrimary,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhereFrom(
    m: UserMemory,
    fading: Boolean,
    clock: MemoryClock,
    acts: NoteActs,
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.md).clip(Radius.lg).panelFill().panelLine(Radius.lg)
            .padding(start = Space.lg, end = Space.lg, top = Space.md, bottom = Space.xs).testTag("memory-note"),
    ) {
        Text(whereFrom(m, fading, clock).joinToString(" "), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        for (change in m.changes.asReversed()) {
            val reason =
                when (change.reason) {
                    "user_edit" -> R.string.memory_change_user
                    "preference_update" -> R.string.memory_change_pref
                    else -> R.string.memory_change_fact
                }
            val time = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", clock.locale).format(Instant.ofEpochMilli(change.at).atZone(clock.zone))
            Text(stringResource(reason, time) + if (change.source.isBlank()) "" else " · ${change.source}", style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
            if (m.source.startsWith("chat:") || m.source.startsWith("task:")) {
                MoneyGo(stringResource(R.string.memory_show_origin), Modifier) { acts.source(m.source) }
            }
            MoneyGo(stringResource(R.string.about_fix), Modifier) { acts.fix(m) }
            if (m.previous.isNotBlank()) MoneyGo(stringResource(R.string.about_back), Modifier) { acts.back(m) }
            MoneyGo(stringResource(R.string.learning_forget), Modifier, color = c.labelTertiary) { acts.forget(m) }
        }
    }
}

@Composable
private fun whereFrom(
    m: UserMemory,
    fading: Boolean,
    clock: MemoryClock,
): List<String> {
    val day = clock.day(m.updatedAt)
    val from =
        when {
            m.source.startsWith("task:") -> R.string.about_from_task
            m.provenance == MemoryProvenance.MODEL -> R.string.about_from_chat
            else -> R.string.about_from_you
        }
    return listOfNotNull(
        stringResource(from, day),
        m.previous.takeIf { it.isNotBlank() }?.let { stringResource(R.string.about_before, it.trim().trimEnd('.')) },
        when {
            isOver(m, clock.nowMs) -> stringResource(R.string.about_over)
            // The stored moment is the start of the next day: the last day is the one before it.
            m.expiresAt > 0 -> stringResource(R.string.about_until, clock.day(m.expiresAt - 1))
            else -> null
        },
        stringResource(R.string.about_unused).takeIf { fading && LearningMemoryAuto.isStale(m, clock.nowMs) },
        stringResource(R.string.about_always).takeIf { ridesAlong(m) },
    )
}
