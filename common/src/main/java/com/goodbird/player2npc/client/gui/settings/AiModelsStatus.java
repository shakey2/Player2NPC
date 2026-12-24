package com.goodbird.player2npc.client.gui.settings;

import com.goodbird.player2npc.client.gui.Player2NpcUiTheme;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.network.chat.Component;

/**
 * The status lines of the hub's AI Models tab, built from its snapshot. While the player's model routing is off,
 * one line says so and no line names a preset.
 */
public final class AiModelsStatus {
    private AiModelsStatus() {
    }

    public record Line(Component text, int color) {
    }

    /** Empty while there is no snapshot. */
    public static List<Line> lines(Map<String, String> fields) {
        ArrayList<Line> lines = new ArrayList<>();
        if (fields.isEmpty()) {
            return lines;
        }
        boolean routing = !"false".equals(fields.get("modelRouting"));
        if (routing) {
            presetLines(lines, fields);
        } else {
            lines.add(new Line(Component.translatable("screen.player2npc.ui.ai_models.status.routing_off"),
                    Player2NpcUiTheme.TEXT));
        }
        if ("owner_pays".equals(fields.get("payerExplanation"))) {
            lines.add(new Line(Component.translatable("screen.player2npc.ui.ai_models.status.owner_pays"),
                    Player2NpcUiTheme.TEXT_MUTED));
        }
        if (Boolean.parseBoolean(fields.getOrDefault("builtinDataUnavailable", "false"))) {
            lines.add(new Line(Component.translatable(
                    "screen.player2npc.ui.ai_models.status.builtin_unavailable"), Player2NpcUiTheme.WARN));
        }
        if (routing && Boolean.parseBoolean(fields.getOrDefault("canManage", "false"))) {
            managerLines(lines, fields);
        }
        return lines;
    }

    private static void presetLines(List<Line> lines, Map<String, String> fields) {
        Component activeName = Boolean.parseBoolean(fields.getOrDefault("activePresetNameKey", "false"))
                ? Component.translatable(fields.get("activePresetName"))
                : Component.literal(fields.getOrDefault("activePresetName", ""));
        lines.add(new Line(Component.translatable("screen.player2npc.ui.ai_models.status.active_preset",
                activeName, Component.translatable("screen.player2npc.ui.ai_models.status.source."
                        + fields.getOrDefault("presetSource", "server_default"))), Player2NpcUiTheme.TEXT));
        if (Boolean.parseBoolean(fields.getOrDefault("presetMissing", "false"))) {
            lines.add(new Line(Component.translatable("screen.player2npc.ui.ai_models.status.preset_missing",
                    fields.getOrDefault("requestedPreset", "")), Player2NpcUiTheme.WARN));
        }
        lines.add(new Line(Component.translatable("screen.player2npc.ui.ai_models.status.surge",
                Component.translatable("screen.player2npc.ui.settings.option.owner.surgeRouting."
                        + (Boolean.parseBoolean(fields.getOrDefault("surgeRouting", "true")) ? "true" : "false"))),
                Player2NpcUiTheme.TEXT));
    }

    private static void managerLines(List<Line> lines, Map<String, String> fields) {
        lines.add(new Line(Component.translatable("screen.player2npc.ui.ai_models.status.manager_presets",
                fields.getOrDefault("presetListIdentity", ""),
                fields.getOrDefault("loadedPresets", ""),
                fields.getOrDefault("skippedPresetFiles", "0")), Player2NpcUiTheme.TEXT_MUTED));
        String defaultName = fields.getOrDefault("defaultSuggestionPresetName", "");
        Component defaultPresetName = Boolean.parseBoolean(fields.getOrDefault("defaultSuggestionPresetNameKey", "false"))
                ? Component.translatable(defaultName) : Component.literal(defaultName);
        lines.add(new Line(Component.translatable(
                "screen.player2npc.ui.ai_models.status.manager_default", defaultPresetName),
                Player2NpcUiTheme.TEXT_MUTED));
        lines.add(new Line(Component.translatable("screen.player2npc.ui.ai_models.status.schedule."
                + fields.getOrDefault("surgeScheduleSource", "absent")), Player2NpcUiTheme.TEXT_MUTED));
    }
}
