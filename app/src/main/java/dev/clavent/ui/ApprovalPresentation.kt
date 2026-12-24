package dev.clavent.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import dev.clavent.R
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.GrantSpan
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay

internal data class ApprovalPresentation(
    val title: String,
    val options: List<GrantSpan>,
    val biometric: Boolean,
    val quietable: Boolean,
)

internal fun approvalPresentation(
    p: ApprovalCenter.Pending,
    kind: ApprovalKind = ApprovalLook.kind(p.tool),
): ApprovalPresentation =
    ApprovalPresentation(
        p.title,
        p.options,
        ApprovalLook.needsBiometric(kind),
        ApprovalLook.quietable(kind),
    )

@OptIn(ExperimentalCoroutinesApi::class)
internal fun confirmedApproval(answer: Deferred<Boolean>): Boolean =
    answer.isCompleted && !answer.isCancelled && runCatching { answer.getCompleted() }.getOrDefault(false)

/** Keep the policy-owned pending object intact. A disappearing or expired request is not an approval. */
@Composable
internal fun SharedApproval(
    pending: ApprovalCenter.Pending?,
    approvals: ApprovalCenter,
    dialog: Boolean = false,
    onAppAccess: AppAccessOpener? = null,
) {
    var previous by remember { mutableStateOf<ApprovalCenter.Pending?>(null) }
    var approved by remember { mutableStateOf(false) }
    LaunchedEffect(pending?.id) {
        approved = pending == null && previous?.answer?.let(::confirmedApproval) == true
        previous = pending
        if (approved) {
            delay(ACK_MS)
            approved = false
        }
    }
    if (pending == null && !approved) return
    val card: @Composable () -> Unit = {
        if (pending != null) {
            key(pending.id) { ApprovalCard(pending, approvals, onAppAccess) }
        } else {
            ApprovalPanel {
                Text(stringResource(R.string.approval_confirmed), color = Cp.colors.success)
            }
        }
    }
    if (dialog) {
        Dialog(onDismissRequest = { pending?.let { approvals.resolve(it.id, false) } }) {
            Surface(shape = Radius.lg, color = Cp.colors.bgLayer1) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { card() }
            }
        }
    } else {
        card()
    }
}

private const val ACK_MS = 1_200L
