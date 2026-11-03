package com.goodbird.player2npc.client.gui.settings;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.goodbird.player2npc.companion.OwnerUserSettingsStorage;
import com.goodbird.player2npc.companion.gui.settings.AiModelsPresetFields;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore;
import com.player2.playerengine.player2api.routing.StrictJson;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Validates the complete server-provided R7 list before exposing dynamic enum choices. */
public final class PresetChoices {
    private static final String PREFIX = "aiModels.presets.";
    private static final String OWNER_SETTING = OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET;
    private static final String SERVER_SETTING = "defaultSuggestionPreset";
    private static final List<String> BUILT_INS = ModelSuggestionStore.BUILTIN_PRESET_IDS;

    private PresetChoices() {
    }

    public static Result read(Map<String, String> fields, String settingKey) {
        try {
            if (!AiModelsPresetFields.FORMAT.equals(fields.get(PREFIX + "format"))) return Result.unavailable();
            int count = Integer.parseInt(fields.get(PREFIX + "count"));
            if (count < 0 || count > ModelSuggestionStore.MAX_LOADED_PRESETS) return Result.unavailable();
            if (count == 0) return Result.unavailable();
            String identity = fields.get(PREFIX + "identity");
            if (identity == null || identity.isBlank()) return Result.unavailable();
            ArrayList<Choice> loaded = new ArrayList<>(count);
            Set<String> ids = new HashSet<>();
            int builtinCursor = 0;
            String lastCustom = null;
            boolean customStarted = false;
            for (int i = 0; i < count; i++) {
                String raw = fields.get(PREFIX + i);
                if (raw == null || raw.length() > 4096) return Result.unavailable();
                JsonObject entry = JsonParser.parseString(raw).getAsJsonObject();
                String id = requiredString(entry, "id");
                String origin = requiredString(entry, "origin");
                String description = requiredString(entry, "description");
                if (!ModelSuggestionStore.PRESET_ID.matcher(id).matches() || !ids.add(id)
                        || StrictJson.displayTextProblem(description, 0, 200) != null) return Result.unavailable();
                boolean hasKey = entry.has("nameKey") && entry.get("nameKey").isJsonPrimitive()
                        && entry.getAsJsonPrimitive("nameKey").isString();
                boolean hasName = entry.has("name") && entry.get("name").isJsonPrimitive()
                        && entry.getAsJsonPrimitive("name").isString();
                if (hasKey == hasName) return Result.unavailable();
                if (!("built_in".equals(origin) || "replacement".equals(origin) || "new".equals(origin))) {
                    return Result.unavailable();
                }
                String nameKey = hasKey ? entry.get("nameKey").getAsString() : null;
                String name = hasName ? entry.get("name").getAsString() : null;
                if (hasKey && nameKey.isBlank() || hasName
                        && StrictJson.displayTextProblem(name, 1, 200) != null) {
                    return Result.unavailable();
                }
                int builtinIndex = BUILT_INS.indexOf(id);
                if (builtinIndex >= 0) {
                    if (customStarted || builtinIndex < builtinCursor || "new".equals(origin)) {
                        return Result.unavailable();
                    }
                    builtinCursor = builtinIndex + 1;
                    if ("built_in".equals(origin) && !hasKey) return Result.unavailable();
                } else {
                    customStarted = true;
                    if ("built_in".equals(origin) || lastCustom != null && compareAscii(lastCustom, id) >= 0) {
                        return Result.unavailable();
                    }
                    lastCustom = id;
                }
                if ("new".equals(origin) && !hasName || "replacement".equals(origin) && !hasKey && !hasName) {
                    return Result.unavailable();
                }
                loaded.add(new Choice(id, nameKey, name));
            }
            if (builtinCursor != BUILT_INS.size()) return Result.unavailable();
            if (fields.keySet().stream().anyMatch(key -> key.startsWith(PREFIX) && isEntryIndex(key)
                    && Integer.parseInt(key.substring(PREFIX.length())) >= count)) {
                return Result.unavailable();
            }
            if (!OWNER_SETTING.equals(settingKey) && !SERVER_SETTING.equals(settingKey)) return Result.unavailable();
            if (OWNER_SETTING.equals(settingKey)) {
                loaded.add(0, new Choice(OwnerUserSettingsStorage.DEFAULT_SUGGESTION_PRESET,
                        "screen.player2npc.ui.ai_models.preset.server_default", null));
            }
            return new Result(true, List.copyOf(loaded));
        } catch (RuntimeException invalid) {
            return Result.unavailable();
        }
    }

    public static Choice current(Result choices, String value) {
        if (!choices.available()) return new Choice(value == null ? "" : value,
                "screen.player2npc.ui.settings.value.unavailable", null);
        for (Choice choice : choices.values()) if (choice.id().equals(value)) return choice;
        return new Choice(value == null ? "" : value, "screen.player2npc.ui.ai_models.preset.missing", null);
    }

    public static String next(Result choices, String current) {
        if (!choices.available() || choices.values().isEmpty()) return current;
        for (int i = 0; i < choices.values().size(); i++) {
            if (choices.values().get(i).id().equals(current)) {
                return choices.values().get((i + 1) % choices.values().size()).id();
            }
        }
        return choices.values().get(0).id();
    }

    private static String requiredString(JsonObject object, String key) {
        if (!object.has(key) || !object.get(key).isJsonPrimitive() || !object.getAsJsonPrimitive(key).isString()) {
            throw new IllegalArgumentException("invalid preset field");
        }
        return object.get(key).getAsString();
    }

    private static int compareAscii(String left, String right) {
        int length = Math.min(left.length(), right.length());
        for (int i = 0; i < length; i++) {
            int difference = left.charAt(i) - right.charAt(i);
            if (difference != 0) return difference;
        }
        return left.length() - right.length();
    }

    private static boolean isEntryIndex(String key) {
        try { Integer.parseInt(key.substring(PREFIX.length())); return true; }
        catch (NumberFormatException ignored) { return false; }
    }

    public record Result(boolean available, List<Choice> values) {
        private static Result unavailable() { return new Result(false, List.of()); }
    }

    public record Choice(String id, String nameKey, String literalName) {
        public Component label() {
            if ("screen.player2npc.ui.ai_models.preset.missing".equals(nameKey)) {
                return Component.translatable(nameKey, id);
            }
            if (nameKey != null) return Component.translatable(nameKey);
            if (literalName != null) return Component.literal(literalName);
            return Component.translatable("screen.player2npc.ui.settings.value.unavailable");
        }
    }
}
