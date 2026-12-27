package com.goodbird.player2npc.companion;

import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardRequest;
import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardResult;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Production-service seams for lifecycle, exact-once, generation, and absolute-retry fixtures. */
public final class CompanionExperienceServiceSelfTest {
    private CompanionExperienceServiceSelfTest() {
    }

    public static void main(String[] args) {
        CompanionExperienceKey key = new CompanionExperienceKey(
                UUID.fromString("22222222-2222-2222-2222-222222222222"), "service-test");

        CompanionExperienceState state = CompanionExperienceState.ready(
                key, Integer.MAX_VALUE - 2);
        check(state.addExperience(99L, 5L), "positive delta mutates ready state");
        check(state.totalExperience() == Integer.MAX_VALUE, "aggregate saturates once");
        check(state.isDirty() && state.nextEligibleFlushTick() == 25L,
                "first clean-to-dirty mutation schedules one absolute flush");
        check(state.addExperience(1L, 25L), "saturated lifetime still advances spendable state");
        state.markFlushFailed(25L);
        check(state.isDirty() && state.nextEligibleFlushTick() == 45L,
                "failed absolute save schedules one retry");
        state.markFlushed();
        check(!state.isDirty(), "successful absolute save clears dirty");

        AtomicLong tick = new AtomicLong(0L);
        AtomicBoolean failWrite = new AtomicBoolean(true);
        AtomicInteger writes = new AtomicInteger();
        CompanionExperienceService service = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> {
                    writes.incrementAndGet();
                    if (failWrite.get()) {
                        throw new java.io.IOException("injected");
                    }
                },
                tick::get,
                (victim, level, killer) -> 10,
                (victim, original) -> original + 2);
        service.seedReadyStateForTest(key, 0);
        service.addExperienceForTest(key, 10L);
        check(service.cachedStateCount() == 1, "production service owns ready cache");
        tick.set(20L);
        service.addExperienceForTest(key, 5L);
        check(service.nextEligibleFlushTickForTest(key) == 20L,
                "mutation arriving on due tick never postpones the absolute deadline");
        service.flushForTest();
        check(writes.get() == 1, "due flush attempts one absolute write");
        tick.set(100L);
        service.addExperienceForTest(key, 7L);
        service.flushForTest();
        check(writes.get() == 2, "later mutation does not starve retry");
        failWrite.set(false);
        tick.set(101L);
        service.flushForTest();
        check(writes.get() == 2, "retry does not run before its absolute deadline");
        tick.set(120L);
        service.flushForTest();
        check(writes.get() == 3, "retry succeeds once after failure");

        check(CompanionExperienceService.enqueueGate(
                true, true, false, true, true, false, false, false),
                "direct same-server Mob attribution gate opens");
        check(CompanionExperienceService.enqueueGate(
                true, true, false, true, true, false, false, false),
                "projectile/environment attribution shares pure eligibility gate");
        check(!CompanionExperienceService.enqueueGate(
                true, true, false, true, false, false, false, false),
                "player/non-Mob victims are rejected");
        check(!CompanionExperienceService.enqueueGate(
                true, true, false, true, true, true, false, false),
                "companion victims are rejected before Mob binding");
        check(!CompanionExperienceService.enqueueGate(
                true, false, false, true, true, false, false, false),
                "unknown owner session cannot enqueue");
        check(!CompanionExperienceService.enqueueGate(
                false, true, false, true, true, false, false, false),
                "stopped intake rejects callback reentrancy");
        check(!CompanionExperienceService.enqueueGate(
                true, true, true, true, true, false, false, false),
                "delete generation fence rejects intake");
        check(!CompanionExperienceService.enqueueGate(
                true, true, false, true, true, false, false, true),
                "same-object pending victim is exact-once");
        check(!CompanionExperienceService.enqueueGate(
                true, true, false, true, true, false, true, false),
                "same-object detached victim is exact-once");
        check(CompanionExperienceService.enqueueGate(
                true, true, false, true, true, false, false, false),
                "distinct object with reused UUID is not UUID-fenced");
        check(!CompanionExperienceService.enqueueGate(
                true, true, false, false, true, false, false, false),
                "wrong-server victim is rejected");

