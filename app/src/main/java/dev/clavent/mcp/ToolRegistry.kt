package dev.clavent.mcp

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import dev.clavent.LaunchIntent
import dev.clavent.LaunchNav
import dev.clavent.MainActivity
import dev.clavent.OnScreen
import dev.clavent.R
import dev.clavent.apivault.androidApiTools
import dev.clavent.browser.BrowserActivity
import dev.clavent.decision.DecisionHub
import dev.clavent.media.ForgeBridge
import dev.clavent.navpaths.NavPaths
import dev.clavent.navpaths.NavReplayer
import dev.clavent.navpaths.ScreenView
import dev.clavent.notify.NotificationChannels
import dev.clavent.notify.QuietHours
import dev.clavent.policy.AppAccessStore
import dev.clavent.policy.ApprovalGrants
import dev.clavent.policy.Approvals
import dev.clavent.policy.DeviceGuard
import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.ScreenCounters
import dev.clavent.policy.VerifiedRecipient
import dev.clavent.settings.ProviderSecrets
import dev.clavent.tools.approve.ApproveTool
import dev.clavent.tools.apps.AppOpenScreenTool
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.tools.apps.OpenScreens
import dev.clavent.tools.apps.ScreenOpening
import dev.clavent.tools.apps.appTools
import dev.clavent.tools.calendar.CalendarTool
import dev.clavent.tools.comms.PermissionDeclines
import dev.clavent.tools.comms.PermissionGate
import dev.clavent.tools.comms.commsTools
import dev.clavent.tools.contacts.ContactListTool
import dev.clavent.tools.contacts.ContactsTool
import dev.clavent.tools.files.fileTools
import dev.clavent.tools.keys.KeyAskTool
import dev.clavent.tools.keys.KeyGate
import dev.clavent.tools.keys.KeyPlaces
import dev.clavent.tools.media.MediaProvider
import dev.clavent.tools.media.ScreenSemanticEntry
import dev.clavent.tools.media.mediaTools
import dev.clavent.tools.miniapp.MiniAppStore
import dev.clavent.tools.miniapp.miniappTools
import dev.clavent.tools.notify.NotifReadTool
import dev.clavent.tools.notify.NotificationStore
import dev.clavent.tools.notify.NotifyUserAndroid
import dev.clavent.tools.notify.notifSearchTools
import dev.clavent.tools.notify.notificationAccessOk
import dev.clavent.tools.notify.notifyTools
import dev.clavent.tools.notify.notifyUserTools
import dev.clavent.tools.otp.otpTools
import dev.clavent.tools.screen.AgentScreen
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.tools.screen.ScreenChain
import dev.clavent.tools.screen.ScreenChange
import dev.clavent.tools.screen.ScreenDoTool
import dev.clavent.tools.screen.ScreenSession
import dev.clavent.tools.screen.ScreenToolAudit
import dev.clavent.tools.screen.passwordFillTool
import dev.clavent.tools.screen.screenTools
import dev.clavent.tools.system.ShellTool
import dev.clavent.tools.system.deviceTools
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

