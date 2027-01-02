package dev.clavent.sports

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.notify.NotificationChannels
import dev.clavent.notify.QuietHours
import dev.clavent.proactive.CardSource
import dev.clavent.proactive.Kinds
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.ProactiveFeed
import dev.clavent.proactive.Route
import dev.clavent.sports.ui.offName
import dev.clavent.sports.ui.periodClock
import dev.clavent.ui.nav.Destination
import java.time.Instant

/**
 * ADR-0046: posts sports alerts on "sports" (silent in quiet hours) and keeps the live score on the lock screen on
 * "sports_live". The favourite team's alerts also go to the Proactive feed as cards, outside the daily budget.
 */
class SportsNotifier(
    private val context: Context,
    private val feed: ProactiveFeed,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    init {
        NotificationChannels.ensure(context)
    }

    fun post(a: Alert) {
        val text = text(a)
        if (!a.updateOnly && a.team && Kinds.SPORT_TEAM !in feed.muted()) {
            val prompt =
                if (a.kind == AlertKind.RANK) {
                    context.getString(R.string.sports_rank_prompt, a.teamName.orEmpty())
                } else {
                    a.game?.let { context.getString(R.string.sports_ask_prompt, it.home.name, it.away.name) }
                }
            feed.add(ProactiveCard("sport:${a.key}", CardSource.RULE, Kinds.SPORT_TEAM, a.teamName ?: context.getString(R.string.sports_title), text, prompt, clock(), Route.NOTIFY))
        }
        notify(a.key, a.teamName ?: context.getString(R.string.sports_title), text, a.updateOnly)
    }

    fun sourceNotice(
        league: League,
        failed: Boolean,
    ) {
        val title = context.getString(R.string.sports_title)
        val text = context.getString(if (failed) R.string.sports_feed_failed else R.string.sports_feed_changed, league.name)
        val key = "source:${league.id}"
        val prompt = context.getString(if (failed) R.string.sports_feed_repair else R.string.sports_feed_restore, league.name)
        if (Kinds.SPORT_TEAM !in feed.muted()) {
            feed.add(ProactiveCard(key, CardSource.RULE, Kinds.SPORT_TEAM, title, text, prompt, clock(), Route.NOTIFY))
        }
        notify(key, title, text)
    }

    private fun notify(
        key: String,
        title: String,
        text: String,
        update: Boolean = false,
    ) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        if (update && manager()?.activeNotifications?.none { it.tag == TAG && it.id == key.hashCode() } != false) return
        val quiet = QuietHours.active(context.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE))
        val n =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setSilent(quiet || update)
                .setAutoCancel(true)
                .setContentIntent(open(REQUEST_ALERT))
                .build()
        runCatching { manager()?.notify(TAG, key.hashCode(), n) }.onFailure { DiagLog.error(TAG, "notify", it) }
    }

    /** Shows, updates or (with null) removes the lock-screen live card. */
    fun lock(
        g: Game?,
        hub: SportsHub,
    ) {
        val m = manager() ?: return
        if (g == null || !NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            m.cancel(TAG, LOCK_ID)
            return
        }
        val n =
            NotificationCompat.Builder(context, CHANNEL_LIVE)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(SportsWatch.score(g))
                .setContentText(listOfNotNull(periodClock(g) { id, args -> context.getString(id, *args) }.ifBlank { null }, hub.leagueName(g.leagueId)).joinToString(" · "))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(open(REQUEST_LIVE))
                .build()
        runCatching { m.notify(TAG, LOCK_ID, n) }.onFailure { DiagLog.error(TAG, "lock", it) }
    }

    fun text(a: Alert): String {
        val g = a.game
        val score = listOfNotNull(g?.let(SportsWatch::score), a.event?.clock?.takeIf { it.isNotBlank() }, a.event?.player).joinToString(" · ")
        return when (a.kind) {
            AlertKind.SOON -> context.getString(R.string.sports_alert_soon, g?.home?.name, g?.away?.name, (((g?.start ?: 0) - clock()) / 60_000).toInt().coerceAtLeast(0))
            AlertKind.GOAL_FOR -> context.getString(R.string.sports_alert_goal_for, a.teamName, score)
            AlertKind.GOAL_AGAINST -> context.getString(R.string.sports_alert_goal_against, a.teamName, score)
            AlertKind.GOAL -> context.getString(R.string.sports_alert_goal, score)
            AlertKind.RED_CARD -> {
                val carded = if (a.event?.teamId == g?.home?.teamId) g?.home?.name else g?.away?.name
                context.getString(R.string.sports_alert_red, carded, score)
            }
            AlertKind.HALF_TIME -> context.getString(R.string.sports_watch_half) + " · " + score
            AlertKind.FULL_TIME -> context.getString(R.string.sports_alert_full, score)
            AlertKind.OFF -> {
                val word = g?.off?.let { context.getString(offName(it)) }.orEmpty()
                context.getString(R.string.sports_alert_off, g?.home?.name, g?.away?.name, word)
            }
            AlertKind.QUARTER_END -> context.getString(R.string.sports_alert_quarter, a.period ?: 0, score)
            AlertKind.CLOSE_FINISH -> context.getString(R.string.sports_alert_close, g?.clock.orEmpty(), score)
            AlertKind.OVERTIME -> context.getString(R.string.sports_alert_overtime, score)
            AlertKind.SET_END -> context.getString(R.string.sports_alert_set, a.period ?: 0, score)
            AlertKind.TIE_BREAK -> context.getString(R.string.sports_alert_tiebreak, score)
            AlertKind.RANK -> {
                val (old, now) = a.rank ?: (0 to 0)
                context.getString(if (now < old) R.string.sports_alert_rank_up else R.string.sports_alert_rank_down, a.teamName, old, now)
            }
        }
    }

    private fun manager() = context.getSystemService(NotificationManager::class.java)

    private fun open(request: Int) =
        PendingIntent.getActivity(
            context,
            request,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, Destination.SPORTS.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private companion object {
        const val CHANNEL = "sports"
        const val CHANNEL_LIVE = "sports_live"
        const val TAG = "SportsNotifier"
        const val LOCK_ID = 1
        const val REQUEST_ALERT = 7461
        const val REQUEST_LIVE = 7462
    }
}

