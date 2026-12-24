package dev.clavent.assistant

import android.graphics.Bitmap
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import dev.clavent.ui.chat.LiveCompanion
import dev.clavent.ui.chat.liveTouch
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.clavent.R
import dev.clavent.policy.GrantSpan
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.ClaventPalette

/** Why the screen changed under an approved send: the warn notice from the old approval area. */
data class VoiceNoticeUi(
    val title: String,
    val body: String,
    val hint: String,
)

/** The active scoped grant chip (app · remaining · revoke), shown when no approval waits. */
data class VoiceGrantChipUi(
    val text: String,
    val revokeLabel: String,
)

/** One settled status line of the running turn (shown, and already spoken by the queue). */
data class VoiceStatusUi(
    val text: String,
    val isResult: Boolean,
)

/** UI state for the Stitch 26 voice conversation screen (stateless). */
data class VoiceConversationUiState(
    val sttLabel: String,
    val elapsedLabel: String,
    val liveTranscript: String,
    val spokenText: String?,
    val isListening: Boolean,
    val stateCaption: String,
    val statusLines: List<VoiceStatusUi>,
    val orbLevel: Float,
    val orbState: VoiceOrbState,
    val room: Float,
    val liveFrame: Bitmap?,
    val lastReply: String?,
    val approval: VoiceApprovalUi?,
    val notice: VoiceNoticeUi?,
    val grantChip: VoiceGrantChipUi?,
    val micActive: Boolean,
    val spokenRepliesOn: Boolean,
    val displayId: Int? = null,
)

enum class VoiceOrbState { IDLE, LISTENING, THINKING, SPEAKING }

data class VoiceApprovalUi(
    val title: String,
    val detail: String,
    val effectText: String?,
    val scopeLine: String?,
    val options: List<GrantSpan>,
    val selectedSpan: GrantSpan,
    val needsBiometric: Boolean,
    val quietable: Boolean,
    val quietAfter: Boolean,
    val timeLeftLabel: String?,
    val timeLeftFraction: Float?,
    val rejectLabel: String,
)

/** Every tap the conversation screen offers; the wrapper [VoiceModeScreen] keeps the real behaviour. */
data class VoiceConversationActions(
    val onMicToggle: () -> Unit,
    val onHangUp: () -> Unit,
    val onKeyboard: () -> Unit,
    val onSpeakerToggle: () -> Unit,
    val onApprovalSpanChange: (GrantSpan) -> Unit,
    val onQuietChange: (Boolean) -> Unit,
    val onApprove: () -> Unit,
    val onReject: () -> Unit,
    val onDismissNotice: () -> Unit = {},
    val onRevokeGrant: () -> Unit = {},
    /** Goes on talking over other apps (ADR-0105). */
    val onLive: () -> Unit = {},
)

/** Stateless Stitch 26 "Konuşma" screen content. */
@Composable
fun VoiceConversationStitch(
    state: VoiceConversationUiState,
    actions: VoiceConversationActions,
    modifier: Modifier = Modifier,
) {
    val colors = Cp.colors
    Box(modifier.fillMaxSize().background(colors.bgBase)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = PAGE_PAD_DP, vertical = PAGE_PAD_TOP_DP),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(PILL_GAP_DP),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.clavent_live), style = MaterialTheme.typography.titleLarge, color = colors.labelPrimary)
                    Text(state.sttLabel, style = MaterialTheme.typography.labelMedium, color = colors.labelSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                VoicePill(state.elapsedLabel, colors.accentText, showDot = state.isListening, weight = FontWeight.SemiBold)
            }
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Spacer(modifier = Modifier.height(SECTION_GAP_DP))
                VoiceTranscript(state)
                Spacer(modifier = Modifier.height(ORB_GAP_DP))
                VoiceOrb(state)
                Spacer(modifier = Modifier.height(CAPTION_GAP_DP))
                Text(
                    text = state.stateCaption,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.labelSecondary,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(CARD_GAP_DP))
                VoiceStatusAndReply(state)
                state.approval?.let {
                    VoiceApprovalCard(it, actions)
                    Spacer(modifier = Modifier.height(CARD_GAP_SM_DP))
                }
                VoiceNotice(state, actions)
                VoiceGrantChipRow(state.grantChip, actions)
                Spacer(modifier = Modifier.height(SECTION_GAP_DP))
            }
            if (state.approval == null) CpButton(stringResource(R.string.live_open), actions.onLive, Modifier.padding(bottom = CARD_GAP_DP))
            VoiceBottomControls(state, actions)
        }
    }
}

