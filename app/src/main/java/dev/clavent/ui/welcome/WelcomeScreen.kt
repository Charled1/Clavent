package dev.clavent.ui.welcome

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.engine.CrewStore
import dev.clavent.engine.StartArea
import dev.clavent.setup.FirstModel
import dev.clavent.ui.rememberResumeCount
import dev.clavent.ui.setup.SetupModels
import dev.clavent.ui.setup.SetupScreen
import dev.clavent.ui.setup.openUrl
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WindowNight
import kotlinx.coroutines.launch

/**
 * The first start for somebody who knows nothing of models, keys or Shizuku (ADR-0124): a greeting, one question, a free
 * service with its steps shown, a key that is really tried, and a first job. The detailed setup stays one tap away.
 * [onDone] leaves for the home page, with a job when one was picked.
 */
@Composable
fun WelcomeScreen(
    app: ClaventApp,
    onDone: (job: String?) -> Unit,
) {
    val context = LocalContext.current
    val resumed = rememberResumeCount()
    var stage by rememberSaveable { mutableStateOf(WelcomeStage.HELLO) }
    var usesPhone by rememberSaveable { mutableStateOf(false) }
    // Kept here, not on the page: coming back to the greeting must not play the waking again.
    var greeted by rememberSaveable { mutableStateOf(false) }
    val afterModel = { stage = WelcomeStage.WAY }
    var picked by rememberSaveable { mutableStateOf(listOf(StartArea.BUDGET.name, StartArea.MORNING.name)) }
    val back = WelcomeFlow.back(stage)
    BackHandler(enabled = back != null) { back?.let { stage = it } }
    val openKeyPage = {
        openUrl(context, FirstModel.KEY_PAGE)
        stage = WelcomeStage.KEY
    }
    when (stage) {
        WelcomeStage.HELLO -> HelloPage(greeted, { greeted = true }, onMeet = { stage = WelcomeStage.AREAS }, onDetail = { stage = WelcomeStage.DETAIL })
        WelcomeStage.WAY -> WayPage(usesPhone, { usesPhone = it }) { stage = WelcomeFlow.afterWay(usesPhone) }
        WelcomeStage.SERVICE -> ServicePage(openKeyPage, onHaveKey = { stage = WelcomeStage.KEY }, onOther = { stage = WelcomeStage.OTHER }, onLater = afterModel)
        WelcomeStage.KEY -> ConnectPage(app, openKeyPage, onOther = { stage = WelcomeStage.OTHER }, onNext = afterModel)
        WelcomeStage.OTHER ->
            SetupModels(app, resumed) {
                if (app.dshProviders.hasKey(app.settings.dshProvider.value)) afterModel() else stage = WelcomeStage.SERVICE
            }
        WelcomeStage.AREAS ->
            AreasPage(
                picked.map(StartArea::valueOf).toSet(),
                onPick = { picked = if (it.name in picked) picked - it.name else picked + it.name },
            ) {
                CrewStore(app.filesDir).start(picked.map(StartArea::valueOf).toSet())
                stage = WelcomeStage.SERVICE
            }
        WelcomeStage.PHONE -> SetupScreen(app, onExit = { stage = WelcomeStage.FIRST })
        WelcomeStage.DETAIL -> SetupScreen(app, onExit = { onDone(null) })
        WelcomeStage.FIRST ->
            FirstJobPage(
                firstQuestions(picked.map(StartArea::valueOf)).map { stringResource(it) },
                connected = app.dshProviders.hasKey(app.settings.dshProvider.value),
                onJob = { onDone(it) },
                onHome = { onDone(null) },
            )
    }
}

@Composable
private fun HelloPage(
    seen: Boolean,
    onSeen: () -> Unit,
    onMeet: () -> Unit,
    onDetail: () -> Unit,
) {
    val ms = wakingTime(skip = seen)
    LaunchedEffect(ms >= Waking.TOTAL_MS) { if (ms >= Waking.TOTAL_MS) onSeen() }
    val night = colorResource(R.color.launch_ground)
    SideEffect { WindowNight.shade = night.copy(alpha = 1f - Waking.day(ms)) }
    DisposableEffect(Unit) { onDispose { WindowNight.shade = Color.Transparent } }
    val clock = rememberInfiniteTransition(label = "face").animateFloat(0f, 1f, infiniteRepeatable(tween(6_000, easing = LinearEasing)), label = "breath")
    HelloView(ms, { clock.value }, onSkip = onSeen, onMeet, onDetail)
}

