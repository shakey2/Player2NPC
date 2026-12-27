package com.goodbird.player2npc.companion;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.nbt.CompoundTag;

/**
 * Server-thread/per-key owner of PREPARED promotion and XP-first roll-forward recovery.
 *
 * <p>The coordinator contains no XP or inventory authority.  {@link RecoveryAdapter} is a narrow
 * serial-integration seam over those existing authorities.  It receives detached after-images and
 * must make each promotion/reconciliation idempotent; this class owns ordering, WAL phase receipts,
 * quarantine, retries, and exact-once terminal cleanup.
 */
public final class CompanionEnchantTransactionCoordinator {
    public enum Status {
        COMMITTED,
        RECOVERY_PENDING,
        PREPARE_REJECTED,
        PREPARE_FAILED,
        BUSY,
        NO_TRANSACTION,
        UNAVAILABLE
    }

    public record Result(Status status, UUID transactionId) {
        public Result {
            status = Objects.requireNonNull(status, "status");
        }

        public boolean committed() {
            return status == Status.COMMITTED;
        }

        public boolean pending() {
            return status == Status.RECOVERY_PENDING;
        }
    }

    /** Bounded read result; raw NBT/exception text never crosses this seam. */
    public record ImageRead(StatusKind status, byte[] bytes) {
        public enum StatusKind {
            ABSENT,
            READY,
            MALFORMED,
            SYMLINK,
            NONREGULAR,
            IO_FAILURE
        }

        public ImageRead {
            status = Objects.requireNonNull(status, "status");
            if (status == StatusKind.READY) {
                if (bytes == null || bytes.length == 0) {
                    throw new IllegalArgumentException("ready image requires bytes");
                }
                bytes = bytes.clone();
            } else {
                bytes = null;
            }
        }

        @Override
        public byte[] bytes() {
            return bytes == null ? null : bytes.clone();
        }

        public static ImageRead absent() {
            return new ImageRead(StatusKind.ABSENT, null);
        }

        public static ImageRead ready(byte[] bytes) {
            return new ImageRead(StatusKind.READY, bytes);
        }

        public static ImageRead malformed() {
            return new ImageRead(StatusKind.MALFORMED, null);
        }

        public static ImageRead symlink() {
            return new ImageRead(StatusKind.SYMLINK, null);
        }

        public static ImageRead nonregular() {
            return new ImageRead(StatusKind.NONREGULAR, null);
        }

        public static ImageRead ioFailure() {
            return new ImageRead(StatusKind.IO_FAILURE, null);
        }
    }

    /**
     * Adapter over the existing canonical XP/inventory services.  Implementations must not throw
     * raw diagnostics into model-facing code; the coordinator catches failures and leaves quarantine
     * armed.  Promotion receives a detached copy and may safely retry the same exact bytes.
     */
    public interface RecoveryAdapter {
        ImageRead readExperience();

        ImageRead readInventory();

        boolean promoteExperience(CompoundTag absoluteAfterImage);

        boolean promoteInventory(CompoundTag absoluteAfterImage);

        boolean reconcileLive(CompoundTag absoluteExperienceAfter,
                CompoundTag absoluteInventoryAfter);
    }

    private final CompanionEnchantRecoveryGate recoveryGate;
    private final Map<CompanionExperienceKey, Object> keyLocks = new ConcurrentHashMap<>();
    private final Map<CompanionExperienceKey, UUID> completedTransactions = new ConcurrentHashMap<>();

    public CompanionEnchantTransactionCoordinator() {
        this(new CompanionEnchantRecoveryGate());
    }

    public CompanionEnchantTransactionCoordinator(CompanionEnchantRecoveryGate recoveryGate) {
        this.recoveryGate = Objects.requireNonNull(recoveryGate, "recoveryGate");
    }

    public CompanionEnchantRecoveryGate recoveryGate() {
        return recoveryGate;
    }

