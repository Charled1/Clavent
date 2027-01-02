package dev.clavent.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.ui.chat.ChatDrawerContent
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.CpTopBar

/** Menü: every place of the app on one page, then the chats with their projects, pins and archive. */
@Composable
internal fun MenuScreen(
    app: ClaventApp,
    onNavigate: (Destination) -> Unit,
    onChat: () -> Unit,
    onNotebook: () -> Unit,
    onInvest: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        CpTopBar(stringResource(R.string.agent_directory))
        ChatDrawerContent(
            app,
            open = true,
            onNavigate = onNavigate,
            onClose = onChat,
            // Kayıt answers "Ne yaptı?"; the technical trace is one tap further inside it.
            onOpenTraces = { onNavigate(Destination.LEDGER) },
            onNotebook = onNotebook,
            page = true,
            onInvest = onInvest,
        )
    }
}