        CompanionExperienceService.IdentityWeakFence<DiagnosticVictim> identityFence =
                new CompanionExperienceService.IdentityWeakFence<>();
        DiagnosticVictim firstVictim = new DiagnosticVictim(UUID.fromString(
                "55555555-5555-5555-5555-555555555555"));
        DiagnosticVictim secondVictim = new DiagnosticVictim(firstVictim.uuid());
        identityFence.add(firstVictim);
        check(identityFence.contains(firstVictim), "identity fence rejects the same object");
        check(!identityFence.contains(secondVictim),
                "identity fence permits a distinct object with a reused UUID");
        CompanionExperienceService.IdentityWeakReference<DiagnosticVictim> weakReference =
                identityFence.referenceForTest(firstVictim);
        check(weakReference != null, "fixture receives the production weak reference");
        weakReference.clear();
        check(weakReference.enqueue(), "fixture enqueues the cleared production reference");
        identityFence.purge();
        check(identityFence.size() == 0, "identity queue purge removes only the cleared reference");

        check(CompanionExperienceService.settlementAllowed(true, true, false, true, true, true),
                "dead doMobLoot victim settles");
        check(!CompanionExperienceService.settlementAllowed(true, false, false, true, true, true),
                "live/sculk-not-settled victim is ignored");
        check(!CompanionExperienceService.settlementAllowed(true, true, true, true, true, true),
                "consumed experience is ignored");
        check(!CompanionExperienceService.settlementAllowed(true, true, false, false, true, true),
                "shouldDropExperience false is ignored");
        check(!CompanionExperienceService.settlementAllowed(true, true, false, true, false, true),
                "doMobLoot false is ignored");
        check(!CompanionExperienceService.settlementAllowed(true, true, false, true, true, false),
                "unavailable state is ignored");

        AtomicInteger baseCalls = new AtomicInteger();
        AtomicInteger modifierCalls = new AtomicInteger();
        int adjusted = CompanionExperienceService.evaluateRewardOnce(
                () -> {
                    baseCalls.incrementAndGet();
                    return 10;
                }, original -> {
                    modifierCalls.incrementAndGet();
                    return original + 5;
                });
        check(adjusted == 15 && baseCalls.get() == 1 && modifierCalls.get() == 1,
                "one base reward and one loader modifier");
        AtomicInteger thrownCalls = new AtomicInteger();
        try {
            CompanionExperienceService.evaluateRewardOnce(
                    () -> {
                        thrownCalls.incrementAndGet();
                        throw new IllegalStateException("callback");
                    }, original -> original);
        } catch (IllegalStateException expected) {
            // Terminal callback failure is intentionally not retried by the detached settle owner.
        }
        check(thrownCalls.get() == 1, "thrown callback has no retry");
        AtomicInteger modifierThrows = new AtomicInteger();
        try {
            CompanionExperienceService.evaluateRewardOnce(
                    () -> 10,
                    original -> {
                        modifierThrows.incrementAndGet();
                        throw new IllegalStateException("modifier");
                    });
        } catch (IllegalStateException expected) {
            // The service's detached callback owner abandons this invocation terminally.
        }
        check(modifierThrows.get() == 1, "thrown modifier has no retry");
        check(CompanionExperienceService.nonNegativeReward(0) == 0
                        && CompanionExperienceService.nonNegativeReward(-9) == 0,
                "zero and negative adjusted rewards are clamped/non-mutating");

