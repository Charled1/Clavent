package dev.clavent.budget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.Money
import dev.clavent.country.Home
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.LocalUnderTitle
import dev.clavent.ui.theme.Space
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Money and days as the budget pages say them; "Tutarları gizle" masks every amount, in charts and spoken text too. */
internal class MoneyLook(
    val hidden: Boolean,
    private val locale: Locale = Locale.getDefault(),
) {
    /** Whole units with the country's sign: "1.234 ₺". */
    fun lira(kurus: Long): String {
        if (hidden) return MainMoneyLabels.MASK + NBSP + Money.sign
        val whole = (kurus / LIRA.toDouble()).roundToLong()
        return (if (whole < 0) "\u2212" else "") + Money.format(abs(whole) * LIRA) + NBSP + Money.sign
    }

    /** A forecast is never exact: to the nearest ten lira. */
    fun about(kurus: Long): String = lira((kurus / TEN.toDouble()).roundToLong() * TEN)

    /** "25 Aralık". */
    fun day(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("d MMMM", locale))

    /** "25 Ara". */
    fun short(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("d MMM", locale)).trimEnd('.')

    /** "25 Aralık cuma". */
    fun weekday(d: LocalDate): String = day(d) + " " + inText(d.dayOfWeek)

    fun name(d: DayOfWeek): String = d.getDisplayName(TextStyle.FULL_STANDALONE, locale)

    /** A day's name inside a sentence: Turkish writes it small. */
    fun inText(d: DayOfWeek): String = name(d).let { if (locale.language == "tr") it.lowercase(locale) else it }

    fun shortName(d: DayOfWeek): String = d.getDisplayName(TextStyle.SHORT_STANDALONE, locale)

    companion object {
        const val NBSP = "\u00A0"

        /** One whole unit of the country's money in its smallest one. */
        val LIRA: Long get() = Money.one
        private val TEN: Long get() = (Home.now.pocket / 5) * Money.one
    }
}

/** The page's one conclusion. */
@Composable
internal fun MoneyHeadline(text: String) {
    Text(
        text,
        Modifier.padding(top = Space.md, bottom = Space.sm).semantics { heading() },
        style = MaterialTheme.typography.headlineSmall,
        color = Cp.colors.labelPrimary,
    )
}

@Composable
internal fun MoneyText(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, modifier, style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)
}

@Composable
internal fun MoneyNote(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, modifier.padding(top = Space.sm), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
}

@Composable
internal fun MoneySection(
    title: String,
    sentence: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = Space.xxl)) {
        Text(
            title,
            Modifier.padding(bottom = Space.xs).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = Cp.colors.labelPrimary,
        )
        if (sentence != null) {
            Text(
                sentence,
                Modifier.padding(bottom = Space.sm),
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.labelTertiary,
            )
        }
        content()
    }
}

/** One line of a list: what, a quiet detail, an amount, and at most one thing to do about it. */
@Composable
internal fun MoneyLine(
    title: String,
    detail: String? = null,
    amount: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
    onClick: (() -> Unit)? = null,
    last: Boolean = false,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = Space.sm)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary, maxLines = 5, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        }
        if (amount != null) {
            Text(
                amount,
                Modifier.padding(start = Space.md),
                style = MaterialTheme.typography.bodyLarge,
                color = c.labelPrimary,
                textAlign = TextAlign.End,
                maxLines = 1,
            )
        }
        if (action != null) MoneyGo(action, onClick = onAction)
    }
    if (!last) HorizontalDivider(color = c.border)
}

@Composable
internal fun MoneyGo(
    text: String,
    modifier: Modifier = Modifier.padding(start = Space.lg),
    color: Color = Cp.colors.accentText,
    onClick: () -> Unit,
) {
    Text(
        text,
        Modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = Space.touch).wrapContentHeight().then(modifier),
        style = MaterialTheme.typography.labelLarge,
        color = color,
        maxLines = 1,
    )
}

/** A name on the left, the value the finger is choosing on the right. */
@Composable
internal fun MoneyChoice(
    label: String,
    value: String,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary)
        Text(value, style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
    }
}

/** What a colour in the chart above means. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MoneyKey(items: List<Pair<Color, String>>) {
    FlowRow(
        Modifier.padding(top = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        items.forEach { (color, name) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                Text(name, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
            }
        }
    }
}

/** A page under the budget tabs: back, its name, and one scroll. */
@Composable
internal fun MoneyPage(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(end = Space.page), verticalAlignment = Alignment.CenterVertically) {
            CpIconButton(CpIcons.ArrowBack, stringResource(R.string.money_back), onBack)
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = Cp.colors.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LocalUnderTitle.current?.takeIf { it.title == title }?.content?.invoke()
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl),
            content = content,
        )
    }
}
