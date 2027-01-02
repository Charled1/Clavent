package dev.clavent.opportunity

import dev.clavent.budget.Money
import dev.clavent.country.Home
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SchemaBuilder
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.mcp.untrusted
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.LocalDate

/** Marks a look of the corner in the task queue. */
const val LOOK = "opp:"

private const val ONLY_LOOK = "NOT_HERE: only the corner's own weekly look uses this. In the chat, opp_look puts an idea on its list."
private const val TITLE = 60
private const val WHAT = 240
private const val LINE = 160
private const val QUOTE = 240

private fun failed(text: String) = ToolResult(text, Effect.FAILED)

private fun done(text: String) = ToolResult(text, Effect.CHANGED, verification = Verification.VERIFIED)

private suspend fun taskId(): String? = currentCoroutineContext()[TaskCalls.Grant]?.taskId

/** The running look of [kind] this call belongs to; null for the chat, any other task and the other kind of look. */
private suspend fun Corner.look(kind: LookKind): String? {
    val id = taskId()?.takeIf { it.startsWith(LOOK) }?.removePrefix(LOOK) ?: return null
    return id.takeIf { store.open().looks.any { l -> l.id == id && l.kind == kind && l.state == LookState.OPEN } }
}

fun oppTools(
    corner: Corner,
    pages: Pages,
    /** The user wrote these words in the chat. */
    said: (String) -> Boolean,
): List<PhoneTool> =
    listOf(
        OppListTool(corner),
        OppSetTool(corner),
        OppRecordTool(corner, said),
        OppLookTool(corner),
        OppProposeTool(corner, pages),
        OppDropTool(corner),
        OppAgainstTool(corner, pages),
        OppDraftTool(corner),
    )

/** How many texts one run may write. */
object OppTexts {
    const val MOST = 3
}

/** Numbers of a sentence are compared in hundredths, so "1,5" is exact. */
private const val HUNDRED = 100

private fun lira(kurus: Long) = BigDecimal.valueOf(kurus, Home.now.digits).stripTrailingZeros().toPlainString() + " " + Money.code

private fun Args.short(
    name: String,
    most: Int,
): String = reqStr(name).trim().also { if (it.isEmpty() || it.length > most) throw ToolArgumentException("$name has 1 to $most characters") }

private fun Args.items(
    name: String,
    fields: Set<String>,
    most: Int,
): List<Args> {
    val list = jsonArray(name) ?: throw ToolArgumentException("$name is required")
    if (list.size > most) throw ToolArgumentException("$name has at most $most entries")
    return list.map { Args(it as? JsonObject ?: throw ToolArgumentException("each entry of $name is an object"), fields) }
}

