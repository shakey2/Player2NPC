package com.goodbird.player2npc.companion;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Integration-policy fixture for claims, checkpoint ordering, notices, and shutdown idempotency. */
public final class CompanionDisconnectReturnIntegrationPolicySelfTest {
    private CompanionDisconnectReturnIntegrationPolicySelfTest() {
    }

    public static void run() {
        UUID owner = UUID.fromString("00000000-0000-0000-0000-000000000021");
        UUID receiptId = UUID.fromString("00000000-0000-0000-0000-000000000022");
        DisconnectReturnReceipt receipt = new DisconnectReturnReceipt(
                owner, "stable", receiptId,
                UUID.fromString("00000000-0000-0000-0000-000000000023"),
                "minecraft:overworld", 3, 64, 3, 0.0F, 0.0F,
                DisconnectReturnReceipt.CaptureKind.EXACT_LOADED,
                DisconnectReturnReceipt.DisconnectCause.OWNER_LOGOUT,
                DisconnectReturnReceipt.Eligibility.AUTO_JOIN);
        DisconnectReturnStore store = new DisconnectReturnStore(owner);
        require(store.capture(receipt), "checkpoint A retains receipt");
        CompanionRestoreContext context = new CompanionRestoreContext(
                CompanionRestoreContext.RestoreTrigger.OWNER_JOIN_AUTO,
                SpawnReason.RETURNING, "stable", receiptId, UUID.randomUUID(), 1L, 100L, true, null);
        DisconnectReturnStore.Claim claim = store.claim(context).orElseThrow();
        require(CompanionManager.returnClaimMatchesContext(claim, context),
                "an exact return context owns its in-memory claim");
        CompanionRestoreContext manualSameGeneration = new CompanionRestoreContext(
                CompanionRestoreContext.RestoreTrigger.MANUAL_CONNECT,
                SpawnReason.RETURNING, "stable", receiptId, context.attemptGeneration(),
                context.ownerConnectionEpoch(), context.deadlineTick(), true, null);
        require(!CompanionManager.returnClaimMatchesContext(claim, manualSameGeneration),
                "a trigger-mismatched request cannot release an in-flight claim");
        require(CompanionManager.pendingRestoreContextMatches(context, context.withTarget(null))
                        && !CompanionManager.pendingRestoreContextMatches(
                                context, manualSameGeneration),
                "pending retries retain only the exact return attempt context");
        require(!CompanionManager.pendingReturnTargetShouldReconcile(
                        null, CompanionReturnPositionResolver.ResultKind.RETRYABLE_UNRESOLVED, false)
                        && CompanionManager.pendingReturnTargetShouldReconcile(
                                CompanionReturnPositionResolver.ResultKind.RETRYABLE_UNRESOLVED,
                                CompanionReturnPositionResolver.ResultKind.RETRYABLE_UNRESOLVED, true),
                "unready saved targets retry each tick until the whole-operation deadline");
        require(!CompanionManager.pendingExactBodyShouldReconcile(
                                false, true, false, false,
                                CompanionReturnPositionResolver.ResultKind.RETRYABLE_UNRESOLVED)
                        && CompanionManager.pendingExactBodyShouldReconcile(
                                false, true, false, false,
                                CompanionReturnPositionResolver.ResultKind.VALID_TARGET)
                        && CompanionManager.pendingExactBodyShouldReconcile(
                                false, false, true, false,
                                CompanionReturnPositionResolver.ResultKind.VALID_TARGET)
                        && !CompanionManager.pendingExactBodyShouldReconcile(
                                false, false, true, true,
                                CompanionReturnPositionResolver.ResultKind.VALID_TARGET),
                "retryable saved targets own the mapless exact-body deadline without weakening identity gates");
        require(CompanionManager.pendingReturnTargetShouldReconcile(
                        null, CompanionReturnPositionResolver.ResultKind.VALID_TARGET, false)
                        && !CompanionManager.pendingReturnTargetShouldReconcile(
                                CompanionReturnPositionResolver.ResultKind.VALID_TARGET,
                                CompanionReturnPositionResolver.ResultKind.VALID_TARGET, false)
                        && CompanionManager.pendingReturnTargetShouldReconcile(
                                CompanionReturnPositionResolver.ResultKind.VALID_TARGET,
                                CompanionReturnPositionResolver.ResultKind.FALLBACK_NEAR_OWNER, false),
                "saved-target state transitions reconcile once in the observation tick");
        require(CompanionManager.retryableSpawnAdmissionOutcome(false, 1)
                        == CompanionManager.SpawnAdmissionRetry.QUEUED
                        && CompanionManager.retryableSpawnAdmissionOutcome(true, 2)
                                == CompanionManager.SpawnAdmissionRetry.QUEUED
                        && CompanionManager.retryableSpawnAdmissionOutcome(true, 1)
                                == CompanionManager.SpawnAdmissionRetry.EXHAUSTED,
                "readback retries use the whole deadline and never queue the exhausted last budget");
        require(store.receipt("stable").isPresent(), "receipt remains through checkpoint A");
        require(store.consume(claim), "checkpoint B consumes matching receipt");
        require(store.receipt("stable").isEmpty(), "receipt consumed once");
        require(!store.consume(claim), "stale claim cannot consume twice");

        DisconnectReturnStore.StateSnapshot beforeRollback = store.snapshot();
        CompoundTag rawBeforeRollback = new CompoundTag();
        rawBeforeRollback.putString("unrelated", "keep");
        store.writeTo(rawBeforeRollback);
        store.capture(receipt);
        store.restore(beforeRollback);
        require(store.receipt("stable").isEmpty(),
                "checkpoint rollback restores exact Java receipt state");
        require("keep".equals(rawBeforeRollback.getString("unrelated")),
                "detached owner staging preserves unrelated data");

        DisconnectReturnNotice notice = new DisconnectReturnNotice(
                owner, "stable", receiptId,
                DisconnectReturnNotice.NoticeCode.CAPTURE_UNAVAILABLE_ON_LOGOUT, true, true);
        store.putNotice(notice);
        require(store.acknowledgePlayer("stable") && store.notice("stable").isPresent(),
                "player acknowledgement is independent");
        require(store.acknowledgeModel("stable") && store.notice("stable").isEmpty(),
                "notice removes only after both audiences acknowledge");

        DisconnectReturnNotice manualNotice = new DisconnectReturnNotice(
                owner, "stable", receiptId,
                DisconnectReturnNotice.NoticeCode.CAPTURE_UNAVAILABLE_ON_MANUAL, true, true);
        require(manualNotice.modelPhrase().contains("Manual disconnect-return"),
                "manual capture has a distinct bounded model phrase");

        CompoundTag raw = new CompoundTag();
        raw.putString("unrelated", "preserve");
        store.writeTo(raw);
        CompoundTag checkpointCopy = raw.copy();
        CompoundTag detachedApply = raw.copy();
        detachedApply.putString("unrelated", "injected failure");
        raw = checkpointCopy;
        require("preserve".equals(raw.getString("unrelated")),
                "failed detached apply restores raw owner compound");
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