@Composable
private fun VoicePill(
    text: String,
    color: Color,
    showDot: Boolean,
    weight: FontWeight,
) {
    val colors = Cp.colors
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(colors.bgLayer1)
            .border(PILL_BORDER_DP, colors.border, RoundedCornerShape(999.dp))
            .padding(horizontal = PILL_PAD_X_DP, vertical = PILL_PAD_Y_DP),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PILL_DOT_GAP_DP),
    ) {
        if (showDot) {
            Box(Modifier.size(PILL_DOT_DP).clip(CircleShape).background(colors.accent))
        }
        Text(text = text, style = MaterialTheme.typography.labelMedium.copy(fontWeight = weight), color = color)
    }
}

@Composable
private fun VoiceTranscript(state: VoiceConversationUiState) {
    val colors = Cp.colors
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = TRANSCRIPT_MIN_DP),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (state.liveTranscript.isNotBlank()) {
                val gradient = Brush.horizontalGradient(
                    listOf(colors.labelPrimary, colors.accent, colors.accent.copy(alpha = TRANSCRIPT_FADE_ALPHA)),
                )
                Text(
                    text = state.liveTranscript,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = TRANSCRIPT_PAD_X_DP),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.Bold,
                        lineHeight = TRANSCRIPT_LINE_DP,
                        brush = if (state.isListening) gradient else null,
                    ),
                    color = if (state.isListening) Color.Unspecified else colors.labelPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = TRANSCRIPT_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            state.spokenText?.takeIf { it.isNotBlank() }?.let { spoken ->
                Text(
                    text = spoken,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = SPOKEN_PAD_TOP_DP, start = TRANSCRIPT_PAD_X_DP, end = TRANSCRIPT_PAD_X_DP),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.accent,
                    textAlign = TextAlign.Center,
                    maxLines = TRANSCRIPT_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun VoiceStatusAndReply(state: VoiceConversationUiState) {
    val colors = Cp.colors
    Column(verticalArrangement = Arrangement.spacedBy(STATUS_GAP_DP)) {
        state.statusLines.takeLast(MAX_STATUS_LINES).forEach { line ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(CARD_RADIUS_DP),
                color = colors.bgLayer1.copy(alpha = STATUS_ALPHA),
            ) {
                Text(
                    text = line.text,
                    modifier = Modifier.padding(horizontal = STATUS_PAD_X_DP, vertical = STATUS_PAD_Y_DP),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (line.isResult) colors.success else colors.labelSecondary,
                    maxLines = STATUS_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        state.lastReply?.takeIf { it.isNotBlank() }?.let { reply ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(CARD_RADIUS_DP),
                color = colors.bgLayer1,
            ) {
                Text(
                    text = reply,
                    modifier = Modifier.padding(REPLY_PAD_DP),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.labelPrimary,
                )
            }
        }
    }
}

@Composable
private fun VoiceNotice(
    state: VoiceConversationUiState,
    actions: VoiceConversationActions,
) {
    val colors = Cp.colors
    val notice = state.notice ?: return
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                NOTICE_BORDER_DP,
                colors.warn.copy(alpha = NOTICE_BORDER_ALPHA),
                RoundedCornerShape(CARD_RADIUS_DP),
            ),
        shape = RoundedCornerShape(CARD_RADIUS_DP),
        color = colors.bgLayer1,
    ) {
        Row(modifier = Modifier.padding(NOTICE_PAD_DP), horizontalArrangement = Arrangement.spacedBy(NOTICE_GAP_DP)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NOTICE_TEXT_GAP_DP)) {
                Text(text = notice.title, style = MaterialTheme.typography.titleSmall, color = colors.warn)
                Text(text = notice.body, style = MaterialTheme.typography.bodyMedium, color = colors.labelSecondary)
                Text(text = notice.hint, style = MaterialTheme.typography.bodySmall, color = colors.labelTertiary)
            }
            val closeLabel = stringResource(R.string.screen_changed_close)
            Box(
                modifier = Modifier
                    .size(NOTICE_CLOSE_DP)
                    .clip(RoundedCornerShape(NOTICE_CLOSE_RADIUS_DP))
                    .semantics(mergeDescendants = true) {
                        contentDescription = closeLabel
                        role = Role.Button
                    }.clickable { actions.onDismissNotice() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = CpIcons.Close,
                    contentDescription = null,
                    modifier = Modifier.size(NOTICE_CLOSE_ICON_DP),
                    tint = colors.labelTertiary,
                )
            }
        }
    }
}

