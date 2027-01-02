package dev.clavent.invest

import dev.clavent.budget.Money
import dev.clavent.country.Home
import dev.clavent.invest.db.PriceOrigin
import dev.clavent.invest.db.TradeRow
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * The portfolio tools (spec "Ajan araçları"). They only record what the user says and read the store: no tool trades,
 * transfers or touches any account. Writes run without a prompt like the budget tools (ADR-0018).
 */
fun investTools(
    repo: InvestRepo,
    today: () -> LocalDate = LocalDate::now,
    now: () -> LocalDateTime = LocalDateTime::now,
    /** The note a rejected web price leaves on its asset (spec "Fiyatlar": "doğrulanamadı"); the symbol is the argument. */
    unverified: (String) -> String = { "$it: fiyat doğrulanamadı" },
): List<PhoneTool> =
    listOf(
        PortfolioStatusTool(repo, today, now),
        AddTradeTool(repo, today),
        PlaceFundTool(repo),
        SetTargetTool(repo),
        DepositAddTool(repo, today),
        DepositCloseTool(repo, today),
        MarketPriceTool(repo),
        RecordPriceTool(repo, now, unverified),
        PortfolioListTool(repo),
        RemoveTradeTool(repo),
        EditTradeTool(repo),
        DepositListTool(repo, today),
    )

/**
 * A decimal from the user's or the model's text: "3100.50", "3100,50" and "3.100,50" are 3100.50. With a comma, dots
 * are thousands separators; without one, a single dot is the decimal point (so "0.125" BTC stays 0.125).
 */
private val THOUSANDS = Regex("""[1-9]\d{0,2}(\.\d{3})+""")

fun parseAmount(
    s: String,
    thousandsDot: Boolean = false,
): BigDecimal? {
    val t = s.trim().replace(" ", "").removeSuffix(Money.sign).removeSuffix(Money.unit)
    if (t.isEmpty()) return null
    // A TRY price written the Turkish way: "3.100" is three thousand one hundred, not 3.1 (a lira price never needs
    // exactly three decimals). "0.125" keeps its decimals.
    if (thousandsDot && Home.now.symbols.decimalSeparator == ',' && THOUSANDS.matches(t)) return runCatching { BigDecimal(t.replace(".", "")) }.getOrNull()
    val normal =
        when {
            // Where the point is the decimal mark, a comma only groups: "1,250" is one thousand two hundred and fifty.
            Home.now.symbols.decimalSeparator == '.' -> t.replace(",", "")
            ',' in t -> t.replace(".", "").replace(',', '.')
            t.count { it == '.' } > 1 -> t.replace(".", "")
            else -> t
        }
    return runCatching { BigDecimal(normal) }.getOrNull()
}

private abstract class InvestTool : PhoneTool {
    override val needsUnlock = false
    override val group = "budget"
    protected abstract val allowed: Set<String>

