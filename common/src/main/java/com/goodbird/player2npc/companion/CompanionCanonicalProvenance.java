package com.goodbird.player2npc.companion;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Durable authority provenance for each character-name to companion-UUID mapping. */
final class CompanionCanonicalProvenance {
    private static final String KEY_OWNER_UUID = "ownerUuid";
    private static final String KEY_CHARACTER_ID = "characterId";
    private static final String KEY_MAPPED_UUID = "mappedUuid";
    private static final String KEY_SOURCE = "source";
    private static final String KEY_BASELINE = "baselineMutationState";
    private static final String KEY_STATE_LINEAGE = "player2npcCanonicalLineage";

    enum Source {
        AUTHORITATIVE_RECEIPT,
        DISK_FALLBACK_UNVERIFIED,
        LEGACY_UNKNOWN
    }

    record Entry(
            UUID ownerUuid,
            String characterId,
            UUID mappedUuid,
            Source source,
            CompoundTag baselineMutationState) {
        Entry {
            baselineMutationState = baselineMutationState == null
                    ? null : baselineMutationState.copy();
        }

        boolean matches(UUID owner, String requestedCharacterId, UUID mapped) {
            return ownerUuid != null
                    && ownerUuid.equals(owner)
                    && characterId != null
                    && !characterId.isBlank()
                    && characterId.equals(requestedCharacterId)
                    && mappedUuid != null
                    && mappedUuid.equals(mapped);
        }

        boolean isUnverifiedLineage() {
            return source != Source.AUTHORITATIVE_RECEIPT;
        }
    }

    private CompanionCanonicalProvenance() {
    }

    static Entry authoritative(UUID ownerUuid, String characterId, UUID mappedUuid) {
        return new Entry(
                ownerUuid, characterId, mappedUuid, Source.AUTHORITATIVE_RECEIPT, null);
    }

    static Entry unverifiedDiskFallback(
            UUID ownerUuid,
            String characterId,
            UUID mappedUuid,
            CompoundTag baselineMutationState) {
        return new Entry(
                ownerUuid,
                characterId,
                mappedUuid,
                Source.DISK_FALLBACK_UNVERIFIED,
                baselineMutationState);
    }

    static Entry legacyUnknown(UUID ownerUuid, String characterId, UUID mappedUuid) {
        return new Entry(ownerUuid, characterId, mappedUuid, Source.LEGACY_UNKNOWN, null);
    }

    /**
     * Chooses lineage for a replacement constructed from disk without an in-memory state receipt.
     * An already-unverified lineage keeps its ORIGINAL baseline across UUID replacement; otherwise a
     * first disk fallback starts a new provisional baseline from the state it just loaded.
     */
    static Entry diskBackedReplacement(
            Entry prior,
            UUID ownerUuid,
            String characterId,
            UUID newMappedUuid,
            CompoundTag loadedStateBaseline) {
        if (prior != null
                && ownerUuid != null && ownerUuid.equals(prior.ownerUuid())
                && characterId != null && characterId.equals(prior.characterId())
                && prior.source() != Source.AUTHORITATIVE_RECEIPT) {
            return new Entry(
                    ownerUuid,
                    characterId,
                    newMappedUuid,
                    prior.source(),
                    prior.baselineMutationState());
        }
        return unverifiedDiskFallback(
                ownerUuid, characterId, newMappedUuid, loadedStateBaseline);
    }

    static CompoundTag carryIntoState(CompoundTag state, Entry lineage) {
        CompoundTag carried = state == null ? new CompoundTag() : state.copy();
        if (lineage == null || lineage.ownerUuid() == null
                || lineage.characterId() == null || lineage.characterId().isBlank()
                || lineage.source() == null) {
            return carried;
        }
        CompoundTag encoded = new CompoundTag();
        encoded.putUUID(KEY_OWNER_UUID, lineage.ownerUuid());
        encoded.putString(KEY_CHARACTER_ID, lineage.characterId());
        encoded.putString(KEY_SOURCE, lineage.source().name());
        if (lineage.baselineMutationState() != null) {
            encoded.put(KEY_BASELINE, lineage.baselineMutationState().copy());
        }
        carried.put(KEY_STATE_LINEAGE, encoded);
        return carried;
    }

