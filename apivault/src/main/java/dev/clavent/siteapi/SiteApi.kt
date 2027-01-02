package dev.clavent.siteapi

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

data class FindReport(
    val pageUrl: String,
    val candidates: List<SiteCandidate>,
    val notes: List<String>,
    val refusal: String? = null,
)

sealed interface SaveOutcome {
    data class Saved(val recipe: SiteRecipe, val preview: JsonArray) : SaveOutcome

    data class Invalid(val reasons: List<String>) : SaveOutcome
}

/** Rows that passed every check, with the moment they were read. */
data class SiteRows(val rows: JsonArray, val fetchedAt: Long)

sealed interface CallOutcome {
    /** [healed] says what a repair changed on the way to this answer; null when none ran. */
    data class Rows(val rows: JsonArray, val fetchedAt: Long, val fromCache: Boolean, val healed: String? = null) : CallOutcome

    data object NotFound : CallOutcome

    data class Broken(val description: String, val last: SiteRows?) : CallOutcome

    data class Invalid(val reasons: List<String>) : CallOutcome

    data class DailyCap(val last: SiteRows?) : CallOutcome

    data class RetryLater(val reason: String, val retryAfterMs: Long, val last: SiteRows?) : CallOutcome
}

sealed interface RepairOutcome {
    /** [version] stays the same when the old address turned out to work again. */
    data class Healed(val version: Int, val note: String) : RepairOutcome

    /** Left BROKEN; [description] says what was wanted and what to do next. */
    data class Broken(val description: String) : RepairOutcome

    data class Retry(val afterMs: Long, val reason: String) : RepairOutcome

    data object NotFound : RepairOutcome
}

sealed interface UndoOutcome {
    data class Done(val version: Int) : UndoOutcome

    data class Refused(val reason: String) : UndoOutcome

    data object NotFound : UndoOutcome
}

/** What the background pass changed: a recipe that works again, or one it has given up on. */
data class RepairNews(val recipe: SiteRecipe, val healed: Boolean)

/**
 * The site API (ADR-0102): find a page's data, save a recipe that passed a live sample call, call it with
 * typed values, and repair it when its site changed. A changed answer is repaired at once and the call goes on
 * with the new address; network trouble never breaks a recipe. One operation runs at a time.
 */
