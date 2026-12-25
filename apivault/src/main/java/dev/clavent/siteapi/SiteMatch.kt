package dev.clavent.siteapi

import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.net.URLDecoder

/** A typed value taken from a row, or null when it does not fit its type. */
object SiteValues {
    /** The value of [el] as [type] wants it: text, a number, or an ISO date string. Null when it does not fit. */
    fun typed(
        el: JsonPrimitive,
        type: FieldType,
    ): Any? =
        when (type) {
            FieldType.TEXT -> el.content.takeIf { it.isNotBlank() }
            FieldType.NUMBER -> SitePath.number(el)
            FieldType.DATE -> SitePath.moment(el.content)
        }

    /** Whether a typed value passes a field's one check (ADR-0102 §2). */
    fun passes(
        check: FieldCheck,
        value: Any,
    ): Boolean =
        when (check.kind) {
            CheckKind.NON_BLANK -> value is String && value.isNotBlank()
            CheckKind.RANGE -> value is Double && check.min != null && check.max != null && value in check.min..check.max
            CheckKind.DATE_ISO -> value is String && SitePath.moment(value) != null
            CheckKind.PATTERN -> value is String && check.pattern != null && Regex(check.pattern).matches(value)
        }
}

/** A candidate's verdict against the old shape: every field found exactly once, or the reason it was not. */
sealed interface MatchOutcome {
    data class Full(
        val candidate: SiteCandidate,
        /** Field name to the path it now sits at inside a row. */
        val paths: Map<String, String>,
    ) : MatchOutcome

    data class Partial(val reason: String) : MatchOutcome
}

/** What a repair does with the matches: switch only when one is clearly the old data, never guess between several. */
sealed interface HealDecision {
    data class Switch(val full: MatchOutcome.Full, val request: RecipeRequest) : HealDecision

    data class Ambiguous(val count: Int) : HealDecision

    /** The fields are there, but no address uses the recipe's parameters. */
    data object NoParameters : HealDecision

    data object NoMatch : HealDecision
}

/** ADR-0102 §5: how a changed answer is matched to the old shape. Pure; no network. */
object SiteMatch {
    /** A number may move this far beyond what was seen so far (times, or divided by, this factor) before it stops matching. */
    const val RANGE_FACTOR = 5.0

    /** Below this, numbers are counts and small prices: the lower end is open down to zero. */
    private const val SMALL = 10.0

    fun matchOne(
        candidate: SiteCandidate,
        fields: List<RecipeField>,
        shape: List<ShapeField>,
    ): MatchOutcome {
        if (candidate.rows.isEmpty()) return MatchOutcome.Partial("no rows")
        val paths = LinkedHashMap<String, String>()
        val claimed = mutableSetOf<String>()
        for (field in fields) {
            val window = shape.firstOrNull { it.name == field.name }?.let { windowOf(it) }
            val leaves = candidate.leaves.filter { it.type == field.type && it.path !in claimed && passes(candidate, it.path, field, window) }
            val oldPath = field.path
            val chosen =
                when {
                    oldPath !in claimed && passes(candidate, oldPath, field, window) -> oldPath
                    else -> singleByName(field.name, leaves.map { it.path }) ?: leaves.singleOrNull()?.path?.takeUnless { field.optional }
                }
            if (chosen == null && !field.optional) return MatchOutcome.Partial("field '${field.name}' has no single matching value")
            // An optional field nobody has a value for today keeps its old path.
            paths[field.name] = chosen ?: oldPath
            chosen?.let { claimed += it }
        }
        return MatchOutcome.Full(candidate, paths)
    }

    /** The one path whose name tokens overlap the field's name tokens; null when none or several do. */
    private fun singleByName(
        fieldName: String,
        paths: List<String>,
    ): String? {
        val wanted = tokensOf(fieldName)
        val hits = paths.filter { p -> tokensOf(p.replace('.', ' ')).any { it in wanted } }
        return hits.singleOrNull()
    }

    private fun tokensOf(text: String): Set<String> =
        text.split(Regex("[^\\p{L}\\p{N}]+"))
            .flatMap { it.split(Regex("(?<=[a-z0-9])(?=[A-Z])")) }
            .map { SiteRanking.fold(it) }
            .filter { it.length >= 2 }
            .toSet()

    private fun windowOf(s: ShapeField): Pair<Double, Double>? {
        val min = s.min ?: return null
        val max = s.max ?: return null
        // A daily change is negative today and positive tomorrow: both sides stay open.
        val reach = maxOf(maxOf(-min, max) * RANGE_FACTOR, SMALL)
        val low =
            if (min < 0) {
                -reach
            } else if (min < SMALL) {
                0.0
            } else {
                min / RANGE_FACTOR
            }
        return low to reach
    }

