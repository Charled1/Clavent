package dev.clavent.ui.chat

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.budgetWidgetSuffix
import dev.clavent.budget.ui.MainMoneyLabels
import dev.clavent.futures.countOpenReal
import dev.clavent.health.HealthToday
import dev.clavent.policy.Hardline
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.ui.home.HomeScreen
import dev.clavent.ui.home.openArea
import dev.clavent.ui.home.rememberHome
import dev.clavent.ui.home.universeAreas
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.rememberResumeCount
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.time.ZoneId

internal data class HomeState(
    val userName: String,
    val typing: Boolean,
    val draft: String,
    /** The day page stands in front of the universe. */
    val day: Boolean,
    val onDay: (Boolean) -> Unit,
)

@Composable
internal fun EmptyChat(
    app: ClaventApp,
    state: HomeState,
    onFill: (String) -> Unit,
    actions: HomeActions,
) {
    val context = LocalContext.current
    var touches by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.day, state.typing, touches, lifecycle) {
        // The day page steps back when nobody touches it or writes; a screen reader is never moved away from what it reads.
        if (!state.day || state.typing || readsAloud(context)) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(DAY_REST_MS)
            state.onDay(false)
        }
    }
    AnimatedContent(
        state.day,
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent(PointerEventPass.Initial)
                    touches++
                }
            }
        },
        // The day grows out of the face in the middle and goes back into it.
        transitionSpec = {
            val small = if (targetState) 0.86f else 1.08f
            (fadeIn(tween(220, 60)) + scaleIn(tween(320), small)) togetherWith (fadeOut(tween(140)) + scaleOut(tween(220), 2f - small))
        },
        label = "home",
    ) { day ->
        if (day) {
            Column(Modifier.fillMaxSize()) { Home(app, state, actions) }
        } else {
            val asks = attentionCards(app).any { it.pending }
            val acts = UniverseActs({ state.onDay(true) }, { key -> openArea(context, key, actions.onNavigate) })
            AtlasView(app, state.draft, universeAreas(), asks, acts, onFill)
        }
    }
}

internal const val DAY_REST_MS = 10_000L

private fun readsAloud(context: Context) = context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true

internal data class HomeActions(
    val onOpenAutomation: () -> Unit,
    val onNavigate: (Destination) -> Unit,
)

@Composable
private fun GridIdeas(app: ClaventApp) {
    val resumed = rememberResumeCount()
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0]
    run {
        val seeds =
            listOf(R.string.starter_1, R.string.starter_3, R.string.starter_4)
                .map { Idea(stringResource(it), null) }
        val financeExempt by app.settings.financeExempt.collectAsState()
        val ideas by produceState(
            emptyList<List<Idea>>(),
            resumed,
            locale,
            financeExempt,
        ) {
            value =
                withContext(Dispatchers.IO) {
                    val lang = if (locale.language == "tr") "tr" else "en"
                    val entries =
                        runCatching {
                            context.assets.open("home_ideas/$lang.json")
                                .bufferedReader().use { it.readText() }
                        }.map(HomeIdeas::parse).getOrDefault(emptyList())
                    val installed =
                        InstalledApps(context)
                            .launchable()
                            .map { it.packageName }
                            .toSet()
                    HomeIdeas.arrange(
                        entries,
                        installed,
                        isBlocked = { it !in financeExempt && Hardline.isFinancialApp(it, it) },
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
private fun ColumnScope.Home(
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
        if (home != null) HomeScreen(app, home, state.userName, actions.onNavigate, actions.onOpenAutomation, { state.onDay(false) }) { GridIdeas(app) }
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
        /** A running scan holds the account; the other areas do not wait for it. */
        private const val CONTEXT_WAIT_MS = 800L

        /** Blocking reads (budget file, Futures store): call off the main thread. A part that fails to read is left out. */
        fun read(app: ClaventApp): DayFacts =
            DayFacts(
                budgetLeft = budgetLeft(app),
                mainMoney = mainMoney(app),
                // REAL only, like futures_account: virtual/waiting positions are not "open" money.
                openPositions =
                    runCatching {
                        val context = kotlinx.coroutines.runBlocking { withTimeout(CONTEXT_WAIT_MS) { app.futures.client.contextId() } }
                        app.futures.store.positions().filter { it.contextId == context }.countOpenReal()
                    }.getOrDefault(0),
                tasks = runCatching { app.tasks.tasks.value.count { it.enabled } }.getOrDefault(0),
                pressure = pressure(app),
            )

        internal fun budgetLeft(app: ClaventApp): String? =
            runCatching {
                if (app.mainMoneyPrefs.hideAmounts.value) {
                    null
                } else {
                    budgetWidgetSuffix(
                        app.budgetDesk.today.get(),
                    )
                }
            }.getOrNull()

        internal fun mainMoney(app: ClaventApp): String? =
            runCatching {
                MainMoneyLabels.strip(
                    app.budgetDesk.balance.get(),
                    app.mainMoneyPrefs.hideAmounts.value,
                )
            }.getOrNull()

        internal fun pressure(app: ClaventApp): String? =
            runCatching {
                kotlinx.coroutines.runBlocking {
                    HealthToday.homePressure(
                        app.health,
                        app.healthPrefs,
                        System.currentTimeMillis(),
                        ZoneId.systemDefault(),
                    )
                }
            }.getOrNull()
    }
}
