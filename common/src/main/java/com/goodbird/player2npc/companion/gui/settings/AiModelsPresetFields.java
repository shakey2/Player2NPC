package com.goodbird.player2npc.companion.gui.settings;

import com.google.gson.JsonObject;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore.PresetMenuEntry;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore.SuggestionSnapshot;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore.State;
import com.google.gson.Gson;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Encodes the server's one published preset snapshot for the existing settings snapshot packet. */
public final class AiModelsPresetFields {
    public static final String PREFIX = "aiModels.presets.";
    public static final String FORMAT = "1";
    private static final Gson GSON = new Gson();

    private AiModelsPresetFields() {
    }

    public static Map<String, String> build() {
        return build(ModelSuggestionStore.snapshot());
    }

    public static Map<String, String> build(SuggestionSnapshot snapshot) {
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put(PREFIX + "format", FORMAT);
        fields.put(PREFIX + "identity", snapshot.listIdentity());
        if (snapshot.state() != State.READY) {
            fields.put(PREFIX + "count", "0");
            return Map.copyOf(fields);
        }
        if (snapshot.menuEntries().size() > ModelSuggestionStore.MAX_LOADED_PRESETS) {
            throw new IllegalArgumentException("preset list exceeds the R7 field bound");
        }
        fields.put(PREFIX + "count", Integer.toString(snapshot.menuEntries().size()));
        int index = 0;
        for (PresetMenuEntry preset : snapshot.menuEntries()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("id", preset.id());
            entry.addProperty("origin", preset.origin().name().toLowerCase(Locale.ROOT));
            if (preset.nameKey() != null) {
                entry.addProperty("nameKey", preset.nameKey());
            } else if (preset.name() != null) {
                entry.addProperty("name", preset.name());
            } else {
                throw new IllegalArgumentException("preset label missing");
            }
            entry.addProperty("description", preset.description());
            String value = GSON.toJson(entry);
            if (value.length() > 4096) {
                throw new IllegalArgumentException("preset entry exceeds the GUI value bound");
            }
            fields.put(PREFIX + index++, value);
        }
        return Map.copyOf(fields);
    }
}