    /**
     * Performs immutable PREPARED construction/promotion, arms quarantine before any later action,
     * and then synchronously rolls forward.  A pre-PREPARED failure is retryable with the same
     * transaction and does not call the adapter or entropy service.
     */
    public Result commit(Path worldRoot, CompanionEnchantTransaction transaction,
            RecoveryAdapter adapter) {
        if (worldRoot == null || transaction == null || adapter == null) {
            return new Result(Status.PREPARE_REJECTED, transaction == null ? null
                    : transaction.identity().transactionId());
        }
        CompanionExperienceKey key = transaction.identity().key();
        return serialized(key, () -> {
            UUID previous = completedTransactions.get(key);
            if (previous != null && !previous.equals(transaction.identity().transactionId())) {
                completedTransactions.remove(key, previous);
            }
            if (recoveryGate.isQuarantined(key)
                    && !recoveryGate.matches(key, transaction.identity().stateGeneration(),
                            transaction.identity().transactionId())) {
                return new Result(Status.BUSY, transaction.identity().transactionId());
            }
            if (!recoveryGate.isQuarantined(key)
                    && !recoveryGate.trustedReady(key, transaction.identity().stateGeneration())) {
                return new Result(Status.BUSY, transaction.identity().transactionId());
            }
            // The gate moves first, before promotePrepared can create its first leaf. Existing,
            // malformed, and ambiguous records therefore remain fail-closed as well.
            if (!recoveryGate.armOpaque(key)) {
                return new Result(Status.RECOVERY_PENDING, transaction.identity().transactionId());
            }
            CompanionEnchantTransactionStorage.PromotionResult prepared =
                    CompanionEnchantTransactionStorage.promotePrepared(worldRoot, transaction);
            if (prepared.status() == CompanionEnchantTransactionStorage.PromotionStatus.REJECTED
                    || prepared.status() == CompanionEnchantTransactionStorage.PromotionStatus.NOT_PROMOTED) {
                return new Result(prepared.status()
                        == CompanionEnchantTransactionStorage.PromotionStatus.REJECTED
                                ? Status.PREPARE_REJECTED : Status.PREPARE_FAILED,
                        transaction.identity().transactionId());
            }
            // Both confirmed and ambiguous promotion outcomes arm the gate before inspection or
            // another fallible side effect.  If arm itself fails, keep the result pending/blocked.
            if (!recoveryGate.arm(key, transaction.identity().stateGeneration(),
                    transaction.identity().transactionId())) {
                return new Result(Status.RECOVERY_PENDING, transaction.identity().transactionId());
            }
            return recoverLocked(worldRoot, key, adapter, transaction.identity().transactionId());
        });
    }

    /** Retries the exact durable WAL; no kernel, hook, RNG, token, or new transaction is accepted. */
    public Result recover(Path worldRoot, CompanionExperienceKey key, RecoveryAdapter adapter) {
        if (worldRoot == null || key == null || adapter == null) {
            return new Result(Status.UNAVAILABLE, null);
        }
        return serialized(key, () -> recoverLocked(worldRoot, key, adapter, null));
    }

    /** Exposes only the key fence for lifecycle admission; all mutation remains coordinator-owned. */
    public boolean blocked(CompanionExperienceKey key, CompanionEnchantRecoveryGate.Domain domain) {
        return recoveryGate.blocked(key, domain);
    }

    public int activeKeyFenceCount() {
        return keyLocks.size();
    }

