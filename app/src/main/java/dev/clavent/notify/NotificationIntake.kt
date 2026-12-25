package dev.clavent.notify

import dev.clavent.ClaventApp
import dev.clavent.assistant.SuggestionRules
import dev.clavent.memory.NotificationLog
import dev.clavent.policy.Hardline
import dev.clavent.tools.notify.NotificationEntry
import dev.clavent.tools.notify.NotificationHost
import dev.clavent.ui.chat.AtlasLearnedStore
import dev.clavent.ui.chat.AtlasLearning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/** What the notification listener hands over: the history, bills, bank lines and what the app map learns from it. */
class NotificationIntake(
    private val app: ClaventApp,
    /** When this process started: notifications posted earlier are the listener's catch-up, already kept. */
    private val startedAt: Long,
) : NotificationHost {
    /** What the app map learned about each app (2026-12-06): on the device only, never logged. */
    val atlasLearned by lazy { AtlasLearnedStore(File(app.noBackupFilesDir, "atlas_learned.json")) }

    /**
     * The notification listener saw a media or messaging notification (off the main thread): the map learns the title
     * played or the person written with. Finance apps, codes and amounts, excluded apps and Clavent itself teach nothing;
     * the message text is never read here.
     */
    override fun learnFromNotification(
        pkg: String,
        media: Boolean,
        message: Boolean,
        text: String,
    ) {
        if (!media && !message) return
        val label = app.installedApps.label(pkg)
        if (!NotificationLog.allowed(pkg, label, app.packageName, app.settings.memoryExcluded.value)) return
        if (NotificationLog.sensitive(pkg, label, text, "")) return
        val kind = if (media) AtlasLearning.Kind.MEDIA else AtlasLearning.Kind.CONTACT
        val value =
            if (media) AtlasLearning.clean(text) else AtlasLearning.contact(text, label)
        atlasLearned.observe(pkg, kind, value ?: return)
    }

    /** The user sent [text] from the chat: a short request that names an installed app is learned for that app. */
    fun learnFromPrompt(text: String) {
        val prompt = AtlasLearning.prompt(text) ?: return
        val apps = app.installedApps
        app.scope.launch(Dispatchers.IO) {
            runCatching {
                apps.launchable()
                    .filter { a ->
                        AtlasLearning.mentions(prompt, a.label) &&
                            NotificationLog.allowed(
                                a.packageName,
                                a.label,
                                app.packageName,
                                app.settings.memoryExcluded.value,
                            ) &&
                            !NotificationLog.sensitive(a.packageName, a.label, "", prompt)
                    }
                    .forEach { a -> atlasLearned.observe(a.packageName, AtlasLearning.Kind.ASKED, prompt) }
            }
        }
    }

    override fun recordNotification(entry: NotificationEntry) {
        val label = app.installedApps.label(entry.packageName)
        // Finance apps, and money or one-time codes from any app (bank SMS arrive through Messages), never reach the vault;
        // a bill among them keeps only its app and time.
        if (NotificationLog.sensitive(entry.packageName, label, entry.title, entry.text)) {
            recordBill(entry, label)
            app.money.recordBank(entry, label)
            return
        }
        if (!app.settings.memoryEnabled.value) return
        if (NotificationLog.isCatchUp(entry.postTime, startedAt)) return
        if (!NotificationLog.allowed(entry.packageName, label, app.packageName, app.settings.memoryExcluded.value)) return
        app.notificationLog.append(entry, label ?: entry.packageName)
    }

    /**
     * A bill-looking notification: a finance app's is recorded as today; one from any other source (SMS, Telegram,
     * e-mail, operator apps) is recorded only if the decision model, when on, agrees it is a bill and not an ad (§5.5).
     */
    private fun recordBill(
        e: NotificationEntry,
        label: String?,
    ) {
        if (!SuggestionRules.isBill(e.title, e.text)) return
        if (Hardline.isFinancialApp(e.packageName, label) || !app.settings.decision.value.enabled) {
            app.bankBills.record(e.packageName, e.postTime)
            return
        }
        app.scope.launch(
            Dispatchers.IO,
        ) { if (app.proactiveGate.isBill(e.packageName, e.title, e.text)) app.bankBills.record(e.packageName, e.postTime) }
    }
}
