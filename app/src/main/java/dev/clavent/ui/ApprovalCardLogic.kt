package dev.clavent.ui

import androidx.annotation.StringRes
import dev.clavent.R

/** The verified recipient as the table shows it: the contact label plus its masked number, either alone. */
internal fun approvalRecipientText(
    label: String?,
    masked: String?,
): String? =
    listOfNotNull(
        label?.takeIf { it.isNotBlank() },
        masked?.takeIf { it.isNotBlank() }?.let { "($it)" },
    ).joinToString(" ").takeIf { it.isNotBlank() }

/** One label/value row of the card's table (Stitch 01); a row exists only when its value is real. */
internal data class ApprovalField(
    @StringRes val label: Int,
    val value: String,
)

/** The table rows for app, recipient and effect, in mockup order, skipping every missing value. */
internal fun approvalFields(
    app: String?,
    recipient: String?,
    effect: String?,
): List<ApprovalField> {
    val fields = mutableListOf<ApprovalField>()
    app?.takeIf { it.isNotBlank() }?.let { fields += ApprovalField(R.string.approval_field_app, it) }
    recipient?.takeIf { it.isNotBlank() }?.let { fields += ApprovalField(R.string.approval_field_recipient, it) }
    effect?.takeIf { it.isNotBlank() }?.let { fields += ApprovalField(R.string.approval_field_effect, it) }
    return fields
}
