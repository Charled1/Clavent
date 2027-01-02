package dev.clavent.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.chat.AppTour
import dev.clavent.ui.chat.tourSpot
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

/** The four places that are always one tap away. */
enum class MainTab(val label: Int) {
    HOME(R.string.tab_home),
    CHAT(R.string.tab_talk),
    AGENTS(R.string.tab_agents),
    LEDGER(R.string.nav_ledger),
}

/** Which tab a place belongs to; null = the bar steps aside. An empty chat is the home. */
fun tabOf(
    shown: Destination,
    emptyChat: Boolean,
): MainTab? =
    when (shown) {
        Destination.CHAT, Destination.TODAY -> if (emptyChat) MainTab.HOME else MainTab.CHAT
        Destination.MENU -> MainTab.CHAT
        Destination.CREW, Destination.AREAS -> MainTab.AGENTS
        Destination.LEDGER -> MainTab.LEDGER
        else -> null
    }

@Composable
fun BottomBar(
    now: MainTab,
    onPick: (MainTab) -> Unit,
) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md).selectableGroup()) {
        MainTab.entries.forEach { tab ->
            val on = tab == now
            Column(
                Modifier.weight(1f).then(if (tab == MainTab.AGENTS) Modifier.tourSpot(AppTour.Stop.MENU) else Modifier).selectable(on, role = Role.Tab) { onPick(tab) }.heightIn(min = Space.touch),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(tab.label),
                    Modifier.padding(top = Space.md, bottom = Space.sm),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) c.labelPrimary else c.labelSecondary,
                    maxLines = 1,
                )
                Box(Modifier.fillMaxWidth().height(3.dp).background(if (on) c.accent else Color.Transparent))
            }
        }
    }
}
