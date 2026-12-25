package dev.clavent.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.MlKitNanoTextModel
import dev.clavent.engine.DshRoute
import dev.clavent.engine.MAX_BACKUP_ROUTES
import dev.clavent.engine.ProviderSpec
import dev.clavent.engine.routeKey
import dev.clavent.ui.settings.StitchSwitchRow

/**
 * ADR-0071: the last fallback after the chain — Gemini Nano on this phone answers plain chat
 * text when there is no network at all. Shown only when Nano is ready on this device.
 */
@Composable
internal fun OfflineNanoSwitchRow(app: ClaventApp) {
    val nanoFallbackOn by app.settings.offlineNanoFallback.collectAsState()
    var nanoReady by remember { mutableStateOf(false) }
    val nanoModel = remember { MlKitNanoTextModel() }
    LaunchedEffect(nanoModel) { nanoReady = nanoModel.isAvailable() }
    if (nanoReady) {
        StitchSwitchRow(
            title = stringResource(R.string.nano_offline_setting),
            desc = stringResource(R.string.nano_offline_setting_desc),
            checked = nanoFallbackOn,
        ) { app.settings.setOfflineNanoFallback(it) }
    }
}

/** A route's second line: the account word for the account route, else its provider's display name. */
internal fun backupSubtitleOf(
    definitions: List<ProviderSpec>,
    accountLabel: String,
): (DshRoute) -> String =
    { route ->
        if (route.provider == DshRoute.DEFAULT.provider) {
            accountLabel
        } else {
            definitions.firstOrNull { it.id == route.provider }?.displayName ?: route.provider
        }
    }

/** Whether [id] may answer as a backup: the account route, a keyless provider, or one with its key saved. */
internal fun backupProviderAvailable(
    app: ClaventApp,
    definitions: List<ProviderSpec>,
    id: String,
): Boolean =
    id == DshRoute.DEFAULT.provider ||
        definitions.firstOrNull { it.id == id }?.let { spec ->
            !spec.requiresKey || app.dshProviders.hasKey(spec.id)
        } == true

/**
 * The chat's recorded failovers as the chain words them now: route keys become the
 * main/backup-position labels of today's chain, times and days formatted in the UI locale. Read
 * once per composition of this section; a switch made while it is open shows on the next visit.
 */
@Composable
internal fun recentFailoversUi(
    app: ClaventApp,
    primary: DshRoute,
    shown: List<DshRoute>,
): List<FailoverEventUi> {
    val locale = LocalConfiguration.current.locales[0]
    val todayLabel = stringResource(R.string.dsh_backup_failover_today)
    val primaryLabel = stringResource(R.string.role_primary_title)
    val backupLabels = List(MAX_BACKUP_ROUTES) { stringResource(R.string.dsh_backup_position, it + 1) }
    val backupKeys = shown.map(::routeKey)
    val primaryKey = routeKey(primary)
    return remember(app.chat.failoverHistory) {
        val now = System.currentTimeMillis()
        app.chat.failoverHistory.recent(MAX_FAILOVERS_SHOWN).map { event ->
            FailoverEventUi(
                timeLabel = failoverTimeLabel(event.at, locale),
                dayLabel = failoverDayLabel(event.at, now, locale, todayLabel),
                fromLabel =
                    failoverRouteLabel(event.fromLabel, primaryKey, backupKeys, primaryLabel) { n ->
                        backupLabels.getOrNull(n - 1) ?: event.fromLabel
                    },
                toLabel =
                    failoverRouteLabel(event.toLabel, primaryKey, backupKeys, primaryLabel) { n ->
                        backupLabels.getOrNull(n - 1) ?: event.toLabel
                    },
                reason = event.reason,
            )
        }
    }
}

private const val MAX_FAILOVERS_SHOWN = 3

/** This list with the entry at [from] moved to [to] (both in range; the row buttons guarantee it). */
internal fun List<DshRoute>.moved(
    from: Int,
    to: Int,
): List<DshRoute> =
    toMutableList().apply {
        val tmp = this[from]
        this[from] = this[to]
        this[to] = tmp
    }
