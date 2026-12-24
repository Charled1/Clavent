package dev.clavent.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Full approval (user ruling 2026-12-13) silences every card except money-moving actions, so
 * [MoneyActions] is the one explicit list that still cards there. Every real futures order
 * tool is in it; local-ledger and paper tools are not, and unknown names are not money.
 */
class MoneyActionsTest {
    @Test fun `every futures order tool is money`() {
        listOf(
            "futures_propose",
            "futures_stop_propose",
            "futures_action_propose",
            "futures_order",
            "futures_order_place",
            "futures_order_modify",
            "futures_order_cancel",
            "futures_order_close",
            "spot_order",
        ).forEach { assertTrue(it, MoneyActions.isMoney(it)) }
    }

    @Test fun `futures read paper and note tools are not money`() {
        listOf(
            "market_data",
            "futures_account",
            "futures_daily_report",
            "futures_history",
            "futures_lab",
            "futures_lessons",
            "futures_lessons_forget",
            "futures_note",
            "futures_paper_cancel",
            "futures_paper_list",
            "futures_paper_open",
            "futures_position_detail",
            "futures_rule_propose",
            "futures_strategy",
        ).forEach { assertFalse(it, MoneyActions.isMoney(it)) }
    }

    @Test fun `names are normalized through the mcp and dsh prefixes`() {
        assertTrue(MoneyActions.isMoney("mcp__phone__futures_order_place"))
        assertTrue(MoneyActions.isMoney("mcp__phone__futures_propose"))
        assertTrue(MoneyActions.isMoney("dsh_futures_order_close"))
    }

    @Test fun `card-required sends and screen tools are not money`() {
        listOf(
            "android_shell",
            "screen_tap",
            "screen_type",
            "notif_reply",
            "sms_send",
            "api_call",
            "api_service_propose",
            "api_service_delete",
            "connector_save",
            "password_fill",
        ).forEach { assertFalse(it, MoneyActions.isMoney(it)) }
    }

    @Test fun `local ledger tools are not money`() {
        listOf(
            "budget_add",
            "budget_recurring",
            "budget_saving_move",
            "deposit_add",
            "deposit_close",
            "portfolio_add_trade",
            "portfolio_edit_trade",
            "portfolio_remove_trade",
        ).forEach { assertFalse(it, MoneyActions.isMoney(it)) }
    }

    @Test fun `unknown tools are not money by default`() {
        assertFalse(MoneyActions.isMoney("brand_new_tool"))
        assertFalse(MoneyActions.isMoney("mcp__docs__search"))
        assertFalse(MoneyActions.isMoney("approve"))
    }
}