        CompanionExperienceService zeroRewardService = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> { throw new AssertionError("zero reward must not write"); },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> 0);
        zeroRewardService.seedReadyStateForTest(key, 0);
        zeroRewardService.settleDetachedForTest(List.of(
                new CompanionExperienceService.SyntheticDetachedKill(
                        key, 0L, () -> 0, original -> original)));
        check(zeroRewardService.view(key).totalExperience() == 0
                        && !zeroRewardService.stateDirtyForTest(key),
                "zero adjusted reward does not dirty or mutate experience state");

        UUID owner = key.ownerUuid();
        service.onOwnerJoin(owner);
        check(service.isOwnerActive(owner) && service.activeOwnerCount() == 1,
                "join establishes explicit ACTIVE session");
        long beforeDelete = service.generationForTest(key);
        service.beginCharacterDelete(key);
        check(service.deletionFenceCount() == 1 && service.generationForTest(key) == beforeDelete + 1,
                "delete installs generation before cache/filesystem work");
        service.finishCharacterDelete(key);
        check(!service.generationStillCurrent(key, beforeDelete),
                "detached work from prior generation cannot mutate after delete");
        check(service.deletionFenceCount() == 1 && service.generationCount() == 1
                        && service.view(key).availability().equals("unavailable"),
                "completed delete remains tombstoned and unavailable");

        AtomicInteger ownerDeleteWrites = new AtomicInteger();
        CompanionExperienceService ownerDelete = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> ownerDeleteWrites.incrementAndGet(),
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original);
        ownerDelete.seedReadyStateForTest(key, 0);
        ownerDelete.addExperienceForTest(key, 5L);
        ownerDelete.onOwnerJoin(owner);
        Set<CompanionExperienceKey> ownerUnion = ownerDelete.beginOwnerDelete(owner, List.of());
        check(ownerUnion.contains(key) && ownerDelete.cachedStateCount() == 0
                        && ownerDelete.deletionFenceCount() == 1,
                "owner delete unions dirty service keys even when no disk ID is supplied");
        ownerDelete.flushForTest();
        check(ownerDeleteWrites.get() == 0 && ownerDelete.view(key).availability().equals("unavailable")
                        && !CompanionExperienceService.enqueueGate(
                                true, true, true, true, true, false, false, false),
                "owner-only absent delete retains tombstone and prevents later write/intake");

        AtomicBoolean settlingUnionSeen = new AtomicBoolean();
        CompanionExperienceService settlingDelete = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> { throw new AssertionError("settling delete must not write"); },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original);
        settlingDelete.settleDetachedForTest(List.of(
                new CompanionExperienceService.SyntheticDetachedKill(
                        key, 0L, () -> 1, original -> {
                            Set<CompanionExperienceKey> union = settlingDelete.beginOwnerDelete(
                                    owner, List.of());
                            settlingUnionSeen.set(union.contains(key));
                            return original;
                        })));
        check(settlingUnionSeen.get() && settlingDelete.settlingRefCountForTest(key) == 0
                        && settlingDelete.deletionFenceCount() == 1,
                "owner delete unions a key currently held by settlement refcount");

        AtomicInteger baseFailureCalls = new AtomicInteger();
        CompanionExperienceService baseFailureService = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> { throw new AssertionError("base failure must not write"); },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original);
        baseFailureService.seedReadyStateForTest(key, 0);
        baseFailureService.settleDetachedForTest(List.of(
                new CompanionExperienceService.SyntheticDetachedKill(
                        key, 0L, () -> {
                            baseFailureCalls.incrementAndGet();
                            throw new IllegalStateException("base");
                        }, original -> original)));
        check(baseFailureCalls.get() == 1
                        && baseFailureService.view(key).totalExperience() == 0,
                "shared core treats base callback failure as terminal without mutation/retry");

        AtomicInteger modifierFailureCalls = new AtomicInteger();
        CompanionExperienceService modifierFailureService = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> { throw new AssertionError("modifier failure must not write"); },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original);
        modifierFailureService.seedReadyStateForTest(key, 0);
        modifierFailureService.settleDetachedForTest(List.of(
                new CompanionExperienceService.SyntheticDetachedKill(
                        key, 0L, () -> 1, original -> {
                            modifierFailureCalls.incrementAndGet();
                            throw new IllegalStateException("modifier");
                        })));
        check(modifierFailureCalls.get() == 1
                        && modifierFailureService.view(key).totalExperience() == 0,
                "shared core treats modifier callback failure as terminal without mutation/retry");

        CompanionExperienceService nestedSettlement = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> { throw new AssertionError("nested settlement must not write"); },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original);
        nestedSettlement.seedReadyStateForTest(key, 0);
        nestedSettlement.settleDetachedForTest(List.of(
                new CompanionExperienceService.SyntheticDetachedKill(
                        key, 0L, () -> 1, original -> {
                            check(nestedSettlement.settlingRefCountForTest(key) == 1,
                                    "outer settlement owns one generation ref");
                            nestedSettlement.settleDetachedForTest(List.of(
                                    new CompanionExperienceService.SyntheticDetachedKill(
                                            key, 0L, () -> 1, inner -> {
                                                check(nestedSettlement.settlingRefCountForTest(key) == 2,
                                                        "nested same-key settlement increments refcount");
                                                return inner;
                                            })));
                            check(nestedSettlement.settlingRefCountForTest(key) == 1,
                                    "nested settlement releases only its own refcount");
                            return original;
                        })));
        check(nestedSettlement.view(key).totalExperience() == 2
                        && nestedSettlement.settlingRefCountForTest(key) == 0,
                "nested same-key settlement aggregates once and prunes after outer completion");

        AtomicInteger quitWrites = new AtomicInteger();
        AtomicInteger quitTotal = new AtomicInteger();
        CompanionExperienceService quitService = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> {
                    quitWrites.incrementAndGet();
                    quitTotal.set(ignoredTotal);
                },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original);
        quitService.seedReadyStateForTest(key, Integer.MAX_VALUE - 1);
        quitService.onOwnerJoin(owner);
        quitService.closeOwnerAndSettleSyntheticForTest(owner, List.of(
                new CompanionExperienceService.SyntheticDetachedKill(
                        key, quitService.generationForTest(key), () -> 4, original -> {
                            check(!quitService.isOwnerActive(owner),
                                    "owner is inactive before detached settlement callback");
                            return original;
                        }),
                new CompanionExperienceService.SyntheticDetachedKill(
                        key, quitService.generationForTest(key), () -> 4, original -> original)));
        check(quitWrites.get() == 1 && quitTotal.get() == Integer.MAX_VALUE
                        && quitService.activeOwnerCount() == 0
                        && quitService.cachedStateCount() == 0,
                "owner quit closes intake, aggregates/saturates, flushes, then clean-evicts");

        CompanionExperienceService deleteDuringCallback = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> { throw new AssertionError("delete callback must not write"); },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original);
        deleteDuringCallback.seedReadyStateForTest(key, 0);
        long callbackGeneration = deleteDuringCallback.generationForTest(key);
        deleteDuringCallback.settleDetachedForTest(List.of(
                new CompanionExperienceService.SyntheticDetachedKill(
                        key, callbackGeneration, () -> 5, original -> {
                            deleteDuringCallback.beginCharacterDelete(key);
                            return original;
                        })));
        check(deleteDuringCallback.view(key).availability().equals("unavailable")
                        && deleteDuringCallback.cachedStateCount() == 0,
                "callback-triggered delete invalidates detached mutation before commit");

        CompanionExperienceService abortDuringCallback = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> { throw new AssertionError("aborted delete must not write"); },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original);
        abortDuringCallback.seedReadyStateForTest(key, 0);
        abortDuringCallback.settleDetachedForTest(List.of(
                new CompanionExperienceService.SyntheticDetachedKill(
                        key, 0L, () -> 5, original -> {
                            abortDuringCallback.beginCharacterDelete(key);
                            abortDuringCallback.abortCharacterDelete(key);
                            check(abortDuringCallback.generationForTest(key) == 1L
                                            && abortDuringCallback.settlingRefCountForTest(key) == 1,
                                    "aborted delete advances generation while settlement still owns refcount");
                            return original;
                        })));
        check(abortDuringCallback.deletionFenceCount() == 0
                        && abortDuringCallback.generationForTest(key) == 0L
                        && abortDuringCallback.settlingRefCountForTest(key) == 0
                        && abortDuringCallback.view(key).availability().equals("unavailable"),
                "callback-aborted delete releases fence but rejects stale detached mutation");

        CompanionExperienceService stopDuringCallback = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> { },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original);
        stopDuringCallback.seedReadyStateForTest(key, 0);
        stopDuringCallback.onOwnerJoin(owner);
        CompanionExperienceService.TerminalFlushResult stopResult = stopDuringCallback.stopDetachedForTest(List.of(
                new CompanionExperienceService.SyntheticDetachedKill(
                        key, 0L, () -> {
                            check(!stopDuringCallback.isIntakeOpen(),
                                    "stop closes intake before detached callback");
                            check(!CompanionExperienceService.enqueueGate(
                                            false, true, false, true, true, false, false, false),
                                    "callback re-enqueue is rejected after stop close");
                            return 3;
                        }, original -> original)));
        check(stopResult == CompanionExperienceService.TerminalFlushResult.SUCCESS
                        && !stopDuringCallback.isIntakeOpen() && stopDuringCallback.activeOwnerCount() == 0,
                "stop closes intake before detached callback reentrancy");
        check(stopDuringCallback.pendingCount() == 0 && !stopDuringCallback.stateDirtyForTest(key),
                "stop drains and force-flushes without leaving dirty detached state");
        stopDuringCallback.clear();

        CompanionExperienceService failedQuit = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> { throw new java.io.IOException("injected"); },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original);
        failedQuit.seedReadyStateForTest(key, 0);
        failedQuit.addExperienceForTest(key, 4L);
        failedQuit.onOwnerJoin(owner);
        failedQuit.onOwnerQuit(owner);
        check(failedQuit.cachedStateCount() == 1,
                "failed quit flush retains only keyed dirty state for retry");

        check(failedQuit.stop() == CompanionExperienceService.TerminalFlushResult.FAILED,
                "terminal flush reports failed primary without recovery writer");
        check(!failedQuit.isIntakeOpen() && failedQuit.activeOwnerCount() == 0,
                "server stop closes intake before drain");
        check(!failedQuit.clear() && failedQuit.cachedStateCount() == 1 && failedQuit.stateDirtyForTest(key),
                "clear refuses to drop a dirty state without durable authority");

        AtomicInteger recoveryPrimaryAttempts = new AtomicInteger();
        AtomicInteger recoveryAttempts = new AtomicInteger();
        AtomicReference<CompanionEnchantTransaction.ExperienceStateV2> recoveredImage =
                new AtomicReference<>();
        CompanionExperienceService recoveryService = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> {
                    throw new AssertionError("V2 primary path must not fall back to legacy writer");
                },
                (ignoredKey, image) -> {
                    recoveryPrimaryAttempts.incrementAndGet();
                    throw new java.io.IOException("primary injected");
                },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original,
                (ignoredKey, image) -> {
                    recoveryAttempts.incrementAndGet();
                    recoveredImage.set(image);
                });
        recoveryService.seedReadyStateForTest(key, 0);
        recoveryService.addExperienceForTest(key, 4L);
        CompanionEnchantTransaction.ExperienceStateV2 expectedRecoveryImage =
                recoveryService.experienceStateForTest(key);
        check(recoveryService.stop() == CompanionExperienceService.TerminalFlushResult.RECOVERY_PRESERVED
                        && recoveryPrimaryAttempts.get() == 1 && recoveryAttempts.get() == 1
                        && recoveredImage.get() == expectedRecoveryImage
                        && recoveryService.stateDirtyForTest(key),
                "primary failure preserves the exact V2 image in recovery storage");
        check(recoveryService.clear() && recoveryService.cachedStateCount() == 0,
                "clear accepts dirty state backed by durable recovery authority");

        AtomicInteger failedPrimaryAttempts = new AtomicInteger();
        AtomicInteger failedRecoveryAttempts = new AtomicInteger();
        CompanionExperienceService failedRecoveryService = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> {
                    throw new AssertionError("V2 primary path must not fall back to legacy writer");
                },
                (ignoredKey, image) -> {
                    failedPrimaryAttempts.incrementAndGet();
                    throw new java.io.IOException("primary injected");
                },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original,
                (ignoredKey, image) -> {
                    failedRecoveryAttempts.incrementAndGet();
                    throw new java.io.IOException("recovery injected");
                });
        failedRecoveryService.seedReadyStateForTest(key, 0);
        failedRecoveryService.addExperienceForTest(key, 4L);
        check(failedRecoveryService.stop() == CompanionExperienceService.TerminalFlushResult.FAILED
                        && failedPrimaryAttempts.get() == 1 && failedRecoveryAttempts.get() == 1
                        && failedRecoveryService.stateDirtyForTest(key)
                        && !failedRecoveryService.clear()
                        && failedRecoveryService.cachedStateCount() == 1,
                "primary and recovery failure retains dirty state and blocks clear");

        CompanionExperienceService rewardService = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> { },
                () -> 20L,
                (victim, level, killer) -> 1,
                (victim, original) -> original);
        rewardService.seedReadyStateForTest(key, Integer.MAX_VALUE - 1);
        rewardService.onOwnerJoin(owner);
        check(rewardService.awardExperienceForTest(key, new CompanionExperienceRewardRequest(
                                4L, CompanionExperienceRewardRequest.Source.MINING))
                        == CompanionExperienceRewardResult.APPLIED,
                "generic reward shares the saturated positive-delta path");
        check(rewardService.view(key).totalExperience() == Integer.MAX_VALUE,
                "generic reward preserves existing saturation semantics");
        check(rewardService.awardExperienceForTest(key, new CompanionExperienceRewardRequest(
                                3L, CompanionExperienceRewardRequest.Source.FURNACE_EXTRACTION))
                        == CompanionExperienceRewardResult.APPLIED
                        && rewardService.view(key).totalExperience() == Integer.MAX_VALUE,
                "furnace extraction advances the same saturated spendable state");

        CompanionExperienceState unavailable = CompanionExperienceState.unavailable(key);
        check(!unavailable.addExperience(10L, 0L) && !unavailable.isDirty(),
                "unavailable state is fail-closed and never dirty");
        check(CompanionExperienceService.FLUSH_INTERVAL_TICKS == 20L,
                "flush interval remains one write per twenty ticks");
        System.out.println("CompanionExperienceServiceSelfTest passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private record DiagnosticVictim(UUID uuid) {
    }
}