class SiteApi(
    private val store: SiteRecipeStore,
    private val fetcher: SiteFetcher,
    private val probe: PageProbe,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val turn = Mutex()
    private val visits = ConcurrentHashMap<String, Visit>()

    private data class CacheKey(val source: SiteRecipe, val values: Map<String, String>)

    private val cache = ConcurrentHashMap<CacheKey, SiteRows>()

    fun releaseRows(): Int {
        val count = cache.size
        cache.clear()
        return count
    }

    fun list(): List<SiteRecipe> = store.all()

    fun delete(id: String): Boolean {
        dropCache(id)
        return store.remove(id)
    }

    suspend fun find(
        pageUrl: String,
        wanted: String,
    ): FindReport =
        turn.withLock {
            when (val seen = visit(pageUrl, wanted)) {
                is Gathered.Refused -> FindReport(pageUrl, emptyList(), emptyList(), seen.reason)
                is Gathered.Later -> FindReport(pageUrl, emptyList(), listOf("${seen.reason}; try again in ${seen.afterMs / MS + 1} s"))
                is Gathered.Ready -> FindReport(pageUrl, SiteRanking.rank(seen.visit.candidates, wanted), seen.visit.notes)
            }
        }

    /** Saves [draft]; with the id of an existing recipe it becomes that recipe's next version and the old one can be put back. */
    suspend fun save(
        draft: SiteRecipe,
        sample: Map<String, String>,
    ): SaveOutcome =
        turn.withLock {
            val old = store.get(draft.id)
            // Only the definition comes from the agent; the history is ours.
            val recipe =
                draft.copy(
                    version = maxOf(old?.version ?: 0, old?.previous?.version ?: 0) + 1,
                    previous = old?.let { snapshotOf(it) },
                    sample = sample,
                    shape = emptyList(),
                    lastGood = null,
                    status = RecipeStatus.OK,
                    brokenReason = "",
                    failures = 0,
                    lastFailure = "",
                    repairTries = 0,
                    lastRepairAt = null,
                )
            val problems = SiteRecipeRules.validate(recipe) + SiteRecipeRules.checkValues(recipe, sample)
            if (problems.isNotEmpty()) return SaveOutcome.Invalid(problems)
            if (old == null && store.all().size >= MAX_RECIPES) return SaveOutcome.Invalid(listOf("$MAX_RECIPES recipes are saved already; delete one first"))
            if (!wasSeen(recipe, sample)) {
                return SaveOutcome.Invalid(
                    listOf("this request with the sample values is not an address site_api_find saw on ${recipe.pageUrl}; run find first and use its values as the sample"),
                )
            }
            when (val fetched = fetchRows(recipe, sample)) {
                is Fetched.Rows -> {
                    if (fetched.rows.isEmpty()) return SaveOutcome.Invalid(listOf("the sample call has no rows, so nothing could be checked; use a sample that has some"))
                    val saved = recipe.copy(shape = shapeOf(fetched.rows, recipe.fields, emptyList()), lastGood = now())
                    dropCache(saved.id)
                    store.put(saved)
                    SaveOutcome.Saved(saved, JsonArray(fetched.rows.take(PREVIEW_ROWS)))
                }
                else -> SaveOutcome.Invalid(listOf("the sample call failed (${fetched.describe()}); nothing was saved"))
            }
        }

    suspend fun call(
        id: String,
        values: Map<String, String>,
    ): CallOutcome =
        turn.withLock {
            val recipe = store.get(id) ?: return CallOutcome.NotFound
            val problems = SiteRecipeRules.checkValues(recipe, values)
            if (problems.isNotEmpty()) return CallOutcome.Invalid(problems)
            val key = cacheKey(recipe, values)
            val last = cache[key]
            if (last != null && recipe.status == RecipeStatus.OK && now() - last.fetchedAt in 0 until recipe.freshSeconds * MS) {
                return CallOutcome.Rows(last.rows, last.fetchedAt, fromCache = true)
            }
            if (store.usedOn(id, today()) >= recipe.dailyCap) return CallOutcome.DailyCap(last)
            if (recipe.status == RecipeStatus.BROKEN) {
                if (!repairDue(recipe)) return CallOutcome.Broken(describe(recipe, recipe.brokenReason), last)
                return repairThenCall(recipe, values, answer = null, last)
            }
            when (val fetched = fetchRows(recipe, values)) {
                is Fetched.Rows -> good(recipe, values, fetched.rows, healed = null)
                is Fetched.Waiting -> CallOutcome.RetryLater("this site was asked a moment ago", fetched.afterMs, last)
                is Fetched.Refused -> {
                    val broken = markBroken(recipe, fetched.reason)
                    CallOutcome.Broken(describe(broken, fetched.reason), last)
                }
                is Fetched.Shape -> {
                    val failed = noteFailure(recipe, fetched.reason)
                    if (repairDue(failed)) repairThenCall(failed, values, fetched.answer, last) else CallOutcome.RetryLater(fetched.reason, RETRY_MS, last)
                }
                is Fetched.Transient -> {
                    val failed = noteFailure(recipe, fetched.reason)
                    // A site that moved away does not say so: its old address is simply dead. The page knows better.
                    if (fetched.limited || failed.failures < 2 || !repairDue(failed)) {
                        CallOutcome.RetryLater(fetched.reason, fetched.afterMs ?: RETRY_MS, last)
                    } else {
                        repairThenCall(failed, values, answer = null, last)
                    }
                }
            }
        }

    /** One repair pass: loads the page, compares what it offers with the good answers so far, switches only on one clear match. */
    suspend fun repair(id: String): RepairOutcome =
        turn.withLock {
            val recipe = store.get(id) ?: return RepairOutcome.NotFound
            repairWith(recipe, recipe.sample, answer = null)
        }

    /** Whether a recipe waits for the background pass. */
    fun hasRepairDue(): Boolean = store.all().any { needsRepair(it) && it.repairTries < GIVE_UP_AFTER && repairDue(it) }

    /** The background pass: tries every waiting recipe once and reports what the user or the agent should know. */
    suspend fun repairWaiting(): List<RepairNews> {
        val news = mutableListOf<RepairNews>()
        for (waiting in store.all().filter { needsRepair(it) && it.repairTries < GIVE_UP_AFTER && repairDue(it) }) {
            val outcome = repair(waiting.id)
            val after = store.get(waiting.id) ?: continue
            when (outcome) {
                is RepairOutcome.Healed -> if (outcome.version != waiting.version) news += RepairNews(after, healed = true)
                is RepairOutcome.Broken -> if (after.repairTries >= GIVE_UP_AFTER) news += RepairNews(after, healed = false)
                else -> Unit
            }
        }
        return news
    }

    fun undo(id: String): UndoOutcome {
        val recipe = store.get(id) ?: return UndoOutcome.NotFound
        val prev = recipe.previous ?: return UndoOutcome.Refused("nothing to undo: the recipe has only one version")
        dropCache(id)
        store.update(id) {
            it.copy(
                request = prev.request,
                params = prev.params,
                sample = prev.sample,
                rowsPath = prev.rowsPath,
                fields = prev.fields,
                shape = prev.shape,
                version = prev.version,
                previous = snapshotOf(recipe),
                status = RecipeStatus.OK,
                brokenReason = "",
                failures = 0,
                lastFailure = "",
                repairTries = 0,
                lastRepairAt = null,
            )
        }
        return UndoOutcome.Done(prev.version)
    }

    // ---- calls ----------------------------------------------------------------------------------------------

    private fun good(
        recipe: SiteRecipe,
        values: Map<String, String>,
        rows: List<JsonObject>,
        healed: String?,
    ): CallOutcome {
        val at = now()
        val answer = SiteRows(JsonArray(rows), at)
        if (cache.size >= MAX_CACHED) cache.minByOrNull { it.value.fetchedAt }?.let { cache.remove(it.key) }
        cache[cacheKey(recipe, values)] = answer
        store.update(recipe.id) {
            it.copy(
                lastGood = at,
                failures = 0,
                lastFailure = "",
                repairTries = 0,
                sample = if (rows.isEmpty()) it.sample else values,
                shape = shapeOf(rows, it.fields, it.shape),
            )
        }
        return CallOutcome.Rows(answer.rows, at, fromCache = false, healed = healed)
    }

    private suspend fun repairThenCall(
        recipe: SiteRecipe,
        values: Map<String, String>,
        answer: Answer?,
        last: SiteRows?,
    ): CallOutcome =
        when (val outcome = repairWith(recipe, values, answer)) {
            is RepairOutcome.Broken -> CallOutcome.Broken(outcome.description, last)
            is RepairOutcome.Retry -> CallOutcome.RetryLater(outcome.reason, outcome.afterMs, last)
            RepairOutcome.NotFound -> CallOutcome.NotFound
            is RepairOutcome.Healed -> {
                val fresh = store.get(recipe.id)
                val fetched = fresh?.let { fetchRows(it, values) }
                when {
                    fresh == null || fetched == null -> CallOutcome.NotFound
                    fetched is Fetched.Rows -> good(fresh, values, fetched.rows, outcome.note)
                    fresh.version == recipe.version ->
                        CallOutcome.RetryLater("the address works on the page, but not with these values: ${fetched.describe()}", RETRY_MS, last)
                    else -> CallOutcome.RetryLater("repaired (${outcome.note}), but the new address did not answer: ${fetched.describe()}", RETRY_MS, last)
                }
            }
        }

    /** Fetches the rows of one call and checks them. */
    private suspend fun fetchRows(
        recipe: SiteRecipe,
        values: Map<String, String>,
    ): Fetched {
        val result = fetcher.fetch(SiteRecipeRules.buildUrl(recipe, values))
        if (result is FetchResult.Answer || result is FetchResult.Unavailable) store.countCall(recipe.id, today())
        return when (result) {
            is FetchResult.Refused -> Fetched.Refused(result.reason)
            is FetchResult.TooSoon -> Fetched.Waiting(result.retryAfterMs)
            is FetchResult.Unavailable -> Fetched.Transient(result.reason)
            is FetchResult.Answer ->
                when (result.status) {
                    in HTTP_OK -> rowsOf(recipe, result)
                    HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> Fetched.Refused("the site does not let this address be read (HTTP ${result.status})")
                    HTTP_TOO_MANY -> Fetched.Transient("the site limits calls (HTTP $HTTP_TOO_MANY)", result.retryAfterMs, limited = true)
                    HTTP_NOT_FOUND, HTTP_GONE, HTTP_BAD_REQUEST -> Fetched.Shape("the address no longer answers (HTTP ${result.status})", null)
                    else -> Fetched.Transient("the site answered HTTP ${result.status}")
                }
        }
    }

    private fun rowsOf(
        recipe: SiteRecipe,
        reply: FetchResult.Answer,
    ): Fetched {
        val root = rootOf(recipe.request.part, reply.body)
        val answer = Answer(reply.body)
        if (root == null) {
            val what = if (recipe.request.part.isEmpty()) "the answer is not JSON" else "the page has no '${recipe.request.part}' without its scripts running"
            return Fetched.Shape(what, answer)
        }
        val steps = SitePath.parseRows(recipe.rowsPath) ?: return Fetched.Shape("the recipe's rows path is not valid", answer)
        val rows = SitePath.rows(root, steps) ?: return Fetched.Shape("the rows are no longer at '${recipe.rowsPath}'", answer)
        val typed =
            rows.map { row ->
                val out = LinkedHashMap<String, JsonPrimitive>()
                for (field in recipe.fields) {
                    val el = SitePath.parse(field.path)?.let { SitePath.read(row, it) } as? JsonPrimitive
                    val value = el?.let { SiteValues.typed(it, field.type) }
                    when {
                        value != null && SiteValues.passes(field.check, value) -> out[field.name] = toJson(value)
                        field.optional && (el == null || el.content.isBlank()) -> Unit
                        value != null -> return Fetched.Shape("field '${field.name}' fails its check", answer)
                        el == null -> return Fetched.Shape("field '${field.name}' is missing in a row", answer)
                        else -> return Fetched.Shape("field '${field.name}' no longer holds a ${field.type.name.lowercase()}", answer)
                    }
                }
                JsonObject(out)
            }
        return Fetched.Rows(typed)
    }

    /** The JSON a recipe reads its rows from: the answer itself, a script inside the page, or a table's rows. */
    private fun rootOf(
        part: String,
        body: String,
    ): JsonElement? =
        when {
            part.isEmpty() -> runCatching { json.parseToJsonElement(body) }.getOrNull()?.takeIf { it !is JsonPrimitive }
            part.startsWith("script:") -> SiteEmbedded.scripts(body).firstOrNull { it.first == part }?.second
            else -> SiteTables.parse(body).getOrNull((part.substringAfter(':').toIntOrNull() ?: 0) - 1)?.let { JsonArray(it.rows) }
        }

    private fun toJson(value: Any): JsonPrimitive =
        when (value) {
            is Double -> if (value % 1.0 == 0.0 && value in WHOLE) JsonPrimitive(value.toLong()) else JsonPrimitive(value)
            else -> JsonPrimitive(value.toString())
        }

    // ---- repair ---------------------------------------------------------------------------------------------

    private fun needsRepair(recipe: SiteRecipe): Boolean = recipe.status == RecipeStatus.BROKEN || recipe.failures >= 2

    /** After 1, 6 and then 24 hours, so a dead site is not asked forever. */
    private fun repairDue(recipe: SiteRecipe): Boolean {
        val last = recipe.lastRepairAt ?: return true
        val wait = BACKOFF_HOURS[(recipe.repairTries - 1).coerceIn(BACKOFF_HOURS.indices)] * HOUR_MS
        return now() - last >= wait
    }

    private suspend fun repairWith(
        before: SiteRecipe,
        sample: Map<String, String>,
        answer: Answer?,
    ): RepairOutcome {
        val recipe = store.update(before.id) { it.copy(lastRepairAt = now(), repairTries = it.repairTries + 1) } ?: return RepairOutcome.NotFound
        val wanted = (listOf(recipe.name) + recipe.fields.map { it.name } + recipe.request.path).joinToString(" ")
        val visit =
            when (val seen = visit(recipe.pageUrl, wanted, recipe.request.host)) {
                is Gathered.Ready -> seen.visit
                is Gathered.Refused -> return broken(recipe, seen.reason)
                is Gathered.Later -> {
                    // The page itself could not be asked: this was no real try.
                    store.update(recipe.id) { it.copy(repairTries = before.repairTries, lastRepairAt = before.lastRepairAt) }
                    return RepairOutcome.Retry(seen.afterMs, seen.reason)
                }
            }
        val found = answer?.let { candidatesOf(SiteRecipeRules.buildUrl(recipe, sample), it.body) }.orEmpty() + visit.candidates
        val decision = SiteMatch.decide(found.map { SiteMatch.matchOne(it, recipe.fields, recipe.shape) }, recipe, sample)
        return when (decision) {
            is HealDecision.Switch -> switchTo(recipe, decision, sample)
            is HealDecision.Ambiguous -> broken(recipe, "${decision.count} addresses on the page look alike and carry the same fields; none was taken")
            HealDecision.NoParameters -> broken(recipe, "the page has the fields, but at an address without the recipe's parameters")
            HealDecision.NoMatch ->
                if (visit.incomplete) {
                    RepairOutcome.Retry(RETRY_MS, "some addresses on the page did not answer")
                } else {
                    broken(recipe, "the page no longer carries the fields the recipe needs")
                }
        }
    }

    private fun switchTo(
        recipe: SiteRecipe,
        decision: HealDecision.Switch,
        sample: Map<String, String>,
    ): RepairOutcome {
        val candidate = decision.full.candidate
        val fields = recipe.fields.map { f -> f.copy(path = decision.full.paths[f.name] ?: f.path) }
        val same = decision.request == recipe.request && candidate.rowsPath == recipe.rowsPath && fields == recipe.fields
        val healthy = recipe.copy(status = RecipeStatus.OK, brokenReason = "", failures = 0, lastFailure = "", repairTries = 0)
        if (same) {
            dropCache(recipe.id)
            store.update(recipe.id) { healthy }
            return RepairOutcome.Healed(recipe.version, "the old address works again")
        }
        val next =
            healthy.copy(
                request = decision.request,
                rowsPath = candidate.rowsPath,
                fields = fields,
                sample = sampleAt(candidate.url, decision.request, recipe.params, sample),
                previous = snapshotOf(recipe),
                version = maxOf(recipe.version, recipe.previous?.version ?: 0) + 1,
            )
        val problems = SiteRecipeRules.validate(next) + listOfNotNull(SiteBoundary.checkRequestUrl(SiteRecipeRules.buildUrl(next, next.sample)))
        if (problems.isNotEmpty()) return broken(recipe, "the new address does not fit the recipe rules: ${problems.first()}")
        dropCache(recipe.id)
        store.update(recipe.id) { next }
        return RepairOutcome.Healed(next.version, "now read from ${next.request.host}${next.request.path}, version ${next.version}")
    }

    /** The values the page itself used at [url], where they fit the parameter; the old sample otherwise. */
    private fun sampleAt(
        url: String,
        request: RecipeRequest,
        params: List<RecipeParam>,
        old: Map<String, String>,
    ): Map<String, String> {
        val uri = URI(url)
        val query = uri.rawQuery.orEmpty().split('&').associate { SiteMatch.decode(it.substringBefore('=')) to SiteMatch.decode(it.substringAfter('=', "")) }
        val key = request.query.entries.associate { (k, v) -> v to k }
        return params.associate { p ->
            val seen = key["{${p.name}}"]?.let { query[it] }?.takeIf { SiteRecipeRules.valueFits(p, it) }
            p.name to (seen ?: old[p.name].orEmpty())
        }
    }

    private fun noteFailure(
        recipe: SiteRecipe,
        reason: String,
    ): SiteRecipe = store.update(recipe.id) { it.copy(failures = it.failures + 1, lastFailure = reason) } ?: recipe

    private fun broken(
        recipe: SiteRecipe,
        reason: String,
    ): RepairOutcome.Broken = RepairOutcome.Broken(describe(markBroken(recipe, reason), reason))

    /** The cached answers stay: old rows with their time are better than none. */
    private fun markBroken(
        recipe: SiteRecipe,
        reason: String,
    ): SiteRecipe = store.update(recipe.id) { it.copy(status = RecipeStatus.BROKEN, brokenReason = reason, lastFailure = reason) } ?: recipe

    private fun describe(
        recipe: SiteRecipe,
        reason: String,
    ): String {
        val wanted =
            recipe.fields.joinToString(", ") { f ->
                val range = recipe.shape.firstOrNull { it.name == f.name }?.takeIf { it.min != null && it.max != null }?.let { ", seen ${it.min} to ${it.max}" }.orEmpty()
                "${f.name} (${f.type.name.lowercase()}$range)"
            }
        return "Recipe '${recipe.id}' (${recipe.name}) is BROKEN: $reason. Page: ${recipe.pageUrl}. Wanted fields: $wanted. " +
            "Next step: site_api_find on this page or on another public page with the same data, then site_api_save with the same id; " +
            "the old version stays for undo."
    }

    // ---- reading a page -------------------------------------------------------------------------------------

    private class Visit(val at: Long, val candidates: List<SiteCandidate>, val notes: List<String>, val incomplete: Boolean)

    private sealed interface Gathered {
        data class Ready(val visit: Visit) : Gathered

        data class Refused(val reason: String) : Gathered

        data class Later(val afterMs: Long, val reason: String) : Gathered
    }

    /** Loads the page once and reads what it offers; a visit younger than [VISIT_FRESH_MS] is used again. */
    private suspend fun visit(
        pageUrl: String,
        wanted: String,
        oldHost: String = "",
    ): Gathered {
        SiteBoundary.checkPageUrl(pageUrl)?.let { return Gathered.Refused(it) }
        visits[pageUrl]?.takeIf { now() - it.at < VISIT_FRESH_MS && !it.incomplete }?.let { return Gathered.Ready(it) }
        denied(pageUrl)?.let { return it }
        val evidence =
            when (val outcome = probe.load(pageUrl)) {
                is ProbeOutcome.Refused -> return Gathered.Refused(outcome.reason)
                is ProbeOutcome.Failed -> return Gathered.Later(RETRY_MS, outcome.reason)
                is ProbeOutcome.Loaded -> outcome.evidence
            }
        SiteBoundary.checkPageUrl(evidence.finalUrl)?.let { return Gathered.Refused(it) }
        denied(evidence.finalUrl)?.let { return it }
        if (evidence.status == HTTP_TOO_MANY || (evidence.status ?: 0) >= HTTP_SERVER_MIN) {
            return Gathered.Later(RETRY_MS, "the page is not available just now (HTTP ${evidence.status})")
        }
        SiteBoundary.wallReason(evidence.status, evidence.html, evidence.title)?.let { return Gathered.Refused(it) }
        val visit = readAll(evidence, wanted, oldHost)
        if (visits.size >= MAX_VISITS) visits.minByOrNull { it.value.at }?.let { visits.remove(it.key) }
        visits[pageUrl] = visit
        return Gathered.Ready(visit)
    }

    private suspend fun denied(url: String): Gathered? =
        when (val no = fetcher.gate(url)) {
            null -> null
            is FetchResult.Refused -> Gathered.Refused(no.reason)
            is FetchResult.Unavailable -> Gathered.Later(RETRY_MS, no.reason)
            else -> Gathered.Later(RETRY_MS, "the page cannot be asked just now")
        }

    /** The page's addresses first, then the page's own HTML as a plain call sees it, because that is what a recipe will get. */
    private suspend fun readAll(
        evidence: PageEvidence,
        wanted: String,
        oldHost: String,
    ): Visit {
        val notes = mutableListOf<String>()
        val candidates = mutableListOf<SiteCandidate>()
        var incomplete = false
        val addresses = SiteAddresses.pick(evidence.resourceUrls, evidence.finalUrl, wanted, oldHost)
        for (url in addresses + evidence.finalUrl) {
            val host = hostOf(url)
            when (val result = fetcher.fetch(url, visit = true)) {
                is FetchResult.Answer -> {
                    if (result.status in HTTP_OK) candidates += candidatesOf(url, result.body) else notes += "$host answered HTTP ${result.status}; not used"
                }
                is FetchResult.Refused -> notes += "$host not asked: ${result.reason}"
                is FetchResult.TooSoon -> {
                    notes += "$host not asked yet: it wants pauses"
                    incomplete = true
                }
                is FetchResult.Unavailable -> {
                    notes += "$host did not answer: ${result.reason}"
                    incomplete = true
                }
            }
        }
        return Visit(now(), candidates, notes, incomplete)
    }

    private fun candidatesOf(
        url: String,
        body: String,
    ): List<SiteCandidate> =
        SiteCandidates.fromNetworkJson(url, body).ifEmpty {
            if (body.contains('<')) SiteEmbedded.candidates(url, body) + SiteTables.candidates(url, body) else emptyList()
        }

    /** Whether find has read this exact address and part on the recipe's page. */
    private fun wasSeen(
        recipe: SiteRecipe,
        sample: Map<String, String>,
    ): Boolean {
        val url = SiteRecipeRules.buildUrl(recipe, sample)
        return visits[recipe.pageUrl]?.candidates.orEmpty().any { it.part == recipe.request.part && SiteMatch.sameAddress(it.url, url) }
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    private fun snapshotOf(recipe: SiteRecipe) =
        RecipeSnapshot(
            version = recipe.version,
            request = recipe.request,
            params = recipe.params,
            sample = recipe.sample,
            rowsPath = recipe.rowsPath,
            fields = recipe.fields,
            shape = recipe.shape,
            savedAt = now(),
        )

    /** The shape of typed [rows], widened by what was seen before. */
    private fun shapeOf(
        rows: List<JsonObject>,
        fields: List<RecipeField>,
        before: List<ShapeField>,
    ): List<ShapeField> =
        fields.map { field ->
            val old = before.firstOrNull { it.name == field.name }
            val numbers = if (field.type == FieldType.NUMBER) rows.mapNotNull { (it[field.name] as? JsonPrimitive)?.content?.toDoubleOrNull() } else emptyList()
            ShapeField(field.name, field.type, (numbers + listOfNotNull(old?.min)).minOrNull(), (numbers + listOfNotNull(old?.max)).maxOrNull())
        }

    // Key by the actual public source and permitted projection. Structured arguments cannot collide via & or =.
    private fun cacheKey(
        recipe: SiteRecipe,
        values: Map<String, String>,
    ) = CacheKey(
        recipe.copy(
            lastGood = null, sample = emptyMap(), shape = emptyList(), failures = 0,
            lastFailure = "", repairTries = 0, lastRepairAt = null, brokenReason = "", status = RecipeStatus.OK,
        ),
        values.toMap(),
    )

    private fun dropCache(id: String) {
        cache.keys.removeAll { it.source.id == id }
    }

    private fun today(): Long = Instant.ofEpochMilli(now()).atZone(zone).toLocalDate().toEpochDay()

    private fun hostOf(url: String): String = runCatching { URI(url).host.orEmpty() }.getOrDefault("")

    private class Answer(val body: String)

    private sealed interface Fetched {
        data class Rows(val rows: List<JsonObject>) : Fetched

        data class Shape(val reason: String, val answer: Answer?) : Fetched

        data class Transient(val reason: String, val afterMs: Long? = null, val limited: Boolean = false) : Fetched

        data class Refused(val reason: String) : Fetched

        data class Waiting(val afterMs: Long) : Fetched

        fun describe(): String =
            when (this) {
                is Rows -> "${rows.size} rows"
                is Shape -> reason
                is Transient -> reason
                is Refused -> reason
                is Waiting -> "wait ${afterMs / MS + 1} s"
            }
    }

    companion object {
        /** After this many tries without success the background pass stops and says so. */
        const val GIVE_UP_AFTER = 3
        private const val MS = 1000L
        private const val HOUR_MS = 3_600_000L
        private val BACKOFF_HOURS = listOf(1, 6, 24)
        private const val RETRY_MS = 10 * 60 * MS
        private const val VISIT_FRESH_MS = 5 * 60 * MS
        private const val MAX_VISITS = 8
        private const val MAX_CACHED = 64
        private const val MAX_RECIPES = 100
        private const val PREVIEW_ROWS = 2
        private val WHOLE = -9.0e15..9.0e15
        private val HTTP_OK = 200..299
        private const val HTTP_BAD_REQUEST = 400
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_GONE = 410
        private const val HTTP_TOO_MANY = 429
        private const val HTTP_SERVER_MIN = 500
        private val json = Json { ignoreUnknownKeys = true }
    }
}