    private Result recoverLocked(Path worldRoot, CompanionExperienceKey key, RecoveryAdapter adapter,
            UUID expectedTransactionId) {
        try {
            // Arm before the first discovery probe. hasLeaf/read intentionally collapse different
            // I/O failures differently, so a probe must never be allowed to preserve stale readiness.
            // A positively confirmed ABSENT read is the only path that may clear this opaque fence.
            if (!recoveryGate.armOpaque(key)) {
                return new Result(Status.RECOVERY_PENDING, expectedTransactionId);
            }
            CompanionEnchantTransactionStorage.LoadResult loaded =
                    CompanionEnchantTransactionStorage.read(worldRoot, key);
            if (loaded.status() == CompanionEnchantTransactionStorage.LoadStatus.ABSENT) {
                recoveryGate.releaseOpaqueIfAbsent(key);
                UUID completed = completedTransactions.get(key);
                return new Result(completed != null ? Status.COMMITTED : Status.NO_TRANSACTION,
                        completed);
            }
            if (loaded.status() != CompanionEnchantTransactionStorage.LoadStatus.READY) {
                // Identity is unavailable for a malformed journal; preserve it and keep any already
                // armed key quarantined.  No raw parser/failure detail is returned.
                return new Result(Status.UNAVAILABLE, expectedTransactionId);
            }
            CompanionEnchantTransaction transaction = loaded.transaction();
            UUID txId = transaction.identity().transactionId();
            if (expectedTransactionId != null && !expectedTransactionId.equals(txId)) {
                return new Result(Status.BUSY, txId);
            }
            if (!recoveryGate.arm(key, transaction.identity().stateGeneration(), txId)) {
                return new Result(Status.RECOVERY_PENDING, txId);
            }
            // XP is always classified/promoted before inventory.  A malformed, symlink, nonregular,
            // absent, or neither-image result remains preserved and unavailable under quarantine.
            Result xp = promoteImage(worldRoot, key, transaction, adapter, true);
            if (xp.status() != Status.COMMITTED && xp.status() != Status.RECOVERY_PENDING) {
                return xp;
            }
            if (xp.status() == Status.RECOVERY_PENDING) {
                return xp;
            }

            Result inventory = promoteImage(worldRoot, key, transaction, adapter, false);
            if (inventory.status() != Status.COMMITTED && inventory.status() != Status.RECOVERY_PENDING) {
                return inventory;
            }
            if (inventory.status() == Status.RECOVERY_PENDING) {
                return inventory;
            }

            try {
                if (!adapter.reconcileLive(transaction.experienceAfter().tag(),
                        transaction.inventoryAfter().tag())) {
                    return new Result(Status.RECOVERY_PENDING, txId);
                }
            } catch (RuntimeException liveFailure) {
                return new Result(Status.RECOVERY_PENDING, txId);
            }
            CompanionEnchantTransactionStorage.PromotionResult live =
                    CompanionEnchantTransactionStorage.advancePhase(worldRoot, transaction,
                            CompanionEnchantTransaction.Phase.LIVE_APPLIED);
            if (!live.promoted()) {
                return new Result(Status.RECOVERY_PENDING, txId);
            }
            CompanionEnchantTransactionStorage.PromotionResult committed =
                    CompanionEnchantTransactionStorage.advancePhase(worldRoot, transaction,
                            CompanionEnchantTransaction.Phase.COMMITTED);
            if (!committed.promoted()) {
                return new Result(Status.RECOVERY_PENDING, txId);
            }
            CompanionEnchantTransactionStorage.LoadResult finalRecord =
                    CompanionEnchantTransactionStorage.read(worldRoot, key);
            if (finalRecord.status() != CompanionEnchantTransactionStorage.LoadStatus.READY) {
                return new Result(Status.RECOVERY_PENDING, txId);
            }
            if (!CompanionEnchantTransactionStorage.removeCommitted(worldRoot, finalRecord.transaction())) {
                return new Result(Status.RECOVERY_PENDING, txId);
            }
            if (!recoveryGate.release(key, transaction.identity().stateGeneration(), txId, true)) {
                return new Result(Status.RECOVERY_PENDING, txId);
            }
            completedTransactions.put(key, txId);
            return new Result(Status.COMMITTED, txId);
        } catch (RuntimeException failure) {
            // Every post-PREPARED path returns a bounded pending outcome.  The WAL/gate remain for
            // the next same-key retry; no exception text or bytes can reach a model surface.
            return new Result(Status.RECOVERY_PENDING, expectedTransactionId);
        }
    }

