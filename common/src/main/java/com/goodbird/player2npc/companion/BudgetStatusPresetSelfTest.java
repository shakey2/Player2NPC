package com.goodbird.player2npc.companion;

import com.google.gson.JsonObject;
import com.player2.playerengine.player2api.config.Player2PayerMode;
import com.player2.playerengine.player2api.routing.ModelSuggestionResolver;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore;
import com.player2.playerengine.player2api.routing.SuggestionContext;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.network.chat.Component;

/** Offline coverage for budget status's effective suggestion preset line and malformed routing settings. */
public final class BudgetStatusPresetSelfTest {
    private BudgetStatusPresetSelfTest() { }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("player2npc-budget-status-preset-");
        try {
            Path presets = root.resolve("playerengine/suggestion_presets");
            Files.createDirectories(presets);
            JsonObject replacement = new JsonObject();
            replacement.addProperty("schemaVersion", 1);
            replacement.addProperty("description", "replacement");
            replacement.addProperty("name", "screen.player2npc.ui.tab.ai_models");
            Files.writeString(presets.resolve("balance-a.json"), replacement.toString(), StandardCharsets.UTF_8);
            // A replacement without "name" keeps the built-in's translated name.
            JsonObject translated = new JsonObject();
            translated.addProperty("schemaVersion", 1);
            translated.addProperty("description", "translated name");
            Files.writeString(presets.resolve("balance-b.json"), translated.toString(), StandardCharsets.UTF_8);
            ModelSuggestionStore.SuggestionSnapshot snapshot = ModelSuggestionStore.reload(root.resolve("playerengine"));
            ModelSuggestionResolver.PresetSelection selection = ModelSuggestionResolver.selectPreset(
                    new SuggestionContext(null, "offline", Player2PayerMode.OWNER_PAYS_ALL, false,
                            SuggestionContext.SERVER_DEFAULT, true, false, true), snapshot, "removed-server-default");
            check(selection != null && "balance-a".equals(selection.usedId()), "removed server default selects replaced balance-a");
            Component line = BudgetCommands.buildEffectivePresetLine(selection, snapshot);
            // Structure checks only: the self-test JVM has no mod lang, so a translatable's getString() is just its key.
            check(line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents,
                    "budget status line uses its production translated message");
            net.minecraft.network.chat.contents.TranslatableContents lineContents =
                    (net.minecraft.network.chat.contents.TranslatableContents) line.getContents();
            Object[] lineArgs = lineContents.getArgs();
            check("command.player2npc.budget.status.suggestions.effective".equals(lineContents.getKey())
                            && lineArgs.length == 3
                            && lineArgs[0] instanceof Component requestedArg
                            && SuggestionContext.SERVER_DEFAULT.equals(requestedArg.getString())
                            && lineArgs[1] instanceof Component usedArg
                            && "screen.player2npc.ui.tab.ai_models".equals(usedArg.getString())
                            && lineArgs[2] instanceof Component reasonArg
                            && reasonArg.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents reasonContents
                            && "command.player2npc.budget.status.suggestions.reason.server_default_not_loaded".equals(reasonContents.getKey()),
                    "real budget status line contains requested id, used label, and fallback reason");
            check(BudgetCommands.effectivePresetLabel("balance-a", snapshot).getContents()
                            instanceof net.minecraft.network.chat.contents.PlainTextContents.LiteralContents,
                    "budget status renders key-shaped literal preset names as literal text");
            ModelSuggestionResolver.PresetSelection translatedSelection = ModelSuggestionResolver.selectPreset(
                    new SuggestionContext(new java.util.UUID(0L, 1L), "offline", Player2PayerMode.OWNER_PAYS_ALL, false,
                            "balance-b", true, false, true), snapshot, "balance-a");
            check(translatedSelection != null && "balance-b".equals(translatedSelection.usedId()),
                    "identified payer's saved balance-b is used");
            check(BudgetCommands.effectivePresetLabel(translatedSelection.usedId(), snapshot).getContents()
                            instanceof net.minecraft.network.chat.contents.TranslatableContents,
                    "budget status renders nameKey preset labels as translated text");

            Path routed = root.resolve("routed-user-settings.json");
            Files.writeString(routed, "{\"modelRouting\":false,\"suggestionPreset\":\"balance-b\"}",
                    StandardCharsets.UTF_8);
            check("command.player2npc.budget.status.routing_off".equals(key(BudgetCommands.suggestionStatusLine(
                            OwnerUserSettingsStorage.loadRoutingSettings(routed), translatedSelection, snapshot))),
                    "routing off prints the off line in place of the preset line");
            Files.writeString(routed, "{\"suggestionPreset\":\"balance-b\"}", StandardCharsets.UTF_8);
            check("command.player2npc.budget.status.suggestions.effective".equals(key(
                            BudgetCommands.suggestionStatusLine(OwnerUserSettingsStorage.loadRoutingSettings(routed),
                                    translatedSelection, snapshot))),
                    "routing on prints the preset line");

            Path settings = root.resolve("user-settings.json");
            Files.writeString(settings, "{ malformed", StandardCharsets.UTF_8);
            OwnerUserSettingsStorage.RoutingSettings unreadable = OwnerUserSettingsStorage.loadRoutingSettings(settings);
            check(unreadable.unreadable(), "malformed owner routing settings are marked unreadable");
            check("command.player2npc.budget.status.routing_off".equals(key(
                            BudgetCommands.suggestionStatusLine(unreadable, translatedSelection, snapshot))),
                    "malformed settings report routing as off");
            check(!Files.readString(settings, StandardCharsets.UTF_8).isBlank(), "malformed settings are not rewritten");
            OwnerUserSettingsStorage.RoutingSettings missing = OwnerUserSettingsStorage.loadRoutingSettings(root.resolve("missing.json"));
            check(!missing.unreadable(), "missing owner settings file is not marked unreadable");
        } finally {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); }
                    catch (Exception e) { throw new AssertionError("failed to clean " + path, e); }
                });
            }
        }
        System.out.println("BudgetStatusPresetSelfTest: all checks passed");
    }

    private static String key(Component line) {
        return ((net.minecraft.network.chat.contents.TranslatableContents) line.getContents()).getKey();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("BudgetStatusPresetSelfTest failed: " + message);
    }
}
