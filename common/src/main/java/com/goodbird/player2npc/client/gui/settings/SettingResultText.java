package com.goodbird.player2npc.client.gui.settings;

import net.minecraft.network.chat.Component;

/** The line shown for the {@code actionResult} of a setting change. */
public final class SettingResultText {
    /** The spending limits as sent would be in the wrong order; see {@code BudgetLimitChange}. */
    private static final String SOFT_CALLS_NOT_BELOW_HARD = "soft_calls_not_below_hard";
    private static final String SOFT_JOULES_NOT_ABOVE_HARD = "soft_joules_not_above_hard";

    private SettingResultText() {
    }

    /** True for an answer that says which spending limit has to be higher. */
    public static boolean isLimitOrder(String result) {
        return SOFT_CALLS_NOT_BELOW_HARD.equals(result) || SOFT_JOULES_NOT_ABOVE_HARD.equals(result);
    }

    public static Component actionResultComponent(String result) {
        return switch (result) {
            case "ok" -> Component.translatable("screen.player2npc.ui.settings.status.saved");
            case "op_required" -> Component.translatable("screen.player2npc.ui.settings.read_only");
            case "owner_required" -> Component.translatable("screen.player2npc.ui.settings.read_only");
            case "invalid_value" -> Component.translatable("screen.player2npc.ui.settings.status.invalid");
            case SOFT_CALLS_NOT_BELOW_HARD -> Component.translatable(
                    "screen.player2npc.ui.budget.soft_calls_not_below_hard");
            case SOFT_JOULES_NOT_ABOVE_HARD -> Component.translatable(
                    "screen.player2npc.ui.budget.soft_joules_not_above_hard");
            case "load_failed" -> Component.translatable("screen.player2npc.ui.settings.status.load_failed");
            case "saved_live_pending" -> Component.translatable(
                    "screen.player2npc.ui.settings.status.saved_live_pending");
            case "saved_live_apply_failed" -> Component.translatable(
                    "screen.player2npc.ui.settings.status.saved_live_apply_failed");
            case "save_failed" -> Component.translatable("screen.player2npc.ui.settings.status.save_failed");
            case "list_changed" -> Component.translatable(Player2NpcSettingsPanel.listChangedMessageKey());
            default -> Component.translatable("screen.player2npc.ui.settings.status.save_failed");
        };
    }
}
