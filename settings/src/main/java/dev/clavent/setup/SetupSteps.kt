package dev.clavent.setup

import android.os.Build
import dev.clavent.shizuku.ShizukuState

/**
 * Tasarım 5 · ilk kurulum: only what Clavent needs to work (user ruling, three steps). Accessibility is part of the
 * Shizuku step and is turned on only after the user consents in the wizard (P0-01); the notification listener waits
 * in Ayarlar until a feature needs it.
 */
enum class SetupStep { MODEL, SHIZUKU, BACKGROUND }

/**
 * How much a step matters: without a required one its feature cannot work; a recommended one only
 * protects background work.
 */
enum class StepRequirement { REQUIRED, RECOMMENDED }

fun stepRequirement(step: SetupStep): StepRequirement =
    when (step) {
        SetupStep.MODEL, SetupStep.SHIZUKU -> StepRequirement.REQUIRED
        SetupStep.BACKGROUND -> StepRequirement.RECOMMENDED
    }

/**
 * Accessibility goes on through Shizuku only when the user has consented in the wizard, Shizuku is ready and the
 * service is not already bound. Without consent nothing is enabled; chat still works and the step is just skipped.
 */
fun shouldEnableAccessibility(
    consent: Boolean,
    shizukuReady: Boolean,
    serviceBound: Boolean,
): Boolean = consent && shizukuReady && !serviceBound

/** The Shizuku step, one tick at a time (Tasarım 5b): each is read from the phone and ticks itself. */
enum class ShizukuCheck { INSTALLED, DEV_OPTIONS, WIRELESS_DEBUG, STARTED }

fun shizukuChecklist(
    installed: Boolean,
    devOptions: Boolean,
    wirelessDebug: Boolean,
    setup: ShizukuSetup,
): List<Pair<ShizukuCheck, Boolean>> {
    val ready = setup == ShizukuSetup.READY
    val running = ready || setup == ShizukuSetup.NO_PERMISSION
    return listOf(
        ShizukuCheck.INSTALLED to (installed || ready),
        ShizukuCheck.DEV_OPTIONS to (devOptions || running),
        ShizukuCheck.WIRELESS_DEBUG to (wirelessDebug || running),
        ShizukuCheck.STARTED to ready,
    )
}

/** Wireless debugging came with Android 11, and Huawei leaves it out of its menu: there a cable starts Shizuku. */
fun hasWirelessDebugging(
    maker: String = Build.MANUFACTURER.orEmpty(),
    sdk: Int = Build.VERSION.SDK_INT,
): Boolean = sdk >= Build.VERSION_CODES.R && !maker.equals("huawei", ignoreCase = true)

/** Shizuku as the wizard sees it: [ShizukuState] plus "not installed at all". */
enum class ShizukuSetup { NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, UNSUPPORTED, READY }

fun shizukuSetup(
    installed: Boolean,
    state: ShizukuState,
): ShizukuSetup =
    if (!installed) {
        ShizukuSetup.NOT_INSTALLED
    } else {
        when (state) {
            ShizukuState.NOT_RUNNING -> ShizukuSetup.NOT_RUNNING
            ShizukuState.NO_PERMISSION -> ShizukuSetup.NO_PERMISSION
            ShizukuState.UNSUPPORTED -> ShizukuSetup.UNSUPPORTED
            ShizukuState.READY -> ShizukuSetup.READY
        }
    }

/** Live device state the wizard is built from. */
data class SetupInputs(
    val model: Boolean,
    val shizuku: ShizukuSetup,
    val background: Boolean,
    /** The accessibility service is bound (user-enabled earlier, or consented in the wizard and switched on). */
    val accessibility: Boolean,
) {
    fun done(step: SetupStep): Boolean =
        when (step) {
            SetupStep.MODEL -> model
            // Shizuku ready alone is not enough: screen reading also needs the service on, which the wizard asks
            // for explicitly. Without consent the step stays missing but skippable — chat works without it.
            SetupStep.SHIZUKU -> shizuku == ShizukuSetup.READY && accessibility
            SetupStep.BACKGROUND -> background
        }
}

data class StepState(
    val step: SetupStep,
    val done: Boolean,
    val skipped: Boolean,
    val open: Boolean,
)

enum class SetupAction { CONTINUE, FINISH, START_CHAT }

data class SetupView(
    val steps: List<StepState>,
    val open: SetupStep?,
    val doneCount: Int,
    val total: Int,
    val allDone: Boolean,
    val primary: SetupAction,
)

/**
 * The open step is the tapped one ([focus]) while it is still missing, otherwise the first missing step the user
 * has not skipped. "Devam" turns into "Bitti" once nothing missing and unskipped is left besides the open step.
 */
fun setupView(
    inputs: SetupInputs,
    skipped: Set<SetupStep>,
    focus: SetupStep?,
): SetupView {
    val all = SetupStep.entries
    val missing = all.filter { !inputs.done(it) }
    val open = focus?.takeIf { it in missing } ?: missing.firstOrNull { it !in skipped }
    val primary =
        when {
            missing.isEmpty() -> SetupAction.START_CHAT
            missing.none { it != open && it !in skipped } -> SetupAction.FINISH
            else -> SetupAction.CONTINUE
        }
    return SetupView(
        steps = all.map { StepState(it, inputs.done(it), !inputs.done(it) && it in skipped, it == open) },
        open = open,
        doneCount = all.size - missing.size,
        total = all.size,
        allDone = missing.isEmpty(),
        primary = primary,
    )
}

/** First-launch decisions (spec §4.1, §6a). */
object SetupLaunch {
    /**
     * An install that is already in use (a provider key or any chat) never sees the wizard after an update. Chats are
     * only looked up when there is no key, since that lookup touches the disk on the launch path.
     */
    fun seedAsDone(
        hasKey: Boolean,
        hasChats: () -> Boolean,
    ): Boolean = hasKey || hasChats()

    fun shouldShowOnLaunch(
        wizardDone: Boolean,
        externalRequest: Boolean,
        anyMissing: Boolean,
    ): Boolean = !wizardDone && !externalRequest && anyMissing
}