class AndroidDeviceGuard(
    private val context: Context,
    private val apps: InstalledApps,
    private val agent: AgentScreen? = null,
) : DeviceGuard {
    // The background display is created "always unlocked": work there continues while the phone is locked.
    override fun isLocked() = agent?.onBackground != true && context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    override fun foregroundApp(): Pair<String?, String?> {
        val pkg = PhoneAccessibilityService.instance?.let { it.appRoot()?.packageName?.toString() ?: it.foregroundPackage }
        return pkg to apps.label(pkg)
    }

    /**
     * ADR-0064 §1: a recipient is verified only when a structured number argument matches a contact-book
     * number (last ten digits). Screen text, notification text and model free text never verify anyone.
     */
    override fun verifiedRecipient(
        tool: String,
        args: JsonObject,
    ): VerifiedRecipient? {
        val raw = recipientNumber(args)
        val granted =
            context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val key = raw?.filter(Char::isDigit)?.takeLast(ApprovalGrants.RECIPIENT_DIGITS)
        val name = if (granted && key != null && key.length >= MIN_NUMBER_DIGITS) contactNameFor(key) else null
        return if (raw != null && name != null) {
            VerifiedRecipient(ApprovalGrants.fingerprint(raw), ApprovalGrants.maskTarget(raw), name)
        } else {
            null
        }
    }

    private fun recipientNumber(args: JsonObject): String? {
        val direct =
            NUMBER_KEYS.firstNotNullOfOrNull {
                (args[it] as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() }
            }
        val uri = (args["uri"] as? JsonPrimitive)?.contentOrNull
        val dialled = uri?.takeIf { it.startsWith("tel:", ignoreCase = true) }?.substringAfter(':')
        return direct ?: dialled
    }

    private fun contactNameFor(digitsKey: String): String? {
        val projection = arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER)
        context.contentResolver.query(Phone.CONTENT_URI, projection, null, null, null)?.use { c ->
            val nameIdx = c.getColumnIndex(Phone.DISPLAY_NAME)
            val numberIdx = c.getColumnIndex(Phone.NUMBER)
            while (c.moveToNext()) {
                val number = c.getString(numberIdx) ?: continue
                val digits = number.filter(Char::isDigit).takeLast(ApprovalGrants.RECIPIENT_DIGITS)
                if (digits == digitsKey) return c.getString(nameIdx)
            }
        }
        return null
    }

    private companion object {
        val NUMBER_KEYS = listOf("number", "phone", "to", "address", "recipient")

        /** A shorter digit key cannot be matched against the contact book safely. */
        const val MIN_NUMBER_DIGITS = 7
    }
}

