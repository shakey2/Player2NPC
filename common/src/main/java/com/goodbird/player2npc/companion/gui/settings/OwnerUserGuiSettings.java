package com.goodbird.player2npc.companion.gui.settings;

import com.goodbird.player2npc.companion.OwnerUserSettingsStorage;
import com.goodbird.player2npc.companion.gui.GuiActionResult;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;

/** Owner-scoped settings exposed through the ordinary declarative GUI snapshot/update route. */
final class OwnerUserGuiSettings {
    private static final GuiSettingSource SOURCE = GuiSettingSource.OWNER_USER;
    private static final String AI_MEMORY = "ai_memory";
    private static final GuiSettingEffect NEXT_TASK = GuiSettingEffect.NEXT_TASK;
    private static final String COMMAND_LANGUAGE = OwnerUserSettingsStorage.KEY_COMMAND_LANGUAGE;
    private static final String SUGGESTION_PRESET = OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET;
    private static final String SURGE_ROUTING = OwnerUserSettingsStorage.KEY_SURGE_ROUTING;
    private static final String MODEL_ROUTING = OwnerUserSettingsStorage.KEY_MODEL_ROUTING;
    private static final String COMMAND_DECISIONS = OwnerUserSettingsStorage.KEY_COMMAND_DECISIONS;

    static final List<GuiSettingDefinition> ALL = List.of(
            enumerated(COMMAND_LANGUAGE, AI_MEMORY, GuiSettingSections.COMMAND_INPUT, NEXT_TASK,
                    "follow_minecraft", "en_us", "fr_fr", "es_es", "de_de", "ru_ru", "zh_cn", "ar_sa"),
            enumerated(SUGGESTION_PRESET, "profiles_models", GuiSettingSections.MODEL_SUGGESTIONS,
                    GuiSettingEffect.LIVE, "server_default", "budget-a", "budget-b", "budget-c", "balance-a",
                    "balance-b", "balance-c", "performance-a", "performance-b", "performance-c"),
            GuiSettingDefinition.bool(SOURCE, SURGE_ROUTING, "profiles_models",
                    GuiSettingSections.MODEL_SUGGESTIONS, GuiSettingEffect.LIVE),
            enumerated(COMMAND_DECISIONS, AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    GuiSettingEffect.LIVE, "follow_server", "off"),
            GuiSettingDefinition.bool(SOURCE, MODEL_ROUTING, "profiles_models",
                    GuiSettingSections.MODEL_SUGGESTIONS, GuiSettingEffect.LIVE));

    private OwnerUserGuiSettings() {
    }

    static SnapshotResult snapshot(MinecraftServer server, UUID ownerUuid) {
        return snapshot(OwnerUserSettingsStorage.fileFor(server, ownerUuid));
    }

    static SnapshotResult snapshot(Path path) {
        OwnerUserSettingsStorage.LoadResult loaded = OwnerUserSettingsStorage.loadResult(path);
        OwnerUserSettingsStorage.Snapshot snapshot = loaded.snapshot();
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        values.put(COMMAND_LANGUAGE, snapshot.commandLanguage());
        OwnerUserSettingsStorage.RoutingSettings routing = OwnerUserSettingsStorage.loadRoutingSettings(path);
        values.put(SUGGESTION_PRESET, routing.suggestionPreset());
        values.put(SURGE_ROUTING, String.valueOf(routing.surgeRouting()));
        values.put(MODEL_ROUTING, String.valueOf(routing.modelRouting()));
        values.put(COMMAND_DECISIONS, OwnerUserSettingsStorage.loadCommandDecisions(path));
        return new SnapshotResult(
                Map.copyOf(values),
                loaded.loadFailed(),
                !OwnerUserSettingsStorage.isSupportedCommandLanguage(snapshot.commandLanguage()));
    }

    static boolean canEdit(UUID ownerUuid, UUID actorUuid) {
        return ownerUuid != null && ownerUuid.equals(actorUuid);
    }

