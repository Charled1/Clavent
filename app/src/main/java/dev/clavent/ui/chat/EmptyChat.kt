package dev.clavent.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.futures.countOpenReal
import dev.clavent.ui.home.HomeScreen
import dev.clavent.ui.home.rememberHome
import dev.clavent.ui.rememberResumeCount
import dev.clavent.ui.theme.Cp
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import dev.clavent.ui.theme.Space

internal data class HomeState(
    val userName: String,
    val typing: Boolean,
    val draft: String,
    val mapView: Boolean,
    val onToggleMap: () -> Unit,
)

@Composable
internal fun EmptyChat(
    app: ClaventApp,
    state: HomeState,
    onFill: (String) -> Unit,
    actions: HomeActions,
) {
    val mapView = state.mapView
    Column(Modifier.fillMaxSize()) {
        if (mapView) {
            TextButton(onClick = state.onToggleMap, Modifier.align(Alignment.End).padding(horizontal = Space.md)) {
                Text(stringResource(R.string.atlas_show_grid), color = Cp.colors.accentText)
            }
            AtlasView(app, state.draft, onFill)
        } else {
            Home(app, state, actions)
        }
    }
}

internal data class HomeActions(
    val onOpenAutomation: () -> Unit,
    val onNavigate: (dev.clavent.ui.nav.Destination) -> Unit,
)

@Composable
private fun GridIdeas(app: ClaventApp) {
    val resumed = rememberResumeCount()
    val context = androidx.compose.ui.platform.LocalContext.current
    val locale = context.resources.configuration.locales[0]
    run {
        val seeds =
            listOf(R.string.starter_1, R.string.starter_3, R.string.starter_4)
                .map { Idea(stringResource(it), null) }
        val financeExempt by app.settings.financeExempt.collectAsState()
        val ideas by androidx.compose.runtime.produceState(
            emptyList<List<Idea>>(),
            resumed,
            locale,
            financeExempt,
        ) {
            value =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val lang = if (locale.language == "tr") "tr" else "en"
                    val entries =
                        runCatching {
                            context.assets.open("home_ideas/$lang.json")
                                .bufferedReader().use { it.readText() }
                        }.map(HomeIdeas::parse).getOrDefault(emptyList())
                    val installed =
                        dev.clavent.tools.apps.InstalledApps(context)
                            .launchable()
                            .map { it.packageName }
                            .toSet()
                    HomeIdeas.arrange(
                        entries,
                        installed,
                        isBlocked = { it !in financeExempt && dev.clavent.policy.Hardline.isFinancialApp(it, it) },
                        systemSeeds = seeds,
                        random = kotlin.random.Random(System.nanoTime()),
                        rows = 2,
                    )
                }
        }
        IdeaChips(ideas, onPick = { app.chat.send(it) }, modifier = Modifier.bleed(Space.page))
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.Home(
    app: ClaventApp,
    state: HomeState,
    actions: HomeActions,
) {
    val resumed = rememberResumeCount()
    // The Haiku layer only runs while this screen is on screen: composed and the activity resumed (Home or another
    // app pauses it without leaving composition).
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ -> app.suggestions.emptyChatVisible = seenByUser(lifecycle.currentState) }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            app.suggestions.emptyChatVisible = false
        }
    }
    LaunchedEffect(resumed) { app.suggestions.refresh() }
    val home = rememberHome(app)
    Column(
        Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = Space.lg),
    ) {
        AnimatedVisibility(!state.typing, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            if (home != null) HomeScreen(app, home, state.userName, actions.onNavigate, actions.onOpenAutomation, state.onToggleMap) { GridIdeas(app) }
        }
    }
}

/** The user can see a screen only while its activity is resumed. */
internal fun seenByUser(state: Lifecycle.State): Boolean = state.isAtLeast(Lifecycle.State.RESUMED)

/** What the day sentence says; each null/zero part is left out. */
data class DayFacts(
    val budgetLeft: String? = null,
    val openPositions: Int = 0,
    val tasks: Int = 0,
    val pressure: String? = null,
    /** The main balance (or the mask while amounts are hidden); null while nothing is known. */
    val mainMoney: String? = null,
) {
    companion object {
        /** Blocking reads (budget file, Futures store): call off the main thread. A part that fails to read is left out. */
        fun read(app: ClaventApp): DayFacts =
            DayFacts(
                budgetLeft = budgetLeft(app),
                mainMoney = mainMoney(app),
                // REAL only, like futures_account: virtual/waiting positions are not "open" money.
                openPositions =
                    runCatching {
                        val context = kotlinx.coroutines.runBlocking { app.futures.client.contextId() }
                        app.futures.store.positions().filter { it.contextId == context }.countOpenReal()
                    }.getOrDefault(0),
                tasks = runCatching { app.tasks.tasks.value.count { it.enabled } }.getOrDefault(0),
                pressure = pressure(app),
            )

        internal fun budgetLeft(app: ClaventApp): String? =
            runCatching { if (app.mainMoneyPrefs.hideAmounts.value) null else dev.clavent.budget.budgetWidgetSuffix(app.budgetToday.get()) }.getOrNull()

        internal fun mainMoney(app: ClaventApp): String? =
            runCatching {
                dev.clavent.budget.ui.MainMoneyLabels.strip(
                    app.mainMoneyToday.get(),
                    app.mainMoneyPrefs.hideAmounts.value,
                )
            }.getOrNull()

        internal fun pressure(app: ClaventApp): String? =
            runCatching {
                kotlinx.coroutines.runBlocking {
                    dev.clavent.health.HealthToday.homePressure(
                        app.health,
                        app.healthPrefs,
                        System.currentTimeMillis(),
                        java.time.ZoneId.systemDefault(),
                    )
                }
            }.getOrNull()
    }
}
