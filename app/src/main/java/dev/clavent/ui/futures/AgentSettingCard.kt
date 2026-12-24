package dev.clavent.ui.futures

import android.content.Context
import androidx.activity.ComponentActivity
import dev.clavent.R
import dev.clavent.futures.AgentRules
import dev.clavent.futures.Card
import dev.clavent.futures.FuturesSetting
import dev.clavent.futures.FuturesSettings
import dev.clavent.futures.FuturesStore
import dev.clavent.futures.SettingsChangeMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The plain settings-screen name of an agent-proposable setting. */
internal fun settingTitleRes(setting: FuturesSetting): Int =
    when (setting) {
        FuturesSetting.LEVERAGE -> R.string.futures_leverage
        FuturesSetting.MARGIN_MODE -> R.string.futures_margin_mode
        FuturesSetting.DAILY_TRADE_LIMIT -> R.string.futures_daily_trade_limit
        FuturesSetting.OPEN_POSITION_LIMIT -> R.string.rule_name_h1
        FuturesSetting.LOSS_COUNT -> R.string.futures_loss_count
        FuturesSetting.LOSS_PAUSE_HOURS -> R.string.futures_pause_hours
        FuturesSetting.SCAN_INTERVAL_MIN -> R.string.futures_scan_interval
        FuturesSetting.PAPER_START -> R.string.futures_paper_start
        FuturesSetting.PAPER_ANALYSIS_LIMIT -> R.string.futures_paper_limit
        FuturesSetting.DAILY_LOSS -> R.string.fut_limits_daily
        FuturesSetting.DRAWDOWN -> R.string.fut_limits_drawdown
        FuturesSetting.LEVERAGE_CEILING -> R.string.fut_limits_leverage
        else -> ruleTitleRes(setting.ruleKey!!)
    }

/** A canonical setting value as the user reads it (margin mode words, locale- and unit-aware numbers). */
internal fun settingValueText(
    context: Context,
    setting: FuturesSetting,
    raw: String,
): String =
    if (setting == FuturesSetting.MARGIN_MODE) {
        context.getString(
            if (raw == "isolated") R.string.futures_margin_isolated else R.string.futures_margin_cross,
        )
    } else {
        val locale = context.resources.configuration.locales[0]
        ruleValueText(setting, raw, locale)
    }

/** "Minimum net reward/risk: 2.5 → 1.5". */
internal fun settingCardTitle(
    context: Context,
    card: Card.SettingChange,
): String =
    context.getString(
        R.string.futures_card_setting,
        context.getString(settingTitleRes(card.setting)),
        settingValueText(context, card.setting, card.oldValue),
        settingValueText(context, card.setting, card.newValue),
    )

/**
 * A setting card still waiting from before ADR-0079 (the agent applies its changes itself now). It keeps the promise it
 * was shown with: the device confirmation (ConfirmGate, biometric or device credential) in every direction. Returns false when the card belongs
 * to another account, the user cancels, or the card was already used; nothing is applied then.
 */
internal suspend fun applySettingCard(
    card: Card.SettingChange,
    settings: FuturesSettings,
    store: FuturesStore,
    activeContext: String?,
    activity: ComponentActivity?,
): Boolean {
    val confirmed =
        card.contextId == activeContext &&
            activity?.let {
                ConfirmGate.confirm(
                    it,
                    it.getString(R.string.futures_confirm_setting_change),
                    settingCardTitle(it, card),
                )
            } == true
    val applied =
        if (!confirmed) {
            false
        } else {
            withContext(Dispatchers.IO) {
                val claimed = store.takeCard(card.id) as? Card.SettingChange ?: return@withContext false
                runCatching {
                    settings.applySetting(
                        claimed.setting,
                        claimed.newValue,
                        SettingsChangeMeta(by = AgentRules.AGENT, reason = claimed.reason, approval = "biometric"),
                    )
                }.isSuccess
            }
        }
    return applied
}

/** Rejects an old setting card and records the rejection; the setting itself does not change. */
internal suspend fun rejectSettingCard(
    card: Card.SettingChange,
    settings: FuturesSettings,
    store: FuturesStore,
    activeContext: String?,
) {
    if (card.contextId != activeContext) return
    withContext(Dispatchers.IO) {
        val claimed = store.takeCard(card.id) as? Card.SettingChange ?: return@withContext
        settings.recordSettingRejection(claimed.setting, claimed.oldValue, claimed.newValue, claimed.reason)
    }
}
