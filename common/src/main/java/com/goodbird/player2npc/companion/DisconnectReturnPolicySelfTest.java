package com.goodbird.player2npc.companion;

import java.util.UUID;

/** Pure trigger, eligibility, manual-precedence, and config-off policy checks. */
public final class DisconnectReturnPolicySelfTest {
    private DisconnectReturnPolicySelfTest() {
    }

    public static void run() {
        UUID owner = UUID.fromString("00000000-0000-0000-0000-000000000011");
        UUID generation = UUID.fromString("00000000-0000-0000-0000-000000000012");
        DisconnectReturnReceipt manual = new DisconnectReturnReceipt(
                owner, "stable", generation,
                UUID.fromString("00000000-0000-0000-0000-000000000013"),
                "minecraft:overworld", 0, 64, 0, null, null,
                DisconnectReturnReceipt.CaptureKind.COARSE_HINT,
                DisconnectReturnReceipt.DisconnectCause.MANUAL_DISCONNECT,
                DisconnectReturnReceipt.Eligibility.MANUAL_ONLY);
        CompanionRestoreContext manualContext = new CompanionRestoreContext(
                CompanionRestoreContext.RestoreTrigger.MANUAL_CONNECT,
                SpawnReason.RETURNING, "stable", generation, UUID.randomUUID(), 4L, 100L, true, null);
        CompanionRestoreContext autoContext = new CompanionRestoreContext(
                CompanionRestoreContext.RestoreTrigger.OWNER_JOIN_AUTO,
                SpawnReason.RETURNING, "stable", generation, UUID.randomUUID(), 4L, 100L, true, null);
        require(DisconnectReturnPolicy.canClaim(manual, manualContext, true), "manual claim allowed");
        require(!DisconnectReturnPolicy.canClaim(manual, autoContext, true), "manual receipt stays manual");
        require(DisconnectReturnPolicy.targetDecision(manual,
                CompanionRestoreContext.RestoreTrigger.MANUAL_CONNECT, false, true)
                        == DisconnectReturnPolicy.RestoreDecision.USE_NEAR_OWNER,
                "config off uses near-owner target");
        require(DisconnectReturnPolicy.completion(manual, manualContext, true, false)
                        == DisconnectReturnPolicy.CompletionDecision.RETAIN,
                "canonical success without hint retains receipt");
        require(DisconnectReturnPolicy.completion(manual, manualContext, true, true)
                        == DisconnectReturnPolicy.CompletionDecision.CONSUME,
                "canonical success with hint consumes once");
        DisconnectReturnReceipt auto = new DisconnectReturnReceipt(
                owner, "stable", UUID.randomUUID(), manual.sourceEntityUuid(), manual.dimension(),
                manual.x(), manual.y(), manual.z(), null, null,
                DisconnectReturnReceipt.CaptureKind.EXACT_LOADED,
                DisconnectReturnReceipt.DisconnectCause.OWNER_LOGOUT,
                DisconnectReturnReceipt.Eligibility.AUTO_JOIN);
        require(DisconnectReturnPolicy.captureDecision(manual, auto)
                        == DisconnectReturnPolicy.CaptureDecision.PRESERVE_MANUAL,
                "new automatic capture cannot replace manual generation");
        require(DisconnectReturnPolicy.triggerMustIgnoreReceipt(
                CompanionRestoreContext.RestoreTrigger.DEATH_RECOVERY),
                "death trigger cannot inspect return receipt");
        CompanionRestoreContext retried = manualContext.nextAttempt(40L);
        require(retried.attemptGeneration().equals(manualContext.attemptGeneration()),
                "retry keeps attempt generation");
        require(retried.deadlineTick() == manualContext.deadlineTick(),
                "retry keeps operation deadline");
        CompanionRestoreContext ineligible = CompanionRestoreContext.ineligible(
                "stable", CompanionRestoreContext.RestoreTrigger.CLEANUP,
                SpawnReason.RETURNING, 4L, 20L, true);
        require(!ineligible.canInspectReceipt() && ineligible.receiptId() == null,
                "cleanup context cannot inspect return receipt");
        require(manualContext.expired(101L), "saved-target retry deadline is terminal at expiry");
        require(DisconnectReturnPolicy.targetDecision(
                        manual, CompanionRestoreContext.RestoreTrigger.MANUAL_CONNECT, true, false)
                        == DisconnectReturnPolicy.RestoreDecision.USE_NEAR_OWNER,
                "terminal target retry converts explicitly to the owner fallback policy");
    }

    public static void main(String[] args) {
        run();
    }

    private static void require(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }
}
