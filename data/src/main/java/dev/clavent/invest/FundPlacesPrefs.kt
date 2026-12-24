package dev.clavent.invest

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** [FundPlaces] in preferences: a handful of yes/no answers, not a table. */
class FundPlacesPrefs(
    context: Context,
) : FundPlaces {
    private val prefs = context.getSharedPreferences("invest_places", Context.MODE_PRIVATE)
    private val flow = MutableStateFlow(read())
    override val state: StateFlow<Map<String, Boolean>> = flow

    private fun read() = prefs.all.mapNotNull { (k, v) -> (v as? Boolean)?.let { k to it } }.toMap()

    override fun put(
        symbol: String,
        invested: Boolean?,
    ) {
        prefs.edit().apply { if (invested == null) remove(symbol) else putBoolean(symbol, invested) }.apply()
        flow.value = read()
    }
}
