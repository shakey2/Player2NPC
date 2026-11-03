package com.goodbird.player2npc.companion.gui.settings;

import com.goodbird.player2npc.companion.OwnerUserSettingsStorage;
import com.goodbird.player2npc.client.gui.settings.Player2NpcSettingsPanel;
import com.goodbird.player2npc.companion.gui.GuiActionResult;
import com.google.gson.JsonParser;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore;
import com.player2.playerengine.player2api.config.Player2ServerConfigAdminService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Declarative owner-setting, authorization, and ordinary update-route checks. */
public final class OwnerUserGuiSettingsSelfTest {
    private OwnerUserGuiSettingsSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        runAll();
        System.out.println("OwnerUserGuiSettingsSelfTest: all checks passed");
    }

    public static void runAll() throws Exception {
        definitionContract();
        permissionAndUpdateContract();
    }

    private static void definitionContract() {
        check(OwnerUserGuiSettings.ALL.size() == 3, "three owner settings are declared");
        GuiSettingDefinition definition = OwnerUserGuiSettings.ALL.get(0);
        check(definition.source() == GuiSettingSource.OWNER_USER, "owner source is explicit");
        check("commandLanguage".equals(definition.configKey()), "command-language key is stable");
        check("owner.commandLanguage".equals(definition.id()), "owner setting id is stable");
        check("ai_memory".equals(definition.tabWireName()), "setting is under AI & Memory");
        check(definition.section() == GuiSettingSections.COMMAND_INPUT, "setting uses Command Input section");
        check(definition.type() == GuiSettingType.ENUM, "command language is an enum");
        check(definition.effect() == GuiSettingEffect.NEXT_TASK, "setting applies to the next task");
        check(definition.options().stream().map(GuiSettingOption::token).toList().equals(List.of(
                        "follow_minecraft", "en_us", "fr_fr", "es_es", "de_de", "ru_ru", "zh_cn", "ar_sa")),
                "enum token allowlist is exact");
        check(definition.options().get(0).translationKey().equals(
                        "screen.player2npc.ui.settings.option.owner.commandLanguage.follow_minecraft"),
                "option translation key is stable");

        GuiSettingDefinition catalogDefinition = GuiSettingsCatalog
                .find(GuiSettingSource.OWNER_USER, "commandLanguage")
                .orElseThrow(() -> new AssertionError("owner setting missing from catalog"));
        check(catalogDefinition == definition, "catalog reuses canonical owner definition");
        GuiSettingDefinition preset = OwnerUserGuiSettings.ALL.get(1);
        check("suggestionPreset".equals(preset.configKey()) && "profiles_models".equals(preset.tabWireName()),
                "preset setting uses the stable owner key in the AI Models tab");
        check(preset.section() == GuiSettingSections.MODEL_SUGGESTIONS && preset.type() == GuiSettingType.ENUM,
                "preset setting is an enum in Model suggestions");
        check(preset.options().stream().map(GuiSettingOption::token).toList().contains("server_default"),
                "static catalog includes the server_default choice");
        GuiSettingDefinition surge = OwnerUserGuiSettings.ALL.get(2);
        check("surgeRouting".equals(surge.configKey()) && surge.type() == GuiSettingType.BOOLEAN,
                "surgeRouting is a boolean owner setting");
    }

    private static void permissionAndUpdateContract() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        check(OwnerUserGuiSettings.canEdit(owner, owner), "owner may edit own setting");
        check(!OwnerUserGuiSettings.canEdit(owner, other), "other player cannot edit owner setting");
        check(!OwnerUserGuiSettings.canEdit(owner, null), "missing actor cannot edit owner setting");

        Path root = Files.createTempDirectory("player2npc-owner-gui-");
        Path path = root.resolve("user-settings.json");
        try {
            ModelSuggestionStore.reload(root.resolve("playerengine"));
            Files.writeString(path, "{\"futureSetting\":17}", StandardCharsets.UTF_8);
            OwnerUserGuiSettings.SnapshotResult initial = OwnerUserGuiSettings.snapshot(path);
            check(OwnerUserSettingsStorage.DEFAULT_COMMAND_LANGUAGE.equals(
                            initial.values().get("commandLanguage")),
                    "snapshot serves the follow-minecraft default");
            check(!initial.commandLanguageInvalid(), "default command language is valid");
            check(OwnerUserSettingsStorage.DEFAULT_SUGGESTION_PRESET.equals(
                            initial.values().get(OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET)),
                    "missing suggestion preset serves server_default");
            check("true".equals(initial.values().get(OwnerUserSettingsStorage.KEY_SURGE_ROUTING)),
                    "missing surge routing serves true");

            GuiActionResult rejected = OwnerUserGuiSettings.update(
                    path, owner, other, "commandLanguage", "fr_fr");
            check(!rejected.success() && "owner_required".equals(rejected.reasonCode()),
                    "nonowner update is rejected");

            GuiActionResult invalid = OwnerUserGuiSettings.update(
                    path, owner, owner, "commandLanguage", "FR_fr");
            check(!invalid.success() && "invalid_value".equals(invalid.reasonCode()),
                    "unsupported update token is rejected");

            GuiActionResult accepted = OwnerUserGuiSettings.update(
                    path, owner, owner, "commandLanguage", "fr_fr");
            check(accepted.success(), "owner update uses ordinary save route");
            var saved = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
            check("fr_fr".equals(saved.get("commandLanguage").getAsString()),
                    "accepted update persists the exact token");
            check(saved.get("futureSetting").getAsInt() == 17,
                    "accepted update preserves unknown keys");
            GuiActionResult nonOwnerPreset = OwnerUserGuiSettings.update(
                    path, owner, other, OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET, "balance-a");
            check(!nonOwnerPreset.success() && "owner_required".equals(nonOwnerPreset.reasonCode()),
                    "nonowner cannot edit the new owner preset setting");
            GuiActionResult listChanged = OwnerUserGuiSettings.update(
                    path, owner, owner, OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET, "removed-preset");
            check(!listChanged.success() && "list_changed".equals(listChanged.reasonCode()),
                    "a removed preset id is rejected with list_changed");
            check("fr_fr".equals(JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8))
                            .getAsJsonObject().get("commandLanguage").getAsString()),
                    "list_changed does not save any setting");
            Path presetFolder = root.resolve("playerengine/suggestion_presets");
            Files.createDirectories(presetFolder);
            Path customPreset = presetFolder.resolve("snapshot-custom.json");
            Files.writeString(customPreset, "{\"schemaVersion\":1,\"basedOn\":\"balance-a\",\"name\":\"Snapshot custom\"}",
                    StandardCharsets.UTF_8);
            ModelSuggestionStore.reload(root.resolve("playerengine")); // menu snapshot includes the custom id
            check(ModelSuggestionStore.presetIds().contains("snapshot-custom"),
                    "snapshot captured the custom preset before removal");
            Files.delete(customPreset);
            ModelSuggestionStore.reload(root.resolve("playerengine"));
            GuiActionResult removedAfterSnapshot = OwnerUserGuiSettings.update(path, owner, owner,
                    OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET, "snapshot-custom");
            check(!removedAfterSnapshot.success() && "list_changed".equals(removedAfterSnapshot.reasonCode()),
                    "preset removed after snapshot maps to the list-changed refresh result");
            GuiActionResult mappedListChanged = Player2NpcConfigService.mapResult(
                    Player2ServerConfigAdminService.UpdateResult.LIST_CHANGED);
            check(!mappedListChanged.success() && "list_changed".equals(mappedListChanged.reasonCode()),
                    "production config result mapping preserves LIST_CHANGED");
            check("screen.player2npc.ui.settings.status.list_changed".equals(
                            Player2NpcSettingsPanel.listChangedMessageKey()),
                    "list-changed result selects the panel refresh message");
            GuiActionResult presetAccepted = OwnerUserGuiSettings.update(
                    path, owner, owner, OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET, "balance-a");
            check(presetAccepted.success(), "currently loaded preset id is accepted");
            GuiActionResult invalidSurge = OwnerUserGuiSettings.update(
                    path, owner, owner, OwnerUserSettingsStorage.KEY_SURGE_ROUTING, "yes");
            check(!invalidSurge.success() && "invalid_value".equals(invalidSurge.reasonCode()),
                    "invalid surge value is rejected");
            GuiActionResult validSurge = OwnerUserGuiSettings.update(
                    path, owner, owner, OwnerUserSettingsStorage.KEY_SURGE_ROUTING, "false");
            check(validSurge.success(), "valid surge value is accepted");
            var routed = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
            check("balance-a".equals(routed.get("suggestionPreset").getAsString()),
                    "preset is written as a plain key");
            check(!routed.get("surgeRouting").getAsBoolean(), "surge routing is written as a boolean plain key");
        } finally {
            try (var paths = Files.walk(root)) {
                paths.sorted(Comparator.reverseOrder()).forEach(candidate -> {
                    try {
                        Files.deleteIfExists(candidate);
                    } catch (Exception error) {
                        throw new AssertionError("failed to clean self-test path " + candidate, error);
                    }
                });
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("OwnerUserGuiSettingsSelfTest failed: " + message);
        }
    }
}
