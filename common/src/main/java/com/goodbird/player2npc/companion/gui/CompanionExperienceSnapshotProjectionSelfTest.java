package com.goodbird.player2npc.companion.gui;

import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.CharacterStorageOperations;
import com.goodbird.player2npc.companion.CompanionExperienceKey;
import com.goodbird.player2npc.companion.CompanionExperienceService;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Deterministic canonical ordering, invalid-row, and global-capacity fixtures. */
public final class CompanionExperienceSnapshotProjectionSelfTest {
    private CompanionExperienceSnapshotProjectionSelfTest() {
    }

    public static void main(String[] args) {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 41; i++) {
            ids.add("companion-" + i);
        }
        ids.add("companion-0");
        ids.add("");
        ids.add("not a character id");
        List<CompanionExperienceSnapshotProjection.Entry> projected =
                CompanionExperienceSnapshotProjection.project(ids, id ->
                        new CompanionExperienceService.ExperienceView("ready", 123, 4));
        check(projected.size() == 40, "projection caps at 40 rows");
        check(projected.get(0).characterId().equals("companion-0"), "stable ID preserved");
        check(projected.get(39).characterId().equals("companion-39"), "40th stable ID preserved");
        check(CompanionExperienceSnapshotProjection.MAX_FIELDS == 201, "isolated 40-row cap is 201 fields");
        check(CompanionExperienceSnapshotProjection.unionCandidateIds(
                        List.of("companion-2", "companion-1"),
                        List.of("companion-1", "companion-3"))
                .equals(List.of("companion-2", "companion-1", "companion-3")),
                "canonical active IDs precede stored IDs with stable dedupe");

        Object canonicalBody = new Object();
        Object provenanceMismatch = new Object();
        Object wrongOwnerBody = new Object();
        UUID owner = UUID.fromString("44444444-4444-4444-4444-444444444444");
        IdentityHashMap<Object, CompanionExperienceKey> canonicalKeys = new IdentityHashMap<>();
        canonicalKeys.put(canonicalBody, new CompanionExperienceKey(owner, "active-canonical"));
        canonicalKeys.put(wrongOwnerBody, new CompanionExperienceKey(
                UUID.fromString("55555555-5555-5555-5555-555555555555"), "wrong-owner"));
        List<String> selectedActive = CompanionExperienceSnapshotProjection.canonicalActiveIds(
                List.of(canonicalBody, provenanceMismatch, wrongOwnerBody),
                owner,
                canonicalKeys::get);
        check(selectedActive.equals(List.of("active-canonical")),
                "canonical active selection omits null/mismatched provenance and wrong owner");
        check(CompanionExperienceSnapshotProjection.unionCandidateIds(
                        selectedActive, List.of("stored-fallback"))
                .equals(List.of("active-canonical", "stored-fallback")),
                "stored fallback follows canonical active selection");

        List<CompanionExperienceSnapshotProjection.Entry> mixed =
                CompanionExperienceSnapshotProjection.project(
                        List.of("companion-ready", "companion-unavailable", "companion-last"),
                        id -> id.endsWith("ready")
                                ? new CompanionExperienceService.ExperienceView("ready", 123, 4)
                                : new CompanionExperienceService.ExperienceView("unavailable", 0, 0),
                        7);
        check(mixed.size() == 2 && mixed.get(0).ready() && !mixed.get(1).ready(),
                "capacity emits complete rows without truncation");
        check(mixed.get(1).totalExperience().isEmpty(), "unavailable total omitted");
        List<CompanionExperienceSnapshotProjection.Entry> priority =
                CompanionExperienceSnapshotProjection.project(
                        List.of("companion-ready", "companion-unavailable"),
                        id -> id.endsWith("ready")
                                ? new CompanionExperienceService.ExperienceView("ready", 123, 4)
                                : new CompanionExperienceService.ExperienceView("unavailable", 0, 0),
                        2);
        check(priority.isEmpty(), "later offline row cannot leapfrog a non-fitting active row");