    static Entry fromStateOrLegacy(
            CompoundTag state, UUID ownerUuid, String characterId, UUID newMappedUuid) {
        DecodedLineage decoded = decodeStateLineage(state, ownerUuid, characterId);
        if (newMappedUuid == null) {
            return legacyUnknown(ownerUuid, characterId, newMappedUuid);
        }
        return new Entry(
                ownerUuid, characterId, newMappedUuid, decoded.source(), decoded.baseline());
    }

    static Source sourceFromStateOrLegacy(
            CompoundTag state, UUID ownerUuid, String characterId) {
        return decodeStateLineage(state, ownerUuid, characterId).source();
    }

    private record DecodedLineage(Source source, CompoundTag baseline) {
    }

    private static DecodedLineage decodeStateLineage(
            CompoundTag state, UUID ownerUuid, String characterId) {
        if (ownerUuid == null || characterId == null || characterId.isBlank()
                || state == null || !state.contains(KEY_STATE_LINEAGE, 10)) {
            return new DecodedLineage(Source.LEGACY_UNKNOWN, null);
        }
        CompoundTag encoded = state.getCompound(KEY_STATE_LINEAGE);
        if (!encoded.hasUUID(KEY_OWNER_UUID)
                || !ownerUuid.equals(encoded.getUUID(KEY_OWNER_UUID))
                || !encoded.contains(KEY_CHARACTER_ID, 8)
                || !characterId.equals(encoded.getString(KEY_CHARACTER_ID))
                || !encoded.contains(KEY_SOURCE, 8)) {
            return new DecodedLineage(Source.LEGACY_UNKNOWN, null);
        }
        Source source;
        try {
            source = Source.valueOf(encoded.getString(KEY_SOURCE));
        } catch (IllegalArgumentException malformedSource) {
            return new DecodedLineage(Source.LEGACY_UNKNOWN, null);
        }
        CompoundTag baseline = encoded.contains(KEY_BASELINE, 10)
                ? encoded.getCompound(KEY_BASELINE).copy() : null;
        return new DecodedLineage(source, baseline);
    }

    static CompoundTag encode(Map<String, Entry> entries) {
        CompoundTag root = new CompoundTag();
        if (entries == null) {
            return root;
        }
        entries.forEach((characterName, entry) -> {
            if (characterName == null || characterName.isBlank() || entry == null
                    || entry.ownerUuid() == null || entry.characterId() == null
                    || entry.characterId().isBlank() || entry.mappedUuid() == null
                    || entry.source() == null) {
                return;
            }
            CompoundTag encoded = new CompoundTag();
            encoded.putUUID(KEY_OWNER_UUID, entry.ownerUuid());
            encoded.putString(KEY_CHARACTER_ID, entry.characterId());
            encoded.putUUID(KEY_MAPPED_UUID, entry.mappedUuid());
            encoded.putString(KEY_SOURCE, entry.source().name());
            if (entry.baselineMutationState() != null) {
                encoded.put(KEY_BASELINE, entry.baselineMutationState().copy());
            }
            root.put(characterName, encoded);
        });
        return root;
    }

    static Map<String, Entry> decode(CompoundTag root, UUID expectedOwnerUuid) {
        Map<String, Entry> decoded = new HashMap<>();
        if (root == null || expectedOwnerUuid == null) {
            return decoded;
        }
        for (String characterName : root.getAllKeys()) {
            if (!root.contains(characterName, 10)) {
                continue;
            }
            CompoundTag encoded = root.getCompound(characterName);
            if (!encoded.hasUUID(KEY_OWNER_UUID)
                    || !expectedOwnerUuid.equals(encoded.getUUID(KEY_OWNER_UUID))
                    || !encoded.hasUUID(KEY_MAPPED_UUID)
                    || !encoded.contains(KEY_CHARACTER_ID, 8)
                    || encoded.getString(KEY_CHARACTER_ID).isBlank()
                    || !encoded.contains(KEY_SOURCE, 8)) {
                continue;
            }
            Source source;
            try {
                source = Source.valueOf(encoded.getString(KEY_SOURCE));
            } catch (IllegalArgumentException malformedSource) {
                continue;
            }
            CompoundTag baseline = encoded.contains(KEY_BASELINE, 10)
                    ? encoded.getCompound(KEY_BASELINE).copy() : null;
            decoded.put(characterName, new Entry(
                    expectedOwnerUuid,
                    encoded.getString(KEY_CHARACTER_ID),
                    encoded.getUUID(KEY_MAPPED_UUID),
                    source,
                    baseline));
        }
        return decoded;
    }
}
