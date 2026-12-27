package com.goodbird.player2npc.companion.gui.settings;

import com.goodbird.player2npc.companion.OwnerUserSettingsStorage;
import com.goodbird.player2npc.client.gui.settings.Player2NpcSettingsPanel;
import com.goodbird.player2npc.client.gui.settings.SettingAccess;
import com.goodbird.player2npc.companion.gui.GuiActionResult;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore;
import com.player2.playerengine.player2api.config.Player2ServerConfigAdminService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
        settingAccessContract();
        Path root = Files.createTempDirectory("player2npc-owner-routing-");
        try {
            modelRoutingContract(root);
        } finally {
            try (var paths = Files.walk(root)) {
                paths.sorted(Comparator.reverseOrder()).forEach(candidate -> candidate.toFile().delete());
            }
        }
        autonomousModeRowContract();
    }

    private static void definitionContract() {
        check(OwnerUserGuiSettings.ALL.size() == 6, "six owner settings are declared");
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
        GuiSettingDefinition routing = OwnerUserGuiSettings.ALL.get(4);
        check("owner.modelRouting".equals(routing.id()) && routing.type() == GuiSettingType.BOOLEAN,
                "modelRouting is the fifth owner setting and a boolean");
        check("profiles_models".equals(routing.tabWireName())
                        && routing.section() == GuiSettingSections.MODEL_SUGGESTIONS
                        && "set.owner.modelRouting".equals(routing.action()),
                "modelRouting is under Model suggestions with the ordinary set action");
        check(GuiSettingsCatalog.find("owner.modelRouting").orElse(null) == routing,
                "catalog reuses the routing definition");
    }

    private static void modelRoutingContract(Path root) throws Exception {
        UUID owner = UUID.randomUUID();
        Path path = root.resolve("routing/user-settings.json");
        check("true".equals(OwnerUserGuiSettings.snapshot(path).values().get("modelRouting")),
                "routing is on when nothing was saved");
        GuiActionResult otherPlayer = OwnerUserGuiSettings.update(
                path, owner, UUID.randomUUID(), "modelRouting", "false");
        check(!otherPlayer.success() && "owner_required".equals(otherPlayer.reasonCode()),
                "another player can't switch a player's routing");
        GuiActionResult badValue = OwnerUserGuiSettings.update(path, owner, owner, "modelRouting", "off");
        check(!badValue.success() && "invalid_value".equals(badValue.reasonCode()) && !Files.exists(path),
                "a value that isn't true or false saves nothing");
        check(OwnerUserGuiSettings.update(path, owner, owner, "suggestionPreset", "server_default").success(),
                "preset saved");
        check(OwnerUserGuiSettings.update(path, owner, owner, "modelRouting", "false").success(),
                "routing switched off");
        var saved = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
        check(saved.get("modelRouting").getAsJsonPrimitive().isBoolean() && !saved.get("modelRouting").getAsBoolean()
                        && "server_default".equals(saved.get("suggestionPreset").getAsString()),
                "off is written as a boolean and the preset is left alone");
        check("false".equals(OwnerUserGuiSettings.snapshot(path).values().get("modelRouting")),
                "snapshot serves the saved off value");
        check(OwnerUserGuiSettings.update(path, owner, owner, "modelRouting", "true").success()
                        && "true".equals(OwnerUserGuiSettings.snapshot(path).values().get("modelRouting")),
                "routing switched on again");
        Files.writeString(path, "{broken", StandardCharsets.UTF_8);
        check("false".equals(OwnerUserGuiSettings.snapshot(path).values().get("modelRouting")),
                "a damaged file shows routing as off");
    }

    /** What the menu and the guide lock, and the reason they give. */
    private static void settingAccessContract() {
        GuiSettingDefinition language = OwnerUserGuiSettings.ALL.get(0);
        GuiSettingDefinition preset = OwnerUserGuiSettings.ALL.get(1);
        GuiSettingDefinition surge = OwnerUserGuiSettings.ALL.get(2);
        GuiSettingDefinition routing = OwnerUserGuiSettings.ALL.get(4);
        Map<String, String> off = Map.of("canManageOwner", "true", "setting.owner.modelRouting", "false");
        for (GuiSettingDefinition locked : List.of(preset, surge)) {
            check(!SettingAccess.canEdit(locked, off)
                            && SettingAccess.lockReason(locked, off).equals(Optional.of(
                            "screen.player2npc.ui.onboarding.routing.preset_disabled"))
                            && SettingAccess.routingOffReason(locked, off).isPresent(),
                    "routing off locks " + locked.id() + " with its reason");
        }
        for (GuiSettingDefinition open : List.of(routing, language)) {
            check(SettingAccess.canEdit(open, off) && SettingAccess.lockReason(open, off).isEmpty(),
                    "routing off leaves " + open.id() + " usable");
        }
        Map<String, String> on = Map.of("canManageOwner", "true", "setting.owner.modelRouting", "true",
                "settingsLoadFailed.owner", "true");
        check(SettingAccess.canEdit(preset, on) && SettingAccess.canEdit(surge, on)
                        && SettingAccess.canEdit(routing, on),
                "with routing on nothing is locked, and a damaged file of the player's own locks nothing");

        GuiSettingDefinition shared = GuiSettingsCatalog.find("server.callByNameChat").orElseThrow();
        Map<String, String> guest = Map.of("canManageGlobal", "false");
        check(!SettingAccess.canEdit(shared, guest) && SettingAccess.lockReason(shared, guest).equals(Optional.of(
                        "command.player2npc.user_settings.server_lifecycle_host_or_op_required")),
                "a shared setting needs the host or an operator");
        Map<String, String> broken = Map.of("canManageGlobal", "true", "settingsLoadFailed.server", "true");
        check(!SettingAccess.canEdit(shared, broken) && SettingAccess.lockReason(shared, broken).equals(Optional.of(
                        "screen.player2npc.ui.settings.status.load_failed")),
                "a shared settings file that couldn't be loaded locks its rows");
        Map<String, String> operator = Map.of("canManageGlobal", "true");
        check(SettingAccess.canEdit(shared, operator) && SettingAccess.lockReason(shared, operator).isEmpty(),
                "host or operator may change a shared setting");
        GuiSettingDefinition chunks = GuiSettingsCatalog.find("pe.chunkLoadingEnabled").orElseThrow();
        Map<String, String> dedicated = Map.of("canManageGlobal", "false", "dedicatedServer", "true");
        check(SettingAccess.lockReason(chunks, dedicated).equals(Optional.of(
                        "screen.player2npc.ui.settings.chunk_loading.server_decides")),
                "the chunk loading reason comes before the host or operator reason");
        check(!SettingAccess.canEdit(shared, Map.of()) && SettingAccess.lockReason(shared, Map.of()).isEmpty(),
                "without a snapshot nothing is editable and no reason is claimed");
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

    /** The names the setup guide uses, the row's English text and when a change is written. */
    private static void autonomousModeRowContract() throws Exception {
        GuiSettingDefinition row = OwnerUserGuiSettings.ALL.get(OwnerUserGuiSettings.ALL.size() - 1);
        check("autonomousModeOverride".equals(row.configKey()), "override is the last owner setting");
        check(row.type() == GuiSettingType.BOOLEAN && row.effect() == GuiSettingEffect.LIVE,
                "override is a live boolean");
        check("behavior".equals(row.tabWireName()) && row.section() == GuiSettingSections.GENERAL_LIMITS,
                "override is in Behavior, general limits");
        check("setting.owner.autonomousModeOverride".equals(row.snapshotField()), "agreed snapshot field");
        check("set.owner.autonomousModeOverride".equals(row.action()), "agreed action");
        check("screen.player2npc.ui.settings.owner.autonomousModeOverride.title".equals(row.titleKey()),
                "title key");
        check("screen.player2npc.ui.settings.owner.autonomousModeOverride.description".equals(row.descriptionKey()),
                "description key");
        try (var stream = OwnerUserGuiSettingsSelfTest.class.getClassLoader()
                .getResourceAsStream("assets/player2npc/lang/en_us.json")) {
            var english = JsonParser.parseString(new String(stream.readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            check("Autonomous mode for all companions".equals(english.get(row.titleKey()).getAsString()),
                    "title text");
            check(("Changing this sets all of your companions and is the default for new ones. You can still change "
                    + "each companion on its card.").equals(english.get(row.descriptionKey()).getAsString()),
                    "description text");
        }

        UUID owner = UUID.randomUUID();
        Path root = Files.createTempDirectory("player2npc-owner-autonomy-");
        Path path = root.resolve("user-settings.json");
        String key = OwnerUserSettingsStorage.KEY_AUTONOMOUS_MODE_OVERRIDE;
        try {
            check("true".equals(OwnerUserGuiSettings.snapshot(path, true).values().get(key))
                            && "false".equals(OwnerUserGuiSettings.snapshot(path, false).values().get(key)),
                    "while nothing is saved the row shows the starting value");
            check(OwnerUserGuiSettings.update(path, owner, owner, key, "true", true).success()
                            && Files.notExists(path),
                    "sending the starting value writes nothing");
            check("invalid_value".equals(
                            OwnerUserGuiSettings.update(path, owner, owner, key, "on", true).reasonCode())
                            && Files.notExists(path),
                    "only true and false are accepted");

            OwnerUserSettingsStorage.savePlainKey(path, key, new JsonPrimitive(false));
            check("false".equals(OwnerUserGuiSettings.snapshot(path, true).values().get(key)),
                    "the saved value reads back");
            String firstFlip = read(path).get(OwnerUserSettingsStorage.KEY_AUTONOMOUS_MODE_FLIP_ID).getAsString();
            check(!firstFlip.isBlank(), "the first save writes a flip id");
            check(OwnerUserGuiSettings.update(path, owner, owner, key, "false", true).success()
                            && firstFlip.equals(read(path)
                                    .get(OwnerUserSettingsStorage.KEY_AUTONOMOUS_MODE_FLIP_ID).getAsString()),
                    "the same value again keeps the flip id");
            check(OwnerUserGuiSettings.update(path, owner, owner, key, "true", true).success()
                            && read(path).get(key).getAsBoolean()
                            && !firstFlip.equals(read(path)
                                    .get(OwnerUserSettingsStorage.KEY_AUTONOMOUS_MODE_FLIP_ID).getAsString()),
                    "a change writes the value and a new flip id");

            Files.writeString(path, "{broken", StandardCharsets.UTF_8);
            OwnerUserGuiSettings.SnapshotResult damaged = OwnerUserGuiSettings.snapshot(path, true);
            check(damaged.loadFailed() && "false".equals(damaged.values().get(key)),
                    "a damaged file shows off and the load failure");
            check(OwnerUserGuiSettings.update(path, owner, owner, key, "false", true).success()
                            && !read(path).get(key).getAsBoolean(),
                    "a change on a damaged file is always written, also off");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path candidate : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(candidate);
                }
            }
        }
    }

    private static com.google.gson.JsonObject read(Path path) throws Exception {
        return JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("OwnerUserGuiSettingsSelfTest failed: " + message);
        }
    }
}