private class OppListTool(private val corner: Corner) : SimpleTool(
    "opp_list",
    "assistant",
    Risk.READ,
    "The opportunity corner (Fırsat köşesi): whether it is on, the ideas it shows with what speaks for and against each, what was turned " +
        "down in the last ${IdeaRules.QUIET_DAYS} days and why, the ideas that wait for the next look, the running trial and the ledger with the user's hours counted. " +
        "Say it as it stands; an idea here is unproven, never praise it. Only the user starts or ends a trial, on the corner's page.",
    {},
) {
    override suspend fun run(args: Args): ToolResult {
        val doc = corner.store.open()
        val since = corner.day().minusDays(IdeaRules.QUIET_DAYS)
        val ideas = doc.ideas.filter { it.state == IdeaState.READY }
        val text =
            buildString {
                appendLine(if (doc.on) "The corner is on: ${doc.hours} hours a week." else "The corner is off; opp_set turns it on when the user wants it (page: clavent://open/opportunity).")
                for (i in ideas) {
                    appendLine("${i.id}: ${i.title} (${if (i.worth) "worth a trial" else "thin proof"}): ${i.what}")
                    i.proofs.forEach { appendLine("  + ${it.text} (${it.url}, ${it.written})") }
                    i.against.forEach { appendLine("  ${if (it.unknown) "?" else "-"} ${it.text}") }
                }
                doc.dropped.filter { it.on >= since }.forEach { appendLine("turned down ${it.on}: ${it.title}: ${it.why.ifEmpty { it.barred?.name?.lowercase().orEmpty() }}") }
                doc.ideas.filter { it.state == IdeaState.PASSED && it.endedOn?.let { d -> d >= since } == true }.forEach { appendLine("the user passed on: ${it.title}") }
                doc.wishes.forEach { appendLine("waits for the next look: $it") }
                if (doc.rest) appendLine("${TrialRules.ROW} trials in a row did not work; the corner rests until the user says go on.")
                doc.trials.forEach { appendLine(line(it)) }
                if (doc.trials.isNotEmpty()) {
                    appendLine(
                        "ledger: pocket ${lira(
                            doc.trials.sumOf { it.pocket() },
                        )}, with the user's hours counted ${lira(doc.trials.sumOf { it.real() })}. The model's own cost is not known and not in it.",
                    )
                }
            }
        return ToolResult(untrusted("opportunity", text.trim()), Effect.NO_CHANGE)
    }

    private fun line(t: Trial): String {
        val state = if (t.running) "day ${t.day(corner.day())} of ${t.day(t.lastDay)}" else "${t.state.name.lowercase()} on ${t.endedOn} (${t.end?.name?.lowercase()})"
        val limits = "limits ${lira(t.plan.money)} and ${t.plan.minutes} minutes"
        return "trial ${t.plan.title}: $state; ${t.views} saw it of at least ${t.plan.views}, ${t.came} came of ${t.plan.needed(t.views)} needed (the user's word); " +
            "spent ${lira(t.spent)}, earned ${lira(t.earned)}, ${t.seconds / MINUTE} minutes of the user; $limits; ${t.posts.count { it.state == PostState.READY }} texts wait to be shared"
    }

    private companion object {
        const val MINUTE = 60
    }
}

private class OppRecordTool(
    private val corner: Corner,
    private val said: (String) -> Boolean,
) : SimpleTool(
        "opp_record",
        "assistant",
        Risk.WRITE,
        "Writes into the running trial of the opportunity corner what the user told you in the chat: how many saw and came in all so far, money they spent, or minutes they worked outside the app. " +
            "Only the user's own numbers, never an estimate. Income is not written here: the user picks it from the budget on the corner's page.",
        {
            string("words", "The user's own sentence with the numbers in digits, word for word", required = true)
            integer("views", "How many saw it in all so far; needs came")
            integer("came", "How many came in all so far, without people the user knows; needs views")
            number("spent", "${Money.code} the user spent")
            integer("minutes", "Minutes the user worked outside the app")
            string("what", "What the money or the time was for, at most $LINE characters")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        if (taskId() != null) return failed("NOT_HERE: only what the user says in the chat is written.")
        val words = args.reqStr("words")
        val views = args.int("views")
        val came = args.int("came")
        val spent = args.double("spent")
        val minutes = args.int("minutes")
        if ((views == null) != (came == null)) throw ToolArgumentException("views and came go together")
        if (views == null && spent == null && minutes == null) throw ToolArgumentException("give views and came, spent or minutes")
        if (spent != null && spent <= 0 || minutes != null && minutes <= 0) throw ToolArgumentException("spent and minutes are above zero")
        if (corner.store.open().trial == null) return failed("NO_TRIAL: no trial runs, so there is nothing to write into.")
        val kurus = spent?.let { Math.round(it * Money.one) }
        val told = numbers(words)
        val mine = listOfNotNull(views?.let { it * HUNDRED.toLong() }, came?.let { it * HUNDRED.toLong() }, spent?.let { Math.round(it * HUNDRED) })
        // "1,5 saat" is 90 minutes in the user's own words too.
        val timed = minutes == null || minutes * HUNDRED.toLong() in told || told.any { it * HOUR == minutes * HUNDRED.toLong() }
        if (!said(words) || !timed || mine.any { it !in told }) return failed("NOT_SAID: the user's own message has to hold these numbers in digits. Ask for them.")
        val what = args.str("what").orEmpty().take(LINE)
        if (views != null && came != null && !corner.count(views, came)) return failed("CHECK: came cannot be more than views.")
        if (kurus != null) corner.line(LineKind.SPENT, kurus, what, LineBy.WORD)
        if (minutes != null) corner.line(LineKind.TIME, minutes * SECONDS, what, LineBy.WORD)
        val now = corner.store.open()
        val after = if (now.trial == null) " The trial is over by this: ${now.trials.last().state.name.lowercase()}." else ""
        return done("Written down.$after")
    }

    private companion object {
        const val SECONDS = 60L
        const val HOUR = 60
        val NUMBER = Regex("\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?")

        /** Every number of a sentence in hundredths; "1.250,50" is one number. */
        fun numbers(words: String): Set<Long> =
            NUMBER.findAll(words).mapNotNull { m ->
                val t = m.value
                val plain = if (Regex("\\d{1,3}(\\.\\d{3})+(,\\d{1,2})?").matches(t)) t.replace(".", "") else t
                plain.replace(',', '.').toBigDecimalOrNull()?.movePointRight(2)?.toLong()
            }.toSet()
    }
}

