package dev.clavent.mcp

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.Phone
import dev.clavent.policy.ApprovalGrants
import dev.clavent.policy.Approvals
import dev.clavent.policy.DeviceGuard
import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.VerifiedRecipient
import dev.clavent.tools.approve.ApproveTool
import dev.clavent.tools.apps.ScreenOpening
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.tools.apps.appTools
import dev.clavent.tools.notify.NotifReadTool
import dev.clavent.tools.notify.NotificationStore
import dev.clavent.tools.notify.notifSearchTools
import dev.clavent.tools.notify.notificationAccessOk
import dev.clavent.tools.notify.notifyTools
import dev.clavent.tools.notify.notifyUserTools
import dev.clavent.tools.screen.AgentScreen
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.tools.screen.ScreenSession
import dev.clavent.tools.screen.screenTools
import dev.clavent.tools.system.ShellTool
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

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
        decisions: dev.clavent.decision.DecisionHub? = null,
        navPaths: dev.clavent.navpaths.NavPaths? = null,
        /** App passwords (ADR-0042); null leaves `password_fill` out. */
        secrets: dev.clavent.settings.ProviderSecrets? = null,
        /** Opens the lock screen for a live turn or task (ADR-0042); null keeps the locked-phone refusal. */
        unlocker: (suspend () -> Boolean)? = null,
        taskCall: (String, String, dev.clavent.mcp.ToolResult, Boolean) -> Unit = { _, _, _, _ -> },
        /** ADR-0053: lock-screen assistant sessions wait for the owner; null = no gate. */
        ownerGate: (suspend (PhoneTool) -> Boolean)? = null,
        audit: (String) -> Unit = {},
        /** Spec 2026-12-06: an approved screen action found the screen changed (the card area shows it). */
        onScreenChanged: (dev.clavent.tools.screen.ScreenChange) -> Unit = {},
        /** Chat providers reused by media_generate_image (ADR-0056 P4); empty leaves that tool keyless. */
        mediaProviders: () -> List<dev.clavent.tools.media.MediaProvider> = { emptyList() },
        /** Explicit user memories for semantic search (ADR-0056 B4); empty leaves that tool with nothing to search. */
        memoryItems: () -> List<Pair<String, String>> = { emptyList() },
        screenImagesAllowed: () -> Boolean = { false },
        /** Recent screen-memory entries for semantic screen search; empty leaves that tool with nothing to search. */
        screenMemoryEntries: () -> List<dev.clavent.tools.media.ScreenSemanticEntry> = { emptyList() },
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
                    dev.clavent.tools.notify.NotifyUserAndroid(
                        iconRes = dev.clavent.R.drawable.ic_stat_clavent,
                        openIntent = { ctx ->
                            android.content.Intent(ctx, dev.clavent.MainActivity::class.java)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        },
                        channelNameRes = dev.clavent.R.string.channel_tasks,
                        quiet = {
                            dev.clavent.notify.QuietHours.active(
                                context.getSharedPreferences(
                                    dev.clavent.notify.QuietHours.PREFS,
                                    Context.MODE_PRIVATE,
                                ),
                            )
                        },
                    ),
                    tasksOn = {
                        dev.clavent.notify.NotificationChannels.ensure(context)
                        val kind = dev.clavent.notify.NotificationChannels.kinds.firstOrNull { it.id == "tasks" }
                        kind != null && dev.clavent.notify.NotificationChannels.isOn(context, kind)
                    },
                ) +
                notifSearchTools(NotificationStore.shared) +
                screenTools(context, session, agent) { onScreenChanged(it.copy(appLabel = apps.label(it.pkg))) } +
                appTools(context, apps, session, agent) { ctx, uri, tab ->
                    dev.clavent.browser.BrowserActivity.intent(ctx, uri, automated = true, tabId = tab)
                } +
                dev.clavent.tools.screen.ScreenDoTool(
                    text = { res, args -> context.getString(res, *args) },
                    read = { agent?.refresh(); screenView(session) },
                    call = { n, a -> dispatcher?.call(n, a) ?: failed(ErrorCode.UNAVAILABLE, "phone-mcp is not ready") },
                    settle = { dev.clavent.tools.screen.PhoneAccessibilityService.instance?.settle() },
                    page = { dev.clavent.tools.screen.PhoneAccessibilityService.instance?.listPage() },
                ) +
                listOf(
                    ShellTool(agent),
                    ApproveTool { res, arg -> if (arg == null) context.getString(res) else context.getString(res, arg) },
                    dev.clavent.tools.calendar.CalendarTool(context),
                    dev.clavent.tools.contacts.ContactsTool(context),
                    dev.clavent.tools.contacts.ContactListTool(context),
                    UndoTool(UndoLedger.shared) { n, a -> dispatcher?.call(n, a) ?: failed(ErrorCode.UNAVAILABLE, "phone-mcp is not ready") },
                ) +
                dev.clavent.tools.system.deviceTools(context, { all }, disabledGroups) +
                dev.clavent.tools.files.fileTools(context) +
                dev.clavent.tools.media.mediaTools(
                    context,
                    dev.clavent.media.ForgeBridge,
                    mediaProviders,
                    memoryItems = memoryItems,
                    screenEntries = screenMemoryEntries,
                ) +
                dev.clavent.tools.otp.otpTools() +
                dev.clavent.tools.comms.commsTools(context) +
                listOfNotNull(
                    secrets?.let { dev.clavent.tools.screen.passwordFillTool(it, financeExempt, session, apps::label, agent, audit) { res, args -> context.getString(res, *args) } },
                ) +
                dev.clavent.tools.miniapp.miniappTools(
                    dev.clavent.tools.miniapp.MiniAppStore(
                        java.io.File(context.filesDir, "apps"),
                        java.io.File(context.filesDir, "home/workspace/apps"),
                    ),
                    { toolName -> all.firstOrNull { it.name == toolName } },
                ) { res, arg ->
                    if (arg == null) context.getString(res) else context.getString(res, arg)
                } +
                extra + apiTools(context, secrets, audit) + appOpenScreenTools(context)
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
                    appAccess = dev.clavent.policy.AppAccessStore.shared(context)::level,
                ),
                retryText = { context.getString(dev.clavent.R.string.retry_unknown_title) to context.getString(dev.clavent.R.string.retry_unknown_detail) },
                stoppedText = { context.getString(dev.clavent.R.string.pause_stopped_result) },
                taskCall = taskCall,
                observer =
                    navPaths?.let { nav ->
                        CallObserver { n, a, r, t, f -> nav.recorder.onCall(n, a, r, t, f, session.takeTarget(), session.last?.packageName) }
                    },
            )
        navPaths?.attach(
            dev.clavent.navpaths.NavReplayer(
                read = { screenView(session) },
                call = handler::call,
            ),
        )
        ToolRisks.provider = { name -> all.firstOrNull { it.name == name }?.risk }
        dev.clavent.policy.ScreenCounters.attach(context.filesDir)
        dev.clavent.tools.screen.ScreenToolAudit.sink = audit
        readScreen = { agent?.refresh(); screenView(session) }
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
        val link = dev.clavent.LaunchNav.openScreenLink(screenId) ?: return ScreenOpening.FAILED
        val tab = dev.clavent.tools.apps.OpenScreens.destinationName(screenId) ?: return ScreenOpening.FAILED
        val want = dev.clavent.LaunchNav.resolve(dev.clavent.LaunchIntent(link, tab, null, allowNewChat = true, budgetTab = 0, proposalRaw = null))
        repeat(2) {
            if (!startMainScreen(context, link, tab)) return ScreenOpening.FAILED
            val seen =
                kotlinx.coroutines.withTimeoutOrNull(SCREEN_WAIT_MS) {
                    while (!dev.clavent.OnScreen.shows(want)) kotlinx.coroutines.delay(SCREEN_LOOK_MS)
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
                android.content.Intent(
                    android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(link),
                    context,
                    dev.clavent.MainActivity::class.java,
                )
            intent.putExtra(dev.clavent.MainActivity.EXTRA_TAB, tab)
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)

    /** What the screen shows now, for the route replayer and `screen_do`; null while the accessibility service is off. */
    private fun screenView(session: ScreenSession): dev.clavent.navpaths.ScreenView? =
        dev.clavent.tools.screen.PhoneAccessibilityService.instance?.let { s ->
            session.read(s).let { dev.clavent.navpaths.ScreenView(it.packageName, it.nodes, it.ids) }
        }

    /** ADR-0067: the BYOK API-vault tools; empty unless the caller wired the secret store. */
    private fun apiTools(
        context: Context,
        secrets: dev.clavent.settings.ProviderSecrets?,
        audit: (String) -> Unit,
    ): List<PhoneTool> = secrets?.let { dev.clavent.apivault.androidApiTools(context, it, audit) }.orEmpty()

    private const val SCREEN_WAIT_MS = 2_000L
    private const val SCREEN_LOOK_MS = 100L

    private fun appOpenScreenTools(context: Context): List<PhoneTool> =
        listOf(dev.clavent.tools.apps.AppOpenScreenTool { openMainScreen(context, it) })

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
    var readScreen: suspend () -> dev.clavent.navpaths.ScreenView? = { null }
        private set
}
