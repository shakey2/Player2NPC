package com.goodbird.player2npc.companion;

import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Immutable lifecycle context carried through every return/reconciliation retry. */
public record CompanionRestoreContext(
        RestoreTrigger trigger,
        SpawnReason spawnReason,
        String stableCharacterId,
        UUID receiptId,
        UUID attemptGeneration,
        long ownerConnectionEpoch,
        long deadlineTick,
        boolean configEnabled,
        SpawnTarget target) {

    public record RetryPolicy(int maxAttempts, long retryDelayTicks) {
        public RetryPolicy {
            if (maxAttempts < 1 || retryDelayTicks < 0L) {
                throw new IllegalArgumentException("Invalid restore retry policy");
            }
        }
    }

    public enum RestoreTrigger {
        MANUAL_CONNECT,
        OWNER_JOIN_AUTO,
        DEATH_RECOVERY,
        OWNER_RESPAWN_RECOVERY,
        SAME_DIMENSION_RELOCATE,
        CROSS_DIMENSION_RELOCATE,
        CLEANUP,
        ORDINARY_RECONCILIATION
    }

    /** Explicit destination used by verified spawn/relocation. */
    public record SpawnTarget(ServerLevel level, Vec3 position, float yaw, float pitch) {
        public SpawnTarget {
            if (level == null || position == null || !Double.isFinite(position.x())
                    || !Double.isFinite(position.y()) || !Double.isFinite(position.z())
                    || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
                throw new IllegalArgumentException("Invalid companion spawn target");
            }
        }
    }

    public CompanionRestoreContext {
        if (trigger == null || spawnReason == null || stableCharacterId == null
                || stableCharacterId.isBlank() || attemptGeneration == null
                || deadlineTick < 0L) {
            throw new IllegalArgumentException("Incomplete companion restore context");
        }
    }

    public static CompanionRestoreContext manual(
            String stableCharacterId, UUID receiptId, long connectionEpoch, long nowTick) {
        return new CompanionRestoreContext(
                RestoreTrigger.MANUAL_CONNECT, SpawnReason.RETURNING, stableCharacterId, receiptId,
                UUID.randomUUID(), connectionEpoch, nowTick + 100L, true, null);
    }

    public static CompanionRestoreContext autoJoin(
            String stableCharacterId, UUID receiptId, long connectionEpoch, long nowTick) {
        return new CompanionRestoreContext(
                RestoreTrigger.OWNER_JOIN_AUTO, SpawnReason.RETURNING, stableCharacterId, receiptId,
                UUID.randomUUID(), connectionEpoch, nowTick + 100L, true, null);
    }

    /** Creates an explicitly ineligible lifecycle context for death, cleanup, or ordinary reconciliation. */
    public static CompanionRestoreContext ineligible(
            String stableCharacterId,
            RestoreTrigger trigger,
            SpawnReason spawnReason,
            long connectionEpoch,
            long nowTick,
            boolean configEnabled) {
        if (trigger == null || trigger == RestoreTrigger.MANUAL_CONNECT
                || trigger == RestoreTrigger.OWNER_JOIN_AUTO) {
            throw new IllegalArgumentException("Ineligible context requires a non-return trigger");
        }
        return new CompanionRestoreContext(
                trigger, spawnReason == null ? SpawnReason.RETURNING : spawnReason,
                stableCharacterId, null, UUID.randomUUID(), connectionEpoch,
                Math.max(0L, nowTick) + 100L, configEnabled, null);
    }

    public boolean canInspectReceipt() {
        return trigger == RestoreTrigger.MANUAL_CONNECT || trigger == RestoreTrigger.OWNER_JOIN_AUTO;
    }

    public boolean manual() {
        return trigger == RestoreTrigger.MANUAL_CONNECT;
    }

    public boolean automaticJoin() {
        return trigger == RestoreTrigger.OWNER_JOIN_AUTO;
    }

    public CompanionRestoreContext withTarget(SpawnTarget newTarget) {
        return new CompanionRestoreContext(
                trigger, spawnReason, stableCharacterId, receiptId, attemptGeneration,
                ownerConnectionEpoch, deadlineTick, configEnabled, newTarget);
    }

    public CompanionRestoreContext withReceipt(UUID newReceiptId) {
        return new CompanionRestoreContext(
                trigger, spawnReason, stableCharacterId, newReceiptId, attemptGeneration,
                ownerConnectionEpoch, deadlineTick, configEnabled, target);
    }

    public CompanionRestoreContext nextAttempt(long nowTick) {
        return new CompanionRestoreContext(
                trigger, spawnReason, stableCharacterId, receiptId, attemptGeneration,
                ownerConnectionEpoch, deadlineTick, configEnabled, target);
    }

    public boolean expired(long nowTick) {
        return nowTick > deadlineTick;
    }

    public RetryPolicy retryPolicy() {
        return new RetryPolicy(3, 20L);
    }
}
