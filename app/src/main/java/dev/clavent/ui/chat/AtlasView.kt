package dev.clavent.ui.chat

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// Mikrokosmos slot tokens (COMPOSE-SPEC §9; the Canvas tokens live in MikrokosmosMap.kt).
private const val SLOT_SURFACE2_HEX = 0xFF1E1B29L
private const val SLOT_LINE_HEX = 0xFF322E47L
private const val SLOT_GROOVE_HEX = 0xFF2A2738L
private const val SLOT_INK_HEX = 0xFFF3F1FFL
private const val SLOT_MUTED_HEX = 0xFFA7A3B8L
private const val SLOT_FAINT_HEX = 0xFF8F89A6L
private const val SLOT_VIOLET_HEX = 0xFFA78BFAL
private const val SLOT_VIOLET_DEEP_HEX = 0xFF5B21B6L
private const val SLOT_PILL_BG_HEX = 0x335B21B6L
private val SLOT_SURFACE2 = Color(SLOT_SURFACE2_HEX)
private val SLOT_LINE = Color(SLOT_LINE_HEX)
private val SLOT_GROOVE = Color(SLOT_GROOVE_HEX)
private val SLOT_INK = Color(SLOT_INK_HEX)
private val SLOT_MUTED = Color(SLOT_MUTED_HEX)
private val SLOT_FAINT = Color(SLOT_FAINT_HEX)
private val SLOT_VIOLET = Color(SLOT_VIOLET_HEX)
private val SLOT_VIOLET_DEEP = Color(SLOT_VIOLET_DEEP_HEX)
private val SLOT_PILL_BG = Color(SLOT_PILL_BG_HEX)

private const val SLOT_TOP_PAD_DP = 8f
private const val SLOT_SIDE_PAD_DP = 18f
private const val HEAD_PAD_X_DP = 24f
private const val HEAD_PAD_Y_DP = 4f
private const val CHIP_PAD_X_DP = 10f
private const val CHIP_PAD_Y_DP = 9f
private const val CHIP_START_PAD_DP = 12f
private const val CHIP_GAP_DP = 10f
private const val CHIP_LIFT_DP = 6f
private const val MINI_CHIP_DP = 28f
private const val MINI_CARD_DP = 22f
private const val MINI_RADIUS_CHIP_DP = 9f
private const val MINI_RADIUS_CARD_DP = 7f
private const val PILL_PAD_X_DP = 16f
private const val PILL_GAP_DP = 9f
private const val PILL_DOT_DP = 8f
private const val CARD_RADIUS_DP = 16f
private const val CARD_BAR_W_DP = 3f
private const val CARD_BAR_H_DP = 88f
private const val CARD_PAD_X_DP = 14f
private const val CARD_PAD_Y_DP = 11f
private const val CARD_GAP_DP = 7f
private const val CARD_ROW_GAP_DP = 8f
private const val FONT_HEAD_SP = 10f
private const val FONT_CAPTION_SP = 11f
private const val FONT_CHIP_SP = 13.5f
private const val FONT_GO_SP = 11f
private const val FONT_PILL_SP = 13f
private const val FONT_CARD_SP = 12.5f
private const val FONT_MINI_SP = 13f
private const val BORDER_W_DP = 1.5f
private const val PILL_RADIUS = 50
private const val SLOT_MS = 400
private const val WORK_BAR_MS = 1600
private const val WORK_BAR_FRACTION = 0.38f
private const val WORK_BAR_STATIC = 0.3f
private const val USAGE_DAYS_MS = 30 * 86_400_000L

/**
 * Mikrokosmos (Tur 3, reports/marka/harita/tur3): the app map as a seeded petal network around the
 * Clavent core. The data layer is unchanged (AppAtlas.pick: most used, at most 24, banks and self
 * excluded; AtlasIdeas examples; a tap fills the composer and never sends). Typing stops the motion
 * and lights the named app (Turkish-aware match, COMPOSE-SPEC §7); while the chat works or waits
 * for approval the same map shows the working/waiting states, with the existing chat approval tray below
 * the map. Only the waiting node receives the amber ring.
 */