    static boolean isSupportedCommandLanguage(String token) {
        return OwnerUserSettingsStorage.isSupportedCommandLanguage(token);
    }

    static GuiActionResult update(
            MinecraftServer server,
            UUID ownerUuid,
            UUID actorUuid,
            String configKey,
            String rawValue) {
        return update(OwnerUserSettingsStorage.fileFor(server, ownerUuid), ownerUuid, actorUuid,
                configKey, rawValue);
    }

    static GuiActionResult update(
            Path path,
            UUID ownerUuid,
            UUID actorUuid,
            String configKey,
            String rawValue) {
        if (!canEdit(ownerUuid, actorUuid)) {
            return GuiActionResult.rejected("owner_required");
        }
        if (SUGGESTION_PRESET.equals(configKey)) {
            if (OwnerUserSettingsStorage.DEFAULT_SUGGESTION_PRESET.equals(rawValue)) {
                return savePlainKey(path, configKey, new JsonPrimitive(rawValue));
            }
            if (rawValue == null || !ModelSuggestionStore.presetIds().contains(rawValue)) {
                return GuiActionResult.rejected("list_changed");
            }
            return savePlainKey(path, configKey, new JsonPrimitive(rawValue));
        }
        if (SURGE_ROUTING.equals(configKey) || MODEL_ROUTING.equals(configKey)) {
            if (!"true".equals(rawValue) && !"false".equals(rawValue)) {
                return GuiActionResult.rejected("invalid_value");
            }
            return savePlainKey(path, configKey, new JsonPrimitive(Boolean.parseBoolean(rawValue)));
        }
        if (COMMAND_DECISIONS.equals(configKey)) {
            if (!OwnerUserSettingsStorage.DEFAULT_COMMAND_DECISIONS.equals(rawValue) && !"off".equals(rawValue)) {
                return GuiActionResult.rejected("invalid_value");
            }
            return savePlainKey(path, configKey, new JsonPrimitive(rawValue));
        }
        if (!COMMAND_LANGUAGE.equals(configKey)) {
            return GuiActionResult.rejected("unsupported_action");
        }
        if (!isSupportedCommandLanguage(rawValue)) {
            return GuiActionResult.rejected("invalid_value");
        }
        OwnerUserSettingsStorage.Snapshot current = OwnerUserSettingsStorage.loadResult(path).snapshot();
        OwnerUserSettingsStorage.Snapshot next = new OwnerUserSettingsStorage.Snapshot(
                current.userListMode(), current.botListMode(), current.autoEquipArmor(),
                current.autoRespawn(), current.botPermadeath(), rawValue);
        try {
            OwnerUserSettingsStorage.saveSnapshot(path, next);
            return GuiActionResult.ok();
        } catch (IOException error) {
            return GuiActionResult.rejected(
                    "invalid_value".equals(error.getMessage()) ? "invalid_value" : "save_failed");
        }
    }

    private static GuiActionResult savePlainKey(Path path, String key, JsonPrimitive value) {
        try {
            OwnerUserSettingsStorage.savePlainKey(path, key, value);
            return GuiActionResult.ok();
        } catch (IOException error) {
            return GuiActionResult.rejected("invalid_value".equals(error.getMessage())
                    ? "invalid_value" : "save_failed");
        }
    }

    private static GuiSettingDefinition enumerated(
            String key,
            String tab,
            GuiSettingSection section,
            GuiSettingEffect effect,
            String... tokens) {
        List<GuiSettingOption> options = java.util.Arrays.stream(tokens)
                .map(token -> new GuiSettingOption(token, optionKey(key, token)))
                .toList();
        return GuiSettingDefinition.enumerated(SOURCE, key, tab, section, options, effect);
    }

    private static String optionKey(String key, String token) {
        return "screen.player2npc.ui.settings.option.owner." + key + "."
                + token.toLowerCase(Locale.ROOT);
    }

    record SnapshotResult(Map<String, String> values, boolean loadFailed, boolean commandLanguageInvalid) {
        SnapshotResult {
            values = Map.copyOf(values);
        }
    }
}