    /** Every row must carry a value at the path that fits the type, the check and the window; optional fields need it in some rows only. */
    private fun passes(
        candidate: SiteCandidate,
        path: String,
        field: RecipeField,
        window: Pair<Double, Double>?,
    ): Boolean {
        val steps = SitePath.parse(path)?.takeIf { it.isNotEmpty() } ?: return false
        var present = 0
        for (row in candidate.rows) {
            val el = SitePath.read(row, steps)
            if (el == null && field.optional) continue
            val value = (el as? JsonPrimitive)?.let { SiteValues.typed(it, field.type) }
            if (value == null) {
                if (field.optional && (el as? JsonPrimitive)?.content?.isBlank() == true) continue
                return false
            }
            if (!SiteValues.passes(field.check, value)) return false
            if (window != null && value is Double && value !in window.first..window.second) return false
            present++
        }
        return present > 0
    }

    /**
     * The decision over every candidate of one repair. Several matches are narrowed down by what they share with the
     * old recipe (its request, its part of the page, its rows path, its path, its host). If two are still alike, nothing
     * is switched.
     */
    fun decide(
        outcomes: List<MatchOutcome>,
        recipe: SiteRecipe,
        sample: Map<String, String>,
    ): HealDecision {
        val full = outcomes.filterIsInstance<MatchOutcome.Full>()
        if (full.isEmpty()) return HealDecision.NoMatch
        val usable =
            full.mapNotNull { f ->
                templateOf(f.candidate.url, sample, recipe.params, recipe.request)?.let { HealDecision.Switch(f, it.copy(part = f.candidate.part)) }
            }.distinctBy { Triple(it.request, it.full.candidate.rowsPath, it.full.paths) }
        if (usable.isEmpty()) return HealDecision.NoParameters
        val likeOld =
            listOf<(HealDecision.Switch) -> Boolean>(
                { it.request == recipe.request },
                { it.request.part == recipe.request.part },
                { it.full.candidate.rowsPath == recipe.rowsPath },
                { it.request.path == recipe.request.path },
                { it.request.host == recipe.request.host },
            )
        val left = likeOld.fold(usable) { kept, like -> if (kept.size == 1) kept else kept.filter(like).ifEmpty { kept } }
        return left.singleOrNull() ?: HealDecision.Ambiguous(left.size)
    }

    /**
     * The request of a candidate address with its parameters as placeholders again. A parameter is looked for where the
     * old request had it, then by the [sample] value of the last good call, then (dates only) by its form, because the
     * page shows today's date and not the one that was saved. Null when a parameter has no single place.
     */
    fun templateOf(
        url: String,
        sample: Map<String, String>,
        params: List<RecipeParam>,
        old: RecipeRequest? = null,
    ): RecipeRequest? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val segments = (uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/").split('/').toMutableList()
        val query = LinkedHashMap<String, String>()
        for (pair in uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }) {
            if (query.put(decode(pair.substringBefore('=')), pair.substringAfter('=', "")) != null) return null
        }
        val oldSegments = old?.path?.split('/').orEmpty()
        for (param in params) {
            val hole = "{${param.name}}"
            val key = old?.query?.entries?.firstOrNull { it.value == hole }?.key
            val index = oldSegments.indexOfFirst { it.contains(hole) }
            if (key != null && key in query) {
                query[key] = hole
                continue
            }
            val value = sample[param.name]
            val samePlace = index >= 0 && oldSegments.size == segments.size && segments[index] != oldSegments[index]
            if (samePlace && fill(segments[index], value, param, hole)?.also { segments[index] = it } != null) continue
            val inPath = segments.indices.filter { fill(segments[it], value, param, hole) != null }
            val inQuery = query.keys.filter { fill(query.getValue(it), value, param, hole) != null }
            if (inPath.size + inQuery.size != 1) return null
            inPath.forEach { segments[it] = checkNotNull(fill(segments[it], value, param, hole)) }
            inQuery.forEach { query[it] = hole }
        }
        return RecipeRequest(host = host, path = segments.joinToString("/"), query = query)
    }

    /** [text] with the parameter's value replaced by its [hole]; a file ending such as `tr1.json` stays. Null when it is not there. */
    private fun fill(
        text: String,
        value: String?,
        param: RecipeParam,
        hole: String,
    ): String? {
        val decoded = decode(text)
        val stem = decoded.substringBeforeLast('.')
        val ending = decoded.removePrefix(stem)

        fun fits(part: String) = part.isNotEmpty() && (part == value || param.type == ParamType.DATE && SiteRecipeRules.valueFits(param, part))
        return if (fits(decoded)) {
            hole
        } else if (ending.isNotEmpty() && fits(stem)) {
            hole + ending
        } else {
            null
        }
    }

    internal fun decode(text: String): String = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)

    /** Whether two addresses ask for the same thing: host, decoded path and decoded query, in any order. */
    fun sameAddress(
        a: String,
        b: String,
    ): Boolean = plain(a).let { it != null && it == plain(b) }

    private fun plain(url: String): Triple<String, String, List<String>>? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        val query = uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.map { decode(it) }.sorted()
        return Triple(uri.host.orEmpty().lowercase(), decode(path), query)
    }
}
