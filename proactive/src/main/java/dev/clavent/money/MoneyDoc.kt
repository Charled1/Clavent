package dev.clavent.money

import dev.clavent.budget.Paydays
import dev.clavent.country.Home
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate

internal object Day : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("MoneyDay", PrimitiveKind.STRING)

    override fun serialize(
        encoder: Encoder,
        value: LocalDate,
    ) = encoder.encodeString(value.toString())

    override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
}

/** One number the plan stands on, with where it came from: taxes, yields and holidays change, so nothing is fixed in code. */
@Serializable
data class Fact(
    val value: Double,
    @Serializable(Day::class) val checked: LocalDate? = null,
    val source: String = "",
) {
    /** Old enough to look up again. */
    fun stale(today: LocalDate): Boolean = checked == null || checked < today.minusDays(STALE_DAYS)

    companion object {
        const val STALE_DAYS = 45L
    }
}

/** The numbers the agent keeps up to date. */
@Serializable
data class Facts(
    /** Withholding on the fund's gain, percent; null until a source gave it, and then no gain is counted. */
    val tax: Fact? = if (Home.now.code == "TR") Fact(17.5) else null,
    /** The fund's yearly yield before tax, percent; only used where no prices are known. */
    val yearly: Fact? = null,
    /** Yearly price rise, percent; null: the self-carrying amount is told without it. */
    val inflation: Fact? = null,
    /** Days between two redemptions. */
    val step: Int = 7,
    val lateDays: Long = Paydays.LATE_DAYS,
    /** Days the bank is closed besides weekends and the fixed national days. */
    val holidays: List<
        @Serializable(Day::class)
        LocalDate,
        > = emptyList(),
    @Serializable(Day::class) val holidaysChecked: LocalDate? = null,
)

/** Money put into the fund (+) or taken out (−). [found]: it was already there, so the account did not pay for it. */
@Serializable
data class FundMove(
    @Serializable(Day::class) val day: LocalDate,
    val amount: Long,
    val found: Boolean = false,
    val id: Long = 0,
)

@Serializable
data class PriceOf(
    @Serializable(Day::class) val day: LocalDate,
    val price: Double,
)

/** The money market fund the pay waits in. */
@Serializable
data class Fund(
    val code: String,
    val moves: List<FundMove> = emptyList(),
    val prices: List<PriceOf> = emptyList(),
    /** Who the prices come from: "tefas", or what the agent wrote. A price the agent wrote stays until a newer day. */
    val source: String = TEFAS,
) {
    companion object {
        const val TEFAS = "tefas"
    }
}

@Serializable
enum class BankSay { ASK, YES, NO }

@Serializable
enum class SlipSort { SPEND, PAY, INCOME }

/** One line read from a bank notification: only what a record needs, never the text itself. */
@Serializable
data class Slip(
    val id: String,
    @Serializable(Day::class) val day: LocalDate,
    val time: String,
    val amount: Long,
    val sort: SlipSort,
    val place: String,
    val category: String,
    val bank: String,
    val app: String,
)

/** A plan the user said yes to. [done]: the days of the moves already made. */
@Serializable
data class SavedPlan(
    @Serializable(Day::class) val start: LocalDate,
    @Serializable(Day::class) val next: LocalDate,
    val spend: Long,
    val saving: Long,
    val moves: List<PlanMove>,
    val done: List<
        @Serializable(Day::class)
        LocalDate,
        > = emptyList(),
)

@Serializable
data class PlanMove(
    @Serializable(Day::class) val day: LocalDate,
    /** + into the fund, − out of it. */
    val amount: Long,
    val covers: List<String> = emptyList(),
)

/** Everything the budget keeps besides the records themselves (ADR-0101). */
@Serializable
data class MoneyDoc(
    val payday: Int? = null,
    val fund: Fund? = null,
    val facts: Facts = Facts(),
    /** Savings that stay untouched in the balance. */
    val kept: Long = 0,
    val plan: SavedPlan? = null,
    val banks: Map<String, BankSay> = emptyMap(),
    val slips: List<Slip> = emptyList(),
    /** Slips already added or passed on, so a repeated notification is not asked again. */
    val seen: List<String> = emptyList(),
    /** Questions the user said no to. */
    val refused: List<String> = emptyList(),
    /** What a notification was already sent for. */
    val told: List<String> = emptyList(),
    /** When the agent was last asked to look the old numbers up. */
    @Serializable(Day::class) val asked: LocalDate? = null,
)

/** `budget/money.json`; the screen watches [state]. */
class MoneyStore(
    private val file: File,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(MoneyDoc())
    private var opened = false
    val state: StateFlow<MoneyDoc> = _state

    @Synchronized
    fun open(): MoneyDoc {
        if (!opened) {
            _state.value = load()
            opened = true
        }
        return _state.value
    }

    @Synchronized
    fun update(change: (MoneyDoc) -> MoneyDoc): MoneyDoc {
        val old = open()
        val next = change(old)
        if (next == old) return next
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(MoneyDoc.serializer(), next))
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "money.json not written" }
        }
        _state.value = next
        return next
    }

    /** The user's own words about their money live here: a file that cannot be read is set aside, never overwritten. */
    private fun load(): MoneyDoc {
        if (!file.isFile) return MoneyDoc()
        return runCatching { json.decodeFromString(MoneyDoc.serializer(), file.readText()) }.getOrElse {
            DiagLog.log("money", "money.json unreadable, starting empty")
            runCatching { file.copyTo(File(file.parentFile, "${file.name}.bak"), overwrite = true) }
            MoneyDoc()
        }
    }
}