/** The face in the dark, then the greeting under it in the light. A tap anywhere skips the waking. */
@Composable
internal fun HelloView(
    ms: Long,
    cycle: () -> Float,
    onSkip: () -> Unit,
    onMeet: () -> Unit,
    onDetail: () -> Unit,
) {
    val awake = ms >= Waking.TOTAL_MS
    val words = Waking.words(ms)
    val skip = if (awake) Modifier else Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = onSkip)
    Box(Modifier.fillMaxSize().then(skip)) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - Waking.day(ms) }.background(colorResource(R.color.launch_ground)))
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(1f))
            WakingFace(ms, cycle, Modifier.size(240.dp))
            HelloWords(Modifier.graphicsLayer { alpha = words })
            Spacer(Modifier.weight(1f))
            Column(
                Modifier.widthIn(max = WELCOME_WIDTH).fillMaxWidth().padding(horizontal = Space.xl).padding(bottom = Space.lg).graphicsLayer { alpha = words },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                // A button that cannot be seen yet must not be pressed by the tap that skips the waking.
                WelcomeButton(stringResource(R.string.welcome_meet), onClick = if (awake) onMeet else onSkip)
                WelcomeLink(stringResource(R.string.welcome_know), if (awake) onDetail else onSkip)
            }
        }
    }
}

@Composable
private fun ConnectPage(
    app: ClaventApp,
    onReopen: () -> Unit,
    onOther: () -> Unit,
    onNext: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The key is a secret: it is never written into the saved state, a recreated page asks for it again.
    var ui by remember { mutableStateOf(KeyUi(name = app.settings.userName.value)) }
    var connected by rememberSaveable { mutableStateOf(false) }
    var words by rememberSaveable { mutableStateOf<String?>(null) }

    fun tryKey(text: String) {
        if (ui.busy) return
        val key = FirstModel.keyIn(text)
        if (key == null) {
            ui = ui.copy(note = context.getString(R.string.welcome_key_not_one))
            return
        }
        ui = ui.copy(key = key, busy = true, note = context.getString(R.string.welcome_key_trying))
        scope.launch {
            when (val answer = ModelConnect.real().connect(key)) {
                is Connected.Yes -> {
                    ModelConnect.keep(app, key, answer)
                    ui = ui.copy(key = "", busy = false, note = null)
                    connected = true
                }
                // A key that is not one is taken away, so that the big button is "Yapıştır" again.
                is Connected.No ->
                    ui =
                        ui.copy(
                            key = if (answer.snag == ConnectSnag.WRONG_KEY) "" else key, busy = false,
                            note =
                                snagNote(
                                    context.getString(snagText(answer.snag)),
                                    answer.why?.let {
                                        context.getString(R.string.welcome_snag_said, it)
                                    },
                                ),
                        )
            }
        }
    }
    LaunchedEffect(connected) {
        if (!connected || words != null) return@LaunchedEffect
        val said = app.tasks.oneShot(context.getString(R.string.welcome_words_ask), null)
        words = said.text.trim().takeIf { said.ok && it.isNotEmpty() } ?: context.getString(R.string.welcome_words_late)
    }
    KeyPage(
        ui.copy(connected = connected, words = words),
        KeyActs(
            paste = { tryKey(clipboardText(context).orEmpty()) },
            type = { ui = ui.copy(key = it, note = null) },
            tryIt = { tryKey(ui.key) },
            reopen = onReopen,
            other = onOther,
            later = onNext,
            name = { ui = ui.copy(name = it) },
            next = {
                if (ui.name.isNotBlank()) app.settings.setUserName(ui.name)
                onNext()
            },
        ),
    )
}

internal fun snagText(snag: ConnectSnag): Int =
    when (snag) {
        ConnectSnag.WRONG_KEY -> R.string.welcome_snag_key
        ConnectSnag.NO_NET -> R.string.welcome_snag_net
        ConnectSnag.LIMIT -> R.string.welcome_snag_limit
        ConnectSnag.NO_MODEL -> R.string.welcome_snag_model
        ConnectSnag.SERVICE -> R.string.welcome_snag_service
        ConnectSnag.REFUSED -> R.string.welcome_snag_refused
    }

/** What to do, then the service's own words: without them nobody can tell why a right key does not work. */
internal fun snagNote(
    todo: String,
    said: String?,
): String = listOfNotNull(todo, said).joinToString("\n\n")

/** Read only when "Yapıştır" is tapped. */
private fun clipboardText(context: Context): String? = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
