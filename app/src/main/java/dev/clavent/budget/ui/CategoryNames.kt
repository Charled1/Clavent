package dev.clavent.budget.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.db.BudgetDatabase
import dev.clavent.budget.db.CategoryRow

/**
 * G: the seeded categories are Turkish data (ADR-0034), so an English screen showed Turkish names. A category still
 * wearing its seed name and seed icon is shown in the UI language; a renamed or added one is shown as written.
 */
object CategoryNames {
    /** The seed icon key when [name] is an untouched seeded category, else null. */
    fun seedKey(
        name: String,
        categories: List<CategoryRow>,
    ): String? {
        val key = SuggestionRules.fold(name.trim())
        val row = categories.firstOrNull { SuggestionRules.fold(it.name.trim()) == key } ?: return null
        val seed = BudgetDatabase.SEED.firstOrNull { it.icon == row.icon } ?: return null
        return row.icon.takeIf { SuggestionRules.fold(seed.name) == key }
    }

    fun res(key: String): Int? =
        when (key) {
            "home" -> R.string.category_home
            "food" -> R.string.category_food
            "grocery" -> R.string.category_grocery
            "transport" -> R.string.category_transport
            "shopping" -> R.string.category_shopping
            "pharmacy" -> R.string.category_pharmacy
            "phone" -> R.string.category_phone
            "bank" -> R.string.category_bank
            "fun" -> R.string.category_fun
            "health" -> R.string.category_health
            "invest" -> R.string.category_invest
            "saving" -> R.string.category_saving
            "income" -> R.string.category_income
            "other" -> R.string.category_other
            else -> null
        }
}

/** A category name as the screen shows it (data stays as stored). */
@Composable
fun categoryLabel(
    name: String,
    categories: List<CategoryRow>,
): String =
    if (name == "Hesaplar arası") {
        stringResource(R.string.budget_internal_transfer)
    } else {
        CategoryNames.seedKey(name, categories)?.let(CategoryNames::res)?.let { stringResource(it) } ?: name
    }