/** One watcher round: today's board, the favourites' tables (not while their game is live), alerts, the lock card. */
class SportsWatcher(
    private val hub: SportsHub,
    kv: Kv,
    private val notifier: SportsNotifier,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Gece tasarımı B: the favourite's game for the status notification (null: none today). */
    private val onDash: (Game?) -> Unit = {},
    /** True while the status notification shows the match: the separate live card then stays away. */
    private val dashOwnsMatch: () -> Boolean = { false },
) {
    private companion object {
        /** A game was live when its source stopped answering. */
        const val RETRY_MS = 5 * 60_000L

        /** By four in the morning last night's games are over. */
        const val NIGHT_ENDS = 4
    }

    private val tables = mutableMapOf<Sport, Standings>()
    private val watch = SportsWatch(hub.prefs, kv, clock) { tables[it] }

    /** Returns how long to wait before the next round. */
    suspend fun tick(): Long {
        if (hub.prefs.visibleSports().isEmpty()) {
            notifier.lock(null, hub)
            onDash(null)
            return SportsWatch.nextDelay(emptyList(), clock())
        }
        val today = hub.board()
        // A game that began last night may still be on after midnight: its goals and its end belong to the user too.
        val yesterday = hub.today().minusDays(1)
        val hour = Instant.ofEpochMilli(clock()).atZone(hub.zone).hour
        val late = hour < NIGHT_ENDS && hub.known(yesterday).any { it.state != GameState.POST && it.start < clock() }
        val night = if (late) hub.board(yesterday) else null
        val seen = today.games.map { it.leagueId to it.id }.toSet()
        val board =
            if (night == null) {
                today
            } else {
                today.copy(games = night.games.filter { (it.leagueId to it.id) !in seen } + today.games, stale = today.stale + night.stale)
            }
        // An old score must not ring or stay on the lock screen as if it were live; the leagues that answered go on.
        val games = board.games.filter { it.leagueId !in board.stale }
        tables.clear()
        hub.favorites().forEach { f ->
            val league = hub.leagueById(f.leagueId) ?: return@forEach
            val live = games.any { it.state == GameState.LIVE && it.has(f.id) }
            if (!live && hub.covers(league)) {
                hub.watchStandings(league)?.let { table ->
                    val rows = (tables[league.sport]?.rows.orEmpty() + table.rows).distinctBy { it.teamId }
                    tables[league.sport] = table.copy(rows = rows)
                }
            }
        }
        watch.step(games).forEach(notifier::post)
        onDash(watch.dashGame(games))
        notifier.lock(if (dashOwnsMatch()) null else watch.lockGame(games), hub)
        // Live polling shares the screen's budget and hub cache: one fetch serves both, and
        // the interval follows what is left of the day instead of a fixed two minutes.
        return if (games.any { it.state == GameState.LIVE }) {
            hub.liveIntervalMs(games, 2 * SportsHub.LIVE_TTL) ?: SportsBudget.PAUSED_RECHECK_MS
        } else if (board.stale.isNotEmpty() && board.games.any { it.state == GameState.LIVE }) {
            RETRY_MS
        } else {
            SportsWatch.nextDelay(games, clock())
        }
    }
}
