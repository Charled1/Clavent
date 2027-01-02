package dev.clavent.budget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.R
import dev.clavent.budget.Money
import dev.clavent.country.Home
import dev.clavent.invest.AssetClass
import dev.clavent.invest.InvestFormat
import dev.clavent.invest.InvestRepo
import dev.clavent.invest.Reason
import dev.clavent.invest.TradeForm
import dev.clavent.invest.WriteResult
import dev.clavent.invest.currencyForNewAsset
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import dev.clavent.invest.label
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpSegmented
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate

/**
 * The sheet's live total: quantity × unit price, adding the fee for buys and deducting it for sales, parsed exactly like the save path (Turkish decimal
 * comma and thousands dots included, blank fee = 0, empty date = [today]); null while any field does not
 * parse, so the preview never shows a made-up number.
 */
internal fun tradeTotal(
    qty: String,
    price: String,
    fee: String,
    tryPriced: Boolean,
    today: LocalDate,
    sell: Boolean = false,
): BigDecimal? {
    val parsed = TradeForm.parse(qty, price, fee, "", today, tryPriced = tryPriced).getOrNull() ?: return null
    val mc = MathContext.DECIMAL64
    val gross = parsed.quantity.multiply(parsed.price, mc)
    return if (sell) gross.subtract(parsed.fee, mc) else gross.add(parsed.fee, mc)
}

/** Manual buy/sell (source MANUAL). [symbols] are the class's assets offered as chips; [fixedSymbol] locks the field. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TradeSheet(
    repo: InvestRepo,
    cls: AssetClass,
    symbols: List<String>,
    fixedSymbol: String?,
    onDone: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var symbol by rememberSaveable { mutableStateOf(fixedSymbol.orEmpty()) }
    var sell by rememberSaveable { mutableStateOf(false) }
    var qty by rememberSaveable { mutableStateOf("") }
    var price by rememberSaveable { mutableStateOf("") }
    var fee by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun save() {
        if (saving) return
        val side = if (sell) TradeSide.SELL else TradeSide.BUY
        val parsed = TradeForm.parse(qty, price, fee, date, LocalDate.now(), tryPriced = cls != AssetClass.FUND && currencyForNewAsset(cls, symbol) == Money.code).getOrNull()
        val sym = symbol.trim().uppercase()
        if (parsed == null || sym.isEmpty()) {
            error = R.string.invest_bad_form
            return
        }
        saving = true
        scope.launch {
            val result =
                try {
                    withContext(Dispatchers.IO) {
                        repo.addTrade(cls, sym, null, side, parsed.quantity, parsed.price, parsed.fee, parsed.date, TradeSource.MANUAL, null)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = R.string.invest_trade_failed
                    return@launch
                } finally {
                    saving = false
                }
            when (result) {
                is WriteResult.Ok -> onDone()
                is WriteResult.Rejected ->
                    error = if (result.reason == Reason.OVERSELL) R.string.invest_oversell else R.string.invest_trade_failed
            }
        }
    }

    ModalBottomSheet(onDismissRequest = { if (!saving) onDone() }, sheetState = state) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page).padding(bottom = Space.lg).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            TradeSheetHeader(cls)
            CpSegmented(listOf(stringResource(R.string.invest_buy), stringResource(R.string.invest_sell)), if (sell) 1 else 0, { sell = it == 1 })
            OutlinedTextField(
                symbol,
                { symbol = it },
                Modifier.fillMaxWidth(),
                enabled = fixedSymbol == null,
                label = { Text(stringResource(R.string.invest_symbol)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
            )
            if (fixedSymbol == null && symbols.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    symbols.forEach { s -> CpChip(s, onClick = { symbol = s }, active = s == symbol) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                NumberField(qty, { qty = it }, R.string.invest_quantity, Modifier.weight(1f))
                NumberField(price, { price = it }, R.string.invest_unit_price, Modifier.weight(1f))
            }
            NumberField(fee, { fee = it }, R.string.invest_fee, Modifier.fillMaxWidth())
            TradeTotalPreview(cls, symbol, qty, price, fee, sell)
            OutlinedTextField(
                date,
                { date = it },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.invest_date)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            error?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = Cp.colors.error) }
            CpButton(stringResource(R.string.budget_save), ::save, Modifier.fillMaxWidth(), enabled = !saving)
        }
    }
}

/** The sheet's title and the asset class it books into. */
@Composable
private fun TradeSheetHeader(cls: AssetClass) {
    Text(
        stringResource(R.string.invest_trade_title),
        style = MaterialTheme.typography.titleLarge,
        color = Cp.colors.labelPrimary,
    )
    Text(
        cls.label(LocalContext.current),
        style = MaterialTheme.typography.labelMedium,
        color = Cp.colors.labelSecondary,
    )
}

/** The live total row under the fee field; hidden while the amount fields do not parse. */
@Composable
private fun TradeTotalPreview(
    cls: AssetClass,
    symbol: String,
    qty: String,
    price: String,
    fee: String,
    sell: Boolean,
) {
    val tryPrice = cls != AssetClass.FUND && currencyForNewAsset(cls, symbol) == Money.code
    tradeTotal(qty, price, fee, tryPrice, LocalDate.now(), sell)?.let { total ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (sell) R.string.invest_net_sale else R.string.invest_total),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.labelSecondary,
            )
            Text(
                tradeTotalText(total, currencyForNewAsset(cls, symbol)),
                style = MaterialTheme.typography.titleSmall,
                color = Cp.colors.labelPrimary,
            )
        }
    }
}

/** The preview amount in its trade currency (the one a new asset of this class is created in). */
private fun tradeTotalText(
    total: BigDecimal,
    currency: String,
): String = if (currency == Home.now.currency.currencyCode) "${InvestFormat.price(total)} ${Money.sign}" else "${InvestFormat.price(total)} $currency"

@Composable
private fun NumberField(
    value: String,
    onChange: (String) -> Unit,
    label: Int,
    modifier: Modifier,
) = OutlinedTextField(
    value,
    onChange,
    modifier,
    label = { Text(stringResource(label)) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
)