@Composable
fun AtlasView(
    app: ClaventApp,
    draft: String,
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
    if (list.isEmpty()) return
    val reduce =
        remember(dev.clavent.ui.rememberResumeCount()) {
            runCatching {
                Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            }.getOrDefault(false)
        }
    val busy by app.chat.busy.collectAsState()
    val pending by app.approvals.pending.collectAsState()
    val mode = MikrokosmosState.resolve(draft, busy, pending.isNotEmpty())
    val matched = remember(draft, list) { MikrokosmosMatch.find(draft, list.map { it.app.label }) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var turn by remember { mutableIntStateOf(0) }
    LaunchedEffect(mode, reduce, lifecycle) {
        if (MikrokosmosPolicy.cycles(mode, reduce)) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(MikrokosmosPolicy.CYCLE_MS)
                    turn++
                }
            }
        }
    }
    val lit = AppAtlas.lit(turn, list.size)
    val active = if (matched >= 0) matched else lit
    val primary = MikrokosmosState.primary(mode, lit, matched, active)
    val examples =
        remember(list, ideas, turn) {
            list.map { node ->
                AppAtlas.example(node.app, ideas, turn / list.size) { name -> ctx.getString(R.string.atlas_open, name) }
            }
        }
    val mapNodes =
        remember(list, examples) {
            list.mapIndexed { i, n -> MikrokosmosNode(n.app.label, examples[i], n.icon) }
        }
    AtlasMapBody(
        input = MikrokosmosInput(mapNodes, mode, primary, reduce),
        onPick = { onFill(examples[it]) },
        modifier = Modifier.fillMaxHeight(),
        slot = {
            AtlasSlot(
                AtlasSlotState(
                    content = AtlasSlotContent(list, examples, primary, matched),
                    mode = mode,
                    reduce = reduce,
                    onFill = onFill,
                ),
            )
        },
    )
}

private data class AtlasSlotContent(
    val nodes: List<AtlasNode>,
    val examples: List<String>,
    val primary: Int,
    val matched: Int,
)

private data class AtlasSlotState(
    val content: AtlasSlotContent,
    val mode: MikrokosmosMode,
    val reduce: Boolean,
    val onFill: (String) -> Unit,
)

@Composable
internal fun AtlasMapHead() {
    Row(
        Modifier
            .bleed(Space.page)
            .fillMaxWidth()
            .padding(horizontal = HEAD_PAD_X_DP.dp, vertical = HEAD_PAD_Y_DP.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            stringResource(R.string.atlas_map_title),
            color = SLOT_VIOLET,
            fontSize = FONT_HEAD_SP.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = HEAD_LETTER_SPACING.sp,
        )
        Text(stringResource(R.string.atlas_map_caption), color = SLOT_FAINT, fontSize = FONT_CAPTION_SP.sp)
    }
}

private const val HEAD_LETTER_SPACING = 2f