private class OppDraftTool(private val corner: Corner) : SimpleTool(
    "opp_draft",
    "assistant",
    Risk.WRITE,
    "In the corner's writing run: hands the user 1 to ${OppTexts.MOST} texts for the running trial. It publishes nothing; the user reads, copies and shares them with their own hand.",
    { stringArray("texts", "The texts, each complete as the reader will see it", required = true) },
) {
    override suspend fun run(args: Args): ToolResult {
        corner.look(LookKind.DRAFT) ?: return failed("NOT_HERE: only the corner's own writing run uses this. In the chat, write the text into your answer.")
        val trial = corner.store.open().trial ?: return failed("NO_TRIAL: the trial is over.")
        if (trial.posts.any { it.state == PostState.READY }) return failed("FULL: texts wait for the user already. End the run.")
        val texts = args.jsonArray("texts").orEmpty().map { (it as? JsonPrimitive)?.content?.trim() ?: throw ToolArgumentException("texts is a list of texts") }
        if (texts.size !in 1..OppTexts.MOST) throw ToolArgumentException("texts has 1 to ${OppTexts.MOST} entries")
        val before = trial.posts.map { it.text }
        val wrong = texts.mapIndexedNotNull { i, t -> PostRules.lacks(t, trial.plan.way, before + texts.take(i)).takeIf { it.isNotEmpty() }?.let { "text ${i + 1}: ${it.joinToString("; ")}" } }
        if (wrong.isNotEmpty()) return failed("CHANGE: ${wrong.joinToString(". ")}. Nothing was kept; send all of them again.")
        corner.drafted(texts)
        return done("Kept. The user sees them on the corner's page.")
    }
}

