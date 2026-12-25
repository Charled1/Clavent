package dev.clavent.ui.futures

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import dev.clavent.ClaventApp
import dev.clavent.futures.StrategyStepKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The agent's strategies as they are stored now, read again when the store changes; null until the first read. */
@Composable
internal fun rememberStrategyBoard(app: ClaventApp): StrategyBoard? {
    val changes by app.futures.store.changes.collectAsState()
    var board by remember { mutableStateOf<StrategyBoard?>(null) }
    WhileStartedEffect(changes) {
        // One look at the market saves several strategies; they are read once.
        if (board != null) delay(SETTLE_MS)
        board = withContext(Dispatchers.IO) { StrategyBoard.of(app.futures.store, app.futures.clock()) }
    }
    return board
}

/** The strategies page and, with [opened] set, one strategy's own page over it. */
@Composable
internal fun StrategiesPanel(
    app: ClaventApp,
    board: StrategyBoard,
    opened: String?,
    onOpen: (String?) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val workshop by app.futuresDesk.strategyWorkshop.state.collectAsState()
    val bench by app.futuresDesk.strategyLab.bench.collectAsState()
    val scanning by app.futuresSettings.scanEnabled.collectAsState()
    val pages = rememberSaveableStateHolder()
    val line = board.line(opened)
    BackHandler { if (line != null) onOpen(null) else onBack() }
    if (line == null) {
        pages.SaveableStateProvider("list") {
            StrategiesPage(
                board,
                workshop,
                bench,
                scanning,
                StrategyActions(
                    onBack = onBack,
                    onOpen = onOpen,
                    onSearch = app.futuresDesk::searchStrategy,
                    onScan = { app.futuresSettings.setScanEnabled(true) },
                ),
            )
        }
    } else {
        pages.SaveableStateProvider(line.strategy.id) {
            StrategyDetailPage(
                line,
                onBack = { onOpen(null) },
                onRetire = {
                    scope.launch(Dispatchers.IO) { app.futuresDesk.strategyLab.retire(line.strategy.id, StrategyStepKind.RETIRED_BY_USER, null) }
                },
            )
        }
    }
}

private const val SETTLE_MS = 400L
