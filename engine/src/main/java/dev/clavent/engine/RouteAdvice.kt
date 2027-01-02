package dev.clavent.engine

/** Local routing advice. Never opens another account or overrides a pinned route. */
data class ModelChoice(val route: DshRoute, val reason: String, val estimate: CostRange?)

data class CostRange(val low: Double, val high: Double) {
    fun usd() = java.lang.String.format(java.util.Locale.US, "USD %.4f–%.4f", low, high)
}

object RouteAdvice {
    fun estimate(
        primary: Double?,
        helpers: List<Double?>,
        retries: Int,
    ): CostRange? {
        val rates = listOf(primary) + helpers
        if (rates.any { it == null || !it.isFinite() || it < 0 }) return null
        val base = rates.filterNotNull().sum()
        return CostRange(base, base * (1 + retries.coerceIn(0, 3)))
    }

    fun choose(
        message: String,
        primary: DshRoute,
        light: DshRoute?,
        fixed: Boolean,
        privateData: Boolean,
        price: (DshRoute) -> Double?,
        available: (DshRoute) -> Boolean,
        successful: (DshRoute) -> Boolean?,
        levels: (DshRoute) -> List<String>,
    ): ModelChoice {
        val difficult = message.length > 650 || Regex("compare|analy[sz]e|investigate|karşılaştır|analiz|araştır|adım adım", RegexOption.IGNORE_CASE).containsMatchIn(message)
        val simple = !difficult && message.length < 160 && Regex("^(translate|summarize|çevir|özetle|rewrite)\\b", RegexOption.IGNORE_CASE).containsMatchIn(message.trim())
        val alternative =
            light?.takeIf {
                simple && !fixed && primary.effort.isNullOrBlank() && !privateData && it.provider == primary.provider &&
                    it.model != primary.model && available(it) && successful(it) != false &&
                    (price(it) ?: Double.POSITIVE_INFINITY) < (price(primary) ?: 0.0)
            }
        val selected = alternative ?: primary
        val supported = levels(selected)
        val effort =
            when {
                selected.effort != null -> selected.effort.takeIf { "unknown" in supported || it in supported }
                fixed -> null
                difficult -> "high".takeIf { it in supported }
                simple -> "low".takeIf { it in supported }
                else -> null
            }
        val reason =
            when {
                fixed -> "fixed"
                privateData -> "private"
                alternative != null -> "economy"
                difficult -> "complex"
                else -> "default"
            }
        return ModelChoice(selected.copy(effort = effort), reason, estimate(price(selected), emptyList(), if (difficult) 1 else 0))
    }
}