private class OppSetTool(private val corner: Corner) : SimpleTool(
    "opp_set",
    "assistant",
    Risk.WRITE,
    "Turns the opportunity corner on or off and sets its two answers, when the user asks for it in the chat: the hours a week the user has, and what the user knows well. " +
        "While it is on it looks for small earning ideas once a week and looks for what speaks against them; it publishes nothing and spends no money.",
    {
        boolean("on", "true starts the weekly look, false stops it; what was found stays")
        integer("hours", "The user's hours a week, ${OppDoc.HOUR_RANGE.first} to ${OppDoc.HOUR_RANGE.last}")
        integer("money", "${Money.code} one trial may cost; you can only lower it, the user raises it on the page")
        integer(
            "hour_value",
            "${Money.code} an hour of the user counts for in the next trial's ledger, ${OppDoc.HOUR_VALUES.first / Money.one} to ${OppDoc.HOUR_VALUES.last / Money.one}; only when the user names it",
        )
        stringArray(
            "topics",
            "What the user knows well, up to ${OppDoc.MAX_TOPICS} short entries in their words; replaces the old list. They are searched on the web: no names, addresses or anything private",
        )
    },
) {
    override suspend fun run(args: Args): ToolResult {
        if (taskId() != null) return failed("NOT_HERE: only the user in the chat changes the corner.")
        val on = args.bool("on")
        val hours = args.int("hours")
        val topics = args.jsonArray("topics")?.map { (it as? JsonPrimitive)?.content ?: throw ToolArgumentException("topics is a list of words") }
        val money = args.int("money")?.let { it * Money.one }
        val hour = args.int("hour_value")?.let { it * Money.one }
        if (listOf(on, hours, topics, money, hour).all { it == null }) throw ToolArgumentException("give on, hours, topics, money or hour_value")
        if (hour != null && hour !in OppDoc.HOUR_VALUES) throw ToolArgumentException("hour_value is ${OppDoc.HOUR_VALUES.first / Money.one} to ${OppDoc.HOUR_VALUES.last / Money.one}")
        if (money != null && money < 0) throw ToolArgumentException("money is not negative")
        if (hours != null && hours !in OppDoc.HOUR_RANGE) throw ToolArgumentException("hours is ${OppDoc.HOUR_RANGE.first} to ${OppDoc.HOUR_RANGE.last}")
        if (topics != null && (topics.size > OppDoc.MAX_TOPICS || topics.any { it.trim().length > OppDoc.TOPIC })) {
            throw ToolArgumentException("topics has at most ${OppDoc.MAX_TOPICS} entries of ${OppDoc.TOPIC} characters")
        }
        val old = corner.store.open()
        if (money != null && money > old.money) return failed("ONLY_USER: the limit is ${lira(old.money)}; the user raises it under clavent://open/opportunity, Nasıl çalışayım.")
        corner.change(hours, topics, money, hour)
        when (on) {
            true -> if (!old.on) corner.start(hours ?: old.hours, topics ?: old.topics)
            false -> corner.stop()
            null -> Unit
        }
        val now = corner.store.open()
        val state =
            "The corner is ${if (now.on) "on" else "off"}, ${now.hours} hours a week, at most ${lira(now.money)} a trial, an hour counts ${lira(now.hour)}, topics: " +
                untrusted(
                    "topics",
                    now.topics.joinToString().ifEmpty {
                        "none"
                    },
                )
        return if (now == old) ToolResult("Nothing changed. $state", Effect.NO_CHANGE) else done(state)
    }
}

private class OppLookTool(private val corner: Corner) : SimpleTool(
    "opp_look",
    "assistant",
    Risk.WRITE,
    "Puts an earning idea the user brought up in the chat on the opportunity corner's list: its next look, on Monday or now, searches who asks for it, who pays, " +
        "and why it would not work. Do not judge or praise the idea yourself; one doubt that comes to mind is enough.",
    {
        string("idea", "The idea in the user's words, at most $LINE characters", required = true)
        boolean("now", "true only when the user wants it looked at now")
    },
) {
    override suspend fun run(args: Args): ToolResult {
        if (taskId() != null) return failed("NOT_HERE: only the user in the chat brings up an idea.")
        val idea = args.short("idea", LINE)
        val now = args.bool("now") == true
        val doc = corner.store.open()
        corner.known(doc, idea)?.let { return ToolResult("KNOWN: it was looked at already as \"$it\"; opp_list has what was found.", Effect.NO_CHANGE) }
        val kept = corner.wish(idea, now)
        val after =
            if (!doc.on) {
                " The corner is off, so nothing looks at it yet: ask whether to turn it on (opp_set)."
            } else if (now) {
                " The look starts as soon as the phone is free."
            } else {
                " The look is on Monday."
            }
        return when {
            kept -> done("On the list.$after")
            doc.wishes.size >= OppDoc.MAX_WISHES -> failed("FULL: ${OppDoc.MAX_WISHES} ideas wait already.")
            else -> ToolResult("It is on the list already.$after", Effect.NO_CHANGE)
        }
    }
}

private val PROOF: SchemaBuilder.() -> Unit = {
    string("text", "What the page shows, one plain sentence for the user, at most $LINE characters", required = true)
    string("url", "The page's address, opened with web_fetch in this look", required = true)
    string("quote", "${Pages.LEAST} to $QUOTE characters copied from the page word for word", required = true)
    string("kind", "What kind of page it is", required = true, enum = SourceKind.entries.map { it.key })
    string("written", "YYYY-MM-DD the page or the post is from; for a price, today", required = true)
}

