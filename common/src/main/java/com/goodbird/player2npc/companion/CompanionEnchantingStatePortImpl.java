package com.goodbird.player2npc.companion;

import com.player2.playerengine.automaton.api.enchanting.CompanionEnchantingCommitRequest;
import com.player2.playerengine.automaton.api.enchanting.CompanionEnchantingCommitResult;
import com.player2.playerengine.automaton.api.enchanting.CompanionEnchantingSnapshot;
import com.player2.playerengine.automaton.api.enchanting.CompanionEnchantingStatePort;
import com.player2.playerengine.enchanting.EnchantingInventoryPlan;
import com.player2.playerengine.enchanting.EnchantingPreparedResult;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Player2NPC's sole live implementation of the neutral PlayerEngine enchanting port.
 *
 * <p>Every mutating operation is server-thread bound and serialized by the canonical owner/character
 * service. The detached preparation callback is invoked exactly once; after it returns, the complete
 * XP and inventory after-images are journaled before either authority is considered committed.</p>
 */
public final class CompanionEnchantingStatePortImpl implements CompanionEnchantingStatePort {
    private final AutomatoneEntity entity;

    public CompanionEnchantingStatePortImpl(AutomatoneEntity entity) {
        this.entity = java.util.Objects.requireNonNull(entity, "entity");
    }

    @Override
    public boolean recoveryQuarantined() {
        MinecraftServer server = server();
        CompanionExperienceKey key = canonicalKey();
        if (server == null || key == null || server.isStopped() || !server.isSameThread()) {
            return true;
        }
        CompanionExperienceService service = CompanionExperienceRegistry.service(server);
        if (service == null) {
            return true;
        }
        return recoveryQuarantined(service, key);
    }

    static boolean recoveryQuarantined(
            CompanionExperienceService service, CompanionExperienceKey key) {
        if (service == null || key == null) {
            return true;
        }
        boolean quarantined = !service.transactionCoordinator().recoveryGate().trustedReady(key);
        if (quarantined) {
            service.requestEnchantingRecovery(key);
        }
        return quarantined;
    }

    @Override
    public CompanionEnchantingSnapshot snapshot() {
        MinecraftServer server = server();
        CompanionExperienceKey key = canonicalKey();
        if (server == null || key == null || server.isStopped() || !server.isSameThread()) {
            return CompanionEnchantingSnapshot.unavailable();
        }
        CompanionExperienceService service = CompanionExperienceRegistry.service(server);
        if (service == null) {
            return CompanionEnchantingSnapshot.unavailable();
        }
        synchronized (service.keyLock(key)) {
            return snapshotFromCache(service, key);
        }
    }

    static CompanionEnchantingSnapshot snapshotFromCache(
            CompanionExperienceService service, CompanionExperienceKey key) {
        if (service == null || key == null) {
            return CompanionEnchantingSnapshot.unavailable();
        }
        if (service.transactionCoordinator().blocked(
                key, CompanionEnchantRecoveryGate.Domain.PREVIEW)) {
            service.requestEnchantingRecovery(key);
            return new CompanionEnchantingSnapshot(
                    CompanionEnchantingSnapshot.Availability.RECOVERY_PENDING, null, 0L, 0, 0);
        }
        CompanionExperienceState state = service.cachedStateForEnchanting(key);
        CompanionEnchantTransaction.ExperienceStateV2 image = state.experienceState();
        if (state.availability() != CompanionExperienceState.Availability.READY || image == null) {
            return CompanionEnchantingSnapshot.unavailable();
        }
        return new CompanionEnchantingSnapshot(
                CompanionEnchantingSnapshot.Availability.AVAILABLE,
                image.stateGeneration(), image.revision(), image.experienceLevel(), image.enchantmentSeed());
    }

