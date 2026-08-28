package com.goodbird.player2npc.companion;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Controller-free checks for stable owner/character orphan reconciliation. */
public final class CompanionIdentityReconciliationPolicySelfTest {
    private CompanionIdentityReconciliationPolicySelfTest() {
    }

    public static void main(String[] args) {
        runAll();
    }

    public static void runAll() {
        UUID owner = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID otherOwner = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID farSameDimension = UUID.fromString("00000000-0000-0000-0000-000000000010");
        UUID nearSameDimension = UUID.fromString("00000000-0000-0000-0000-000000000011");
        UUID otherDimension = UUID.fromString("00000000-0000-0000-0000-000000000012");

        List<CompanionIdentityReconciliationPolicy.Candidate> candidates = List.of(
                candidate(otherDimension, owner, "character-a", true, false, false, 1.0D),
                candidate(farSameDimension, owner, "character-a", true, false, true, 25.0D),
                candidate(nearSameDimension, owner, "character-a", true, false, true, 4.0D),
                candidate(UUID.fromString("00000000-0000-0000-0000-000000000030"), otherOwner, "character-a", true, false, true, 0.0D),
                candidate(UUID.fromString("00000000-0000-0000-0000-000000000031"), owner, "character-b", true, false, true, 0.0D),
                candidate(UUID.fromString("00000000-0000-0000-0000-000000000032"), owner, "character-a", false, false, true, 0.0D),
                candidate(UUID.fromString("00000000-0000-0000-0000-000000000033"), owner, "character-a", true, true, true, 0.0D));

        List<UUID> selected = CompanionIdentityReconciliationPolicy.select(
                owner, "character-a", candidates);
        require(selected.equals(List.of(nearSameDimension, farSameDimension, otherDimension)),
                "selection must require exact stable identity and prefer same-dimension nearest candidates");
        require(CompanionIdentityReconciliationPolicy.select(owner, "", candidates).isEmpty(),
                "blank character ids must never fall back to display-name identity");
        require(CompanionIdentityReconciliationPolicy.select(null, "character-a", candidates).isEmpty(),
                "missing owner identity must fail closed");
        CompanionIdentityReconciliationPolicy.Decision mappedWins =
                CompanionIdentityReconciliationPolicy.decide(
                        nearSameDimension,
                        true,
                        true,
                        List.of(nearSameDimension, farSameDimension, otherDimension));
        require(mappedWins.action() == CompanionIdentityReconciliationPolicy.Action.KEEP_MAPPED,
                "an exact live mapped companion must win over a contradictory snapshot");
        require(nearSameDimension.equals(mappedWins.canonicalUuid()),
                "the exact mapped UUID must remain canonical");
        require(mappedWins.discardAfterSuccess().equals(List.of(farSameDimension, otherDimension)),
                "all other exact identity matches must be retired after canonical success");
        require(mappedWins.consumeExactSnapshot(),
                "a mapped canonical must consume its stale exact snapshot after success");

        CompanionIdentityReconciliationPolicy.Decision ambiguousMapless =
                CompanionIdentityReconciliationPolicy.decide(
                        null,
                        false,
                        false,
                        List.of(nearSameDimension, farSameDimension, otherDimension));
        require(ambiguousMapless.action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT
                        && ambiguousMapless.discardAfterSuccess().isEmpty(),
                "multiple mapless exact bodies must be preserved because ordering is not freshness");
        CompanionIdentityReconciliationPolicy.Decision adoptSole =
                CompanionIdentityReconciliationPolicy.decide(
                        null, false, false, List.of(nearSameDimension));
        require(adoptSole.action() == CompanionIdentityReconciliationPolicy.Action.ADOPT_LOADED
                        && nearSameDimension.equals(adoptSole.canonicalUuid())
                        && adoptSole.discardAfterSuccess().isEmpty(),
                "a sole exact mapless body may be adopted without destroying another receipt");

        CompanionIdentityReconciliationPolicy.Decision snapshotFresh =
                CompanionIdentityReconciliationPolicy.decide(
                        null,
                        false,
                        true,
                        List.of(nearSameDimension, farSameDimension));
        require(snapshotFresh.action() == CompanionIdentityReconciliationPolicy.Action.SPAWN_FRESH,
                "an exact snapshot with no mapped canonical must choose canonical persistence");
        require(snapshotFresh.discardAfterSuccess().equals(List.of(nearSameDimension, farSameDimension)),
                "snapshot recovery must retire every stale exact live copy only after spawn succeeds");

        CompanionIdentityReconciliationPolicy.Decision nonmatchingSnapshot =
                CompanionIdentityReconciliationPolicy.decide(
                        null,
                        false,
                        false,
                        List.of(nearSameDimension));
        require(nonmatchingSnapshot.action() == CompanionIdentityReconciliationPolicy.Action.ADOPT_LOADED,
                "a malformed or same-name/different-id snapshot must have no destructive authority");

        CompanionIdentityReconciliationPolicy.Decision unresolvedMapped =
                CompanionIdentityReconciliationPolicy.decide(
                        nearSameDimension, false, false, List.of());
        require(unresolvedMapped.action() == CompanionIdentityReconciliationPolicy.Action.DEFER_UNRESOLVED,
                "an unresolved mapped body must fail closed instead of loading older disk state");
        require(!CompanionIdentityReconciliationPolicy.complete(
                        unresolvedMapped,
                        CompanionIdentityReconciliationPolicy.CanonicalReceipt.missing()).canonicalReady(),
                "an unresolved mapping has no canonical commit receipt");

        CompanionIdentityReconciliationPolicy.Completion rejectedSpawn =
                CompanionIdentityReconciliationPolicy.complete(
                        snapshotFresh,
                        CompanionIdentityReconciliationPolicy.CanonicalReceipt.spawned(false, true, true));
        require(!rejectedSpawn.canonicalReady()
                        && !rejectedSpawn.consumeExactSnapshot()
                        && rejectedSpawn.discardNow().isEmpty(),
                "a rejected spawn must preserve the snapshot and every recoverable live candidate");
        CompanionIdentityReconciliationPolicy.Completion acceptedSpawn =
                CompanionIdentityReconciliationPolicy.complete(
                        snapshotFresh,
                        CompanionIdentityReconciliationPolicy.CanonicalReceipt.spawned(true, true, true));
        require(acceptedSpawn.canonicalReady()
                        && acceptedSpawn.consumeExactSnapshot()
                        && acceptedSpawn.discardNow().equals(List.of(nearSameDimension, farSameDimension)),
                "only a verified canonical receipt may commit snapshot consumption and clone discard");

        require(CompanionIdentityReconciliationPolicy.snapshotIdentityMatches(
                        owner, "character-a", owner, "character-a"),
                "snapshot authority must require exact owner and stable character id");
        require(!CompanionIdentityReconciliationPolicy.snapshotIdentityMatches(
                        owner, "character-a", otherOwner, "character-a"),
                "a snapshot for another owner must fail closed");
        require(!CompanionIdentityReconciliationPolicy.snapshotIdentityMatches(
                        owner, "character-a", owner, "character-b"),
                "a same-name snapshot for another character id must fail closed");
        require(!CompanionIdentityReconciliationPolicy.snapshotIdentityMatches(
                        owner, "character-a", owner, null),
                "a malformed snapshot without stable character identity must fail closed");
        require(owner.equals(CompanionIdentityReconciliationPolicy.ownerUuidForStorage(null, owner)),
                "offline entity saves must retain the cached stable owner UUID");
        require(otherOwner.equals(CompanionIdentityReconciliationPolicy.ownerUuidForStorage(
                        otherOwner, owner)),
                "an attached live owner UUID must refresh and override the cached value");

        UUID tieA = UUID.fromString("00000000-0000-0000-0000-000000000020");
        UUID tieB = UUID.fromString("00000000-0000-0000-0000-000000000021");
        List<UUID> tied = CompanionIdentityReconciliationPolicy.select(owner, "character-a", List.of(
                candidate(tieB, owner, "character-a", true, false, true, Double.NaN),
                candidate(tieA, owner, "character-a", true, false, true, Double.POSITIVE_INFINITY)));
        require(tied.equals(List.of(tieA, tieB)),
                "non-finite distance ties must resolve by UUID deterministically");
        require(!CompanionIdentityReconciliationPolicy.shouldPersistInventoryForRemoval(false, true),
                "explicit discard must not overwrite owner+character persistence");
        require(!CompanionIdentityReconciliationPolicy.shouldPersistInventoryForRemoval(true, false),
                "death owns its separate persistence path");
        require(CompanionIdentityReconciliationPolicy.shouldPersistInventoryForRemoval(false, false),
                "ordinary chunk unload must keep persistence enabled");
        CompanionIdentityReconciliationPolicy.Decision ordinaryFresh = ordinaryFreshDecision();
        require(CompanionIdentityReconciliationPolicy.mayScheduleIdentityObservation(ordinaryFresh),
                "an unverified disk fallback needs a nondestructive late-body observation window");

        UUID fallback = UUID.fromString("00000000-0000-0000-0000-000000000040");
        UUID richOld = UUID.fromString("00000000-0000-0000-0000-000000000041");
        UUID secondOld = UUID.fromString("00000000-0000-0000-0000-000000000042");
        CompanionIdentityReconciliationPolicy.Decision unchangedFallbackConflict =
                CompanionIdentityReconciliationPolicy.decide(
                        fallback,
                        true,
                        false,
                        List.of(fallback, richOld),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED,
                        true);
        require(unchangedFallbackConflict.action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT
                        && fallback.equals(unchangedFallbackConflict.canonicalUuid())
                        && unchangedFallbackConflict.discardAfterSuccess().isEmpty(),
                "a sole alternate without an exact displaced-UUID receipt must remain ambiguous");
        require(!CompanionIdentityReconciliationPolicy.complete(
                        unchangedFallbackConflict,
                        CompanionIdentityReconciliationPolicy.CanonicalReceipt.existing())
                        .discardNow().contains(richOld),
                "the sole alternate must never become an immediate cleanup target");

        CompanionIdentityReconciliationPolicy.Decision mutatedFallbackConflict =
                CompanionIdentityReconciliationPolicy.decide(
                        fallback,
                        true,
                        false,
                        List.of(fallback, richOld),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED,
                        false);
        require(mutatedFallbackConflict.action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT
                        && mutatedFallbackConflict.discardAfterSuccess().isEmpty(),
                "a fallback that may have acquired newer state must preserve both bodies");
        CompanionIdentityReconciliationPolicy.Decision multiplePredecessors =
                CompanionIdentityReconciliationPolicy.decide(
                        fallback,
                        true,
                        false,
                        List.of(fallback, richOld, secondOld),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED,
                        true);
        require(multiplePredecessors.action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT
                        && multiplePredecessors.discardAfterSuccess().isEmpty(),
                "multiple predecessor receipts must all survive ambiguous recovery");

        CompanionIdentityReconciliationPolicy.Decision delayedReplay =
                CompanionIdentityReconciliationPolicy.decide(
                        fallback,
                        true,
                        false,
                        List.of(fallback, richOld),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED,
                        false);
        require(delayedReplay.discardAfterSuccess().isEmpty()
                        && CompanionIdentityReconciliationPolicy.complete(
                                delayedReplay,
                                CompanionIdentityReconciliationPolicy.CanonicalReceipt.existing())
                                .discardNow().isEmpty(),
                "the delayed rescan must preserve the same unverified conflict as the immediate pass");

        CompanionIdentityReconciliationPolicy.Decision authoritativeControl =
                CompanionIdentityReconciliationPolicy.decide(
                        fallback,
                        true,
                        false,
                        List.of(fallback, richOld),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.AUTHORITATIVE_RECEIPT,
                        true);
        require(authoritativeControl.action()
                        == CompanionIdentityReconciliationPolicy.Action.KEEP_MAPPED
                        && authoritativeControl.discardAfterSuccess().equals(List.of(richOld)),
                "a stronger authoritative receipt may still converge exact duplicates");

        CompanionIdentityReconciliationPolicy.Decision unresolvedAuthoritativeMapping =
                CompanionIdentityReconciliationPolicy.decide(
                        fallback,
                        false,
                        false,
                        List.of(richOld),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.AUTHORITATIVE_RECEIPT,
                        true,
                        CompanionIdentityReconciliationPolicy.MappedAuthority.LEGACY_UNKNOWN);
        require(unresolvedAuthoritativeMapping.action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT
                        && fallback.equals(unresolvedAuthoritativeMapping.canonicalUuid())
                        && unresolvedAuthoritativeMapping.discardAfterSuccess().isEmpty(),
                "an unloaded authoritative mapping must not be abandoned for a loaded alternate body");
        CompanionIdentityReconciliationPolicy.Decision retainedSnapshotVsUnloadedMapping =
                CompanionIdentityReconciliationPolicy.decide(
                        fallback,
                        false,
                        true,
                        List.of(),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.AUTHORITATIVE_RECEIPT,
                        true,
                        CompanionIdentityReconciliationPolicy.MappedAuthority.AUTHORITATIVE_RECEIPT);
        require(retainedSnapshotVsUnloadedMapping.action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_UNRESOLVED
                        && fallback.equals(retainedSnapshotVsUnloadedMapping.canonicalUuid())
                        && !retainedSnapshotVsUnloadedMapping.consumeExactSnapshot()
                        && retainedSnapshotVsUnloadedMapping.discardAfterSuccess().isEmpty(),
                "a retained lifecycle snapshot must not respawn over an unresolved mapped body");
        CompanionIdentityReconciliationPolicy.Decision authoritativeSnapshotVsMutatedFallback =
                CompanionIdentityReconciliationPolicy.decide(
                        fallback,
                        true,
                        true,
                        List.of(fallback),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED,
                        false,
                        CompanionIdentityReconciliationPolicy.MappedAuthority.AUTHORITATIVE_RECEIPT);
        require(authoritativeSnapshotVsMutatedFallback.action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT
                        && !authoritativeSnapshotVsMutatedFallback.consumeExactSnapshot()
                        && authoritativeSnapshotVsMutatedFallback.discardAfterSuccess().isEmpty(),
                "an authoritative older snapshot must not overwrite a fallback that acquired newer state");

        CompoundTag baseline = new CompoundTag();
        baseline.putInt("inventoryFingerprint", 7);
        CompanionCanonicalProvenance.Entry provenance =
                CompanionCanonicalProvenance.unverifiedDiskFallback(
                        owner, "character-a", fallback, baseline);
        CompoundTag encoded = CompanionCanonicalProvenance.encode(Map.of("Maria", provenance));
        Map<String, CompanionCanonicalProvenance.Entry> decoded =
                CompanionCanonicalProvenance.decode(encoded, owner);
        require(decoded.containsKey("Maria")
                        && decoded.get("Maria").matches(owner, "character-a", fallback)
                        && decoded.get("Maria").isUnverifiedLineage()
                        && baseline.equals(decoded.get("Maria").baselineMutationState()),
                "unverified fallback provenance and its mutation baseline must survive NBT round-trip");

        CompoundTag transferredState = new CompoundTag();
        transferredState.putString("inventory", "mutated-after-fallback");
        CompoundTag lineageSnapshot = CompanionCanonicalProvenance.carryIntoState(
                transferredState, provenance);
        UUID replacement = UUID.fromString("00000000-0000-0000-0000-000000000043");
        CompanionCanonicalProvenance.Entry restoredLineage =
                CompanionCanonicalProvenance.fromStateOrLegacy(
                        lineageSnapshot, owner, "character-a", replacement);
        require(restoredLineage.source()
                        == CompanionCanonicalProvenance.Source.DISK_FALLBACK_UNVERIFIED
                        && baseline.equals(restoredLineage.baselineMutationState())
                        && replacement.equals(restoredLineage.mappedUuid()),
                "death, relocation, and dismissal replacements must retain the original fallback baseline");

        CompanionIdentityReconciliationPolicy.Decision postLifecycleConflict =
                CompanionIdentityReconciliationPolicy.decide(
                        replacement,
                        true,
                        false,
                        List.of(replacement, richOld),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED,
                        false,
                        CompanionIdentityReconciliationPolicy.MappedAuthority.LEGACY_UNKNOWN);
        require(postLifecycleConflict.action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT
                        && postLifecycleConflict.discardAfterSuccess().isEmpty(),
                "a mutated fallback must remain conflicted after a lifecycle UUID replacement");

        CompoundTag newerDiskState = new CompoundTag();
        newerDiskState.putInt("inventoryFingerprint", 99);
        CompanionCanonicalProvenance.Entry nullStateReplacement =
                CompanionCanonicalProvenance.diskBackedReplacement(
                        provenance, owner, "character-a", replacement, newerDiskState);
        require(nullStateReplacement.source()
                        == CompanionCanonicalProvenance.Source.DISK_FALLBACK_UNVERIFIED
                        && baseline.equals(nullStateReplacement.baselineMutationState())
                        && !newerDiskState.equals(nullStateReplacement.baselineMutationState()),
                "an unresolved disk-backed replacement must retain the original fallback baseline");
        CompanionIdentityReconciliationPolicy.Decision postNullStateReplacementConflict =
                CompanionIdentityReconciliationPolicy.decide(
                        replacement,
                        true,
                        false,
                        List.of(replacement, richOld),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED,
                        newerDiskState.equals(nullStateReplacement.baselineMutationState()),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.LEGACY_UNKNOWN);
        require(postNullStateReplacementConflict.action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT
                        && postNullStateReplacementConflict.discardAfterSuccess().isEmpty(),
                "a newer disk reload must not reset authority and discard its state for a late predecessor");

        CompanionIdentityReconciliationPolicy.Decision unverifiedDeath =
                CompanionIdentityReconciliationPolicy.decideAfterDeath(
                        fallback,
                        fallback,
                        true,
                        false,
                        false,
                        List.of(richOld),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED,
                        false,
                        CompanionIdentityReconciliationPolicy.MappedAuthority.LEGACY_UNKNOWN);
        require(unverifiedDeath.action() == CompanionIdentityReconciliationPolicy.Action.SPAWN_FRESH
                        && unverifiedDeath.discardAfterSuccess().isEmpty(),
                "death of an unverified fallback must not retire a predecessor body");
        CompanionIdentityReconciliationPolicy.Decision unverifiedDeathMultiple =
                CompanionIdentityReconciliationPolicy.decideAfterDeath(
                        fallback,
                        fallback,
                        true,
                        false,
                        false,
                        List.of(richOld, secondOld),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED,
                        false,
                        CompanionIdentityReconciliationPolicy.MappedAuthority.LEGACY_UNKNOWN);
        require(unverifiedDeathMultiple.discardAfterSuccess().isEmpty(),
                "death of an unverified fallback must preserve every predecessor receipt");
        require(!CompanionIdentityReconciliationPolicy.authoritativeSnapshotMayOverrideDyingState(
                        CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED,
                        CompanionIdentityReconciliationPolicy.MappedAuthority.AUTHORITATIVE_RECEIPT,
                        false),
                "an older authoritative snapshot must not override a mutated fallback's death state");
        require(CompanionIdentityReconciliationPolicy.authoritativeSnapshotMayOverrideDyingState(
                        CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED,
                        CompanionIdentityReconciliationPolicy.MappedAuthority.AUTHORITATIVE_RECEIPT,
                        true),
                "an unchanged provisional fallback may yield death recovery to a stronger snapshot");

        CompanionIdentityReconciliationPolicy.Decision unverifiedSnapshotConflict =
                CompanionIdentityReconciliationPolicy.decide(
                        null,
                        false,
                        true,
                        List.of(richOld),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.LEGACY_UNKNOWN,
                        false,
                        CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED);
        require(unverifiedSnapshotConflict.action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT
                        && unverifiedSnapshotConflict.discardAfterSuccess().isEmpty(),
                "a clean-quit snapshot from an unverified lineage must preserve a late predecessor");
        CompanionIdentityReconciliationPolicy.Decision maplessDeathSnapshotRetry =
                CompanionIdentityReconciliationPolicy.decide(
                        null,
                        false,
                        true,
                        List.of(),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.LEGACY_UNKNOWN,
                        false,
                        CompanionIdentityReconciliationPolicy.MappedAuthority.LEGACY_UNKNOWN);
        require(maplessDeathSnapshotRetry.action()
                        == CompanionIdentityReconciliationPolicy.Action.SPAWN_FRESH
                        && maplessDeathSnapshotRetry.consumeExactSnapshot()
                        && maplessDeathSnapshotRetry.discardAfterSuccess().isEmpty(),
                "a known-dead map transitioned to its exact snapshot must remain automatically retryable");

        CompanionCanonicalProvenance.Entry legacyRestored =
                CompanionCanonicalProvenance.fromStateOrLegacy(
                        new CompoundTag(), owner, "character-a", replacement);
        require(legacyRestored.source() == CompanionCanonicalProvenance.Source.LEGACY_UNKNOWN,
                "missing pre-upgrade lineage must remain unknown rather than gain destructive authority");
        CompanionCanonicalProvenance.Entry legacyDiskReplacement =
                CompanionCanonicalProvenance.diskBackedReplacement(
                        CompanionCanonicalProvenance.legacyUnknown(
                                owner, "character-a", fallback),
                        owner,
                        "character-a",
                        replacement,
                        newerDiskState);
        require(legacyDiskReplacement.source()
                        == CompanionCanonicalProvenance.Source.LEGACY_UNKNOWN
                        && legacyDiskReplacement.baselineMutationState() == null,
                "a pre-upgrade unresolved mapping must not gain a fresh destructive disk baseline");
        CompanionIdentityReconciliationPolicy.Decision legacyConflict =
                CompanionIdentityReconciliationPolicy.decide(
                        fallback,
                        true,
                        false,
                        List.of(fallback, richOld),
                        CompanionIdentityReconciliationPolicy.MappedAuthority.LEGACY_UNKNOWN,
                        false,
                        CompanionIdentityReconciliationPolicy.MappedAuthority.LEGACY_UNKNOWN);
        require(legacyConflict.action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT
                        && legacyConflict.discardAfterSuccess().isEmpty(),
                "pre-upgrade mappings without provenance must preserve late exact bodies");
    }

    private static CompanionIdentityReconciliationPolicy.Decision ordinaryFreshDecision() {
        return CompanionIdentityReconciliationPolicy.decide(null, false, false, List.of());
    }

    private static CompanionIdentityReconciliationPolicy.Candidate candidate(
            UUID entityUuid,
            UUID ownerUuid,
            String characterId,
            boolean alive,
            boolean removed,
            boolean sameDimension,
            double distanceSquared) {
        return new CompanionIdentityReconciliationPolicy.Candidate(
                entityUuid,
                ownerUuid,
                characterId,
                alive,
                removed,
                sameDimension,
                distanceSquared);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