    /** Returns COMMITTED only when the exact after-image has been promoted and phase receipt moved. */
    private Result promoteImage(Path worldRoot, CompanionExperienceKey key,
            CompanionEnchantTransaction transaction, RecoveryAdapter adapter, boolean experience) {
        ImageRead read;
        try {
            read = experience ? adapter.readExperience() : adapter.readInventory();
        } catch (RuntimeException readFailure) {
            return new Result(Status.RECOVERY_PENDING, transaction.identity().transactionId());
        }
        if (read == null) {
            return new Result(Status.RECOVERY_PENDING, transaction.identity().transactionId());
        }
        CompanionEnchantTransactionStorage.ImageClassification classification =
                read.status() == ImageRead.StatusKind.READY
                        ? CompanionEnchantTransactionStorage.classifyImage(read.bytes(),
                                experience ? transaction.experienceBefore() : transaction.inventoryBefore(),
                                experience ? transaction.experienceAfter() : transaction.inventoryAfter())
                        : read.status() == ImageRead.StatusKind.ABSENT
                                ? CompanionEnchantTransactionStorage.ImageClassification.ABSENT
                                : CompanionEnchantTransactionStorage.ImageClassification.MALFORMED;
        if (classification == CompanionEnchantTransactionStorage.ImageClassification.NEITHER
                || classification == CompanionEnchantTransactionStorage.ImageClassification.MALFORMED
                || classification == CompanionEnchantTransactionStorage.ImageClassification.ABSENT) {
            return new Result(Status.UNAVAILABLE, transaction.identity().transactionId());
        }
        if (classification == CompanionEnchantTransactionStorage.ImageClassification.BEFORE) {
            boolean promoted;
            try {
                promoted = experience
                        ? adapter.promoteExperience(transaction.experienceAfter().tag())
                        : adapter.promoteInventory(transaction.inventoryAfter().tag());
            } catch (RuntimeException promotionFailure) {
                return new Result(Status.RECOVERY_PENDING, transaction.identity().transactionId());
            }
            if (!promoted) {
                return new Result(Status.RECOVERY_PENDING, transaction.identity().transactionId());
            }
            ImageRead afterRead;
            try {
                afterRead = experience ? adapter.readExperience() : adapter.readInventory();
            } catch (RuntimeException rereadFailure) {
                return new Result(Status.RECOVERY_PENDING, transaction.identity().transactionId());
            }
            if (afterRead == null || afterRead.status() != ImageRead.StatusKind.READY
                    || CompanionEnchantTransactionStorage.classifyImage(afterRead.bytes(),
                            experience ? transaction.experienceBefore() : transaction.inventoryBefore(),
                            experience ? transaction.experienceAfter() : transaction.inventoryAfter())
                            != CompanionEnchantTransactionStorage.ImageClassification.AFTER) {
                return new Result(Status.RECOVERY_PENDING, transaction.identity().transactionId());
            }
        }
        CompanionEnchantTransaction.Phase receipt = experience
                ? CompanionEnchantTransaction.Phase.XP_PROMOTED
                : CompanionEnchantTransaction.Phase.INVENTORY_PROMOTED;
        CompanionEnchantTransactionStorage.PromotionResult advanced =
                CompanionEnchantTransactionStorage.advancePhase(worldRoot, transaction, receipt);
        return advanced.promoted()
                ? new Result(Status.COMMITTED, transaction.identity().transactionId())
                : new Result(Status.RECOVERY_PENDING, transaction.identity().transactionId());
    }

    private Result serialized(CompanionExperienceKey key, Work work) {
        Object lock = keyLocks.computeIfAbsent(key, ignored -> new Object());
        synchronized (lock) {
            try {
                return work.run();
            } catch (RuntimeException failure) {
                return new Result(Status.RECOVERY_PENDING, null);
            }
        }
    }

    @FunctionalInterface
    private interface Work {
        Result run();
    }
}
