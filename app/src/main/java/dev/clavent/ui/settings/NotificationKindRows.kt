package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.notify.NotifyKind
import dev.clavent.ui.theme.searchAnchor

/** One kind and whether Android lets it through; only Android's own page can change that, so the line opens it. */
@Composable
internal fun KindRow(
    k: NotifyKind,
    on: Boolean,
    last: Boolean = false,
    onOpen: () -> Unit,
) {
    val desc = stringResource(k.desc)
    Column(Modifier.searchAnchor(stringResource(k.name))) {
        MoneyLine(
            stringResource(k.name),
            if (k.id == "approvals") desc + "\n" + stringResource(R.string.notify_cannot_off) else desc,
            action = stringResource(if (on) R.string.notify_on else R.string.notify_off),
            onAction = onOpen,
            onClick = onOpen,
            last = last,
        )
    }
}
