package com.goodbird.player2npc.client.gui.settings;

import net.minecraft.network.chat.Component;

/** The line shown for the {@code actionResult} of a setting change. */
public final class SettingResultText {
    private SettingResultText() {
    }

    public static Component actionResultComponent(String result) {
        return switch (result) {
            case "ok" -> Component.translatable("screen.player2npc.ui.settings.status.saved");
            case "op_required" -> Component.translatable("screen.player2npc.ui.settings.read_only");
            case "owner_required" -> Component.translatable("screen.player2npc.ui.settings.read_only");
            case "invalid_value" -> Component.translatable("screen.player2npc.ui.settings.status.invalid");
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
