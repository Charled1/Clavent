package dev.clavent.katki

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.github.ContributionWords
import dev.clavent.github.Contributions
import dev.clavent.github.GithubTokens
import dev.clavent.github.Prepared
import dev.clavent.github.RepoWire
import dev.clavent.github.contributionTools
import dev.clavent.mcp.PhoneTool
import dev.clavent.update.UpdateChannel
import kotlinx.coroutines.delay

/** The way a fix takes from this phone to the project: the user's own sign-in, their eyes on every line, the owner's merge. */
internal fun contributionTools(app: ClaventApp): List<PhoneTool> {
    val desk =
        Contributions(
            UpdateChannel.REPO,
            RepoWire,
            token = {
                app.github.check()
                GithubTokens(app.secrets).get()?.takeIf { it.login.isNotBlank() }?.let { it.access to it.login }
            },
            pause = { delay(it) },
            holdsSecret = { text -> app.secrets.names("").any { name -> app.secrets.get(name)?.let { it.length in KEY_LENGTH && it in text } == true } },
        )
    val words =
        object : ContributionWords {
            override fun title(p: Prepared) = app.getString(R.string.contribute_ask)

            override fun detail(p: Prepared) =
                app.getString(R.string.contribute_facts, p.proposal.title, p.login, p.proposal.edits.map { it.path }.distinct().size, "github.com/${UpdateChannel.REPO}") +
                    "\n\n" + p.proposal.why + "\n\n" + p.lines + "\n\n" + app.getString(R.string.contribute_owner)
        }
    return contributionTools(desk, words)
}

/** A key or password; what is longer is a record of its own form, not something that could stand in a line of code. */
private val KEY_LENGTH = 6..500
