package dev.clavent.ui.chat

import android.animation.ValueAnimator
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Process
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.quick.BubbleMood
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.ui.rememberResumeCount
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val CYCLE_MS = 4200L

/** After so many apps without a touch the picture rests: nobody is looking, and motion costs battery. */
private const val TURNS_AWAKE = 9
private const val SMILE_MS = 1300L
private const val ICON_PX = 144
private const val USAGE_DAYS_MS = 30 * 86_400_000L

/** The face in the middle says how Clavent is doing: a question first, then work, else it is at rest. */
internal fun atlasMood(
    waits: Boolean,
    works: Boolean,
    smiles: Boolean,
): BubbleMood =
    when {
        waits -> BubbleMood.WAITING
        smiles -> BubbleMood.DONE
        works -> BubbleMood.WORKING
        else -> BubbleMood.IDLE
    }

/**
 * The home page's first face (ADR-0122): the universe around Clavent. The apps are the most used ones, at most 24, without
 * banks and Clavent itself. Typing turns the face to the app that is named; a tap on an app fills the field and never sends.
 */
@Composable
internal fun AtlasView(
    app: ClaventApp,
    draft: String,
    areas: List<UniverseArea>,
    asks: Boolean,
    acts: UniverseActs,
    onFill: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val tr = ctx.resources.configuration.locales[0].language == "tr"
    val nodes by produceState<List<AtlasNode>?>(null) {
        value = withContext(Dispatchers.IO) { loadNodesOrEmpty { loadNodes(ctx) } }
    }
    // 2026-12-06 (user): each app's ideas are learned on this phone; the bundled list only stands in until then.
    val ideas by produceState(emptyList<IdeaEntry>()) {
        value = withContext(Dispatchers.IO) { loadAtlasIdeas(app, ctx, tr) }
    }
    val list = nodes ?: return
    val still = remember(rememberResumeCount()) { !ValueAnimator.areAnimatorsEnabled() }
    val pending by app.approvals.pending.collectAsState()
    val task by app.tasks.running.collectAsState()
    val others by app.chat.trayChats.collectAsState()
    val typing = draft.isNotBlank()
    val named = remember(draft, list) { AtlasMatch.find(draft, list.map { it.app.label }) }
    var turn by remember { mutableIntStateOf(0) }
    var touched by remember { mutableIntStateOf(0) }
    var smiles by remember { mutableStateOf(false) }
    var woken by remember { mutableIntStateOf(0) }
    var rests by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val waits = pending.isNotEmpty()
    val works = task != null || others.isNotEmpty()
    LaunchedEffect(typing, still, touched, woken, waits, works, lifecycle) {
        rests = false
        if (typing || still) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            rests = false
            repeat(TURNS_AWAKE) {
                delay(CYCLE_MS)
                turn++
            }
            // A face that stands still while Clavent works would look stuck.
            while (works) {
                delay(CYCLE_MS)
                turn++
            }
            delay(CYCLE_MS)
            rests = true
        }
    }
    LaunchedEffect(touched) {
        if (touched > 0) {
            smiles = true
            delay(SMILE_MS)
            smiles = false
        }
    }
    val lit = if (typing) named else AppAtlas.lit(turn, minOf(list.size, UniverseSize.MOST))
    val apps =
        remember(list, ideas, turn) {
            list.map { node ->
                UniverseApp(
                    node.app.pkg,
                    node.app.label,
                    AppAtlas.example(node.app, ideas, turn / list.size) { name -> ctx.getString(R.string.atlas_open, name) },
                    node.emoji,
                    node.icon,
                    node.light,
                )
            }
        }
    val ui = UniverseUi(apps, areas, lit, typing, atlasMood(waits, works, smiles), asks, still, rests)
    AtlasPage(
        ui,
        UniverseActs(acts.today, acts.area) { i ->
            turn = i
            touched++
            onFill(apps[i].ask)
        },
        onTouch = { if (rests) woken++ },
        onAsk = onFill,
    )
}

/** The universe and, under it, what the lit app could be asked. */
@Composable
internal fun AtlasPage(
    ui: UniverseUi,
    acts: UniverseActs,
    onTouch: () -> Unit = {},
    onAsk: (String) -> Unit,
) {
    val touch by rememberUpdatedState(onTouch)
    // Only watched, never taken: the tap that wakes the picture still reaches what it hit.
    val watch = Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) touch() } }
    Column(Modifier.fillMaxSize().bleed(Space.page).then(watch), horizontalAlignment = Alignment.CenterHorizontally) {
        Universe(ui, acts, Modifier.weight(1f).fillMaxWidth())
        val lit = ui.apps.getOrNull(ui.lit)
        if (!ui.typing && lit != null) {
            Box(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = Space.page), Alignment.Center) {
                Crossfade(lit, label = "ask") { Ask(it) { onAsk(it.ask) } }
            }
        }
    }
}

@Composable
private fun Ask(
    app: UniverseApp,
    onClick: () -> Unit,
) {
    Row(
        Modifier.clip(CircleShape).panelFill().panelLine(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = Space.touch).padding(horizontal = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        app.icon?.let { Image(it, null, Modifier.size(26.dp)) }
        Text(
            app.ask,
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodyMedium,
            color = Cp.colors.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(stringResource(R.string.atlas_ask), style = MaterialTheme.typography.labelLarge, color = Cp.colors.accentText)
    }
}

/** Launcher apps by use over the last 30 days (when usage access is on), banks and Clavent left out. */
private fun loadNodes(ctx: Context): List<AtlasNode> {
    val pm = ctx.packageManager
    val apps = InstalledApps(ctx).launchable().map { AppAtlas.App(it.packageName, it.label) }
    val picked =
        AppAtlas.pick(
            apps,
            usage(ctx),
            self = ctx.packageName,
        )
    return picked.map { a ->
        val icon = runCatching { pm.getApplicationIcon(a.pkg).toBitmap(ICON_PX, ICON_PX) }.getOrNull()
        val kind = runCatching { pm.getApplicationInfo(a.pkg, 0).category }.getOrDefault(ApplicationInfo.CATEGORY_UNDEFINED)
        AtlasNode(a, AtlasMatch.emoji(a.label, kind), icon?.asImageBitmap(), icon?.let(::lightOf))
    }
}

private fun usage(ctx: Context): Map<String, Long> {
    val ops = ctx.getSystemService(AppOpsManager::class.java)
    val allowed =
        runCatching {
            ops.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName,
            ) == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    if (!allowed) return emptyMap()
    val now = System.currentTimeMillis()
    return runCatching {
        val stats = ctx.getSystemService(UsageStatsManager::class.java)
        stats.queryAndAggregateUsageStats(now - USAGE_DAYS_MS, now).mapValues { it.value.totalTimeInForeground }
    }.getOrDefault(emptyMap())
}
