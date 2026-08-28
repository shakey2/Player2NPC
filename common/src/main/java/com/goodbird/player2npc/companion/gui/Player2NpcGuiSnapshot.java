package com.goodbird.player2npc.companion.gui;

import com.goodbird.player2npc.client.gui.Player2NpcTab;
import net.minecraft.nbt.CompoundTag;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public record Player2NpcGuiSnapshot(
        Player2NpcTab tab,
        Map<String, String> fields,
        Map<String, CompoundTag> itemFields,
        long snapshotGeneration,
        DefaultStateActionResult defaultStateActionResult) {
    public Player2NpcGuiSnapshot(Player2NpcTab tab, Map<String, String> fields) {
        this(tab, fields, Map.of(), 0L, null);
    }

    public Player2NpcGuiSnapshot(
            Player2NpcTab tab, Map<String, String> fields, Map<String, CompoundTag> itemFields) {
        this(tab, fields, itemFields, 0L, null);
    }

    public Player2NpcGuiSnapshot {
        Map<String, String> clean = new LinkedHashMap<>();
        if (fields != null) {
            fields.entrySet().stream().limit(GuiProtocol.MAX_FIELDS).forEach(entry -> {
                String key = entry.getKey() == null ? "" : entry.getKey();
                if (key.length() > GuiProtocol.MAX_KEY_LENGTH) {
                    key = key.substring(0, GuiProtocol.MAX_KEY_LENGTH);
                }
                clean.put(key, GuiProtocol.clampValue(entry.getValue()));
            });
        }
        fields = Map.copyOf(clean);

        Map<String, CompoundTag> cleanItemFields = new LinkedHashMap<>();
        if (itemFields != null) {
            itemFields.entrySet().stream().limit(GuiProtocol.MAX_ITEM_FIELDS).forEach(entry -> {
                String key = entry.getKey() == null ? "" : entry.getKey();
                if (key.length() > GuiProtocol.MAX_KEY_LENGTH) {
                    key = key.substring(0, GuiProtocol.MAX_KEY_LENGTH);
                }
                CompoundTag value = entry.getValue();
                if (value != null && !value.isEmpty()) {
                    cleanItemFields.put(key, value.copy());
                }
            });
        }
        itemFields = Map.copyOf(cleanItemFields);
        snapshotGeneration = Math.max(0L, snapshotGeneration);
        if (defaultStateActionResult != null
                && defaultStateActionResult.snapshotGeneration() != snapshotGeneration) {
            defaultStateActionResult = defaultStateActionResult.atGeneration(snapshotGeneration);
        }
    }

    public String get(String key) {
        return fields.getOrDefault(key, "");
    }

    public record DefaultStateActionResult(
            UUID actionId,
            boolean accepted,
            String desiredState,
            long revision,
            String observedExecutionStatus,
            String reasonToken,
            long snapshotGeneration) {
        public DefaultStateActionResult {
            if (actionId == null) {
                throw new IllegalArgumentException("actionId is required");
            }
            desiredState = GuiProtocol.enumToken(desiredState, "IDLE");
            revision = Math.max(0L, revision);
            observedExecutionStatus = GuiProtocol.enumToken(observedExecutionStatus, "UNKNOWN");
            reasonToken = GuiProtocol.enumToken(reasonToken, accepted ? "OK" : "REJECTED");
            snapshotGeneration = Math.max(0L, snapshotGeneration);
        }

        public DefaultStateActionResult atGeneration(long generation) {
            return new DefaultStateActionResult(
                    actionId,
                    accepted,
                    desiredState,
                    revision,
                    observedExecutionStatus,
                    reasonToken,
                    generation);
        }
    }
}