private data class VoiceControlStyle(
    val icon: ImageVector,
    val tint: Color,
    val fill: Color,
    val stroke: Color,
    val size: Dp,
)

@Composable
private fun VoiceCircleButton(
    style: VoiceControlStyle,
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(style.size)
            .clip(CircleShape)
            .background(style.fill)
            .border(CONTROL_BORDER_DP, style.stroke, CircleShape)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                role = Role.Button
            }.clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = style.icon,
            contentDescription = null,
            modifier = Modifier.size(CONTROL_ICON_DP),
            tint = style.tint,
        )
    }
}

@Composable
private fun VoiceBottomControls(
    state: VoiceConversationUiState,
    actions: VoiceConversationActions,
) {
    val colors = Cp.colors
    val speakerLabel = stringResource(
        if (state.spokenRepliesOn) R.string.voice_mute_replies else R.string.voice_unmute_replies,
    )
    val controls = listOf(
        Triple(
            VoiceControlStyle(
                if (state.micActive) CpIcons.Stop else CpIcons.Mic,
                colors.bgBase,
                colors.accent,
                colors.accent,
                MIC_SIZE_DP,
            ),
            stringResource(if (state.micActive) R.string.cl_finish else R.string.voice_mic),
            actions.onMicToggle,
        ),
        Triple(
            VoiceControlStyle(
                CpIcons.Close,
                colors.error,
                colors.error.copy(alpha = HANGUP_FILL_ALPHA),
                colors.error.copy(alpha = 0.32f),
                CONTROL_SIZE_DP,
            ),
            stringResource(R.string.voice_close),
            actions.onHangUp,
        ),
        Triple(
            VoiceControlStyle(CpIcons.Keyboard, colors.labelPrimary, colors.bgLayer1, colors.border, CONTROL_SIZE_DP),
            stringResource(R.string.voice_type),
            actions.onKeyboard,
        ),
        Triple(
            VoiceControlStyle(
                if (state.spokenRepliesOn) CpIcons.Volume else CpIcons.VolumeOff,
                if (state.spokenRepliesOn) colors.accent else colors.labelTertiary,
                colors.bgLayer1,
                colors.border,
                CONTROL_SIZE_DP,
            ),
            speakerLabel,
            actions.onSpeakerToggle,
        ),
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = CONTROLS_PAD_BOTTOM_DP),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        controls.forEach { (style, label, onClick) -> VoiceCircleButton(style, label, onClick) }
    }
}

