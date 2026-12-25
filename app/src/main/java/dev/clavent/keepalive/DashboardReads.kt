package dev.clavent.keepalive

import kotlinx.coroutines.CancellationException

/** A disabled notification line must not wake its database or read credentials. */
internal suspend fun readDashboard(
    prefs: DashPrefs,
    match: String?,
    pressure: () -> String?,
    spend: () -> String?,
    money: () -> String?,
    futures: suspend () -> String?,
): DashFacts =
    DashFacts(
        match = match.takeIf { prefs.match },
        pressure = if (prefs.health) pressure() else null,
        spendLeft = if (prefs.spend) spend() else null,
        mainMoney = if (prefs.money) money() else null,
        futures =
            if (prefs.futures) {
                try {
                    futures()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            },
    )
