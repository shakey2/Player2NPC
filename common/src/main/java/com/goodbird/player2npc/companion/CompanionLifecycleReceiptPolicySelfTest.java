package com.goodbird.player2npc.companion;

import java.util.List;
import java.util.UUID;

/** Pure lifecycle receipt/death-authority regression checks; no Minecraft runtime required. */
public final class CompanionLifecycleReceiptPolicySelfTest {
    private CompanionLifecycleReceiptPolicySelfTest() {
    }

    public static void main(String[] args) {
        DisconnectReturnReceiptCodecSelfTest.run();
        DisconnectReturnPolicySelfTest.run();
        CompanionReturnPositionResolverSelfTest.run();
        CompanionActivityGateSelfTest.run();
        CompanionDisconnectReturnIntegrationPolicySelfTest.run();
        UUID mapped = UUID.fromString("00000000-0000-0000-0000-000000000101");
        UUID duplicate = UUID.fromString("00000000-0000-0000-0000-000000000102");
        CompanionIdentityReconciliationPolicy.Decision snapshotSpawn =
                CompanionIdentityReconciliationPolicy.decide(
                        null, false, true, List.of(mapped, duplicate));

        assertNotCommitted(snapshotSpawn,
                CompanionIdentityReconciliationPolicy.CanonicalReceipt.spawned(true, true, false),
                "world add without authoritative state must not consume a snapshot or discard alternatives");
        assertNotCommitted(snapshotSpawn,
                CompanionIdentityReconciliationPolicy.CanonicalReceipt.spawned(false, true, true),
                "state application without a world receipt must not commit");
        CompanionIdentityReconciliationPolicy.Completion committed =
                CompanionIdentityReconciliationPolicy.complete(
                        snapshotSpawn,
                        CompanionIdentityReconciliationPolicy.CanonicalReceipt.spawned(true, true, true));
        require(committed.canonicalReady()
                        && committed.consumeExactSnapshot()
                        && committed.discardNow().equals(List.of(mapped, duplicate)),
                "snapshot commit requires both authoritative state and entity receipts");

        CompanionIdentityReconciliationPolicy.Decision ordinaryFresh =
                CompanionIdentityReconciliationPolicy.decide(null, false, false, List.of());
        require(CompanionIdentityReconciliationPolicy.complete(
                        ordinaryFresh,
                        CompanionIdentityReconciliationPolicy.CanonicalReceipt.spawned(true, false, false))
                        .canonicalReady(),
                "an ordinary fresh spawn has no authoritative-state prerequisite");
        require(!CompanionManager.defaultStateBindingAuthorizationAllowed(true, false),
                "replacement controller cannot bind while prior controller retirement is pending");
        require(CompanionManager.defaultStateBindingAuthorizationAllowed(true, true),
                "replacement controller may bind only after prior controllers are unbound");
        require(!CompanionManager.expiredReturnCompletionAllowed(true, false)
                        && CompanionManager.expiredReturnCompletionAllowed(true, true)
                        && CompanionManager.expiredReturnCompletionAllowed(false, false),
                "expired completion requires the exact terminal generation/claim fence");
        require(CompanionManager.completionMayReleasePending(
                        CompanionManager.DisconnectReturnCompletionStatus.COMMITTED)
                        && CompanionManager.completionMayReleasePending(
                                CompanionManager.DisconnectReturnCompletionStatus.ABANDONED)
                        && !CompanionManager.completionMayReleasePending(
                                CompanionManager.DisconnectReturnCompletionStatus.RETRYABLE),
                "pending receipt ownership survives checkpoint/retirement retries");
        require(!CompanionManager.retirementRecordRemovalAllowed(
                        true, true, false, true,
                        CompanionManager.DisconnectReturnCompletion.committed(null))
                        && CompanionManager.retirementRecordRemovalAllowed(
                                true, true, true, true,
                                CompanionManager.DisconnectReturnCompletion.committed(null)),
                "retirement record cannot be removed while canonical authority is quiescent");
        require(CompanionManager.retirementRetryCanonicalMatches(mapped, mapped)
                        && !CompanionManager.retirementRetryCanonicalMatches(mapped, duplicate),
                "retirement retry requires the replacement UUID to remain canonical");
        CompanionIdentityReconciliationPolicy.Decision terminalFallback =
                CompanionIdentityReconciliationPolicy.decideTerminalReturnFallback(
                        mapped, false, false, List.of(), true);
        require(terminalFallback.action()
                        == CompanionIdentityReconciliationPolicy.Action.SPAWN_FRESH,
                "only an authorized terminal receipt may replace an unresolved mapped UUID");
        require(CompanionIdentityReconciliationPolicy.decideTerminalReturnFallback(
                        mapped, false, false, List.of(), false).action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_UNRESOLVED,
                "an unclaimed terminal fallback must preserve unresolved mapping ownership");
        require(CompanionIdentityReconciliationPolicy.decideTerminalReturnFallback(
                        mapped, false, false, List.of(duplicate), true).action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT,
                "terminal fallback cannot override an exact loaded identity conflict");
        require(CompanionIdentityReconciliationPolicy.mayScheduleIdentityObservation(ordinaryFresh),
                "disk fallback must schedule a provenance-aware, nondestructive late-body observation");

        CompanionIdentityReconciliationPolicy.Decision canonicalDeath =
                CompanionIdentityReconciliationPolicy.decideAfterDeath(
                        mapped, mapped, true, false, false, List.of(duplicate));
        require(canonicalDeath.action() == CompanionIdentityReconciliationPolicy.Action.SPAWN_FRESH
                        && canonicalDeath.discardAfterSuccess().equals(List.of(duplicate)),
                "mapped exact death must replace from post-death state instead of adopting a clone");
        require(CompanionIdentityReconciliationPolicy.mayUseDyingState(
                        mapped, mapped, true, canonicalDeath),
                "only the mapped exact death may provide replacement inventory state");

        CompanionIdentityReconciliationPolicy.Decision duplicateDeath =
                CompanionIdentityReconciliationPolicy.decideAfterDeath(
                        mapped, duplicate, true, true, false, List.of(mapped));
        require(duplicateDeath.action() == CompanionIdentityReconciliationPolicy.Action.KEEP_MAPPED
                        && mapped.equals(duplicateDeath.canonicalUuid()),
                "death of a duplicate must keep the healthy mapped canonical");
        require(!CompanionIdentityReconciliationPolicy.mayUseDyingState(
                        mapped, duplicate, true, duplicateDeath),
                "a dying duplicate must never overwrite canonical inventory state");
        require(!CompanionIdentityReconciliationPolicy.shouldPersistCanonicalInventoryForRemoval(
                        false, false, false),
                "a stale duplicate chunk unload must never overwrite shared canonical inventory storage");
        require(CompanionIdentityReconciliationPolicy.shouldPersistCanonicalInventoryForRemoval(
                        false, false, true),
                "the current exact mapped body may refresh its canonical unload backup");
        require(!CompanionIdentityReconciliationPolicy.shouldPersistCanonicalInventoryForRemoval(
                        true, false, true),
                "death must use its explicit post-death receipt instead of generic unload persistence");
        require(CompanionIdentityReconciliationPolicy.shouldQuarantineNoncanonicalDeath(
                        true, false, true),
                "an exact noncanonical death must quarantine its isolated state instead of deleting it");
        require(!CompanionIdentityReconciliationPolicy.shouldQuarantineNoncanonicalDeath(
                        true, true, true),
                "the mapped death owns canonical recovery rather than quarantine");
        require(!CompanionIdentityReconciliationPolicy.shouldQuarantineNoncanonicalDeath(
                        false, false, true),
                "a body without exact stable identity cannot write an owner-scoped quarantine receipt");
        require(!CompanionIdentityReconciliationPolicy.terminalCleanupAuthorized(true, false),
                "manual restore without a durable snapshot must preserve map and alternate receipts");
        require(CompanionIdentityReconciliationPolicy.terminalCleanupAuthorized(true, true),
                "a durable manual snapshot may authorize terminal map transition");
        require(CompanionIdentityReconciliationPolicy.terminalCleanupAuthorized(false, false),
                "a configured terminal death does not require a restoration snapshot");

        CompanionIdentityReconciliationPolicy.Decision orphanDeath =
                CompanionIdentityReconciliationPolicy.decideAfterDeath(
                        null, duplicate, true, false, false, List.of(mapped));
        require(orphanDeath.action() == CompanionIdentityReconciliationPolicy.Action.ADOPT_LOADED,
                "a noncanonical death must adopt a healthy exact candidate rather than clone it");

        CompanionIdentityReconciliationPolicy.Decision unacknowledgedDeathSpawn =
                CompanionIdentityReconciliationPolicy.decideAfterDeath(
                        null, duplicate, true, false, false, List.of());
        require(!CompanionIdentityReconciliationPolicy.deathSpawnAuthorized(
                        unacknowledgedDeathSpawn, false),
                "death recovery must not reload stale disk inventory without an authoritative state receipt");
        require(CompanionIdentityReconciliationPolicy.deathSpawnAuthorized(
                        unacknowledgedDeathSpawn, true),
                "an acknowledged post-death or exact-snapshot state may authorize replacement");

        UUID cachedOwner = UUID.fromString("00000000-0000-0000-0000-000000000201");
        UUID attachedOwner = UUID.fromString("00000000-0000-0000-0000-000000000202");
        require(cachedOwner.equals(CompanionIdentityReconciliationPolicy.ownerUuidForStorage(
                        null, cachedOwner)),
                "offline persistence must fall back to the cached stable owner UUID");
        require(attachedOwner.equals(CompanionIdentityReconciliationPolicy.ownerUuidForStorage(
                        attachedOwner, cachedOwner)),
                "an attached owner must take precedence over cached identity");

        ManualDismissBarrierPolicy.DeathDecision pendingDismissDeath =
                ManualDismissBarrierPolicy.afterDeath(true, false);
        require(pendingDismissDeath.requireManualRestore()
                        && !pendingDismissDeath.clearBarrier(),
                "a nonterminal death must preserve pending manual-dismiss intent and suppress auto-restore");
        ManualDismissBarrierPolicy.DeathDecision terminalDismissDeath =
                ManualDismissBarrierPolicy.afterDeath(true, true);
        require(!terminalDismissDeath.requireManualRestore()
                        && terminalDismissDeath.clearBarrier(),
                "a completed terminal death may consume the matching manual-dismiss barrier");
        ManualDismissBarrierPolicy.DeathDecision unrelatedDeath =
                ManualDismissBarrierPolicy.afterDeath(false, false);
        require(!unrelatedDeath.requireManualRestore() && !unrelatedDeath.clearBarrier(),
                "death without a matching barrier must not invent manual-dismiss semantics");

        require(ManualDismissBarrierPolicy.canCommitMaplessDismiss(true, true, true),
                "mapless dismissal may make an exact authoritative snapshot manual-only");
        require(!ManualDismissBarrierPolicy.canCommitMaplessDismiss(true, false, true),
                "mapless dismissal must reject a snapshot for a nonmatching requested character");
        require(!ManualDismissBarrierPolicy.canCommitMaplessDismiss(true, true, false),
                "mapless dismissal must not invent or bless a non-authoritative snapshot");
        require(!ManualDismissBarrierPolicy.canCommitMaplessDismiss(false, true, true),
                "an internal retry must not claim mapless dismissal without removing its target entity");
    }

    private static void assertNotCommitted(
            CompanionIdentityReconciliationPolicy.Decision decision,
            CompanionIdentityReconciliationPolicy.CanonicalReceipt receipt,
            String message) {
        CompanionIdentityReconciliationPolicy.Completion completion =
                CompanionIdentityReconciliationPolicy.complete(decision, receipt);
        require(!completion.canonicalReady()
                        && !completion.consumeExactSnapshot()
                        && completion.discardNow().isEmpty(),
                message);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