@Composable
private fun VoiceOrb(state: VoiceConversationUiState) {
    val frame = state.liveFrame
    val fade = if (frame == null) 1f else (1f - state.room).coerceIn(0f, 1f)
    Box(modifier = Modifier.size(if (state.approval == null) ORB_SIZE_DP else 104.dp), contentAlignment = Alignment.Center) {
        if (fade > 0f) LiveCompanion(Modifier.fillMaxSize().alpha(fade), state.orbState, state.orbLevel)
        if (frame != null && state.room > ROOM_EPSILON) {
            Image(
                bitmap = frame.asImageBitmap(),
                contentDescription = stringResource(R.string.bg_live),
                modifier = Modifier
                    .fillMaxSize()
                    .scale(LIVE_FRAME_SCALE_BASE + LIVE_FRAME_SCALE_GAIN * state.room)
                    .alpha(state.room)
                    .clip(RoundedCornerShape(CARD_RADIUS_DP))
                    .liveTouch(state.displayId, frame)
                    .border(
                        PILL_BORDER_DP,
                        ClaventPalette.indigo.copy(alpha = LIVE_FRAME_BORDER_ALPHA),
                        RoundedCornerShape(CARD_RADIUS_DP),
                    ),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

internal val PAGE_PAD_DP = 20.dp
internal val PAGE_PAD_TOP_DP = 12.dp
internal val PILL_GAP_DP = 8.dp
internal val PILL_PAD_X_DP = 12.dp
internal val PILL_PAD_Y_DP = 7.dp
internal val PILL_BORDER_DP = 1.dp
internal val PILL_DOT_DP = 7.dp
internal val PILL_DOT_GAP_DP = 6.dp
internal val SECTION_GAP_DP = 20.dp
internal val ORB_GAP_DP = 24.dp
internal val CAPTION_GAP_DP = 12.dp
internal val CARD_GAP_DP = 16.dp
internal val CARD_GAP_SM_DP = 12.dp
internal val TRANSCRIPT_MIN_DP = 92.dp
internal val TRANSCRIPT_PAD_X_DP = 8.dp
internal val TRANSCRIPT_LINE_DP = 34.sp
internal val SPOKEN_PAD_TOP_DP = 6.dp
internal val STATUS_GAP_DP = 8.dp
internal val STATUS_PAD_X_DP = 10.dp
internal val STATUS_PAD_Y_DP = 7.dp
internal val REPLY_PAD_DP = 16.dp
internal val CARD_RADIUS_DP = 16.dp
internal val CARD_TEXT_GAP_DP = 10.dp
internal val CARD_PAD_DP = 16.dp
internal val NOTICE_PAD_DP = 14.dp
internal val NOTICE_GAP_DP = 12.dp
internal val NOTICE_TEXT_GAP_DP = 6.dp
internal val NOTICE_BORDER_DP = 1.dp
internal val NOTICE_CLOSE_DP = 36.dp
internal val NOTICE_CLOSE_RADIUS_DP = 8.dp
internal val NOTICE_CLOSE_ICON_DP = 18.dp
internal val CONTROL_SIZE_DP = 56.dp
internal val MIC_SIZE_DP = 72.dp
internal val CONTROL_ICON_DP = 24.dp
internal val CONTROL_BORDER_DP = 1.dp
internal val CONTROLS_PAD_BOTTOM_DP = 8.dp
internal val ORB_SIZE_DP = 220.dp
internal val COUNTDOWN_HEIGHT_DP = 3.dp
internal val SPAN_PAD_X_DP = 12.dp
internal val SPAN_PAD_Y_DP = 8.dp
internal val SPAN_GAP_DP = 4.dp
internal val SPAN_ICON_DP = 14.dp
internal val APPROVE_PAD_X_DP = 22.dp
internal val APPROVE_PAD_Y_DP = 12.dp
internal val APPROVAL_BORDER_DP = 1.dp
internal val DETAIL_MAX_HEIGHT_DP = 180.dp

internal const val TRANSCRIPT_MAX_LINES = 2
internal const val TRANSCRIPT_FADE_ALPHA = 0.45f
internal const val MAX_STATUS_LINES = 3
internal const val STATUS_MAX_LINES = 2
internal const val STATUS_ALPHA = 0.8f
internal const val APPROVAL_TITLE_MAX_LINES = 2
internal const val DETAIL_MAX_CHARS = 800
internal const val NOTICE_BORDER_ALPHA = 0.5f
internal const val APPROVAL_BORDER_ALPHA = 0.55f
internal const val HANGUP_FILL_ALPHA = 0.12f
internal const val ROOM_EPSILON = 0.01f
internal const val LIVE_FRAME_SCALE_BASE = 0.15f
internal const val LIVE_FRAME_SCALE_GAIN = 0.85f
internal const val LIVE_FRAME_BORDER_ALPHA = 0.6f
