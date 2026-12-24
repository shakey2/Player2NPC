package com.goodbird.player2npc.client.gui.settings;

import com.google.gson.JsonObject;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.gui.GuiProtocol;
import com.goodbird.player2npc.companion.gui.Player2NpcGuiSnapshot;
import com.goodbird.player2npc.companion.gui.settings.GuiSettingsCatalog;
import com.goodbird.player2npc.companion.OwnerUserSettingsStorage;
import com.goodbird.player2npc.companion.gui.settings.AiModelsPresetFields;
import com.goodbird.player2npc.network.GuiSnapshotPacket;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore;
import com.player2.playerengine.player2api.routing.ModelSuggestionResolver;
import com.player2.playerengine.player2api.routing.SuggestionContext;
import com.player2.playerengine.player2api.config.Player2PayerMode;
import net.minecraft.network.FriendlyByteBuf;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** R7 list validation and the real settings snapshot packet round trip. */
public final class PresetChoicesSelfTest {
    private static final String PREFIX = AiModelsPresetFields.PREFIX;
    private static final List<String> BUILT_INS = ModelSuggestionStore.BUILTIN_PRESET_IDS;

    private PresetChoicesSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        runAll();
        System.out.println("PresetChoicesSelfTest: all checks passed");
    }

    public static void runAll() throws Exception {
        Path root = Files.createTempDirectory("player2npc-preset-choices-");
        try {
            Map<String, String> roundTripFields = realSnapshotRoundTrip(root);
            dynamicListAndMalformedCases(roundTripFields);
            replacementLabelForms(root.resolve("replacement-fixture"));
            missingServerDefaultUsesReplacedBalanceA(root.resolve("missing-default-fixture"));
            statusNamesNoPresetWhileRoutingIsOff();
        } finally {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); }
                    catch (Exception error) { throw new AssertionError("failed to clean self-test path", error); }
                });
            }
        }
    }

    private static void statusNamesNoPresetWhileRoutingIsOff() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("modelRouting", "true");
        fields.put("activePresetName", "Balance (test A)");
        fields.put("requestedPreset", "removed-id");
        fields.put("presetMissing", "true");
        fields.put("canManage", "true");
        fields.put("loadedPresets", "balance-a, budget-a");
        fields.put("defaultSuggestionPresetName", "Balance (test A)");
        fields.put("payerExplanation", "owner_pays");
        String status = "screen.player2npc.ui.ai_models.status.";
        List<String> on = statusKeys(fields);
        check(on.equals(List.of(status + "active_preset", status + "preset_missing", status + "surge",
                        status + "owner_pays", status + "manager_presets", status + "manager_default",
                        status + "schedule.absent")),
                "status lines with routing on: " + on);
        fields.put("modelRouting", "false");
        List<String> off = statusKeys(fields);
        check(off.equals(List.of(status + "routing_off", status + "owner_pays")),
                "routing off replaces every line that names a preset or the surge setting: " + off);
        check(AiModelsStatus.lines(Map.of()).isEmpty(), "no snapshot, no status lines");
    }

    private static List<String> statusKeys(Map<String, String> fields) {
        return AiModelsStatus.lines(fields).stream()
                .map(line -> ((net.minecraft.network.chat.contents.TranslatableContents) line.text().getContents())
                        .getKey())
                .toList();
    }

    private static Map<String, String> realSnapshotRoundTrip(Path root) throws Exception {
        Path playerengine = root.resolve("full-list/playerengine");
        Path folder = playerengine.resolve("suggestion_presets");
        Files.createDirectories(folder);
        for (int i = 0; i < 32; i++) {
            String id = String.format(java.util.Locale.ROOT, "custom-%02d", i);
            writeNewPreset(folder, id, i == 0 ? "😀".repeat(40) : "Custom " + i,
                    i == 0 ? "😀".repeat(200) : "Description " + i);
        }
        ModelSuggestionStore.SuggestionSnapshot snapshot = ModelSuggestionStore.reload(playerengine);
        Map<String, String> fields = new LinkedHashMap<>(AiModelsPresetFields.build(snapshot));
        fields.put("setting.owner.suggestionPreset", "server_default");
        fields.put("setting.owner.surgeRouting", "true");
        fields.put("setting.server.defaultSuggestionPreset", "balance-a");
        for (int i = 0; i < 12; i++) fields.put("common." + i, "x");
        FriendlyByteBuf buffer = GuiSnapshotPacket.create(new Player2NpcGuiSnapshot(
                Player2NpcTab.PROFILES_MODELS, fields));
        GuiSnapshotPacket decoded = new GuiSnapshotPacket(buffer);
        check(decoded.fields().equals(fields), "real helper fields survive GuiSnapshotPacket without truncation");
        PresetChoices.Result parsed = PresetChoices.read(decoded.fields(), OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET);
        check(parsed.available() && parsed.values().size() == 42,
                "real 41-entry server list parses on client with Server default");
        check("😀".repeat(40).equals(parsed.values().get(10).literalName()),
                "long Unicode custom name survives the real snapshot round trip");
        check(decoded.fields().get(PREFIX + "9").contains("😀".repeat(200)),
                "200 supplementary code points survive the real snapshot round trip");
        check(fields.size() <= GuiProtocol.MAX_FIELDS, "actual settings plus R7 fields stay below MAX_FIELDS");
        check(GuiSettingsCatalog.forTab("profiles_models").size() == 4,
                "AI Models settings catalog has the four searchable controls");
        buffer.release();
        return decoded.fields();
    }

    private static void dynamicListAndMalformedCases(Map<String, String> fields) {
        PresetChoices.Result owner = PresetChoices.read(fields, "suggestionPreset");
        PresetChoices.Result server = PresetChoices.read(fields, "defaultSuggestionPreset");
        check(owner.available() && owner.values().size() == 42, "41 loaded entries plus Server default are available");
        check(server.available() && server.values().size() == 41, "manager list excludes Server default");
        check("server_default".equals(owner.values().get(0).id()), "Server default is the first player choice");
        for (int i = 0; i < BUILT_INS.size(); i++) {
            check(BUILT_INS.get(i).equals(server.values().get(i).id()), "built-in order is R8 at index " + i);
        }
        check("custom-00".equals(server.values().get(9).id()), "custom entries follow the built-ins in ASCII order");
        check(server.values().get(1).nameKey() != null, "replacement with a translation key keeps the key");
        check("😀".repeat(40).equals(server.values().get(9).literalName()), "literal custom name is preserved");
        check(fields.get(PREFIX + "9").contains("😀".repeat(200)), "200 supplementary code points survive encoding");
        check(PresetChoices.current(server, "removed-id").nameKey()
                        .equals("screen.player2npc.ui.ai_models.preset.missing"),
                "unknown current value is shown as missing instead of the first option");
        check("budget-a".equals(PresetChoices.next(server, "removed-id")),
                "explicit cycle from a missing value starts at the first loaded option");

        Map<String, String> malformed = new LinkedHashMap<>(fields);
        malformed.put(PREFIX + "15", "{bad-json");
        check(!PresetChoices.read(malformed, "suggestionPreset").available(),
                "one malformed entry rejects the full list");
        malformed = new LinkedHashMap<>(fields);
        malformed.put(PREFIX + "format", "99");
        check(!PresetChoices.read(malformed, "defaultSuggestionPreset").available(),
                "unsupported format rejects the full list");
        malformed = new LinkedHashMap<>(fields);
        malformed.put(PREFIX + "count", "0");
        check(!PresetChoices.read(malformed, "suggestionPreset").available(),
                "empty list is unavailable");
    }

    private static void replacementLabelForms(Path root) throws Exception {
        Path playerengine = root.resolve("playerengine");
        Path folder = playerengine.resolve("suggestion_presets");
        Files.createDirectories(folder);
        writeReplacement(folder, "budget-b", null);
        writeReplacement(folder, "budget-c", "screen.player2npc.ui.tab.ai_models");
        for (int i = 0; i < 30; i++) {
            String id = String.format(java.util.Locale.ROOT, "other-%02d", i);
            writeNewPreset(folder, id, "Other " + i, "Description");
        }
        Map<String, String> fields = AiModelsPresetFields.build(ModelSuggestionStore.reload(playerengine));
        PresetChoices.Result choices = PresetChoices.read(fields, "defaultSuggestionPreset");
        check(choices.available() && choices.values().size() == 39,
                "replacement fixture retains nine built-ins and adds 30 new entries");
        check(choices.values().get(1).nameKey() != null,
                "replacement without a name keeps the built-in translation key");
        check("screen.player2npc.ui.tab.ai_models".equals(choices.values().get(2).literalName())
                        && "screen.player2npc.ui.tab.ai_models".equals(choices.values().get(2).label().getString()),
                "literal name equal to a real translation key remains literal");
        check(choices.values().get(2).label().getContents() instanceof net.minecraft.network.chat.contents.PlainTextContents.LiteralContents,
                "overview preset label renders a key-shaped literal name as literal text");
        check(choices.values().get(1).label().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents,
                "overview preset label renders a nameKey preset as translated text");
    }

    private static void missingServerDefaultUsesReplacedBalanceA(Path root) throws Exception {
        Path folder = root.resolve("playerengine/suggestion_presets");
        Files.createDirectories(folder);
        writeReplacement(folder, "balance-a", "Replacement Balance A");
        ModelSuggestionStore.SuggestionSnapshot snapshot = ModelSuggestionStore.reload(root.resolve("playerengine"));
        SuggestionContext context = new SuggestionContext(null, "unidentified", Player2PayerMode.OWNER_PAYS_ALL,
                false, SuggestionContext.SERVER_DEFAULT, true, false, true);
        ModelSuggestionResolver.PresetSelection selection = ModelSuggestionResolver.selectPreset(
                context, snapshot, "removed-server-default");
        check(selection != null && "balance-a".equals(selection.usedId())
                        && selection.reason() == ModelSuggestionResolver.SelectionReason.SERVER_DEFAULT_NOT_LOADED,
                "removed server default uses replaced balance-a from the same snapshot with the fallback reason");
    }

    private static void writeNewPreset(Path folder, String id, String name, String description) throws Exception {
        JsonObject entry = new JsonObject();
        entry.addProperty("schemaVersion", 1);
        entry.addProperty("basedOn", "balance-a");
        entry.addProperty("name", name);
        entry.addProperty("description", description);
        Files.writeString(folder.resolve(id + ".json"), entry.toString(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static void writeReplacement(Path folder, String id, String name) throws Exception {
        JsonObject entry = new JsonObject();
        entry.addProperty("schemaVersion", 1);
        if (name != null) entry.addProperty("name", name);
        entry.addProperty("description", "Replacement description");
        Files.writeString(folder.resolve(id + ".json"), entry.toString(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("PresetChoicesSelfTest failed: " + message);
    }
}