    protected abstract fun run(args: JsonObject): ToolResult

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val unknown = args.keys - allowed
        if (unknown.isNotEmpty()) throw ToolArgumentException("unknown field(s): ${unknown.joinToString()}")
        return withContext(Dispatchers.IO) { run(args) }
    }

    protected fun JsonObject.text(name: String): String? =
        when (val v = this[name]) {
            null -> null
            is JsonPrimitive -> v.contentOrNull
            else -> throw ToolArgumentException("$name must be a string")
        }

    protected fun JsonObject.decimal(
        name: String,
        thousandsDot: Boolean = false,
    ): BigDecimal? = text(name)?.let { parseAmount(it, thousandsDot && (this[name] as? JsonPrimitive)?.isString == true) ?: throw ToolArgumentException("$name must be a number like 3100,50") }

    protected fun JsonObject.cls(name: String): AssetClass? =
        text(name)?.let { v ->
            CLASS_NAMES[v.trim().lowercase()] ?: throw ToolArgumentException("$name must be one of: ${CLASS_NAMES.keys.take(6).joinToString(" | ")}")
        }

    protected fun JsonObject.date(name: String): LocalDate? =
        text(name)?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() ?: throw ToolArgumentException("$name must be a date like 2026-11-14") }

    protected fun schema(
        required: List<String>,
        props: JsonObjectBuilder.() -> Unit,
    ) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties", props)
        if (required.isNotEmpty()) put("required", JsonArray(required.map(::JsonPrimitive)))
        put("additionalProperties", false)
    }

    protected fun JsonObjectBuilder.str(name: String) = putJsonObject(name) { put("type", "string") }

    protected fun JsonObjectBuilder.num(name: String) = putJsonObject(name) { put("type", JsonArray(listOf(JsonPrimitive("string"), JsonPrimitive("number")))) }

    protected fun rejected(
        r: Reason,
        detail: String = "",
    ): ToolResult {
        val why =
            when (r) {
                Reason.OVERSELL -> "Satılamaz: elde bu kadar adet yok.$detail"
                Reason.ENTRY_USED -> "Bu bütçe kaydı zaten bir alışa bağlı; ikinci kez eklenmedi."
                Reason.UNKNOWN_ASSET -> "Bu varlık portföyde yok; önce bir alış kaydet ya da sembolü kontrol et."
                Reason.BAD_INPUT -> "Değerler geçersiz (adet/fiyat pozitif, tarih ve oran doğru olmalı)."
                Reason.PRICE_JUMP -> "Fiyat doğrulanamadı: son kayıtlı fiyattan %20'den fazla sapıyor; yazılmadı."
            }
        return ToolResult(why, Effect.FAILED)
    }

    companion object {
        val CLASS_NAMES =
            mapOf(
                "gold" to AssetClass.GOLD,
                "commodity" to AssetClass.COMMODITY,
                "bist" to AssetClass.BIST,
                "crypto" to AssetClass.CRYPTO,
                "fund" to AssetClass.FUND,
                "deposit" to AssetClass.DEPOSIT,
                "altın" to AssetClass.GOLD,
                "emtia" to AssetClass.COMMODITY,
                "hisse" to AssetClass.BIST,
                "borsa" to AssetClass.BIST,
                "kripto" to AssetClass.CRYPTO,
                "fon" to AssetClass.FUND,
                "mevduat" to AssetClass.DEPOSIT,
                "vadeli" to AssetClass.DEPOSIT,
            )

        fun tl(v: BigDecimal): String = v.setScale(0, RoundingMode.HALF_UP).toPlainString()

        fun plain(v: BigDecimal): String = v.stripTrailingZeros().toPlainString()

        fun pct(d: Double): String = String.format(Locale.ROOT, "%.1f", d)
    }
}

