package com.goodbird.player2npc.companion.gui;

import com.goodbird.player2npc.companion.AutomatoneEntity;
import com.goodbird.player2npc.companion.CharacterStorageOperations;
import com.goodbird.player2npc.companion.CompanionExperienceKey;
import com.goodbird.player2npc.companion.CompanionExperienceRegistry;
import com.goodbird.player2npc.companion.CompanionExperienceService;
import com.goodbird.player2npc.companion.CompanionManager;
import com.player2.playerengine.state.CompanionCharacterId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.server.MinecraftServer;

/** Bounded, server-authoritative stable-ID projection for the modern companion snapshot. */
public final class CompanionExperienceSnapshotProjection {
    public static final int MAX_ROWS = 40;
    public static final int MAX_FIELDS = 1 + MAX_ROWS * 5;

    private CompanionExperienceSnapshotProjection() {
    }

    public record Entry(
            String characterId,
            String availability,
            String progress,
            String lifetimeExperience,
            String level) {
        /** Compatibility alias for older server-only fixtures; the value is lifetime XP. */
        public String totalExperience() {
            return lifetimeExperience;
        }

        public boolean ready() {
            return "ready".equals(availability);
        }
    }

    public static void append(
            MinecraftServer server,
            UUID ownerUuid,
            List<CharacterStorageOperations.StoredCharacterRow> stored,
            Iterable<AutomatoneEntity> active,
            Map<String, String> fields) {
        append(ownerUuid, stored, active, fields,
                characterId -> CompanionExperienceRegistry.view(server, ownerUuid, characterId));
    }

    /** As above, with the experience of a character taken from {@code lookup}. */
    public static void append(
            UUID ownerUuid,
            List<CharacterStorageOperations.StoredCharacterRow> stored,
            Iterable<AutomatoneEntity> active,
            Map<String, String> fields,
            Function<String, CompanionExperienceService.ExperienceView> lookup) {
        if (fields == null) {
            return;
        }
        // Canonical active bodies are first; offline/stored rows fill the deterministic remainder.
        List<String> activeIds = canonicalActiveIds(
                active, ownerUuid, CompanionManager::canonicalExperienceKeyFor);
        List<String> storedIds = new ArrayList<>();
        if (stored != null) {
            for (CharacterStorageOperations.StoredCharacterRow row : stored) {
                storedIds.add(row == null ? null : row.characterId());
            }
        }
        List<Entry> entries = project(
                unionCandidateIds(activeIds, storedIds),
                lookup,
                Math.max(0, GuiProtocol.MAX_FIELDS - fields.size() - 1));
        if (fields.size() < GuiProtocol.MAX_FIELDS) {
            fields.put("experienceCount", Integer.toString(entries.size()));
        }
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            fields.put("experienceCharacterId." + i, entry.characterId());
            fields.put("experienceAvailability." + i, entry.availability());
            if (entry.ready()) {
                fields.put("experienceProgress." + i, entry.progress());
                fields.put("experienceLifetime." + i, entry.lifetimeExperience());
                fields.put("experienceLevel." + i, entry.level());
            }
        }
    }

    /** Generic pure canonical-active selection seam used by production and provenance fixtures. */
    static <T> List<String> canonicalActiveIds(
            Iterable<T> active,
            UUID ownerUuid,
            Function<T, CompanionExperienceKey> canonicalKeyFor) {
        List<String> activeIds = new ArrayList<>();
        if (active == null || canonicalKeyFor == null) {
            return activeIds;
        }
        for (T body : active) {
            CompanionExperienceKey canonical = canonicalKeyFor.apply(body);
            if (canonical != null && ownerUuid != null && ownerUuid.equals(canonical.ownerUuid())) {
                activeIds.add(canonical.characterId());
            }
        }
        return activeIds;
    }

    /** Pure projection hook used by deterministic self-tests and source-line policy review. */
    public static List<Entry> project(
            List<String> candidateIds,
            Function<String, CompanionExperienceService.ExperienceView> lookup) {
        return project(candidateIds, lookup, MAX_FIELDS - 1);
    }

    /** Projects complete rows only while respecting the caller's remaining global-field budget. */
    public static List<Entry> project(
            List<String> candidateIds,
            Function<String, CompanionExperienceService.ExperienceView> lookup,
            int remainingRowFields) {
        if (candidateIds == null || lookup == null) {
            return List.of();
        }
        int budget = Math.max(0, remainingRowFields);
        int used = 0;
        List<Entry> entries = new ArrayList<>();
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String rawId : candidateIds) {
            addIfValid(unique, rawId);
        }
        for (String characterId : unique) {
            if (entries.size() >= MAX_ROWS) {
                break;
            }
            if (used + 2 > budget) {
                break;
            }
            CompanionExperienceService.ExperienceView view = lookup.apply(characterId);
            boolean ready = view != null && "ready".equals(view.availability());
            int rowFields = ready ? 5 : 2;
            if (used + rowFields > budget) {
                // Candidate order is canonical-active first, then stored/offline. Never let a later
                // cheaper row leapfrog a higher-priority row that does not fit.
                break;
            }
            if (!ready) {
                entries.add(new Entry(characterId, "unavailable", "", "", ""));
            } else {
                entries.add(new Entry(
                        characterId,
                        "ready",
                        view.progress(),
                        view.lifetimeExperience(),
                        Integer.toString(view.level())));
            }
            used += rowFields;
        }
        return List.copyOf(entries);
    }

    /** Pure canonical-active-first union used by production and ordering fixtures. */
    public static List<String> unionCandidateIds(
            Iterable<String> canonicalActiveIds, Iterable<String> storedIds) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        if (canonicalActiveIds != null) {
            for (String id : canonicalActiveIds) {
                addIfValid(unique, id);
            }
        }
        if (storedIds != null) {
            for (String id : storedIds) {
                addIfValid(unique, id);
            }
        }
        return List.copyOf(unique);
    }

    private static void addIfValid(LinkedHashSet<String> ids, String rawId) {
        if (rawId != null && CompanionCharacterId.tryParse(rawId).isPresent()) {
            ids.add(CompanionCharacterId.of(rawId).value());
        }
    }
}