        List<CharacterStorageOperations.StoredCharacterRow> stored = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            stored.add(new CharacterStorageOperations.StoredCharacterRow(
                    "companion-" + i, "Name", "n", 1L, true));
        }
        stored.add(new CharacterStorageOperations.StoredCharacterRow(
                "invalid id", "Bad", "b", 1L, false));
        LinkedHashMap<String, String> productionFields = new LinkedHashMap<>();
        productionFields.put("storedCount", "40");
        for (int i = 0; i < 40; i++) {
            productionFields.put("storedCharacterId." + i, "companion-" + i);
            productionFields.put("storedAdditionalPrompt." + i, "prompt");
            productionFields.put("storedDesiredDefaultState." + i, "IDLE");
            productionFields.put("storedDefaultStateRevision." + i, "1");
            productionFields.put("storedDefaultExecutionStatus." + i, "STOPPED");
            productionFields.put("storedDefaultStateAllowed." + i, "true");
            productionFields.put("storedDefaultStateReason." + i, "");
        }
        productionFields.put("autonomyAvailable", "true");
        for (int i = 0; i < 40; i++) {
            productionFields.put("storedAutonomy." + i, "off");
        }
        productionFields.put("liveCount", "20");
        productionFields.put("canManageGlobal", "true");
        productionFields.put("activeCount", "20");
        for (int i = 0; i < 20; i++) {
            productionFields.put("activeName." + i, "Companion " + i);
            productionFields.put("activeCharacterId." + i, "companion-" + i);
            productionFields.put("activeAdditionalPrompt." + i, "prompt");
            productionFields.put("activeHealth." + i, "20");
            productionFields.put("activeMaxHealth." + i, "20");
            productionFields.put("activeFood." + i, "20");
            productionFields.put("activeTaskChain." + i, "idle");
            productionFields.put("activeSelectedSlot." + i, "0");
            productionFields.put("activeMemoryFacts." + i, "facts");
        }
        productionFields.put("settingsSupported", "true");
        productionFields.put("settingsSchemaVersion", "1");
        productionFields.put("canManageOwner", "true");
        productionFields.put("dedicatedClientProxy", "false");
        productionFields.put("localizedCommandAliasesEnabled", "true");
        int baselineFields = productionFields.size();
        check(baselineFields == 510, "production-shaped COMPANIONS baseline has expected families");
        chunkLoadingCapacity(owner, stored, productionFields);
        Set<String> baselineKeys = Set.copyOf(productionFields.keySet());
        CompanionExperienceSnapshotProjection.append(null, owner, stored, null, productionFields);
        check(productionFields.keySet().containsAll(baselineKeys),
                "experience projection never truncates a required baseline field");
        check(productionFields.size() <= GuiProtocol.MAX_FIELDS,
                "production-shaped projection remains within 512 fields");
        check("0".equals(productionFields.get("experienceCount"))
                        && !productionFields.containsKey("experienceCharacterId.0"),
                "a full server has no room for an experience row");
        check(productionFields.size() == baselineFields + 1, "only the row count is added");
        partialCapacity(owner, stored);

        System.out.println("CompanionExperienceSnapshotProjectionSelfTest passed");
    }

    /**
     * The snapshot without a companion open, with one open, as the answer to a chunk loading change and as the
     * answer to an autonomy switch press; with rows that have no values and rows with all five. At 40 stored and 20
     * active there is room for the row count at most.
     */
    private static void chunkLoadingCapacity(
            UUID owner,
            List<CharacterStorageOperations.StoredCharacterRow> stored,
            LinkedHashMap<String, String> baseline) {
        List<List<String>> leading = List.of(
                List.of(),
                List.of("chunkLoading"),
                List.of("chunkLoading", "actionResult"),
                List.of("actionResult", "autonomyAnswer"));
        int[] expectedFields = {511, 512, 512, 512};
        for (int variant = 0; variant < leading.size(); variant++) {
            for (boolean ready : new boolean[] {false, true}) {
                LinkedHashMap<String, String> fields = new LinkedHashMap<>();
                for (String key : leading.get(variant)) {
                    fields.put(key, "x");
                }
                fields.putAll(baseline);
                Set<String> required = Set.copyOf(fields.keySet());
                check(required.size() == 510 + leading.get(variant).size(), "required fields of variant " + variant);
                CompanionExperienceSnapshotProjection.append(owner, stored, null, fields, lookup(ready));
                Player2NpcGuiSnapshot snapshot = new Player2NpcGuiSnapshot(Player2NpcTab.COMPANIONS, fields);
                String where = "variant " + variant + (ready ? " with values" : " without values");
                check(snapshot.fields().size() == expectedFields[variant], where + ": field count");
                check(snapshot.fields().keySet().containsAll(required), where + ": nothing required is lost");
                check(!snapshot.fields().containsKey("experienceCharacterId.0"), where + ": no experience row");
                check(required.size() == GuiProtocol.MAX_FIELDS
                                ? snapshot.get("experienceCount").isEmpty()
                                : "0".equals(snapshot.get("experienceCount")),
                        where + ": row count");
            }
        }
    }

    /** Where only some rows fit, each one that is written is complete. Not a shape a server sends. */
    private static void partialCapacity(
            UUID owner, List<CharacterStorageOperations.StoredCharacterRow> stored) {
        for (boolean ready : new boolean[] {false, true}) {
            LinkedHashMap<String, String> fields = new LinkedHashMap<>();
            for (int i = 0; i < 469; i++) {
                fields.put("other." + i, "x");
            }
            CompanionExperienceSnapshotProjection.append(owner, stored, null, fields, lookup(ready));
            int rows = ready ? 8 : 21;
            check(Integer.toString(rows).equals(fields.get("experienceCount")), "partial: row count");
            check(fields.size() == (ready ? 510 : GuiProtocol.MAX_FIELDS), "partial: field count");
            for (int i = 0; i < rows; i++) {
                check(fields.containsKey("experienceCharacterId." + i)
                                && fields.containsKey("experienceAvailability." + i)
                                && fields.containsKey("experienceLevel." + i) == ready,
                        "partial: row " + i + " is complete");
            }
        }
    }

    private static Function<String, CompanionExperienceService.ExperienceView> lookup(boolean ready) {
        return id -> ready
                ? new CompanionExperienceService.ExperienceView("ready", 123, 4)
                : new CompanionExperienceService.ExperienceView("unavailable", 0, 0);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