private class OppProposeTool(
    private val corner: Corner,
    private val pages: Pages,
) : SimpleTool(
        "opp_propose",
        "assistant",
        Risk.WRITE,
        "In the corner's weekly search: write down one idea with its proofs. The phone checks that every page was opened in this look, that each quote stands on it, " +
            "and the rules on kinds, dates, money and hours. A second look then searches what speaks against it; only after that the user sees it.",
        {
            string("title", "Its name in a few words, at most $TITLE characters", required = true)
            string("what", "What is made or done and for whom, one or two sentences, at most $WHAT characters", required = true)
            objectArray("askers", "3 to $PROOFS pages where people ask for it", required = true, item = PROOF)
            objectArray("payers", "1 to $PROOFS shop pages where something like it is sold", required = true, item = PROOF)
            string("way", "How the people are reached", required = true, enum = Way.entries.map { it.key })
            number("hands_hours", "Hours in a two-week trial of work only the user can do: filming, packing, calling", required = true)
            number("desk_hours", "Hours in it of reading and approving", required = true)
            integer("money", "${Money.code} the trial costs", required = true)
            boolean("needs_licence", "It needs a licence or gives health, legal or investment advice", required = true)
            boolean("others_content", "It uses content that belongs to someone else", required = true)
            boolean("behind_login", "It needs data from pages behind a login", required = true)
            boolean("breaks_rules", "Some platform it uses forbids it", required = true)
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val look = corner.look(LookKind.SEARCH) ?: return failed(ONLY_LOOK)
        val title = args.short("title", TITLE)
        val what = args.short("what", WHAT)
        val askers = args.proofs("askers")
        val payers = args.proofs("payers")
        val way = Way.byKey(args.reqOneOf("way", Way.entries.map { it.key }))!!
        val hands = args.hours("hands_hours")
        val desk = args.hours("desk_hours")
        val money = args.reqInt("money")
        if (money < 0) throw ToolArgumentException("money is not negative")
        val says = Says(args.bool("needs_licence") == true, args.bool("others_content") == true, args.bool("behind_login") == true, args.bool("breaks_rules") == true)
        val doc = corner.store.open()
        corner.known(doc, title)?.let { return failed("KNOWN: \"$it\" was looked at in the last ${IdeaRules.QUIET_DAYS} days.") }
        IdeaRules.barred(title, what, says, hands * Idea.HAND_FACTOR + desk, money, corner.room(doc))?.let {
            corner.drop(title, "", it)
            return failed("BARRED (${it.name.lowercase()}): no proof changes this. It is noted as turned down; go on with something else.")
        }
        val unseen = (askers + payers).filterNot { pages.proves(look, it.url, it.quote) }
        val lacks =
            unseen.map { if (pages.opened(look, it.url)) "the quote does not stand on ${it.url}" else "${it.url} was not opened with web_fetch in this look" } +
                IdeaRules.missing(askers, payers, corner.day())
        if (lacks.isNotEmpty()) return failed("NO_PROOF: ${lacks.joinToString("; ")}. Find what is missing, or turn the idea down with opp_drop.")
        val idea =
            corner.found { Idea(it, title, what, askers, payers, way, hands, desk, money, corner.day()) }
                ?: return failed("FULL: ${IdeaRules.PER_WEEK} ideas this week already. End the look.")
        return done("Written down as ${idea.id}. The user sees it after the second look.")
    }

    private fun Args.hours(name: String) = (double(name) ?: throw ToolArgumentException("$name is required")).also { if (it < 0) throw ToolArgumentException("$name is not negative") }

    private fun Args.proofs(name: String): List<Proof> =
        items(name, setOf("text", "url", "quote", "kind", "written"), PROOFS).map { a ->
            val url = a.short("url", ADDRESS)
            if (!url.startsWith("https://") && !url.startsWith("http://")) throw ToolArgumentException("url begins with https://")
            val day =
                try {
                    LocalDate.parse(a.reqStr("written"))
                } catch (_: DateTimeException) {
                    throw ToolArgumentException("written must be YYYY-MM-DD")
                }
            Proof(a.short("text", LINE), url, a.short("quote", QUOTE), SourceKind.byKey(a.reqOneOf("kind", SourceKind.entries.map { it.key }))!!, day)
        }

    private companion object {
        const val PROOFS = 6
        const val ADDRESS = 500
    }
}

