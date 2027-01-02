package dev.clavent.ui.chat

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.chat.CardPart
import dev.clavent.chat.OwnCard
import dev.clavent.ui.home.areaName
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

private const val WIDE_TEXT = 1.3f
private const val MOST_TYPED = 300

/** The agent writes the label, and it may already be a question. */
private fun answered(
    label: String,
    what: String,
) = if (label.endsWith('?') || label.endsWith(':')) "$label $what" else "$label: $what"

/** What an answer says in the chat: each thing asked with what the user chose or wrote. */
internal fun cardAnswer(
    card: OwnCard,
    chosen: String?,
    typed: Map<String, String>,
): String =
    card.parts.mapNotNull { p ->
        when (p.kind) {
            "choice" -> chosen?.let { answered(p.label, it) }
            "input" -> typed[p.label]?.trim()?.ifEmpty { null }?.let { answered(p.label, it) }
            else -> null
        }
    }.joinToString("\n")

/**
 * A card the agent laid out (ADR-0153). [onSend] is null once the talk went on or while the agent works: the card then only
 * tells. A tap says something in the chat; nothing is done from here.
 */
@Composable
internal fun OwnCardView(
    card: OwnCard,
    onSend: ((String) -> Unit)?,
    onFill: (String) -> Unit,
    onOpen: (String) -> Unit,
) {
    val c = Cp.colors
    var chosen by rememberSaveable(card.title) { mutableStateOf<String?>(null) }
    var typed by rememberSaveable(card.title) { mutableStateOf(emptyMap<String, String>()) }
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.sm).clip(Radius.lg).background(c.bgLayer2).padding(Space.lg).testTag("own-card"),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        card.parts.forEach { p ->
            when (p.kind) {
                "choice" -> Choice(p, chosen, onSend != null) { chosen = it }
                "input" ->
                    if (onSend != null) {
                        OutlinedTextField(typed[p.label].orEmpty(), { typed = typed + (p.label to it.take(MOST_TYPED)) }, Modifier.fillMaxWidth(), label = { Text(p.label) }, maxLines = 3)
                    }
                "button" -> Unit
                else -> Told(p)
            }
        }
        card.button?.let { Buttons(card, it, cardAnswer(card, chosen, typed), onSend, onFill, onOpen) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(
    card: OwnCard,
    button: CardPart,
    answer: String,
    onSend: ((String) -> Unit)?,
    onFill: (String) -> Unit,
    onOpen: (String) -> Unit,
) {
    if (button.action == "open") {
        CpButton(stringResource(R.string.own_card_open, areaName(button.area)), { onOpen(button.area) }, Modifier.fillMaxWidth())
        return
    }
    if (onSend == null) return
    val yes = stringResource(R.string.own_card_yes_line, card.title)
    val change = stringResource(R.string.own_card_change_line, card.title)
    val wantsChoice = card.parts.any { it.kind == "choice" }
    if (button.action == "yes") {
        CpButton(stringResource(R.string.own_card_yes), { onSend(yes) }, Modifier.fillMaxWidth())
    } else {
        CpButton(stringResource(if (wantsChoice) R.string.own_card_choose else R.string.own_card_send), { onSend(answer) }, Modifier.fillMaxWidth(), enabled = answer.isNotEmpty())
    }
    FlowRow { WorkGo(stringResource(R.string.own_card_change), "own-card-change") { onFill("$change ") } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choice(
    p: CardPart,
    chosen: String?,
    open: Boolean,
    onChoose: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(p.label, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        if (open) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                p.items.forEach { CpChip(it, { onChoose(it) }, Modifier.semantics { selected = it == chosen }, active = it == chosen) }
            }
        } else {
            Text(p.items.joinToString(", "), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary)
        }
    }
}

/** A part that only tells. */
@Composable
private fun Told(p: CardPart) {
    val c = Cp.colors
    val type = MaterialTheme.typography
    when (p.kind) {
        "title" -> Text(p.text, Modifier.semantics { heading() }, style = type.titleLarge, color = c.labelPrimary)
        "text" -> Text(p.text, style = type.bodyLarge, color = c.labelPrimary)
        "status" -> Text(p.text, style = type.titleSmall, color = toneColor(p.tone))
        "preview" -> Text(p.text, Modifier.fillMaxWidth().clip(Radius.md).background(c.bgModule).padding(Space.md), style = type.bodyLarge, color = c.labelPrimary)
        "number" ->
            Column {
                Text(p.label, style = type.bodyMedium, color = c.labelSecondary)
                Text(p.value, style = type.headlineMedium, color = c.labelPrimary)
            }
        "info" ->
            Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                Text(p.label, Modifier.weight(1f), style = type.bodyMedium, color = c.labelSecondary)
                Text(p.value, Modifier.widthIn(max = 180.dp), style = type.titleSmall, color = c.labelPrimary, textAlign = TextAlign.End)
            }
        "change" -> Change(p)
        "list" ->
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                p.items.forEach { Text("•  $it", style = type.bodyLarge, color = c.labelPrimary) }
            }
        "table" -> Table(p)
        "progress" -> Progress(p)
        "source" -> Source(p)
    }
}

