package dev.clavent.tools.otp

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import dev.clavent.tools.R
import dev.clavent.tools.notify.NotificationStore
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.tools.screen.a11yUnavailableText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap

private fun outcomeText(o: OtpOutcome): String =
    when (o) {
        OtpOutcome.FILLED -> "Filled the code into the field."
        OtpOutcome.NO_SERVICE -> otpNoServiceText()
        OtpOutcome.NO_FIELD -> "No code field is open on the user's screen; open the screen that asks for the SMS code first."
        OtpOutcome.REFUSED_APP -> "REFUSED: codes are never filled into banking, payment or crypto apps; the user types it."
        OtpOutcome.NOT_ACCEPTED -> "The field did not accept text; the user types the code."
    }

/** otp_fill: the agent fills the latest SMS code into the open code field; always asks, the code is never shown in the result. */
fun otpTools(store: NotificationStore = NotificationStore.shared): List<PhoneTool> =
    listOf(
        object : SimpleTool(
            "otp_fill",
            "screen",
            Risk.SENSITIVE,
            "Fill the one-time SMS code (received in the last 10 minutes) into the code field open on the user's screen, " +
                "including split one-digit boxes. Never into banking, payment or crypto apps. The code is not returned to you.\n" +
                "Policy: always asks on the phone.",
            {},
            needsUnlock = true,
        ) {
            override fun summarize(args: JsonObject) = "SMS onay kodunu açık alana doldur"

            override suspend fun run(args: Args): ToolResult {
                val code = OtpFiller.recentCode(store) ?: return ToolResult("No SMS code arrived in the last 10 minutes.", Effect.NO_CHANGE)
                val outcome = OtpFiller.fill(PhoneAccessibilityService.instance, code)
                return ToolResult(outcomeText(outcome), if (outcome == OtpOutcome.FILLED) Effect.CHANGED else Effect.FAILED)
            }
        },
    )

/**
 * Mika-like offer: when a code arrives while a code field is open in a non-financial app, a notification asks
 * "fill it?"; the tap on "Doldur" is the approval for that one fill. Codes are kept in memory for 10 minutes only.
 */
object OtpOffer {
    private const val CHANNEL = "otp"
    private val pending = ConcurrentHashMap<Int, Pair<String, Long>>()

    fun start(
        context: Context,
        scope: CoroutineScope,
        store: NotificationStore,
        enabled: () -> Boolean,
    ) {
        scope.launch {
            store.posted.collect { n ->
                if (!enabled()) return@collect
                val code = OtpExtractor.code(n.title + " " + n.text) ?: return@collect
                val service = PhoneAccessibilityService.instance ?: return@collect
                val target = runCatching { OtpFiller.target(service) }.getOrNull() ?: return@collect
                if (target.fields.isEmpty() || !OtpPolicy.mayFill(target.packageName, target.label)) return@collect
                offer(context, code, target.label ?: target.packageName.orEmpty())
            }
        }
    }

    private fun offer(
        context: Context,
        code: String,
        app: String,
    ) {
        val id = (System.currentTimeMillis() and 0x7fffffff).toInt()
        pending.entries.removeIf { it.value.second < System.currentTimeMillis() }
        pending[id] = code to System.currentTimeMillis() + OtpFiller.TEN_MINUTES
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.otp_channel), NotificationManager.IMPORTANCE_HIGH))
        val fill =
            PendingIntent.getBroadcast(
                context,
                id,
                Intent(context, OtpFillReceiver::class.java).putExtra(OtpFillReceiver.EXTRA_ID, id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val public =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.otp_offer_title_public))
                .build()
        manager.notify(
            id,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.otp_offer_title, app))
                .setContentText(context.getString(R.string.otp_offer_text, code))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setTimeoutAfter(OtpFiller.TEN_MINUTES)
                .setAutoCancel(true)
                .addAction(0, context.getString(R.string.otp_offer_fill), fill)
                .build(),
        )
    }

    internal fun take(id: Int): String? = pending.remove(id)?.takeIf { it.second >= System.currentTimeMillis() }?.first
}

/** The user tapped "Doldur" on the offer: fill once, then say how it went. */
class OtpFillReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val id = intent.getIntExtra(EXTRA_ID, 0)
        val manager = context.getSystemService(NotificationManager::class.java)
        val code = OtpOffer.take(id)
        val outcome = code?.let { OtpFiller.fill(PhoneAccessibilityService.instance, it) }
        val text =
            when (outcome) {
                null -> R.string.otp_result_expired
                OtpOutcome.FILLED -> R.string.otp_result_filled
                OtpOutcome.REFUSED_APP -> R.string.otp_result_refused
                else -> R.string.otp_result_failed
            }
        manager.notify(
            id,
            NotificationCompat.Builder(context, "otp")
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(text))
                .setTimeoutAfter(5_000)
                .build(),
        )
    }

    companion object {
        const val EXTRA_ID = "id"
    }
}

/** No bound service: suspended by another tool reads differently from simply off. */
private fun otpNoServiceText(): String = a11yUnavailableText()