private class PortfolioStatusTool(
    private val repo: InvestRepo,
    private val today: () -> LocalDate,
    private val now: () -> LocalDateTime,
) : InvestTool() {
    override val name = "portfolio_status"
    override val description =
        """
        The user's portfolio kept on the phone: total value in the user's own money, open profit/loss, this year's realized profit, each class
        (gold, commodity, bist, crypto, fund, deposit) with its share, target and deviation, each holding (quantity, average
        cost, last price with its source and time, stale or found on the web), time deposits (accrued interest, maturity),
        budget "Yatırım" records not yet added to the portfolio (with their entry_id; usually the monthly investment
        budget — a normal monthly record, not a missing item: ask once what it went to, add it, and do not re-flag it
        on later calls) and the assistant notes.
        Optional class to narrow it. Use it for "yatırımlarım ne durumda". Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = setOf("class")
    override val inputSchema = schema(emptyList()) { str("class") }

    override fun run(args: JsonObject): ToolResult {
        val only = args.cls("class")
        val v = repo.view(today(), now())
        val classes = v.classes.filter { only == null || it.cls == only }
        val b = StringBuilder()
        if (v.classes.isEmpty()) {
            b.appendLine("Portföyde henüz varlık yok. Kullanıcı bugünkü varlıklarını söylerse her birini portfolio_add_trade (source=opening) ile kaydet.")
        } else {
            val open = v.totalTry.subtract(v.costTry)
            b.appendLine(
                "Toplam ${tl(v.totalTry)} ${Money.unit} · maliyet ${tl(v.costTry)} ${Money.unit} · açık K/Z ${tl(open)} ${Money.unit} · bu yıl gerçekleşen ${tl(v.realizedThisYear)} ${Money.unit}",
            )
        }
        if (v.incompleteValue) b.appendLine("Kısmi toplam: fiyatı veya kuru eksik varlıklar toplama ve açık K/Z hesabına dahil değil.")
        if (v.incompleteRealized) b.appendLine("Kur eksik olduğundan yıllık gerçekleşen K/Z eksik.")
        for (c in classes) {
            val target = c.target?.let { " / hedef %$it (sapma ${pct(c.deviation ?: 0.0)} puan)" } ?: " / hedef yok"
            b.appendLine("${c.cls.name.lowercase()}: ${tl(c.valueTry)} ${Money.unit}, pay %${pct(c.share)}$target${if (c.hasStale) " · bazı fiyatlar eski" else ""}")
            for (a in c.assets) {
                val d = a.deposit
                if (d != null) {
                    b.appendLine(
                        "  - mevduat #${a.asset.id} ${d.bank}: anapara ${tl(d.principal)} ${Money.unit}, %${plain(d.annualRate)}${if (d.net) " net" else " brüt (vergisi düşülmedi, eline geçen daha az)"}, " +
                            "${d.start}→${d.end}, bugün ${tl(a.valueTry ?: d.principal)} ${Money.unit}, vade sonu ${tl(InvestMath.depositMaturity(d))} ${Money.unit}",
                    )
                    continue
                }
                val p = a.lastPrice
                val price =
                    if (p == null) {
                        "fiyat yok"
                    } else {
                        "son ${plain(p.price)} ${p.currency} (${p.source}, ${p.at}${if (p.origin == PriceOrigin.AGENT_WEB) ", internetten bulundu" else ""})"
                    }
                val value = a.valueTry?.let { "${tl(it)} ${Money.unit}" } ?: "değer bilinmiyor"
                b.appendLine(
                    "  - ${a.asset.symbol} (${a.asset.name}): ${plain(a.holding.quantity)} adet, ort. ${plain(a.holding.avgCost.setScale(4, RoundingMode.HALF_UP))} ${a.asset.currency}, " +
                        "$price, $value${if (a.stale) ", fiyat eski" else ""}",
                )
            }
        }
        if (v.cash.isNotEmpty() && (only == null || only == AssetClass.FUND)) {
            b.appendLine("Yatırım sayılmayan para piyasası fonları (yukarıdaki sayılarda yok):")
            v.cash.forEach { a ->
                val where =
                    if (a.asset.symbol == v.pocket) {
                        "bütçenin cebi, tutarı bütçede"
                    } else {
                        "${a.valueTry?.let { "${tl(it)} ${Money.unit}" } ?: "değer bilinmiyor"}, bütçede de sayılmıyor"
                    }
                b.appendLine("  - ${a.asset.symbol} (${a.asset.name}): $where")
            }
        }
        if (v.pendingEntries.isNotEmpty()) {
            // Inline report 2026-12-10: the ₺15.000 monthly investment budget stayed "pending" on every
            // call and kept being flagged as if something were missing. It is the expected monthly
            // record: explain that, ask once what it went to, then add it — do not re-flag later calls.
            b.appendLine(
                "Portföye henüz eklenmemiş bütçe yatırım kayıtları — bunlar kullanıcının aylık yatırım bütçesi " +
                    "olabilir; kayıt defterine her ay tek kayıt düşmesi normaldir, eksik/fazla bir şey olduğu anlamına gelmez. " +
                    "Kullanıcıya yalnızca bir kez, bu ay neye yatırdığını sor ve portfolio_add_trade source=budget entry_id=<id> " +
                    "ile ekle; aynı kaydı her portfolio_status çağrısında yeniden sorma:",
            )
            v.pendingEntries.forEach { b.appendLine("  - entry_id ${it.id}: ${it.date} ${Money.format(it.amount)} ${Money.unit} ${it.note}") }
        }
        if (v.notes.isNotEmpty()) {
            b.appendLine("Asistan notları:")
            v.notes.take(5).forEach { b.appendLine("  - ${it.at.toLocalDate()} [${it.scope}] ${it.text}") }
        }
        return ToolResult(untrusted("portfolio", b.toString().trimEnd()), Effect.NO_CHANGE)
    }
}

private class AddTradeTool(
    private val repo: InvestRepo,
    private val today: () -> LocalDate,
) : InvestTool() {
    override val name = "portfolio_add_trade"
    override val description =
        """
        Record a buy or sell the user says they made ("5 gram altın aldım 3.100'den" → price 3100, "40 THYAO sattım 345'ten") or an opening
        holding. class: gold | commodity | bist | crypto | fund. symbol: the share's code on the user's own exchange (THYAO; class bist is any share), crypto (BTC), fund code (TEFAS in Turkey, TTE; elsewhere Yahoo's),
        gold GRAM | CEYREK | XAU (ounce, USD), silver XAG. side: buy | sell. quantity and price per unit (the user's own money; crypto and
        XAU in USD). Send plain numbers with a dot only for decimals (3100, 3100.5). Optional: name, fee, date (YYYY-MM-DD, default today), source: chat | budget | manual | opening,
        entry_id (required for source=budget, buy only; one record links once). This only records; it never trades.
        Deposits go through deposit_add; the money market fund set in the budget goes through budget_fund. Other money
        market funds are recorded but not shown as an investment (portfolio_place_fund). Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("class", "symbol", "name", "side", "quantity", "price", "fee", "date", "source", "entry_id")
    override val inputSchema =
        schema(listOf("class", "symbol", "side", "quantity", "price")) {
            str("class")
            str("symbol")
            str("name")
            str("side")
            num("quantity")
            num("price")
            num("fee")
            str("date")
            str("source")
            num("entry_id")
        }

    override fun run(args: JsonObject): ToolResult {
        val cls = args.cls("class") ?: throw ToolArgumentException("class is required")
        val symbol = args.text("symbol")?.trim()?.uppercase()?.ifEmpty { null } ?: throw ToolArgumentException("symbol is required")
        val funds = repo.cashFunds()
        val inBudget = cls == AssetClass.FUND && symbol == funds.pocket
        if (inBudget && funds.places[symbol] != true) {
            return ToolResult(
                "Yazılmadı: $symbol bütçenin ikinci cebi, aldığı ve bozdurduğu para bütçe bakiyesinde zaten sayılıyor. Yatırım işlemi ya da " +
                    "gelir yazma; budget_fund kullan (alış in, bozdurma out, para tutarıyla).",
                Effect.FAILED,
            )
        }
        val side =
            when (args.text("side")?.trim()?.lowercase()) {
                "buy", "alış", "al" -> TradeSide.BUY
                "sell", "satış", "sat" -> TradeSide.SELL
                else -> throw ToolArgumentException("side must be buy or sell")
            }
        val qty = args.decimal("quantity") ?: throw ToolArgumentException("quantity is required")
        val price = args.decimal("price", thousandsDot = cls != AssetClass.FUND && currencyForNewAsset(cls, symbol) == Money.code) ?: throw ToolArgumentException("price is required")
        val source =
            when (args.text("source")?.trim()?.lowercase()) {
                null, "chat" -> TradeSource.CHAT
                "budget" -> TradeSource.BUDGET
                "manual" -> TradeSource.MANUAL
                "opening" -> TradeSource.OPENING
                else -> throw ToolArgumentException("source must be chat | budget | manual | opening")
            }
        val entryId = args.text("entry_id")?.let { it.trim().toLongOrNull() ?: throw ToolArgumentException("entry_id must be a number") }
        if (!validBudgetLink(source, side, entryId)) {
            throw ToolArgumentException("A budget link needs a buy and a positive entry_id.")
        }
        val date = args.date("date") ?: today()
        return when (val r = repo.addTrade(cls, symbol, args.text("name"), side, qty, price, args.decimal("fee") ?: BigDecimal.ZERO, date, source, entryId)) {
            is WriteResult.Ok -> {
                val v = repo.view(today())
                val held = holdingIn(v, cls, symbol)
                val after = held?.let { " Elde: ${plain(it.holding.quantity)} adet, ort. ${plain(it.holding.avgCost.setScale(4, RoundingMode.HALF_UP))}." }.orEmpty()
                val where =
                    when {
                        inBudget -> " Bu fon bütçede de sayılıyor; para tutarını budget_fund ile oraya da yaz."
                        v.cash.any { it.asset.symbol == symbol && cls == AssetClass.FUND } ->
                            " Para piyasası fonu olduğu için Yatırım'da gösterilmiyor; kullanıcı orada görmek isterse portfolio_place_fund."
                        else -> ""
                    }
                ToolResult("Kaydedildi: ${if (side == TradeSide.BUY) "alış" else "satış"} ${plain(qty)} $symbol × ${plain(price)}, $date.$after$where", Effect.CHANGED)
            }
            is WriteResult.Rejected -> {
                rejected(r.reason, holdingIn(repo.view(today()), cls, symbol)?.let { " Elde ${plain(it.holding.quantity)} adet var." }.orEmpty())
            }
        }
    }

    private fun holdingIn(
        v: PortfolioView,
        cls: AssetClass,
        symbol: String,
    ) = (v.classes.flatMap { it.assets } + v.cash).firstOrNull { it.asset.cls == cls && it.asset.symbol == symbol }
}

private class PlaceFundTool(
    private val repo: InvestRepo,
) : InvestTool() {
    override val name = "portfolio_place_fund"
    override val description =
        """
        Where a fund is shown. Money market funds are money at hand, so they stay out of the portfolio by themselves; call this only
        when the user asks. symbol: the fund code. place: invest (show and count it as an investment) | cash (keep it out) | auto
        (its kind decides again). Changes no trade and no budget number. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("symbol", "place")
    override val inputSchema =
        schema(listOf("symbol", "place")) {
            str("symbol")
            str("place")
        }

    override fun run(args: JsonObject): ToolResult {
        val symbol = args.text("symbol")?.trim()?.uppercase(Locale.ROOT)?.ifEmpty { null } ?: throw ToolArgumentException("symbol is required")
        val invested =
            when (args.text("place")?.trim()?.lowercase()) {
                "invest" -> true
                "cash" -> false
                "auto" -> null
                else -> throw ToolArgumentException("place must be invest | cash | auto")
            }
        val asset = repo.assets().firstOrNull { it.cls == AssetClass.FUND && it.symbol == symbol }
        val pocket = repo.cashFunds().pocket == symbol
        if (asset == null && !pocket) return rejected(Reason.UNKNOWN_ASSET)
        repo.placeFund(symbol, invested)
        val hidden = asset?.let { repo.cashFunds().hides(it) } ?: (invested != true)
        val text =
            when {
                hidden && pocket -> "$symbol Yatırım'da gösterilmiyor, bütçede sayılıyor."
                hidden -> "$symbol Yatırım'da gösterilmiyor. Bütçede de sayılmıyor; kullanıcı isterse budget_plan fund_code ile bütçenin fonu yapılır."
                asset == null -> "$symbol artık Yatırım'da gösterilebilir ama orada kaydı yok; elindeki adedi portfolio_add_trade (source=opening) ile yaz. Bütçede de sayılıyor, ikisini toplama."
                pocket -> "$symbol artık Yatırım'da. Bütçede de sayılıyor, ikisini toplama. Adedi son yazılan işleme göre; bütçeden sonra değiştiyse portfolio_add_trade ile düzelt."
                else -> "$symbol artık Yatırım'da."
            }
        return ToolResult(text, Effect.CHANGED)
    }
}

private class SetTargetTool(
    private val repo: InvestRepo,
) : InvestTool() {
    override val name = "portfolio_set_target"
    override val description =
        """
        Set the target share of a class in percent ("altın %20 olsun"); an empty percent removes the target. Targets need not
        add up to 100. class: gold | commodity | bist | crypto | fund | deposit. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("class", "percent")
    override val inputSchema =
        schema(listOf("class")) {
            str("class")
            num("percent")
        }

    override fun run(args: JsonObject): ToolResult {
        val cls = args.cls("class") ?: throw ToolArgumentException("class is required")
        val raw = args.text("percent")?.trim()?.removePrefix("%")
        val percent = raw?.ifEmpty { null }?.let { it.toIntOrNull() ?: throw ToolArgumentException("percent must be a whole number 0-100") }
        return when (val r = repo.setTarget(cls, percent)) {
            is WriteResult.Ok -> ToolResult(if (percent == null) "Hedef kaldırıldı: ${cls.name.lowercase()}." else "Hedef: ${cls.name.lowercase()} %$percent.", Effect.CHANGED)
            is WriteResult.Rejected -> rejected(r.reason)
        }
    }
}

private class DepositAddTool(
    private val repo: InvestRepo,
    private val today: () -> LocalDate,
) : InvestTool() {
    override val name = "deposit_add"
    override val description =
        """
        Record a time deposit the user tells you about ("Ziraat'e 66.000, %42 net, 32 gün"). bank, principal (the user's own money),
        annual_rate (percent), and days or end (YYYY-MM-DD); optional start (default today) and net (true when the rate is
        after withholding tax, default true). Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("bank", "principal", "annual_rate", "start", "days", "end", "net")
    override val inputSchema =
        schema(listOf("bank", "principal", "annual_rate")) {
            str("bank")
            num("principal")
            num("annual_rate")
            str("start")
            num("days")
            str("end")
            putJsonObject("net") { put("type", "boolean") }
        }

    override fun run(args: JsonObject): ToolResult {
        val bank = args.text("bank")?.trim()?.ifEmpty { null } ?: throw ToolArgumentException("bank is required")
        val principal = args.decimal("principal") ?: throw ToolArgumentException("principal is required")
        val rate = args.decimal("annual_rate") ?: throw ToolArgumentException("annual_rate is required")
        val start = args.date("start") ?: today()
        val days = args.text("days")?.let { it.trim().toLongOrNull() ?: throw ToolArgumentException("days must be a whole number") }
        val end = args.date("end") ?: days?.let { start.plusDays(it) } ?: throw ToolArgumentException("days or end is required")
        val net = (args["net"] as? JsonPrimitive)?.booleanOrNull ?: true
        return when (val r = repo.addDeposit(bank, principal, rate, start, end, net)) {
            is WriteResult.Ok ->
                ToolResult(
                    "Mevduat kaydedildi (#${r.id}): $bank ${tl(
                        principal,
                    )} ${Money.unit}, %${plain(rate)}${if (net) "" else " brüt; stopajı düşmüyorum, bugünkü ve vade sonu tutarı vergiden önce"}, $start→$end.",
                    Effect.CHANGED,
                )
            is WriteResult.Rejected -> rejected(r.reason)
        }
    }
}

private class DepositCloseTool(
    private val repo: InvestRepo,
    private val today: () -> LocalDate,
) : InvestTool() {
    override val name = "deposit_close"
    override val description =
        """
        At maturity: renew a deposit (renew_days, optional renew_rate; the new principal is the maturity amount) or close it
        (withdrawn; no renew fields). asset_id is the deposit's # from portfolio_status. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("asset_id", "renew_days", "renew_rate")
    override val inputSchema =
        schema(listOf("asset_id")) {
            num("asset_id")
            num("renew_days")
            num("renew_rate")
        }

    override fun run(args: JsonObject): ToolResult {
        val id = args.text("asset_id")?.trim()?.toLongOrNull() ?: throw ToolArgumentException("asset_id must be the deposit's #")
        val renewDays = args.text("renew_days")?.let { it.trim().toLongOrNull() ?: throw ToolArgumentException("renew_days must be a whole number") }
        val d = repo.view().classes.flatMap { it.assets }.firstOrNull { it.asset.id == id }?.deposit
        // Renewing adds the whole interest to the principal, and before the end it is not earned yet.
        if (renewDays != null && d != null && today().isBefore(d.end)) return ToolResult("Yenilenmedi: vadesi ${d.end}, faiz o gün anaparaya eklenir.", Effect.FAILED)
        val end = renewDays?.let { days -> d?.end?.plusDays(days) ?: return rejected(Reason.UNKNOWN_ASSET) }
        return when (val r = repo.closeDeposit(id, end, args.decimal("renew_rate"))) {
            is WriteResult.Ok -> ToolResult(if (end != null) "Mevduat yenilendi, yeni vade $end." else "Mevduat kapatıldı.", Effect.CHANGED)
            is WriteResult.Rejected -> rejected(r.reason)
        }
    }
}

private class MarketPriceTool(
    private val repo: InvestRepo,
) : InvestTool() {
    override val name = "market_price"
    override val description =
        """
        The last recorded price of a portfolio symbol (THYAO, BTC, TTE, GRAM…) with its source, time and whether the agent
        found it on the web. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = setOf("symbol")
    override val inputSchema = schema(listOf("symbol")) { str("symbol") }

    override fun run(args: JsonObject): ToolResult {
        val symbol = args.text("symbol")?.trim()?.uppercase() ?: throw ToolArgumentException("symbol is required")
        val asset = repo.assets().filter { it.symbol == symbol }.minByOrNull { it.archived } ?: return ToolResult("$symbol portföyde yok.", Effect.NO_CHANGE)
        val p = repo.latest(asset.id) ?: return ToolResult("$symbol için kayıtlı fiyat yok.", Effect.NO_CHANGE)
        val web = if (p.origin == PriceOrigin.AGENT_WEB) ", internetten bulundu" else ""
        return ToolResult(untrusted("price", "$symbol ${plain(p.price)} ${p.currency} (${p.source}, ${p.at}$web)"), Effect.NO_CHANGE)
    }
}

private class RecordPriceTool(
    private val repo: InvestRepo,
    private val now: () -> LocalDateTime,
    private val unverified: (String) -> String,
) : InvestTool() {
    override val name = "portfolio_record_price"
    override val description =
        """
        Fallback only: write a price you found on the web for a portfolio symbol whose price could not be updated today.
        symbol, price, currency (the code of the user's own money, or USD; gram gold in the user's own). It is marked as found on the web; a price more than 20% away
        from the last one is not written. Do not guess: if unsure, do not call it. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("symbol", "price", "currency")
    override val inputSchema =
        schema(listOf("symbol", "price", "currency")) {
            str("symbol")
            num("price")
            str("currency")
        }

    override fun run(args: JsonObject): ToolResult {
        val symbol = args.text("symbol")?.trim()?.uppercase() ?: throw ToolArgumentException("symbol is required")
        val price = args.decimal("price") ?: throw ToolArgumentException("price is required")
        val currency = args.text("currency")?.trim()?.uppercase()?.takeIf { it == Money.code || it == "USD" } ?: throw ToolArgumentException("currency must be ${Money.code} or USD")
        val asset = repo.assets().firstOrNull { it.symbol == symbol && !it.archived } ?: return rejected(Reason.UNKNOWN_ASSET)
        return when (val r = repo.recordPrice(asset.id, price, currency, "agent", PriceOrigin.AGENT_WEB, now())) {
            is WriteResult.Ok -> ToolResult("Fiyat yazıldı: $symbol ${plain(price)} $currency (internetten).", Effect.CHANGED)
            is WriteResult.Rejected -> {
                if (r.reason == Reason.PRICE_JUMP) repo.addNote("asset:${asset.id}", unverified(symbol), now())
                rejected(r.reason)
            }
        }
    }
}

private fun JsonObject.tradeId(): Long =
    (this["trade_id"] as? JsonPrimitive)?.contentOrNull?.trim()?.toLongOrNull()
        ?: throw ToolArgumentException("trade_id must be the trade_id from portfolio_list")

private class PortfolioListTool(
    private val repo: InvestRepo,
) : InvestTool() {
    override val name = "portfolio_list"
    override val description =
        """
        List recorded trades with their trade_id (needed by portfolio_edit_trade / portfolio_remove_trade), newest first:
        symbol, class, side, quantity, price, fee, date, source. Optional symbol, class, limit (default 30, max 200).
        Use it to answer "hangi alışları girmiştim" or before fixing a wrong record. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = setOf("symbol", "class", "limit")
    override val inputSchema =
        schema(emptyList()) {
            str("symbol")
            str("class")
            num("limit")
        }

    override fun run(args: JsonObject): ToolResult {
        val symbol = args.text("symbol")?.trim()?.uppercase()?.ifEmpty { null }
        val cls = args.cls("class")
        val limit = (args.text("limit")?.trim()?.toIntOrNull() ?: 30).coerceIn(1, 200)
        val assets = repo.assets().associateBy { it.id }
        val all =
            repo.allTrades()
                .filter { t ->
                    val a = assets[t.assetId]
                    (symbol == null || a?.symbol == symbol) && (cls == null || a?.cls == cls)
                }
                .sortedWith(compareByDescending<TradeRow> { it.date }.thenByDescending { it.id })
        val payload =
            buildJsonObject {
                putJsonArray("trades") {
                    all.take(limit).forEach { t ->
                        val a = assets[t.assetId]
                        add(
                            buildJsonObject {
                                put("trade_id", t.id)
                                put("symbol", a?.symbol ?: "?")
                                put("class", a?.cls?.name?.lowercase() ?: "?")
                                put("side", if (t.side == TradeSide.BUY) "buy" else "sell")
                                put("quantity", plain(t.quantity))
                                put("price", plain(t.price))
                                put("currency", t.currency)
                                if (t.fee.signum() != 0) put("fee", plain(t.fee))
                                put("date", t.date.toString())
                                put("source", t.source.name.lowercase())
                                t.entryId?.let { put("entry_id", it) }
                            },
                        )
                    }
                }
                put("count", minOf(limit, all.size))
                put("total", all.size)
                put("has_more", all.size > limit)
            }
        return ToolResult(untrusted("portfolio", payload.toString()), Effect.NO_CHANGE)
    }
}

private class RemoveTradeTool(
    private val repo: InvestRepo,
) : InvestTool() {
    override val name = "portfolio_remove_trade"
    override val description =
        """
        Delete a trade the user says was recorded by mistake (trade_id from portfolio_list). Refused if a later sell would be
        left without the units it sold. Only the record changes; nothing is traded. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("trade_id")
    override val inputSchema = schema(listOf("trade_id")) { num("trade_id") }

    override fun run(args: JsonObject): ToolResult {
        val id = args.tradeId()
        val t = repo.allTrades().firstOrNull { it.id == id }
        return when (val r = repo.removeTrade(id)) {
            is WriteResult.Ok -> ToolResult("Silindi: kayıt #$id" + (t?.let { " (${plain(it.quantity)} × ${plain(it.price)}, ${it.date})" }.orEmpty()) + ".", Effect.CHANGED)
            is WriteResult.Rejected ->
                if (r.reason == Reason.UNKNOWN_ASSET) {
                    ToolResult("NOT_FOUND: #$id diye bir kayıt yok; portfolio_list ile bak.", Effect.FAILED)
                } else {
                    rejected(r.reason, " Bu kayıt silinirse sonraki bir satış karşılıksız kalır.")
                }
        }
    }
}

private class EditTradeTool(
    private val repo: InvestRepo,
) : InvestTool() {
    override val name = "portfolio_edit_trade"
    override val description =
        """
        Correct a recorded trade (trade_id from portfolio_list): any of quantity, price, fee, date (YYYY-MM-DD); fields left
        out stay. Prices like 3.150,50 are read the Turkish way. Refused if a later sell would be left unbacked.
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("trade_id", "quantity", "price", "fee", "date")
    override val inputSchema =
        schema(listOf("trade_id")) {
            num("trade_id")
            num("quantity")
            num("price")
            num("fee")
            str("date")
        }

    override fun run(args: JsonObject): ToolResult {
        val id = args.tradeId()
        val qty = args.decimal("quantity")
        val price = args.decimal("price", thousandsDot = true)
        val fee = args.decimal("fee")
        val date = args.date("date")
        if (qty == null && price == null && fee == null && date == null) throw ToolArgumentException("give at least one of quantity, price, fee, date")
        return when (val r = repo.editTrade(id, qty, price, fee, date)) {
            is WriteResult.Ok -> ToolResult("Düzeltildi: kayıt #$id.", Effect.CHANGED)
            is WriteResult.Rejected ->
                if (r.reason == Reason.UNKNOWN_ASSET) {
                    ToolResult("NOT_FOUND: #$id diye bir kayıt yok; portfolio_list ile bak.", Effect.FAILED)
                } else {
                    rejected(r.reason)
                }
        }
    }
}

private class DepositListTool(
    private val repo: InvestRepo,
    private val today: () -> LocalDate,
) : InvestTool() {
    override val name = "deposit_list"
    override val description =
        """
        List time deposits with their asset_id (for deposit_close): bank, principal, annual rate %, start, end, net (after
        tax), value today, value at maturity, days left, closed. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = emptySet<String>()
    override val inputSchema = schema(emptyList()) {}

    override fun run(args: JsonObject): ToolResult {
        val day = today()
        val all = repo.deposits().sortedWith(compareBy({ it.closed }, { it.end }))
        val payload =
            buildJsonObject {
                putJsonArray("deposits") {
                    all.forEach { d ->
                        add(
                            buildJsonObject {
                                put("asset_id", d.assetId)
                                put("bank", d.bank)
                                put("principal", tl(d.principal))
                                put("annual_rate", plain(d.annualRate))
                                put("start", d.start.toString())
                                put("end", d.end.toString())
                                put("net", d.net)
                                put("value_today", tl(InvestMath.depositValue(d, day)))
                                put("value_at_maturity", tl(InvestMath.depositMaturity(d)))
                                put("days_left", ChronoUnit.DAYS.between(day, d.end).coerceAtLeast(0))
                                put("closed", d.closed)
                            },
                        )
                    }
                }
                put("count", all.size)
            }
        return ToolResult(untrusted("deposits", payload.toString()), Effect.NO_CHANGE)
    }
}