/** Builds the phone-mcp handler with every tool behind the policy engine. */
object ToolRegistry {
    fun handler(
        context: Context,
        approvals: Approvals,
        disabledGroups: () -> Set<String> = { emptySet() },
        extra: List<PhoneTool> = emptyList(),
        financeExempt: () -> Set<String> = { emptySet() },
        agent: AgentScreen? = null,
        decisions: DecisionHub? = null,
        navPaths: NavPaths? = null,
        /** App passwords (ADR-0042); null leaves `password_fill` out. */
        secrets: ProviderSecrets? = null,
        /** Opens the lock screen for a live turn or task (ADR-0042); null keeps the locked-phone refusal. */
        unlocker: (suspend () -> Boolean)? = null,
        taskCall: (String, String, ToolResult, Boolean) -> Unit = { _, _, _, _ -> },
        /** ADR-0053: lock-screen assistant sessions wait for the owner; null = no gate. */
        ownerGate: (suspend (PhoneTool) -> Boolean)? = null,
        audit: (String) -> Unit = {},
        /** Spec 2026-12-06: an approved screen action found the screen changed (the card area shows it). */
        onScreenChanged: (ScreenChange) -> Unit = {},
        /** Chat providers reused by media_generate_image (ADR-0056 P4); empty leaves that tool keyless. */
        mediaProviders: () -> List<MediaProvider> = { emptyList() },
        /** Explicit user memories for semantic search (ADR-0056 B4); empty leaves that tool with nothing to search. */
        memoryItems: () -> List<Pair<String, String>> = { emptyList() },
        screenImagesAllowed: () -> Boolean = { false },
        /** Recent screen-memory entries for semantic screen search; empty leaves that tool with nothing to search. */
        screenMemoryEntries: () -> List<ScreenSemanticEntry> = { emptyList() },
        /** Every touch of the second screen's chain, right or wrong (its own bar switches it off). */
        chainTouched: (Boolean) -> Unit = {},
        /** ADR-0155: where the app keeps keys, so a missing one is asked for in the chat; null leaves `key_ask` out. */
        keyPlaces: KeyPlaces? = null,
    ): McpHandler {
        val apps = InstalledApps(context)
        val session = ScreenSession(decisions, screenImagesAllowed, apps::label)
        var all: List<PhoneTool> = emptyList()
        var dispatcher: McpHandler? = null
        val tools =
            listOf(
                NotifReadTool(
                    NotificationStore.shared,
                    accessOk = { notificationAccessOk(context) },
                ),
            ) +
                notifyTools(context, NotificationStore.shared, apps::label) +
                notifyUserTools(
                    context,
                    NotifyUserAndroid(
                        iconRes = R.drawable.ic_stat_clavent,
                        openIntent = { ctx ->
                            Intent(ctx, MainActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        },
                        channelNameRes = R.string.channel_tasks,
                        quiet = {
                            QuietHours.active(
                                context.getSharedPreferences(
                                    QuietHours.PREFS,
                                    Context.MODE_PRIVATE,
                                ),
                            )
                        },
                    ),
                    tasksOn = {
                        NotificationChannels.ensure(context)
                        val kind = NotificationChannels.kinds.firstOrNull { it.id == "tasks" }
                        kind != null && NotificationChannels.isOn(context, kind)
                    },
                ) +
                notifSearchTools(NotificationStore.shared) +
                screenTools(context, session, agent) { onScreenChanged(it.copy(appLabel = apps.label(it.pkg))) } +
                appTools(context, apps, session, agent) { ctx, uri, tab ->
                    BrowserActivity.intent(ctx, uri, automated = true, tabId = tab)
                } +
                ScreenDoTool(
                    text = { res, args -> context.getString(res, *args) },
                    read = {
                        agent?.refresh()
                        screenView(session)
                    },
                    call = { n, a -> dispatcher?.call(n, a) ?: failed(ErrorCode.UNAVAILABLE, "Phone tools are not ready") },
                    settle = { PhoneAccessibilityService.instance?.settle() },
                    page = { PhoneAccessibilityService.instance?.listPage() },
                    chain = decisions?.let { d -> ScreenChain(d::chainOn, d::describedTarget) { right -> if (d.chainOn()) chainTouched(right) } },
                ) +
                listOf(
                    ShellTool(agent),
                    ApproveTool { res, arg -> if (arg == null) context.getString(res) else context.getString(res, arg) },
                    CalendarTool(context),
                    ContactsTool(context),
                    ContactListTool(context),
                    UndoTool(UndoLedger.shared) { n, a -> dispatcher?.call(n, a) ?: failed(ErrorCode.UNAVAILABLE, "Phone tools are not ready") },
                ) +
                deviceTools(context, { all }, disabledGroups) +
                fileTools(context) +
                mediaTools(
                    context,
                    ForgeBridge,
                    mediaProviders,
                    memoryItems = memoryItems,
                    screenEntries = screenMemoryEntries,
                ) +
                otpTools() +
                commsTools(context) +
                listOfNotNull(
                    secrets?.let { passwordFillTool(it, financeExempt, session, apps::label, agent, audit) { res, args -> context.getString(res, *args) } },
                ) +
                miniappTools(
                    MiniAppStore(
                        File(context.filesDir, "apps"),
                        File(context.filesDir, "home/workspace/apps"),
                    ),
                    { toolName -> all.firstOrNull { it.name == toolName } },
                ) { res, arg ->
                    if (arg == null) context.getString(res) else context.getString(res, arg)
                } +
                extra + listOfNotNull(keyPlaces?.let(::KeyAskTool)) + apiTools(context, secrets, audit) + appOpenScreenTools(context)
        all = tools
        val handler =
            McpHandler(
                tools,
                PolicyEngine(
                    AndroidDeviceGuard(context, apps, agent),
                    approvals,
                    disabledGroups,
                    financeExempt,
                    unlocker = unlocker,
                    ownerGate = ownerGate,
                    appAccess = AppAccessStore.shared(context)::level,
                    lacking = { tool, args ->
                        PermissionGate.lacking(context, tool.name, tool.risk == Risk.READ)
                            ?: keyPlaces?.let { KeyGate.lacking(it, PermissionDeclines.of(context), tool.name, args) }
                    },
                ),
                pendingWrites = PendingWrites(File(context.noBackupFilesDir, "pending-writes")),
                retryText = { context.getString(R.string.retry_unknown_title) to context.getString(R.string.retry_unknown_detail) },
                stoppedText = { context.getString(R.string.pause_stopped_result) },
                taskCall = taskCall,
                observer =
                    navPaths?.let { nav ->
                        CallObserver { n, a, r, t, f ->
                            val screen = session.last
                            val target = session.takeTarget()
                            nav.recorder.onCall(n, a, r, t, f, target?.let { it.pkg to it.node }, screen?.packageName, screen?.nodes.orEmpty(), target?.screen)
                        }
                    },
            )
        navPaths?.attach(
            NavReplayer(
                read = { screenView(session) },
                call = handler::call,
            ),
        )
        ToolRisks.provider = { name -> all.firstOrNull { it.name == name }?.risk }
        ScreenCounters.attach(context.filesDir)
        ScreenToolAudit.sink = audit
        readScreen = {
            agent?.refresh()
            screenView(session)
        }
        dispatcher = handler.also { liveHandler = it }
        return handler
    }

    /**
     * Starts the main screen at [screenId] for `app_open_screen` and waits until it is in front; one more start when the
     * first did not bring it (device report t28: the first call said "opened" over a chat that stayed). The
     * intent carries the screen as an `clavent://open/<screen>` link (built only for allowlisted ids),
     * so a Settings sub-page such as MCP and skills survives — the tab extra alone only named
     * SETTINGS and dropped the page.
     */
    private suspend fun openMainScreen(
        context: Context,
        screenId: String,
    ): ScreenOpening {
        val link = LaunchNav.openScreenLink(screenId) ?: return ScreenOpening.FAILED
        val tab = OpenScreens.destinationName(screenId) ?: return ScreenOpening.FAILED
        val want = LaunchNav.resolve(LaunchIntent(link, tab, null, allowNewChat = true, budgetTab = 0, proposalRaw = null))
        repeat(2) {
            if (!startMainScreen(context, link, tab)) return ScreenOpening.FAILED
            val seen =
                withTimeoutOrNull(SCREEN_WAIT_MS) {
                    while (!OnScreen.shows(want)) delay(SCREEN_LOOK_MS)
                    true
                }
            if (seen == true) return ScreenOpening.SHOWN
        }
        return ScreenOpening.ASKED
    }

    private fun startMainScreen(
        context: Context,
        link: String,
        tab: String,
    ): Boolean =
        runCatching {
            val intent =
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(link),
                    context,
                    MainActivity::class.java,
                )
            intent.putExtra(MainActivity.EXTRA_TAB, tab)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)