@Composable
private fun toneColor(tone: String) =
    when (tone) {
        "good" -> Cp.colors.success
        "warn" -> Cp.colors.warn
        "bad" -> Cp.colors.error
        else -> Cp.colors.labelSecondary
    }

@Composable
internal fun Change(p: CardPart) {
    val c = Cp.colors
    val spoken = stringResource(R.string.own_card_change_spoken, p.label, p.from, p.to)
    Column(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
        Text(p.label, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        Text(p.from, style = MaterialTheme.typography.bodyLarge, color = c.labelTertiary, textDecoration = TextDecoration.LineThrough)
        Text(p.to, style = MaterialTheme.typography.titleLarge, color = c.labelPrimary)
    }
}

@Composable
private fun Progress(p: CardPart) {
    val c = Cp.colors
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Row {
            Text(p.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            Text(stringResource(R.string.own_card_percent, p.percent), style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
        }
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.bgModule)) {
            Box(Modifier.fillMaxWidth(p.percent / 100f).height(6.dp).background(c.accent))
        }
    }
}

/** Rows with the column names above; with large text every row stands by itself and carries the names. */
@Composable
private fun Table(p: CardPart) {
    val c = Cp.colors
    val type = MaterialTheme.typography
    val heads = p.items

    fun named(row: List<String>) = row.drop(1).mapIndexed { i, cell -> "${heads[i + 1]}: $cell" }
    if (LocalConfiguration.current.fontScale >= WIDE_TEXT) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            p.rows.forEachIndexed { i, row ->
                if (i > 0) HorizontalDivider(color = c.border)
                Column(Modifier.semantics(mergeDescendants = true) {}) {
                    Text(row.first(), style = type.titleMedium, color = c.labelPrimary)
                    named(row).forEach { Text(it, style = type.bodyLarge, color = c.labelSecondary) }
                }
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            heads.forEachIndexed { i, h -> Text(h, Modifier.weight(1f), style = type.bodyMedium, color = c.labelSecondary, textAlign = if (i == 0) TextAlign.Start else TextAlign.End) }
        }
        p.rows.forEach { row ->
            HorizontalDivider(color = c.border)
            val spoken = (listOf(row.first()) + named(row)).joinToString(", ")
            Row(Modifier.clearAndSetSemantics { contentDescription = spoken }, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                row.forEachIndexed { i, cell ->
                    Text(
                        cell,
                        Modifier.weight(1f).alignByBaseline(),
                        style = if (i == 0) type.titleSmall else type.bodyLarge,
                        color = c.labelPrimary,
                        textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
                    )
                }
            }
        }
    }
}

/** Where it was read: the site is named by the app, whatever the agent called the page. */
@Composable
private fun Source(p: CardPart) {
    val context = LocalContext.current
    val site = OwnCard.siteOf(p.url) ?: return
    WorkGo(stringResource(R.string.own_card_source, p.label, site), "own-card-source") {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
