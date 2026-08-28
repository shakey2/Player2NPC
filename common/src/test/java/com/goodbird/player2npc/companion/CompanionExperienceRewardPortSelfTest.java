package com.goodbird.player2npc.companion;

import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardPort;
import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardProvider;
import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardRequest;
import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardResult;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Focused classification and shared-state fixtures for the neutral reward adapter. */
public final class CompanionExperienceRewardPortSelfTest {
    private CompanionExperienceRewardPortSelfTest() {
    }

    public static void main(String[] args) {
        check(CompanionExperienceRewardProvider.class.isAssignableFrom(AutomatoneEntity.class)
                        && CompanionExperienceRewardPort.class.isAssignableFrom(
                                CompanionExperienceRewardPortImpl.class),
                "entity/provider and lazy adapter wiring use the neutral contract");
        check(CompanionExperienceRewardRequest.Source.values().length == 2
                        && CompanionExperienceRewardRequest.Source.valueOf("MINING") != null
                        && CompanionExperienceRewardRequest.Source.valueOf("FURNACE_EXTRACTION") != null,
                "reward sources remain the bounded mining/furnace set");
        check(CompanionExperienceRewardResult.values().length == 3,
                "reward result is a closed three-outcome enum");
        check(CompanionExperienceRewardResult.valueOf("APPLIED") != null
                        && CompanionExperienceRewardResult.valueOf("REJECTED_NO_MUTATION") != null
                        && CompanionExperienceRewardResult.valueOf("AMBIGUOUS_AFTER_POSSIBLE_MUTATION") != null,
                "reward result names remain frozen");

        check(CompanionExperienceService.rewardAdmissionAllowed(
                        true, true, true, true, true, true, true, true, true, true),
                "all canonical reward admission fences open");
        check(!CompanionExperienceService.rewardAdmissionAllowed(
                        false, true, true, true, true, true, true, true, true, true),
                "invalid amount/source rejects before mutation");
        check(!CompanionExperienceService.rewardAdmissionAllowed(
                        true, false, true, true, true, true, true, true, true, true),
                "wrong body or canonical key rejects");
        check(!CompanionExperienceService.rewardAdmissionAllowed(
                        true, true, false, true, true, true, true, true, true, true),
                "off-thread reward rejects");
        check(!CompanionExperienceService.rewardAdmissionAllowed(
                        true, true, true, false, true, true, true, true, true, true),
                "wrong server rejects");
        check(!CompanionExperienceService.rewardAdmissionAllowed(
                        true, true, true, true, false, true, true, true, true, true),
                "closed intake rejects");
        check(!CompanionExperienceService.rewardAdmissionAllowed(
                        true, true, true, true, true, false, true, true, true, true),
                "wrong owner rejects");
        check(!CompanionExperienceService.rewardAdmissionAllowed(
                        true, true, true, true, true, true, false, true, true, true),
                "deleted or stale generation rejects");
        check(!CompanionExperienceService.rewardAdmissionAllowed(
                        true, true, true, true, true, true, true, false, true, true),
                "closed body lifecycle rejects");
        check(!CompanionExperienceService.rewardAdmissionAllowed(
                        true, true, true, true, true, true, true, true, false, true),
                "XP reward recovery quarantine rejects");
        check(!CompanionExperienceService.rewardAdmissionAllowed(
                        true, true, true, true, true, true, true, true, true, false),
                "unavailable state rejects");

        CompanionExperienceKey key = new CompanionExperienceKey(
                UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"), "reward-port-test");
        AtomicLong tick = new AtomicLong(0L);
        AtomicInteger writes = new AtomicInteger();
        CompanionExperienceService service = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> writes.incrementAndGet(),
                tick::get,
                (victim, level, killer) -> 0,
                (victim, original) -> original);
        service.seedReadyStateForTest(key, 0);
        service.onOwnerJoin(key.ownerUuid());

        CompanionExperienceRewardRequest mining = new CompanionExperienceRewardRequest(
                7L, CompanionExperienceRewardRequest.Source.MINING);
        CompanionExperienceRewardRequest furnace = new CompanionExperienceRewardRequest(
                5L, CompanionExperienceRewardRequest.Source.FURNACE_EXTRACTION);
        AtomicInteger adapterCalls = new AtomicInteger();
        CompanionExperienceRewardPort appliedAdapter = new CompanionExperienceRewardPortImpl(request -> {
            adapterCalls.incrementAndGet();
            return request == mining
                    ? CompanionExperienceRewardResult.APPLIED
                    : CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
        });
        check(appliedAdapter.award(mining) == CompanionExperienceRewardResult.APPLIED
                        && appliedAdapter.award(furnace)
                        == CompanionExperienceRewardResult.REJECTED_NO_MUTATION
                        && adapterCalls.get() == 2,
                "the concrete adapter delegates each request once and preserves service classification");
        CompanionExperienceRewardPort ambiguousAdapter =
                new CompanionExperienceRewardPortImpl(request -> null);
        check(ambiguousAdapter.award(mining)
                        == CompanionExperienceRewardResult.AMBIGUOUS_AFTER_POSSIBLE_MUTATION,
                "a missing adapter completion is conservatively ambiguous after possible mutation");
        check(service.awardExperienceForTest(key, mining)
                        == CompanionExperienceRewardResult.APPLIED,
                "positive mining reward applies once");
        check(service.awardExperienceForTest(key, furnace)
                        == CompanionExperienceRewardResult.APPLIED,
                "positive furnace extraction reward applies once");
        check(service.view(key).totalExperience() == 12,
                "mining and furnace sources share the canonical state");

        int beforeInvalid = service.view(key).totalExperience();
        expectIllegalArgument(() -> new CompanionExperienceRewardRequest(
                        0L, CompanionExperienceRewardRequest.Source.MINING),
                "zero reward is rejected at the immutable request boundary");
        expectIllegalArgument(() -> new CompanionExperienceRewardRequest(
                        -3L, CompanionExperienceRewardRequest.Source.FURNACE_EXTRACTION),
                "negative reward is rejected at the immutable request boundary");
        expectNullPointer(() -> new CompanionExperienceRewardRequest(1L, null),
                "invalid source is rejected at the immutable request boundary");
        check(service.awardExperienceForTest(key, null)
                        == CompanionExperienceRewardResult.REJECTED_NO_MUTATION
                        && service.view(key).totalExperience() == beforeInvalid,
                "invalid/null port input leaves shared state unchanged");

        service.setRewardPostMutationFailureForTest(
                () -> { throw new IllegalStateException("injected post-mutation fault"); });
        check(service.awardExperienceForTest(key, new CompanionExperienceRewardRequest(
                                2L, CompanionExperienceRewardRequest.Source.MINING))
                        == CompanionExperienceRewardResult.AMBIGUOUS_AFTER_POSSIBLE_MUTATION,
                "post-mutation failure is ambiguous and never replayed");
        service.setRewardPostMutationFailureForTest(null);
        check(service.view(key).totalExperience() == beforeInvalid + 2,
                "ambiguous call still owns exactly one in-memory mutation");

        tick.set(20L);
        service.flushForTest();
        check(writes.get() == 1 && !service.stateDirtyForTest(key),
                "reward reuses coalesced absolute persistence");

        service.transactionCoordinator().recoveryGate().armOpaque(key);
        int beforeQuarantine = service.view(key).totalExperience();
        check(service.awardExperienceForTest(key, mining)
                        == CompanionExperienceRewardResult.REJECTED_NO_MUTATION,
                "XP reward quarantine rejects without persistence polling or mutation");
        check(service.view(key).totalExperience() == beforeQuarantine,
                "quarantined reward leaves shared state unchanged");
        check(writes.get() == 1,
                "quarantined reward does not trigger a persistence read/write attempt");

        CompanionExperienceKey deniedKey = new CompanionExperienceKey(
                UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"), "authority-test");
        CompanionExperienceService denied = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> { },
                () -> 0L,
                (victim, level, killer) -> 0,
                (victim, original) -> original);
        denied.seedReadyStateForTest(deniedKey, 0);
        check(denied.awardExperienceForTest(deniedKey, mining)
                        == CompanionExperienceRewardResult.REJECTED_NO_MUTATION,
                "inactive owner is rejected by the live service");
        denied.onOwnerJoin(deniedKey.ownerUuid());
        CompanionExperienceKey wrongKey = new CompanionExperienceKey(
                deniedKey.ownerUuid(), "different-character");
        check(denied.awardExperienceForTest(wrongKey, mining)
                        == CompanionExperienceRewardResult.REJECTED_NO_MUTATION,
                "missing canonical key/state is rejected");
        long generation = denied.generationForTest(deniedKey);
        denied.beginCharacterDelete(deniedKey);
        check(denied.generationForTest(deniedKey) != generation
                        && denied.awardExperienceForTest(deniedKey, mining)
                                == CompanionExperienceRewardResult.REJECTED_NO_MUTATION,
                "deleted/stale generation is rejected before mutation");

        System.out.println("CompanionExperienceRewardPortSelfTest passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void expectIllegalArgument(Runnable action, String message) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError(message);
    }

    private static void expectNullPointer(Runnable action, String message) {
        try {
            action.run();
        } catch (NullPointerException expected) {
            return;
        }
        throw new AssertionError(message);
    }
}
