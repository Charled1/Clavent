package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.BuildConfig
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.support.openStar
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor

/**
 * Settings → About: which build this is, the update check (ADR-0077: while the release-channel constant is empty
 * it says so and stays offline), the pages about the app itself, and the tour and setup flows again.
 */
@Composable
fun AboutPage(
    app: ClaventApp,
    onNavigate: (Destination) -> Unit,
    openPage: (SettingsPage) -> Unit,
) {
    val context = LocalContext.current
    AboutView(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        update = { UpdateCheckSection(app) },
        onTour = {
            app.settings.setTourDone(false)
            app.chat.newChat()
            onNavigate(Destination.CHAT)
        },
        onSetup = { onNavigate(Destination.SETUP) },
        onStar = { openStar(context, app.settings) },
        openPage = openPage,
    )
}

@Composable
internal fun AboutView(
    versionName: String,
    versionCode: Int,
    update: @Composable () -> Unit,
    onTour: () -> Unit,
    onSetup: () -> Unit,
    onStar: () -> Unit,
    openPage: (SettingsPage) -> Unit,
) {
    Column {
        Icon(painterResource(R.drawable.ic_clavent), null, Modifier.padding(top = Space.md).size(56.dp), tint = Color.Unspecified)
        MoneyHeadline(stringResource(R.string.abt_said, installedBaseVersion(versionName)))
        MoneyText(stringResource(R.string.about_build, stringResource(R.string.about_version, versionName), versionCode))
        update()
        PlainDoor(stringResource(R.string.release_notes_title), stringResource(R.string.abt_notes_detail)) { openPage(SettingsPage.RELEASE_NOTES) }
        PlainDoor(stringResource(R.string.privacy_title), stringResource(R.string.abt_privacy_detail)) { openPage(SettingsPage.PRIVACY) }
        PlainDoor(stringResource(R.string.feedback_title), stringResource(R.string.abt_feedback_detail)) { openPage(SettingsPage.FEEDBACK) }
        PlainDoor(stringResource(R.string.coffee_title), stringResource(R.string.abt_coffee_detail)) { openPage(SettingsPage.COFFEE) }
        PlainDoor(stringResource(R.string.licences_title), stringResource(R.string.abt_licences_detail), last = true) { openPage(SettingsPage.LICENSES) }
        PlainActs {
            val tour = stringResource(R.string.about_tour)
            val setup = stringResource(R.string.about_setup)
            MoneyGo(tour, Modifier.searchAnchor(tour), onClick = onTour)
            val star = stringResource(R.string.about_star)
            MoneyGo(setup, Modifier.searchAnchor(setup), onClick = onSetup)
            MoneyGo(star, Modifier.searchAnchor(star), onClick = onStar)
        }
        val parts = stringResource(R.string.about_oss)
        MoneyNote(parts, Modifier.padding(top = Space.md).searchAnchor(parts))
    }
}
