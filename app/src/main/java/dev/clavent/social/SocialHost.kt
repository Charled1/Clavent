package dev.clavent.social

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.notify.NotificationChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.concurrent.thread

/** How one account stands on the page. */
data class AccountState(
    val name: String? = null,
    val signingIn: Boolean = false,
    val trouble: SocialTrouble? = null,
)

/** The posts and accounts on this phone: the desk, its notices and its one alarm, and the sign-ins under way. */
class SocialHost(
    private val app: ClaventApp,
    private val http: SocialHttp = SocialWire,
) : SocialPhone {
    private val tokens = SocialTokens(app.secrets)
    private val auth = SocialAuth(http)
    private val book = SocialBook(File(app.filesDir, "social.json"))
    private val sender = OfficialSender(http)
    private val signing = java.util.concurrent.ConcurrentHashMap<Network, SignIn>()

    val desk = SocialDesk(book, tokens::get, { post, token -> sender.send(post, renewed(post.network, token)) }, this, { app.hold.since.value != null }, opens = SocialApps::opens)

    private val _accounts = MutableStateFlow(Network.entries.associateWith { AccountState(tokens.get(it)?.name) })
    val accounts: StateFlow<Map<Network, AccountState>> = _accounts

    private val _posts = MutableStateFlow(book.state())
    val posts: StateFlow<SocialState> = _posts

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            runCatching { desk.recover() }.onFailure { DiagLog.error("social", "start failed", it) }
            app.hold.since.collect { look() }
        }
    }

    fun look() {
        runCatching { desk.look() }.onFailure { DiagLog.error("social", "look failed", it) }
        _posts.value = book.state()
    }

    /** Every change of the page and the notices goes through here, away from the main thread. */
    fun act(what: SocialDesk.() -> Unit) {
        app.scope.launch(Dispatchers.IO) {
            runCatching { desk.what() }.onFailure { DiagLog.error("social", "change failed", it) }
            _posts.value = book.state()
        }
    }

    /** Opens the network's page in the phone's own browser; the answer comes to [OauthReturnActivity] or the loopback door. */
    fun signIn(
        n: Network,
        open: (String) -> Unit,
    ) {
        app.scope.launch(Dispatchers.IO) {
            note(n) { it.copy(signingIn = true, trouble = null) }
            try {
                if (SocialApps.doors(n)?.loopback == true) {
                    LoopbackDoor().use { door ->
                        val sign = auth.begin(n, SocialApps.client(n).orEmpty(), door.redirect)
                        withContext(Dispatchers.Main) { open(sign.page) }
                        val back = door.await(app.getString(R.string.social_back)) ?: throw SocialException(SocialTrouble.DENIED)
                        keep(n, auth.finish(sign, back))
                    }
                } else {
                    val sign = auth.begin(n, SocialApps.client(n).orEmpty())
                    signing[n] = sign
                    withContext(Dispatchers.Main) { open(sign.page) }
                }
            } catch (e: SocialException) {
                note(n) { it.copy(signingIn = false, trouble = e.why) }
            } catch (_: java.io.IOException) {
                note(n) { it.copy(signingIn = false, trouble = SocialTrouble.NETWORK) }
            }
        }
    }

    /** The browser came back to the app's own link. Only a sign-in begun here and still open takes the answer. */
    fun returned(link: String) {
        app.scope.launch(Dispatchers.IO) {
            for ((n, sign) in signing.toMap()) {
                try {
                    keep(n, auth.finish(sign, link))
                    signing.remove(n)
                    return@launch
                } catch (e: SocialException) {
                    // The answer may belong to another sign-in under way.
                    note(n) { it.copy(signingIn = false, trouble = e.why) }
                } catch (_: java.io.IOException) {
                    note(n) { it.copy(signingIn = false, trouble = SocialTrouble.NETWORK) }
                }
            }
        }
    }

    /**
     * YouTube goes with a Google account that is already on this phone: Android itself shows Google's question, so there is no
     * browser and no app id here. Google must know this app's signature first, else it says no.
     */
    fun google(
        activity: android.app.Activity,
        name: String,
    ) {
        note(Network.YOUTUBE) { it.copy(signingIn = true, trouble = null) }
        val accounts = android.accounts.AccountManager.get(app)
        accounts.getAuthToken(android.accounts.Account(name, GOOGLE), YOUTUBE_RIGHT, null, activity, { answer ->
            app.scope.launch(Dispatchers.IO) {
                try {
                    val key = answer.result.getString(android.accounts.AccountManager.KEY_AUTHTOKEN) ?: throw SocialException(SocialTrouble.DENIED)
                    keep(Network.YOUTUBE, SocialToken(key, name = name))
                } catch (_: android.accounts.OperationCanceledException) {
                    note(Network.YOUTUBE) { it.copy(signingIn = false, trouble = SocialTrouble.DENIED) }
                } catch (_: android.accounts.AuthenticatorException) {
                    note(Network.YOUTUBE) { it.copy(signingIn = false, trouble = SocialTrouble.SETUP) }
                } catch (e: SocialException) {
                    note(Network.YOUTUBE) { it.copy(signingIn = false, trouble = e.why) }
                } catch (_: java.io.IOException) {
                    note(Network.YOUTUBE) { it.copy(signingIn = false, trouble = SocialTrouble.NETWORK) }
                }
            }
        }, null)
    }

    /** Google's keys last an hour; the phone gives a new one without asking while the user's yes stands. */
    private fun fromPhone(token: SocialToken): SocialToken {
        val accounts = android.accounts.AccountManager.get(app)
        accounts.invalidateAuthToken(GOOGLE, token.access)
        val key =
            try {
                accounts.blockingGetAuthToken(android.accounts.Account(token.name, GOOGLE), YOUTUBE_RIGHT, true)
            } catch (_: android.accounts.OperationCanceledException) {
                null
            } catch (_: android.accounts.AuthenticatorException) {
                null
            } ?: throw SocialException(SocialTrouble.ENDED)
        return SocialToken(key, name = token.name).also { tokens.put(Network.YOUTUBE, it) }
    }

    fun giveUp(n: Network) {
        signing.remove(n)
        note(n) { it.copy(signingIn = false) }
    }

    fun signOut(n: Network) {
        app.scope.launch(Dispatchers.IO) {
            tokens.put(n, null)
            note(n) { AccountState() }
            look()
        }
    }

    private fun keep(
        n: Network,
        token: SocialToken,
    ) {
        tokens.put(n, token)
        note(n) { AccountState(token.name) }
        look()
    }

    @Synchronized
    private fun renewed(
        n: Network,
        token: SocialToken,
    ): SocialToken =
        try {
            if (n == Network.YOUTUBE) fromPhone(tokens.get(n) ?: token) else auth.fresh(n, SocialApps.client(n).orEmpty(), tokens.get(n) ?: token)?.also { tokens.put(n, it) } ?: tokens.get(n) ?: token
        } catch (e: SocialException) {
            if (e.why == SocialTrouble.ENDED) {
                tokens.put(n, null)
                note(n) { AccountState(trouble = SocialTrouble.ENDED) }
            }
            throw e
        } catch (e: java.io.IOException) {
            // The post itself has not left.
            throw SocialException(SocialTrouble.NETWORK, e)
        }

    private fun note(
        n: Network,
        edit: (AccountState) -> AccountState,
    ) {
        _accounts.value = _accounts.value + (n to edit(_accounts.value[n] ?: AccountState()))
    }

    // What the desk wants from the phone.

    override fun ask(post: Post) = show(post, app.getString(R.string.social_ask_title, post.network.title))

    override fun lay(post: Post) = show(post, app.getString(R.string.social_ready_title, post.network.title))

    override fun tell(
        post: Post,
        at: Long,
    ) = show(post, app.getString(R.string.social_tell_title, post.network.title, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))), stop = true)

    override fun clear(post: Post) {
        app.getSystemService(NotificationManager::class.java)?.cancel(post.id, NOTICE)
    }

    @SuppressLint("ScheduleExactAlarm")
    override fun wake(at: Long?) {
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        val wake = send(SocialReceiver.LOOK, null)
        when {
            at == null -> alarms.cancel(wake)
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S || alarms.canScheduleExactAlarms() ->
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
        }
    }

    override fun record(
        post: Post,
        ok: Boolean,
    ) = app.audit.write(
        "dsh session=social tool=social_post ${if (ok) "ALLOW" else "DENY"} via=${if (post.link == null && ok) "user" else "auto"} detail=${post.network.title}: ${post.text.take(LINE)}",
    )

    private fun show(
        post: Post,
        title: String,
        stop: Boolean = false,
    ) {
        if (app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED && android.os.Build.VERSION.SDK_INT >= 33) return
        NotificationChannels.ensure(app)
        val open =
            PendingIntent.getActivity(
                app,
                post.id.hashCode(),
                PostActivity.of(app, post.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val public = NotificationCompat.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_stat_clavent).setContentTitle(title).build()
        val b =
            NotificationCompat.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_stat_clavent).setContentTitle(title).setContentText(post.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(post.text)).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(public)
                .setContentIntent(open).setOnlyAlertOnce(true).setAutoCancel(!stop)
        // Stopping is safe for anybody who holds the phone; letting the agent post is not, so that choice stands behind the lock.
        if (stop) b.addAction(0, app.getString(R.string.social_stop), send(SocialReceiver.STOP, post.id))
        app.getSystemService(NotificationManager::class.java)?.notify(post.id, NOTICE, b.build())
    }

    private fun send(
        what: String,
        id: String?,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            app,
            id.hashCode(),
            Intent(app, SocialReceiver::class.java).setAction(what).putExtra(SocialReceiver.ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /**
     * X's own page for a filled-in post, in the phone's browser, where the user is signed in and presses "Post".
     * The browser is named, or the X app would take the link; the page takes words and links, no picture.
     */
    private fun inBrowser(post: Post): Intent {
        val page = Intent(Intent.ACTION_VIEW, Uri.parse(SocialApps.xPage(post.text))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val any = app.packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE), 0)
        return page.setPackage(any?.activityInfo?.packageName?.takeIf { it != "android" })
    }

    /** The network's own app with the post filled in; the user presses "Paylaş" there. */
    fun handOver(post: Post): Intent {
        val file = post.media?.let(::File)?.takeIf { it.isFile }
        if (post.network == Network.X && file == null) return inBrowser(post)
        val send =
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, post.text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (file == null) {
            send.type = "text/plain"
        } else {
            val uri = shared(file)
            send.setDataAndType(null, android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "image/*")
            send.putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri(null, uri)
        }
        val there = Intent(send).setPackage(post.network.app)
        return if (there.resolveActivity(app.packageManager) != null) there else Intent.createChooser(send, post.network.title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun shared(file: File): Uri {
        val copy = File(app.cacheDir, "share/${file.name}")
        copy.parentFile?.mkdirs()
        file.copyTo(copy, overwrite = true)
        return FileProvider.getUriForFile(app, "${app.packageName}.files", copy)
    }

    private companion object {
        const val NOTICE = 0x50C1
        const val CHANNEL = "tasks"
        const val LINE = 120
        const val GOOGLE = "com.google"
        const val YOUTUBE_RIGHT = "oauth2:https://www.googleapis.com/auth/youtube.upload"
    }
}

/** The one alarm, "Durdur", and boot / app update (both clear the alarm). Not exported. */
class SocialReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val host = (context.applicationContext as? ClaventApp)?.social ?: return
        val pending = goAsync()
        thread(name = "social") {
            try {
                if (intent.action == STOP) intent.getStringExtra(ID)?.let(host.desk::stop)
                host.look()
            } catch (e: Exception) {
                DiagLog.error("social", "wake failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val LOOK = "dev.clavent.social.LOOK"
        const val STOP = "dev.clavent.social.STOP"
        const val ID = "post"
    }
}