@Composable
private fun AtlasSlot(state: AtlasSlotState) {
    val content = state.content
    Box(
        Modifier
            .bleed(Space.page)
            .fillMaxWidth()
            .padding(horizontal = SLOT_SIDE_PAD_DP.dp)
            .animateContentSize(tween(durationMillis = SLOT_MS, easing = MIKROKOSMOS_EASING)),
    ) {
        when (state.mode) {
            MikrokosmosMode.IDLE -> {
                val lit = content.primary.coerceIn(0, content.nodes.lastIndex)
                Box(
                    Modifier.fillMaxWidth().height(SLOT_IDLE_HEIGHT_DP.dp).padding(top = SLOT_TOP_PAD_DP.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    AtlasChip(content.nodes[lit], content.examples[lit]) { state.onFill(content.examples[lit]) }
                }
            }
            MikrokosmosMode.TYPING -> {
                Box(
                    Modifier.fillMaxWidth().height(SLOT_IDLE_HEIGHT_DP.dp).padding(top = SLOT_TOP_PAD_DP.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    AtlasMatchPill(
                        content.nodes.getOrNull(content.matched)?.app?.label,
                    )
                }
            }
            MikrokosmosMode.WORKING -> {
                val index = content.primary.coerceIn(0, content.nodes.lastIndex)
                Box(
                    Modifier.fillMaxWidth().height(SLOT_WORK_HEIGHT_DP.dp).padding(top = SLOT_TOP_PAD_DP.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    AtlasTaskCard(content.nodes[index], state.reduce)
                }
            }
            MikrokosmosMode.WAITING -> Unit
        }
    }
}

@Composable
private fun AtlasChip(
    node: AtlasNode,
    example: String,
    onClick: () -> Unit,
) {
    val density = LocalDensity.current
    val liftPx = with(density) { CHIP_LIFT_DP.dp.toPx() }
    key(example) {
        val anim = remember { Animatable(0f) }
        LaunchedEffect(example) { anim.animateTo(1f, tween(durationMillis = SLOT_MS, easing = MIKROKOSMOS_EASING)) }
        Row(
            Modifier
                .clip(RoundedCornerShape(PILL_RADIUS))
                .background(SLOT_SURFACE2)
                .border(BORDER_W_DP.dp, SLOT_LINE, RoundedCornerShape(PILL_RADIUS))
                .clickable(role = Role.Button) { onClick() }
                .graphicsLayer {
                    alpha = anim.value
                    translationY = (1f - anim.value) * liftPx
                }.padding(
                    start = CHIP_START_PAD_DP.dp,
                    top = CHIP_PAD_Y_DP.dp,
                    end = CHIP_PAD_X_DP.dp,
                    bottom = CHIP_PAD_Y_DP.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CHIP_GAP_DP.dp),
        ) {
            AtlasMini(node, MINI_CHIP_DP.dp, MINI_RADIUS_CHIP_DP.dp)
            Text(
                example,
                Modifier.weight(1f, fill = false),
                color = SLOT_INK,
                fontSize = FONT_CHIP_SP.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(R.string.atlas_ask),
                color = SLOT_VIOLET,
                fontSize = FONT_GO_SP.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = GO_LETTER_SPACING.sp,
                modifier = Modifier.padding(end = CHIP_LIFT_DP.dp),
            )
        }
    }
}

private const val GO_LETTER_SPACING = 0.6f

@Composable
private fun AtlasMatchPill(label: String?) {
    Row(
        Modifier
            .clip(RoundedCornerShape(PILL_RADIUS))
            .background(SLOT_PILL_BG)
            .border(BORDER_W_DP.dp, SLOT_VIOLET, RoundedCornerShape(PILL_RADIUS))
            .padding(horizontal = PILL_PAD_X_DP.dp, vertical = CHIP_PAD_Y_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PILL_GAP_DP.dp),
    ) {
        Box(Modifier.size(PILL_DOT_DP.dp).clip(CircleShape).background(SLOT_VIOLET))
        if (label == null) {
            Text(
                stringResource(R.string.atlas_typing_hint),
                color = SLOT_INK,
                fontSize = FONT_PILL_SP.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            val tail = stringResource(R.string.atlas_typing_selected_tail)
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) { append(label) }
                    append(tail)
                },
                color = SLOT_INK,
                fontSize = FONT_PILL_SP.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AtlasTaskCard(
    node: AtlasNode,
    reduce: Boolean,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(CARD_RADIUS_DP.dp))
            .background(SLOT_SURFACE2)
            .border(1.dp, SLOT_LINE, RoundedCornerShape(CARD_RADIUS_DP.dp)),
    ) {
        Box(Modifier.size(width = CARD_BAR_W_DP.dp, height = CARD_BAR_H_DP.dp).background(SLOT_VIOLET))
        Column(
            Modifier.fillMaxWidth().padding(horizontal = CARD_PAD_X_DP.dp, vertical = CARD_PAD_Y_DP.dp),
            verticalArrangement = Arrangement.spacedBy(CARD_GAP_DP.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CARD_ROW_GAP_DP.dp),
            ) {
                AtlasMini(node, MINI_CARD_DP.dp, MINI_RADIUS_CARD_DP.dp)
                Text(
                    stringResource(R.string.atlas_working_title, node.app.label),
                    color = Color.White,
                    fontSize = FONT_CHIP_SP.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                stringResource(R.string.atlas_working_text),
                color = SLOT_MUTED,
                fontSize = FONT_CARD_SP.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            AtlasWorkBar(reduce)
        }
    }
}

@Composable
private fun AtlasWorkBar(reduce: Boolean) {
    val density = LocalDensity.current
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(CARD_BAR_W_DP.dp).clip(RoundedCornerShape(2.dp)).background(SLOT_GROOVE),
    ) {
        val travel = constraints.maxWidth.toFloat()
        val segmentDp = with(density) { (travel * WORK_BAR_FRACTION).toDp() }
        val progress =
            if (reduce) {
                null
            } else {
                val transition = rememberInfiniteTransition(label = "atlasWorkBar")
                val slide = transition.animateFloat(
                    initialValue = -WORK_BAR_FRACTION,
                    targetValue = 1f,
                    animationSpec =
                        infiniteRepeatable(
                            tween(durationMillis = WORK_BAR_MS, easing = FastOutSlowInEasing),
                            RepeatMode.Restart,
                        ),
                    label = "atlasWorkBarSlide",
                )
                slide
            }
        Box(
            Modifier
                .size(width = segmentDp, height = CARD_BAR_W_DP.dp)
                .graphicsLayer { translationX = (progress?.value ?: WORK_BAR_STATIC) * travel }
                .clip(RoundedCornerShape(2.dp))
                .background(SLOT_VIOLET),
        )
    }
}

@Composable
private fun AtlasMini(
    node: AtlasNode,
    size: Dp,
    radius: Dp,
) {
    val icon = node.icon
    if (icon != null) {
        Image(icon, null, Modifier.size(size).clip(RoundedCornerShape(radius)))
    } else {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(radius)).background(SLOT_VIOLET_DEEP),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                node.app.label.take(1).uppercase(),
                color = Color.White,
                fontSize = FONT_MINI_SP.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
    }
}

/** Launcher apps by use over the last 30 days (when usage access is on), banks and Clavent left out. */
private fun loadNodes(ctx: Context): List<AtlasNode> {
    val pm = ctx.packageManager
    val apps = dev.clavent.tools.apps.InstalledApps(ctx).launchable().map { AppAtlas.App(it.packageName, it.label) }
    val picked =
        AppAtlas.pick(
            apps,
            usage(ctx),
            self = ctx.packageName,
        )
    return picked.map { a ->
        val icon = runCatching { pm.getApplicationIcon(a.pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        AtlasNode(a, icon)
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
