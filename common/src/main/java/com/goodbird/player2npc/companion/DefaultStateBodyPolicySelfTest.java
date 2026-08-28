package com.goodbird.player2npc.companion;

import java.util.Optional;
import java.util.UUID;

/** Deterministic identity/provenance checks for live default-state application. */
public final class DefaultStateBodyPolicySelfTest {
    private DefaultStateBodyPolicySelfTest() {
    }

    public static void main(String[] args) {
        runAll();
        System.out.println("DefaultStateBodyPolicySelfTest: all checks passed");
    }

    public static void runAll() {
        UUID owner = UUID.fromString("00000000-0000-0000-0000-000000000111");
        UUID mappedBody = UUID.fromString("00000000-0000-0000-0000-000000000222");
        String characterId = "character-safe";
        CompanionCanonicalProvenance.Entry[] provenanceSources = {
                CompanionCanonicalProvenance.authoritative(owner, characterId, mappedBody),
                CompanionCanonicalProvenance.unverifiedDiskFallback(
                        owner, characterId, mappedBody, null),
                CompanionCanonicalProvenance.legacyUnknown(owner, characterId, mappedBody)
        };
        for (CompanionCanonicalProvenance.Entry provenance : provenanceSources) {
            check(CompanionManager.defaultStateIdentityProvenanceMatches(
                            provenance, owner, characterId),
                    "inventory-lineage source does not invalidate exact default-state identity");
        }
        check(!CompanionManager.defaultStateIdentityProvenanceMatches(
                        provenanceSources[0], new UUID(0L, 999L), characterId),
                "owner mismatch remains rejected");
        check(!CompanionManager.defaultStateIdentityProvenanceMatches(
                        provenanceSources[0], owner, "different-character"),
                "character mismatch remains rejected");
        check(!CompanionManager.defaultStateIdentityProvenanceMatches(null, owner, characterId),
                "missing provenance remains rejected");

        check(CompanionManager.classifyDefaultStateBody(0, 0, false)
                        == CompanionManager.DefaultStateBodyStatus.IDENTITY_CONFLICT,
                "invalid unloaded identity conflicts");
        check(CompanionManager.classifyDefaultStateBody(0, 0, true)
                        == CompanionManager.DefaultStateBodyStatus.UNLOADED,
                "missing body is unloaded");
        check(CompanionManager.classifyDefaultStateBody(0, 2, true)
                        == CompanionManager.DefaultStateBodyStatus.IDENTITY_CONFLICT,
                "duplicate matching provenance conflicts while unloaded");
        check(CompanionManager.classifyDefaultStateBody(1, 1, true)
                        == CompanionManager.DefaultStateBodyStatus.CANONICAL,
                "one exact mapped and bound body is canonical");
        check(CompanionManager.classifyDefaultStateBody(2, 1, true)
                        == CompanionManager.DefaultStateBodyStatus.IDENTITY_CONFLICT,
                "duplicate exact bodies conflict");
        check(CompanionManager.classifyDefaultStateBody(1, 0, false)
                        == CompanionManager.DefaultStateBodyStatus.IDENTITY_CONFLICT,
                "body without matching provenance conflicts");
        check(CompanionManager.classifyDefaultStateBody(1, 1, false)
                        == CompanionManager.DefaultStateBodyStatus.IDENTITY_CONFLICT,
                "provenance/body mismatch conflicts");

        Optional<String> unrepresentable = CompanionManager.defaultStateMigrationModelNote(
                "MIGRATION_UNREPRESENTABLE");
        Optional<String> saveFailed = CompanionManager.defaultStateMigrationModelNote(
                "MIGRATION_SAVE_FAILED");
        check(unrepresentable.isPresent() && unrepresentable.get().length() <= 240,
                "unrepresentable migration maps to a bounded authored note");
        check(saveFailed.isPresent() && saveFailed.get().length() <= 240,
                "save failure maps to a bounded authored note");
        check(CompanionManager.defaultStateMigrationModelNote("ARBITRARY_INPUT").isEmpty(),
                "unknown migration reason is rejected");
        check(CompanionManager.defaultStateMigrationModelNote(null).isEmpty(),
                "missing migration reason is rejected");
        check(CompanionManager.combinePendingNotes(
                        unrepresentable.get(), unrepresentable.get()).equals(unrepresentable.get()),
                "identical pending notes are deduplicated");
        String merged = CompanionManager.combinePendingNotes(
                saveFailed.get(), unrepresentable.get());
        check(merged.startsWith(unrepresentable.get())
                        && merged.contains(saveFailed.get())
                        && merged.length() <= 240,
                "distinct pending notes preserve the newest bounded outcome and prior context");

        check(!CompanionManager.defaultStateBindingAuthorizationAllowed(false, false),
                "unverified candidates cannot authorize behavior binding");
        check(!CompanionManager.defaultStateBindingAuthorizationAllowed(true, false),
                "accepted canonical cannot authorize before prior controllers are unbound");
        check(!CompanionManager.defaultStateBindingAuthorizationAllowed(false, true),
                "cleanup alone cannot authorize a body without a canonical receipt");
        check(CompanionManager.defaultStateBindingAuthorizationAllowed(true, true),
                "authorization opens only after canonical acceptance and prior-controller cleanup");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Default-state body policy self-test failed: " + message);
        }
    }
}