    @Override
    public CompanionEnchantingCommitResult commit(CompanionEnchantingCommitRequest request) {
        if (request == null) {
            return CompanionEnchantingCommitResult.rejected(
                    new UUID(0L, 0L), CompanionEnchantingCommitResult.FailureReason.UNAVAILABLE);
        }
        MinecraftServer server = server();
        CompanionExperienceKey key = canonicalKey();
        if (server == null || key == null || server.isStopped() || !server.isSameThread()) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.UNAVAILABLE);
        }
        CompanionExperienceService service = CompanionExperienceRegistry.service(server);
        if (service == null) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.UNAVAILABLE);
        }
        synchronized (service.keyLock(key)) {
            return commitLocked(request, key, service, server);
        }
    }

    private CompanionEnchantingCommitResult commitLocked(CompanionEnchantingCommitRequest request,
            CompanionExperienceKey key, CompanionExperienceService service, MinecraftServer server) {
        if (!canonicalString(key).equals(request.canonicalKey())) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.STALE_PROOF);
        }
        if (service.transactionCoordinator().blocked(
                key, CompanionEnchantRecoveryGate.Domain.CHOOSE)) {
            service.requestEnchantingRecovery(key);
            return CompanionEnchantingCommitResult.recoveryPending(request.transactionId());
        }

        CompanionExperienceState state = service.cachedStateForEnchanting(key);
        CompanionEnchantTransaction.ExperienceStateV2 before = state.experienceState();
        if (state.availability() != CompanionExperienceState.Availability.READY || before == null) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.UNAVAILABLE);
        }
        if (before.lastCommittedEnchantTransaction() != null
                && before.lastCommittedEnchantTransaction().equals(request.transactionId())) {
            return CompanionEnchantingCommitResult.committed(
                    request.transactionId(), before.revision(), before.enchantmentSeed());
        }
        // Revision is an advisory snapshot field, not an offer fence: ordered XP rewards may advance
        // it between preview and choose.  The durable generation and persisted offer seed remain the
        // exact authority bindings; current level sufficiency is checked immediately above the WAL.
        if (!before.stateGeneration().equals(request.expectedStateGeneration())
                || before.enchantmentSeed() != request.expectedSeed()) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.STALE_PROOF);
        }
        if (before.experienceLevel() < request.displayedMinimum()
                || before.experienceLevel() < request.rowCharge()) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.INSUFFICIENT_LEVEL);
        }
        if (before.revision() == Long.MAX_VALUE) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.UNAVAILABLE);
        }

        ItemStack detached = request.targetStack().copyWithCount(1);
        CompanionEnchantingCommitRequest.PreparationResult preparation;
        try {
            preparation = request.preparation().prepare(detached);
        } catch (RuntimeException preparationFailure) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.PLATFORM_REJECTED);
        }
        if (preparation == null || preparation.failure() != CompanionEnchantingCommitRequest.PreparationResult.Failure.NONE) {
            return rejected(request, mapPreparationFailure(
                    preparation == null ? CompanionEnchantingCommitRequest.PreparationResult.Failure.PLATFORM_REJECTED
                            : preparation.failure()));
        }
        EnchantingPreparedResult prepared = preparation.prepared();
        if (prepared == null || prepared.row() != request.rowCharge()
                || !prepared.hiddenDigest().equals(request.hiddenDigest())) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.STALE_PROOF);
        }

        // One and only one canonical inventory capture supplies the provider's complete before list
        // and both absolute images.  The neutral preparation result is intentionally result-only: the
        // P2NPC authority builds the deterministic fuel/slot plan from this receipt, so a provider
        // cannot smuggle a stale or side-effecting before/after image across the callback boundary.
        PersistentDataManager.InventoryStateReceipt captured =
                PersistentDataManager.captureInventoryStateNow(entity);
        java.util.List<ItemStack> canonicalBefore = captured.ready() && captured.state() != null
                ? PersistentDataManager.inventoryStacksFromState(entity, captured.state()) : null;
        if (canonicalBefore == null
                || request.targetSlot() < 0 || request.targetSlot() >= canonicalBefore.size()
                || !ItemStack.matches(canonicalBefore.get(request.targetSlot()), request.targetStack())
                || !PersistentDataManager.liveInventoryMatchesState(entity, captured.state())) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.STALE_PROOF);
        }
        final EnchantingInventoryPlan plan;
        try {
            plan = EnchantingInventoryPlan.create(canonicalBefore, request.targetSlot(),
                    request.targetStack(), prepared.result(), request.rowCharge(), request.fuelPredicate());
        } catch (RuntimeException invalidPlan) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.PLATFORM_REJECTED);
        }
        if (!plan.accepted()) {
            return rejected(request, mapPlanFailure(plan.failure()));
        }
        if (!validPreparedResult(prepared, plan)) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.PLATFORM_REJECTED);
        }
        if (!validFuelPlan(plan, request)) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.INSUFFICIENT_FUEL);
        }
        CompoundTag inventoryBeforeTag = captured.state().copy();
        CompoundTag inventoryAfterTag;
        try {
            // Staging writes every live inventory component through the same guarded codec window as
            // the target/result images. A modded component failure is a typed platform rejection before
            // private entropy or WAL state is exposed.
            inventoryAfterTag = PersistentDataManager.inventoryStateAfterPlan(entity, plan, captured);
            if (inventoryBeforeTag == null || inventoryAfterTag == null) {
                return rejected(request, CompanionEnchantingCommitResult.FailureReason.PLATFORM_REJECTED);
            }
        } catch (RuntimeException inventorySerializationFailure) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.PLATFORM_REJECTED);
        }

        // Serialize and size-bound the detached target before any private seed draw or WAL side effect.
        final CompanionEnchantTransaction.Image targetImage;
        try {
            targetImage = CompanionEnchantTransaction.Image.fromTag(
                    targetTag(request.targetStack().copyWithCount(1)));
            // Validate the detached result codec and complete inventory image in the same guarded
            // precommit window.  A modded data component must not consume private seed entropy when
            // it cannot be represented by the bounded transaction image.
            CompanionEnchantTransaction.Image.fromTag(targetTag(prepared.result()));
            CompanionEnchantTransaction.Image.fromTag(inventoryBeforeTag);
            CompanionEnchantTransaction.Image.fromTag(inventoryAfterTag);
        } catch (RuntimeException targetSerializationFailure) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.PLATFORM_REJECTED);
        }

        final int nextSeed;
        final CompanionEnchantTransaction.ExperienceStateV2 after;
        try {
            nextSeed = service.seedEntropy().nextSeedForPreparedTransaction(key);
        } catch (RuntimeException entropyFailure) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.UNAVAILABLE);
        }
        try {
            after = before.spend(request.rowCharge(), nextSeed, request.transactionId());
        } catch (IllegalArgumentException spendFailure) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.INSUFFICIENT_LEVEL);
        } catch (RuntimeException spendFailure) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.UNAVAILABLE);
        }

        // Recheck the live canonical authority immediately before PREPARED construction.  The offer
        // proof is advisory on revision, but body/key/server identity is not.
        if (!key.equals(canonicalKey()) || !canonicalString(key).equals(request.canonicalKey())
                || server() == null || server().isStopped() || !server().isSameThread()
                || !PersistentDataManager.liveInventoryMatchesState(entity, inventoryBeforeTag)) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.STALE_PROOF);
        }

        CompanionEnchantTransaction.Identity identity = new CompanionEnchantTransaction.Identity(
                key.ownerUuid(), key.characterId(), before.stateGeneration(), request.transactionId());
        CompanionEnchantTransaction.OfferProof offerProof = new CompanionEnchantTransaction.OfferProof(
                CompanionEnchantTransaction.digest(uuidBytes(request.offerGeneration())),
                request.dimension().location().toString(), request.tablePosition().getX(),
                request.tablePosition().getY(), request.tablePosition().getZ(), request.targetSlot(),
                request.expectedSeed(), request.rowCharge() - 1, request.rowCharge(),
                request.displayedMinimum(), request.reloadGeneration());
        CompanionEnchantTransaction.DeterministicProof deterministicProof =
                new CompanionEnchantTransaction.DeterministicProof(
                        targetImage.digest(),
                        hex(request.contextFingerprint().digest()),
                        hex(request.candidateDigest().value()), hex(prepared.hiddenDigest().value()));
        CompanionEnchantTransaction transaction;
        try {
            transaction = CompanionEnchantTransaction.prepared(identity, server.getTickCount(), offerProof,
                    deterministicProof, CompanionEnchantTransaction.Image.fromTag(before.toTag()),
                    CompanionEnchantTransaction.Image.fromTag(after.toTag()),
                    CompanionEnchantTransaction.Image.fromTag(inventoryBeforeTag),
                    CompanionEnchantTransaction.Image.fromTag(inventoryAfterTag));
        } catch (RuntimeException invalidTransaction) {
            return rejected(request, CompanionEnchantingCommitResult.FailureReason.PLATFORM_REJECTED);
        }

        CompanionEnchantTransactionCoordinator.Result result =
                service.transactionCoordinator().commit(worldRoot(), transaction, adapter(service, key));
        if (result.status() == CompanionEnchantTransactionCoordinator.Status.COMMITTED) {
            service.installCommittedExperience(key, after);
            service.noteEnchantingRecovery(key, true);
            return CompanionEnchantingCommitResult.committed(
                    request.transactionId(), after.revision(), after.enchantmentSeed());
        }
        entity.quiesceForEnchantingRecovery();
        service.noteEnchantingRecovery(key, false);
        if (result.status() == CompanionEnchantTransactionCoordinator.Status.RECOVERY_PENDING
                || result.status() == CompanionEnchantTransactionCoordinator.Status.BUSY) {
            return CompanionEnchantingCommitResult.recoveryPending(request.transactionId());
        }
        return rejected(request, CompanionEnchantingCommitResult.FailureReason.UNAVAILABLE);
    }

    private CompanionEnchantTransactionCoordinator.RecoveryAdapter adapter(
            CompanionExperienceService service, CompanionExperienceKey key) {
        return new CompanionEnchantTransactionCoordinator.RecoveryAdapter() {
            @Override
            public CompanionEnchantTransactionCoordinator.ImageRead readExperience() {
                return CompanionExperienceStorage.readCanonicalExperienceImage(worldRoot(), key);
            }

            @Override
            public CompanionEnchantTransactionCoordinator.ImageRead readInventory() {
                return PersistentDataManager.readCanonicalInventoryImage(worldRoot(), key);
            }

            @Override
            public boolean promoteExperience(CompoundTag afterImage) {
                return CompanionExperienceStorage.promoteCanonicalExperienceImage(worldRoot(), key, afterImage);
            }

            @Override
            public boolean promoteInventory(CompoundTag afterImage) {
                return PersistentDataManager.promoteCanonicalInventoryImage(worldRoot(), key, afterImage);
            }

            @Override
            public boolean reconcileLive(CompoundTag experienceAfter, CompoundTag inventoryAfter) {
                if (canonicalKey() == null || !key.equals(canonicalKey())) {
                    return false;
                }
                if (!PersistentDataManager.reconcileCanonicalInventoryLive(entity, inventoryAfter)) {
                    return false;
                }
                try {
                    service.installCommittedExperience(key,
                            CompanionEnchantTransaction.ExperienceStateV2.fromTag(experienceAfter, key));
                    entity.releaseEnchantingRecoveryQuiescence();
                    return true;
                } catch (RuntimeException invalidAfter) {
                    return false;
                }
            }
        };
    }

    private CompanionExperienceKey canonicalKey() {
        return CompanionManager.canonicalExperienceKeyFor(entity);
    }

    private MinecraftServer server() {
        return entity.level() == null ? null : entity.level().getServer();
    }

    private Path worldRoot() {
        return server().getWorldPath(LevelResource.ROOT);
    }

    private String canonicalString(CompanionExperienceKey key) {
        return canonicalString(entity.level().dimension(), key);
    }

    static String canonicalString(ResourceKey<Level> dimension, CompanionExperienceKey key) {
        java.util.Objects.requireNonNull(key, "key");
        return CompanionEnchantingCommitRequest.formatCanonicalKey(
                dimension.location().toString(), key.ownerUuid(), key.characterId());
    }

    private static CompanionEnchantingCommitResult.FailureReason mapPreparationFailure(
            CompanionEnchantingCommitRequest.PreparationResult.Failure failure) {
        return switch (failure) {
            case STALE_PROOF -> CompanionEnchantingCommitResult.FailureReason.STALE_PROOF;
            case INSUFFICIENT_CAPACITY -> CompanionEnchantingCommitResult.FailureReason.NO_INVENTORY_CAPACITY;
            case INVALID_RESULT -> CompanionEnchantingCommitResult.FailureReason.PLATFORM_REJECTED;
            case PLATFORM_REJECTED, NONE -> CompanionEnchantingCommitResult.FailureReason.PLATFORM_REJECTED;
        };
    }

    private static CompanionEnchantingCommitResult rejected(
            CompanionEnchantingCommitRequest request,
            CompanionEnchantingCommitResult.FailureReason reason) {
        return CompanionEnchantingCommitResult.rejected(request.transactionId(), reason);
    }

    private CompoundTag targetTag(ItemStack stack) {
        return (CompoundTag) stack.save(entity.level().registryAccess());
    }

    private static boolean validFuelPlan(EnchantingInventoryPlan plan,
            CompanionEnchantingCommitRequest request) {
        try {
            java.util.List<ItemStack> before = plan.before();
            java.util.List<Integer> slots = plan.fuelDebits();
            java.util.List<Integer> amounts = plan.fuelDebitAmounts();
            if (before.size() > 256 || slots.size() != amounts.size()
                    || plan.fuelUnits() != request.rowCharge()) {
                return false;
            }
            int total = 0;
            for (int index = 0; index < slots.size(); index++) {
                int slot = slots.get(index);
                int amount = amounts.get(index);
                if (slot < 0 || slot >= before.size() || slot == request.targetSlot()
                        || amount <= 0 || amount > before.get(slot).getCount()
                        || !request.fuelPredicate().test(before.get(slot))) {
                    return false;
                }
                total = Math.addExact(total, amount);
            }
            return total == request.rowCharge();
        } catch (RuntimeException invalidPlan) {
            return false;
        }
    }

    private static CompanionEnchantingCommitResult.FailureReason mapPlanFailure(
            EnchantingInventoryPlan.Failure failure) {
        if (failure == null) {
            return CompanionEnchantingCommitResult.FailureReason.PLATFORM_REJECTED;
        }
        return switch (failure) {
            case TARGET_MISMATCH, TARGET_EMPTY -> CompanionEnchantingCommitResult.FailureReason.TARGET_MISMATCH;
            case INVALID_RESULT -> CompanionEnchantingCommitResult.FailureReason.PLATFORM_REJECTED;
            case INSUFFICIENT_FUEL -> CompanionEnchantingCommitResult.FailureReason.INSUFFICIENT_FUEL;
            case NO_SPACE -> CompanionEnchantingCommitResult.FailureReason.NO_INVENTORY_CAPACITY;
            case NONE -> CompanionEnchantingCommitResult.FailureReason.PLATFORM_REJECTED;
        };
    }

    private static boolean validPreparedResult(EnchantingPreparedResult prepared,
            EnchantingInventoryPlan plan) {
        try {
            if (prepared == null || plan == null || !plan.accepted() || prepared.result() == null
                    || prepared.result().isEmpty() || prepared.result().getCount() != 1) {
                return false;
            }
            java.util.List<ItemStack> before = plan.before();
            java.util.List<ItemStack> after = plan.after();
            int resultSlot = plan.resultSlot();
            if (resultSlot < 0 || resultSlot >= before.size() || after.size() != before.size()) {
                return false;
            }
            ItemStack result = prepared.result();
            ItemStack afterResult = after.get(resultSlot);
            if (!ItemStack.isSameItemSameComponents(afterResult, result)
                    || afterResult.isEmpty() || afterResult.getCount() <= 0) {
                return false;
            }
            if (!planAfterImageMatches(plan, result)) {
                return false;
            }
            ItemStack beforeResult = before.get(resultSlot);
            // A one-count target can be consumed completely and have the prepared result placed back
            // into that same slot. In that case the expected count is the prepared result count, not
            // the old target count plus one. For a distinct existing result stack, retain the normal
            // merge arithmetic; an empty result slot receives the detached result count.
            int expectedCount = beforeResult.isEmpty() ? result.getCount()
                    : (resultSlot == plan.targetSlot() && beforeResult.getCount() == 1
                            ? result.getCount() : beforeResult.getCount() + result.getCount());
            return afterResult.getCount() == expectedCount
                    && afterResult.getCount() <= afterResult.getMaxStackSize();
        } catch (RuntimeException invalidResult) {
            return false;
        }
    }

    /** Replays the pure local plan to bind every after-image slot, not only the result count. */
    private static boolean planAfterImageMatches(EnchantingInventoryPlan plan, ItemStack result) {
        try {
            java.util.List<ItemStack> expected = new java.util.ArrayList<>();
            for (ItemStack stack : plan.before()) {
                expected.add(stack.copy());
            }
            int targetSlot = plan.targetSlot();
            if (targetSlot < 0 || targetSlot >= expected.size()) {
                return false;
            }
            ItemStack target = expected.get(targetSlot).copy();
            target.shrink(1);
            expected.set(targetSlot, target.isEmpty() ? ItemStack.EMPTY : target);
            java.util.List<Integer> fuelSlots = plan.fuelDebits();
            java.util.List<Integer> fuelAmounts = plan.fuelDebitAmounts();
            if (fuelSlots.size() != fuelAmounts.size()) {
                return false;
            }
            for (int i = 0; i < fuelSlots.size(); i++) {
                int slot = fuelSlots.get(i);
                int amount = fuelAmounts.get(i);
                if (slot < 0 || slot >= expected.size() || amount <= 0) {
                    return false;
                }
                ItemStack fuel = expected.get(slot).copy();
                if (amount > fuel.getCount()) {
                    return false;
                }
                fuel.shrink(amount);
                expected.set(slot, fuel.isEmpty() ? ItemStack.EMPTY : fuel);
            }
            int resultSlot = plan.resultSlot();
            if (resultSlot < 0 || resultSlot >= expected.size()) {
                return false;
            }
            ItemStack existing = expected.get(resultSlot);
            if (!existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, result)
                    && existing.isStackable() && existing.getCount() < existing.getMaxStackSize()) {
                existing = existing.copy();
                existing.grow(result.getCount());
                expected.set(resultSlot, existing);
            } else if (existing.isEmpty()) {
                expected.set(resultSlot, result.copy());
            } else {
                return false;
            }
            java.util.List<ItemStack> actual = plan.after();
            if (actual.size() != expected.size()) {
                return false;
            }
            for (int i = 0; i < expected.size(); i++) {
                if (!ItemStack.matches(expected.get(i), actual.get(i))) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException malformedPlan) {
            return false;
        }
    }

    private static byte[] uuidBytes(UUID value) {
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putLong(value.getMostSignificantBits()).putLong(value.getLeastSignificantBits());
        return buffer.array();
    }

    private static byte[] hex(String value) {
        return HexFormat.of().parseHex(value);
    }
}