    /** What the screen shows now, for the route replayer and `screen_do`; null while the accessibility service is off. */
    private fun screenView(session: ScreenSession): ScreenView? =
        PhoneAccessibilityService.instance?.let { s ->
            session.read(s).let { ScreenView(it.packageName, it.nodes, it.ids) }
        }

    /** ADR-0067: the BYOK API-vault tools; empty unless the caller wired the secret store. */
    private fun apiTools(
        context: Context,
        secrets: ProviderSecrets?,
        audit: (String) -> Unit,
    ): List<PhoneTool> = secrets?.let { androidApiTools(context, it, audit) }.orEmpty()

    private const val SCREEN_WAIT_MS = 2_000L
    private const val SCREEN_LOOK_MS = 100L

    private fun appOpenScreenTools(context: Context): List<PhoneTool> = listOf(AppOpenScreenTool { openMainScreen(context, it) })

    /**
     * The running phone-mcp handler, set by every [handler] build. In-app taps (a notification draft's reply or
     * reminder, a bulk undo) dispatch through it, so they meet the same PolicyEngine path as model calls. Null
     * before the first build; every rebuild replaces it.
     */
    @Volatile
    var liveHandler: McpHandler? = null
        private set

    /** The screen as [liveHandler]'s next step will meet it, for a tool that walks a way of its own (ADR-0113). */
    @Volatile
    var readScreen: suspend () -> ScreenView? = { null }
        private set
}