private class OppDropTool(private val corner: Corner) : SimpleTool(
    "opp_drop",
    "assistant",
    Risk.WRITE,
    "In the corner's weekly search: note an idea you looked at and turned down, with the reason the user reads. It does not come back for ${IdeaRules.QUIET_DAYS} days.",
    {
        string("title", "Its name in a few words, at most $TITLE characters", required = true)
        string("why", "The one reason, a plain sentence in the user's language, at most $LINE characters", required = true)
    },
) {
    override suspend fun run(args: Args): ToolResult {
        val look = corner.look(LookKind.SEARCH) ?: return failed(ONLY_LOOK)
        val began = corner.store.open().looks.first { it.id == look }.at
        val title = args.short("title", TITLE)
        val why = args.short("why", LINE)
        val doc = corner.store.open()
        if (corner.known(doc, title) != null) return ToolResult("It is noted already.", Effect.NO_CHANGE)
        if (doc.dropped.count { it.on >= corner.day(began) } >= MOST) return failed("FULL: $MOST are noted for this look. Go on with the ideas.")
        corner.drop(title, why)
        return done("Noted.")
    }

    private companion object {
        const val MOST = 12
    }
}

private class OppAgainstTool(
    private val corner: Corner,
    private val pages: Pages,
) : SimpleTool(
        "opp_against",
        "assistant",
        Risk.WRITE,
        "In the corner's second look: write down what speaks against one idea. At least ${IdeaRules.AGAINST} reasons that are not unknown. The phone checks pages and quotes as in the first look.",
        {
            string("id", "The idea's id", required = true)
            objectArray("reasons", "${IdeaRules.AGAINST} to $REASONS reasons", required = true) {
                string("text", "One plain sentence for the user, at most $LINE characters", required = true)
                string("url", "The page that shows it; leave out for a plain argument")
                string("quote", "With a url: ${Pages.LEAST} to $QUOTE characters from that page, word for word")
                boolean("unknown", "true: you searched for it and could not find it")
            }
            numberArray("broken", "Numbers of the claims whose page does not say what is claimed")
            string("verdict", "stop: the first reason alone ends it. weak: the claims are thin. open: a small trial would tell", required = true, enum = VERDICTS)
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val look = corner.look(LookKind.COUNTER) ?: return failed(ONLY_LOOK)
        val idea = corner.store.open().idea(args.reqStr("id"))?.takeIf { it.state == IdeaState.FOUND } ?: return failed("NOT_FOUND: no idea waits under this id.")
        val reasons =
            args.items("reasons", setOf("text", "url", "quote", "unknown"), REASONS).map { a ->
                val url = a.str("url")?.trim()?.takeIf { it.isNotEmpty() }
                val unknown = a.bool("unknown") == true
                if (url != null && !unknown && !pages.proves(look, url, a.str("quote").orEmpty())) {
                    return failed("NO_PROOF: $url was not opened in this look, or the quote does not stand on it. Open it, or write the reason without a page.")
                }
                Against(a.short("text", LINE), url.takeUnless { unknown }, unknown)
            }
        val solid = reasons.filterNot { it.unknown }
        if (solid.map {
                Pages.plain(it.text)
            }.distinct().size < IdeaRules.AGAINST
        ) {
            return failed("TOO_FEW: at least ${IdeaRules.AGAINST} different reasons that are not unknown. Every idea has them; keep looking.")
        }
        val broken = args.jsonArray("broken").orEmpty().map { (it as? JsonPrimitive)?.content?.toIntOrNull() ?: throw ToolArgumentException("broken holds the claims' numbers") }.toSet()
        val verdict = args.reqOneOf("verdict", VERDICTS)
        corner.weighed(idea.id, reasons, broken, doubted = verdict != OPEN, fatal = solid.first().text.takeIf { verdict == STOP })
        return done("Written down.")
    }

    private companion object {
        const val REASONS = 6
        const val STOP = "stop"
        const val OPEN = "open"
        val VERDICTS = listOf(STOP, "weak", OPEN)
    }
}
