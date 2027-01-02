package dev.clavent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.Money
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.country.Country
import dev.clavent.country.CountryDoc
import dev.clavent.country.Home
import dev.clavent.country.Known
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.Collator
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Currency
import java.util.Locale

internal class CountryActs(
    val confirm: () -> Unit = {},
    val lookUp: () -> Unit = {},
    val move: (String) -> Unit = {},
)

@Composable
internal fun CountryScreen(app: ClaventApp) {
    val doc by app.country.store.state.collectAsState()
    val scope = rememberCoroutineScope()
    var home by remember { mutableStateOf(Home.now) }
    CountryPage(
        home,
        doc,
        LocalDate.now(),
        CountryActs(
            confirm = { scope.launch(Dispatchers.IO) { app.country.confirm() } },
            lookUp = { scope.launch(Dispatchers.IO) { app.country.lookUp(byUser = true) } },
            move = { code ->
                app.country.move(code)
                home = Home.now
                scope.launch(Dispatchers.IO) { app.country.lookUp(byUser = true) }
            },
        ),
    )
}

/** "Almanya'dasın sanırım": what the phone said, what the agent found and where, and the user's yes. */
@Composable
internal fun CountryPage(
    home: Country,
    doc: CountryDoc,
    today: LocalDate,
    acts: CountryActs = CountryActs(),
) {
    val phone = LocalConfiguration.current.locales[0]
    var choosing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.page, vertical = Space.lg)) {
        Text(
            stringResource(if (doc.confirmed) R.string.country_is else R.string.country_guess, home.name(phone)),
            Modifier.semantics { heading() }.padding(bottom = Space.md),
            style = MaterialTheme.typography.headlineSmall,
            color = Cp.colors.labelPrimary,
        )
        MoneyLine(
            stringResource(R.string.country_phone),
            listOf(home.locale.getDisplayLanguage(phone), home.currency.getDisplayName(phone), home.zone.getDisplayName(TextStyle.FULL, phone)).joinToString(", "),
            amount = Money.format(Money.lira(EXAMPLE)) + " " + Money.sign,
        )
        KnownLine(stringResource(R.string.country_inflation), doc.inflation(today), phone, acts.lookUp)
        KnownLine(stringResource(R.string.country_tax), doc.tax(today), phone, acts.lookUp)
        val ahead = doc.holidays.count { it >= today.toString() }
        MoneyLine(
            stringResource(R.string.country_holidays),
            if (ahead > 0) stringResource(R.string.country_from, doc.holidaysFrom) else stringResource(R.string.country_unknown),
            amount = if (ahead > 0) pluralStringResource(R.plurals.country_days, ahead, ahead) else null,
            action = if (ahead > 0) null else stringResource(R.string.country_look),
            onAction = acts.lookUp,
        )
        MoneyLine(
            stringResource(R.string.country_shares),
            when (val s = home.shareSuffix) {
                null -> stringResource(R.string.country_shares_unknown)
                "" -> stringResource(R.string.country_shares_plain)
                else -> stringResource(R.string.country_shares_suffix, s)
            },
            last = true,
        )
        Row(Modifier.fillMaxWidth().padding(top = Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (!doc.confirmed) CpButton(stringResource(R.string.country_right), acts.confirm, Modifier.weight(1f))
            CpButton(stringResource(R.string.country_change), { choosing = !choosing }, Modifier.weight(1f), primary = false)
        }
        MoneyNote(stringResource(R.string.country_no_guess))
        if (choosing) {
            Countries(phone, home.code) {
                choosing = false
                acts.move(it)
            }
        }
    }
}

@Composable
private fun KnownLine(
    title: String,
    known: Known,
    phone: Locale,
    lookUp: () -> Unit,
) {
    when (known) {
        is Known.Yes -> {
            val month = known.period.format(DateTimeFormatter.ofPattern("LLLL yyyy", phone))
            val percent = NumberFormat.getPercentInstance(phone).apply { maximumFractionDigits = PLACES }.format(known.value.movePointLeft(2))
            MoneyLine(title, known.sites.joinToString() + ", " + month, amount = percent)
        }
        is Known.No ->
            MoneyLine(
                title,
                stringResource(
                    when (known.why) {
                        Known.Why.NO_SOURCE -> R.string.country_unknown
                        Known.Why.DISAGREE -> R.string.country_disagree
                        Known.Why.ONE_UNOFFICIAL -> R.string.country_one
                    },
                ),
                action = stringResource(R.string.country_look),
                onAction = lookUp,
            )
    }
}

@Composable
private fun Countries(
    phone: Locale,
    current: String,
    onPick: (String) -> Unit,
) {
    val all =
        remember(phone) {
            val order = Collator.getInstance(phone)
            Locale.getISOCountries()
                .filter { runCatching { Currency.getInstance(Locale("", it)) }.getOrNull() != null }
                .map { it to Locale("", it).getDisplayCountry(phone) }
                .sortedWith { a, b -> order.compare(a.second, b.second) }
        }
    Column(Modifier.padding(top = Space.md)) {
        all.forEach { (code, name) ->
            MoneyLine(name, amount = if (code == current) "✓" else null, onClick = { onPick(code) }, last = code == all.last().first)
        }
    }
}

private const val EXAMPLE = 1_250L
private const val PLACES = 3
