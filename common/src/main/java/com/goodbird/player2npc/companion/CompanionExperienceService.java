package com.goodbird.player2npc.companion;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;
import java.util.function.LongSupplier;
import com.player2.playerengine.state.CompanionCharacterId;
import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardRequest;
import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardResult;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Server-thread owner of pending kill credit, cached totals, and absolute persistence. */
public final class CompanionExperienceService {
    static final long FLUSH_INTERVAL_TICKS = 20L;
    static final long RECOVERY_RETRY_INITIAL_TICKS = 20L;
    static final long RECOVERY_RETRY_MAX_TICKS = 600L;
    static final int RECOVERY_RETRY_LIMIT_PER_TICK = 16;
    private static final Logger LOGGER = LogManager.getLogger();

    @FunctionalInterface
    interface AbsoluteStateWriter {
        void save(CompanionExperienceKey key, int totalExperience) throws Exception;
    }

    @FunctionalInterface
    interface ExperienceStateWriter {
        void save(CompanionExperienceKey key,
                CompanionEnchantTransaction.ExperienceStateV2 state) throws Exception;
    }

    @FunctionalInterface
    interface RecoveryStateWriter {
        void save(CompanionExperienceKey key,
                CompanionEnchantTransaction.ExperienceStateV2 state) throws Exception;
    }

    @FunctionalInterface
    interface RewardEvaluator {
        int evaluate(Mob victim, ServerLevel level, Entity rewardKiller);
    }

    @FunctionalInterface
    interface RewardModifier {
        int modify(Mob victim, int originalExperience);
    }

    private final MinecraftServer server;
    private final AbsoluteStateWriter stateWriter;
    private final ExperienceStateWriter experienceStateWriter;
    private final RecoveryStateWriter recoveryStateWriter;
    private final LongSupplier tickSource;
    private final RewardEvaluator rewardEvaluator;
    private final RewardModifier rewardModifier;
    private final IdentityHashMap<Mob, PendingKill> pendingKills = new IdentityHashMap<>();
    /** Identity-only one-shot fence; it does not retain detached entities or rely on Entity UUID equality. */
    private final IdentityWeakFence<Mob> settledVictims = new IdentityWeakFence<>();
    private final Map<CompanionExperienceKey, CompanionExperienceState> states = new LinkedHashMap<>();
    /** Explicit online session fence. It is never used to gate offline read-only GUI projection. */
    private final Set<UUID> activeOwners = new HashSet<>();
    /** Per-key deletion generations invalidate detached/in-flight work and are pruned when quiescent. */
    private final Map<CompanionExperienceKey, Long> generations = new HashMap<>();
    private final Set<CompanionExperienceKey> deletionFences = new HashSet<>();
    private final Map<CompanionExperienceKey, Integer> settlingKeys = new HashMap<>();
    private final Map<CompanionExperienceKey, Object> keyLocks = new ConcurrentHashMap<>();
    private final CompanionEnchantingSeedEntropy seedEntropy = new CompanionEnchantingSeedEntropy();
    private final CompanionEnchantTransactionCoordinator transactionCoordinator =
            new CompanionEnchantTransactionCoordinator();
    private final Map<CompanionExperienceKey, RecoveryRetry> recoveryRetries = new LinkedHashMap<>();
    private boolean initialRecoveryScanComplete;
    private int initialRecoveryScanFailures;
    private long nextInitialRecoveryScanTick;
    private boolean intakeOpen = true;
    private Runnable rewardPostMutationFailureForTest;
    private TerminalFlushResult terminalFlushResult = TerminalFlushResult.NOT_ATTEMPTED;

    public enum TerminalFlushResult {
        NOT_ATTEMPTED(false),
        SUCCESS(true),
        RECOVERY_PRESERVED(true),
        FAILED(false);

        private final boolean safeToClear;

        TerminalFlushResult(boolean safeToClear) {
            this.safeToClear = safeToClear;
        }

        boolean safeToClear() {
            return safeToClear;
        }
    }

    private record RecoveryRetry(int failures, long nextTick) {
    }

    public CompanionExperienceService(MinecraftServer server) {
        this(
                server,
                (key, total) -> CompanionExperienceStorage.save(
                        server.getWorldPath(LevelResource.ROOT), key, total),
                server::getTickCount,
                (victim, level, rewardKiller) -> victim.getExperienceReward(level, rewardKiller),
                CompanionExperienceRewardPlatform::modifyExperienceDrop,
                (key, state) -> CompanionExperienceStorage.saveRecovery(
                        server.getWorldPath(LevelResource.ROOT), key, state));
    }

    CompanionExperienceService(
            MinecraftServer server,
            AbsoluteStateWriter stateWriter,
            LongSupplier tickSource,
            RewardEvaluator rewardEvaluator,
            RewardModifier rewardModifier) {
        this(server, stateWriter, tickSource, rewardEvaluator, rewardModifier, null);
    }

    CompanionExperienceService(
            MinecraftServer server,
            AbsoluteStateWriter stateWriter,
            LongSupplier tickSource,
            RewardEvaluator rewardEvaluator,
            RewardModifier rewardModifier,
            RecoveryStateWriter recoveryStateWriter) {
        this(
                server,
                stateWriter,
                server == null ? null : (key, state) -> CompanionExperienceStorage.saveV2(
                        server.getWorldPath(LevelResource.ROOT), key, state),
                tickSource,
                rewardEvaluator,
                rewardModifier,
                recoveryStateWriter);
    }

    CompanionExperienceService(
            MinecraftServer server,
            AbsoluteStateWriter stateWriter,
            ExperienceStateWriter experienceStateWriter,
            LongSupplier tickSource,
            RewardEvaluator rewardEvaluator,
            RewardModifier rewardModifier,
            RecoveryStateWriter recoveryStateWriter) {
        this.server = server;
        this.stateWriter = stateWriter;
        this.experienceStateWriter = experienceStateWriter;
        this.recoveryStateWriter = recoveryStateWriter;
        this.tickSource = tickSource;
        this.rewardEvaluator = rewardEvaluator;
        this.rewardModifier = rewardModifier;
    }

    public record PendingKill(
            Mob victim,
            CompanionExperienceKey key,
            Entity rewardKiller,
            MinecraftServer server,
            UUID victimUuid,
            String dimension,
            long enqueueTick,
            long generation) {
    }

    private record PositiveDelta(CompanionExperienceKey key, long generation, long amount) {
    }

    record SyntheticDetachedKill(
            CompanionExperienceKey key,
            long generation,
            IntSupplier baseReward,
            IntUnaryOperator modifier) {
    }

    private record SettlementCandidate(
            CompanionExperienceKey key,
            long generation,
            BooleanSupplier eligibility,
            IntSupplier baseReward,
            IntUnaryOperator modifier,
            UUID victimUuid) {
    }

    public record ExperienceView(String availability, int totalExperience, int level,
            String progress, String lifetimeExperience) {
        public ExperienceView(String availability, int totalExperience, int level) {
            this(availability, totalExperience, level, "0.0%", Integer.toString(totalExperience));
        }

        public boolean ready() {
            return "ready".equals(availability);
        }
    }

    /** Bounded identity-only weak fence; it never uses Entity.equals/hashCode or a diagnostic UUID. */
    static final class IdentityWeakFence<T> {
        private final ReferenceQueue<T> queue = new ReferenceQueue<>();
        private final Set<IdentityWeakReference<T>> references = new HashSet<>();

        boolean contains(T value) {
            purge();
            return value != null && references.contains(new IdentityWeakReference<>(value, null));
        }

        void add(T value) {
            if (value != null) {
                purge();
                references.add(new IdentityWeakReference<>(value, queue));
            }
        }

        int size() {
            purge();
            return references.size();
        }

        @SuppressWarnings("unchecked")
        void purge() {
            IdentityWeakReference<T> cleared;
            while ((cleared = (IdentityWeakReference<T>) queue.poll()) != null) {
                references.remove(cleared);
            }
        }

        void clear() {
            references.clear();
            while (queue.poll() != null) {
                // Explicit server-stopped cleanup.
            }
        }

        IdentityWeakReference<T> referenceForTest(T value) {
            purge();
            for (IdentityWeakReference<T> reference : references) {
                if (reference.get() == value) {
                    return reference;
                }
            }
            return null;
        }
    }

    static final class IdentityWeakReference<T> extends WeakReference<T> {
        private final int identityHash;

        private IdentityWeakReference(T referent, ReferenceQueue<T> queue) {
            super(referent, queue);
            identityHash = System.identityHashCode(referent);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            return other instanceof IdentityWeakReference<?> reference
                    && get() != null && reference.get() != null && get() == reference.get();
        }

        @Override
        public int hashCode() {
            return identityHash;
        }
    }

    public MinecraftServer server() {
        return server;
    }

    public boolean isIntakeOpen() {
        return intakeOpen;
    }

    public boolean isOwnerActive(UUID ownerUuid) {
        return ownerUuid != null && activeOwners.contains(ownerUuid);
    }

    /** Closes one owner's XP/reward intake before lifecycle recovery and body capture. */
    void closeOwnerIntake(UUID ownerUuid) {
        if (ownerUuid != null) {
            activeOwners.remove(ownerUuid);
        }
    }

    /** Closes global intake without draining; recovery/capture ordering is owned by the registry. */
    void beginServerStop() {
        intakeOpen = false;
        activeOwners.clear();
    }

    /**
     * Pure enqueue gate used by production and deterministic fixtures. The caller has already type-bound
     * a victim to Mob; the explicit companion bit documents the non-Mob companion exclusion at the seam.
     */
    static boolean enqueueGate(
            boolean open,
            boolean ownerActive,
            boolean deleting,
            boolean sameServer,
            boolean victimIsMob,
            boolean victimIsCompanion,
            boolean victimAlreadySettled,
            boolean victimAlreadyPending) {
        return open && ownerActive && !deleting && sameServer && victimIsMob
                && !victimIsCompanion && !victimAlreadySettled && !victimAlreadyPending;
    }

    static boolean settlementAllowed(
            boolean sameServer,
            boolean dead,
            boolean experienceConsumed,
            boolean shouldDropExperience,
            boolean doMobLoot,
            boolean stateReady) {
        return sameServer && dead && !experienceConsumed && shouldDropExperience && doMobLoot && stateReady;
    }

    static boolean rewardAdmissionAllowed(
            boolean validRequest,
            boolean exactCanonicalBody,
            boolean serverThread,
            boolean sameServer,
            boolean intakeOpen,
            boolean ownerActive,
            boolean generationCurrent,
            boolean lifecycleOpen,
            boolean recoveryReady,
            boolean stateReady) {
        return validRequest && exactCanonicalBody && serverThread && sameServer && intakeOpen
                && ownerActive && generationCurrent && lifecycleOpen && recoveryReady && stateReady;
    }

    /** Production seam: callbacks are evaluated exactly once, with no retry owner on failure. */
    static int evaluateRewardOnce(IntSupplier baseReward, IntUnaryOperator modifier) {
        int original = baseReward.getAsInt();
        return modifier.applyAsInt(original);
    }

    static int nonNegativeReward(int adjusted) {
        return Math.max(0, adjusted);
    }

    public boolean enqueue(
            AutomatoneEntity killer,
            Mob victim,
            DamageSource source,
            CompanionExperienceKey key) {
        purgeSettledVictimFence();
        boolean victimAlreadySettled = victim != null
                && settledVictims.contains(victim);
        boolean sameServer = killer != null && victim != null
                && !killer.level().isClientSide
                && killer.level().getServer() == server
                && victim.level().getServer() == server;
        if (key != null && transactionCoordinator.blocked(
                key, CompanionEnchantRecoveryGate.Domain.XP_REWARD)) {
            return false;
        }
        boolean accepted = enqueueGate(
                intakeOpen,
                key != null && activeOwners.contains(key.ownerUuid()),
                key != null && deletionFences.contains(key),
                sameServer,
                victim != null,
                false,
                victimAlreadySettled,
                victim != null && pendingKills.containsKey(victim));
        if (!accepted || killer == null || victim == null || key == null || source == null) {
            return false;
        }
        String dimension = victim.level().dimension().location().toString();
        PendingKill pending = new PendingKill(
                victim,
                key,
                source.getEntity(),
                server,
                victim.getUUID(),
                dimension,
                currentTick(),
                generationFor(key));
        pendingKills.put(victim, pending);
        return true;
    }

    public ExperienceView view(CompanionExperienceKey key) {
        purgeSettledVictimFence();
        if (key == null || deletionFences.contains(key)
                || transactionCoordinator.blocked(key, CompanionEnchantRecoveryGate.Domain.PREVIEW)) {
            return new ExperienceView("unavailable", 0, 0);
        }
        CompanionExperienceState state = stateFor(key);
        if (state.availability() != CompanionExperienceState.Availability.READY) {
            return new ExperienceView("unavailable", 0, 0);
        }
        return new ExperienceView(
                "ready",
                state.totalExperience(),
                state.experienceLevel(),
                state.experienceState() == null ? "0.0%"
                        : state.experienceState().projection().progress(),
                state.experienceState() == null ? Integer.toString(state.totalExperience())
                        : state.experienceState().projection().lifetimeExperience());
    }

    public int pendingCount() {
        return pendingKills.size();
    }

    public int cachedStateCount() {
        return states.size();
    }

    /* Package-private evidence hooks keep fixtures attached to the production service state. */
    int settledVictimFenceSize() {
        purgeSettledVictimFence();
        return settledVictims.size();
    }

    int activeOwnerCount() {
        return activeOwners.size();
    }

    int generationCount() {
        pruneGenerations();
        return generations.size();
    }

    int deletionFenceCount() {
        return deletionFences.size();
    }

    int settlingRefCountForTest(CompanionExperienceKey key) {
        return key == null ? 0 : settlingKeys.getOrDefault(key, 0);
    }

    long generationForTest(CompanionExperienceKey key) {
        return generationFor(key);
    }

    void seedReadyStateForTest(CompanionExperienceKey key, int totalExperience) {
        if (key != null) {
            CompanionExperienceState state = CompanionExperienceState.ready(key, totalExperience);
            states.put(key, state);
            transactionCoordinator.recoveryGate().establishTrustedReady(key, state.stateGeneration());
        }
    }

    CompanionEnchantTransaction.ExperienceStateV2 experienceStateForTest(CompanionExperienceKey key) {
        CompanionExperienceState state = key == null ? null : states.get(key);
        return state == null ? null : state.experienceState();
    }

    void addExperienceForTest(CompanionExperienceKey key, long delta) {
        if (key != null) {
            stateFor(key).addExperience(delta, currentTick());
        }
    }

    /**
     * Applies one neutral PlayerEngine reward for the exact live canonical body.  All checks before
     * the per-key lock are repeated by the locked path; the reward path never loads persistence.
     */
    CompanionExperienceRewardResult awardExperience(
            AutomatoneEntity entity, CompanionExperienceRewardRequest request) {
        if (!validRewardRequest(request) || entity == null) {
            return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
        }
        try {
            if (entity.level() == null || entity.level().isClientSide) {
                return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
            }
            MinecraftServer bodyServer = entity.level().getServer();
            if (bodyServer == null || bodyServer != server || bodyServer.isStopped()
                    || !bodyServer.isSameThread()) {
                return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
            }
            CompanionExperienceKey key = CompanionManager.canonicalExperienceKeyFor(entity);
            if (key == null) {
                return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
            }
            long generation = generationFor(key);
            boolean recoveryReady = !transactionCoordinator.blocked(
                    key, CompanionEnchantRecoveryGate.Domain.XP_REWARD);
            if (!recoveryReady) {
                requestEnchantingRecovery(key);
            }
            CompanionExperienceState state = states.get(key);
            boolean lifecycleOpen = !entity.isRemoved() && entity.isAlive()
                    && !entity.isDeadOrDying() && !entity.isLifecycleQuiescent();
            if (!rewardAdmissionAllowed(
                    true,
                    key.equals(CompanionManager.canonicalExperienceKeyFor(entity)),
                    bodyServer.isSameThread(),
                    bodyServer == server,
                    intakeOpen,
                    isOwnerActive(key.ownerUuid()),
                    generationStillCurrent(key, generation),
                    lifecycleOpen,
                    recoveryReady,
                    state != null && state.availability() == CompanionExperienceState.Availability.READY)) {
                return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
            }
            synchronized (keyLock(key)) {
                if (!rewardAdmissionAllowedLocked(entity, key, generation)) {
                    return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
                }
                return applyRewardLocked(entity, key, generation, request);
            }
        } catch (RuntimeException ignored) {
            // Admission is pre-mutation; no arbitrary diagnostics cross the neutral port.
            return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
        }
    }

    /** Package-private production seam used by focused tests without constructing a Minecraft body. */
    CompanionExperienceRewardResult awardExperienceForTest(
            CompanionExperienceKey key, CompanionExperienceRewardRequest request) {
        if (!validRewardRequest(request) || key == null || !intakeOpen || !isOwnerActive(key.ownerUuid())) {
            return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
        }
        long generation = generationFor(key);
        synchronized (keyLock(key)) {
            if (!generationStillCurrent(key, generation)
                    || transactionCoordinator.blocked(key, CompanionEnchantRecoveryGate.Domain.XP_REWARD)) {
                return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
            }
            return applyRewardLocked(null, key, generation, request);
        }
    }

    /** Injects a bounded post-mutation fault for the adapter classification self-test. */
    void setRewardPostMutationFailureForTest(Runnable failure) {
        rewardPostMutationFailureForTest = failure;
    }

    private boolean rewardAdmissionAllowedLocked(
            AutomatoneEntity entity, CompanionExperienceKey key, long generation) {
        if (entity == null || key == null || !generationStillCurrent(key, generation)
                || transactionCoordinator.blocked(key, CompanionEnchantRecoveryGate.Domain.XP_REWARD)) {
            return false;
        }
        if (entity.level() == null || entity.level().isClientSide || entity.level().getServer() != server
                || server == null || server.isStopped() || !server.isSameThread()) {
            return false;
        }
        if (!key.equals(CompanionManager.canonicalExperienceKeyFor(entity))
                || !isOwnerActive(key.ownerUuid()) || !intakeOpen || entity.isRemoved()
                || !entity.isAlive() || entity.isDeadOrDying() || entity.isLifecycleQuiescent()) {
            return false;
        }
        CompanionExperienceState state = states.get(key);
        return state != null && state.availability() == CompanionExperienceState.Availability.READY;
    }

    private CompanionExperienceRewardResult applyRewardLocked(
            AutomatoneEntity entity,
            CompanionExperienceKey key,
            long generation,
            CompanionExperienceRewardRequest request) {
        if (!validRewardRequest(request) || key == null || !generationStillCurrent(key, generation)
                || transactionCoordinator.blocked(key, CompanionEnchantRecoveryGate.Domain.XP_REWARD)) {
            return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
        }
        CompanionExperienceState state = states.get(key);
        if (state == null || state.availability() != CompanionExperienceState.Availability.READY) {
            return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
        }
        CompanionEnchantTransaction.ExperienceStateV2 cachedImage = state.experienceState();
        if (cachedImage != null && !transactionCoordinator.recoveryGate()
                .trustedReady(key, cachedImage.stateGeneration())) {
            requestEnchantingRecovery(key);
            return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
        }
        try {
            if (state.experienceState() == null) {
                state.materialize(seedEntropy);
                CompanionEnchantTransaction.ExperienceStateV2 image = state.experienceState();
                if (image == null || !transactionCoordinator.recoveryGate()
                        .establishTrustedReady(key, image.stateGeneration())) {
                    return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
                }
            }
        } catch (RuntimeException unavailable) {
            return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
        }

        boolean mutationMayHaveOccurred = false;
        try {
            if (!generationStillCurrent(key, generation)
                    || transactionCoordinator.blocked(key, CompanionEnchantRecoveryGate.Domain.XP_REWARD)) {
                return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
            }
            mutationMayHaveOccurred = true;
            boolean changed = applyPositiveDelta(state,
                    new PositiveDelta(key, generation, request.amount()));
            if (!changed) {
                return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
            }
            Runnable injectedFailure = rewardPostMutationFailureForTest;
            if (injectedFailure != null) {
                injectedFailure.run();
            }
            if (!generationStillCurrent(key, generation) || !intakeOpen || !isOwnerActive(key.ownerUuid())
                    || (entity != null && (!key.equals(CompanionManager.canonicalExperienceKeyFor(entity))
                            || entity.isRemoved() || !entity.isAlive() || entity.isDeadOrDying()
                            || entity.isLifecycleQuiescent()))) {
                return CompanionExperienceRewardResult.AMBIGUOUS_AFTER_POSSIBLE_MUTATION;
            }
            return CompanionExperienceRewardResult.APPLIED;
        } catch (RuntimeException ignored) {
            return mutationMayHaveOccurred
                    ? CompanionExperienceRewardResult.AMBIGUOUS_AFTER_POSSIBLE_MUTATION
                    : CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
        }
    }

    private static boolean validRewardRequest(CompanionExperienceRewardRequest request) {
        return request != null && request.amount() > 0L && request.source() != null;
    }

    long nextEligibleFlushTickForTest(CompanionExperienceKey key) {
        return key == null ? 0L : stateFor(key).nextEligibleFlushTick();
    }

    boolean stateDirtyForTest(CompanionExperienceKey key) {
        return key != null && stateFor(key).isDirty();
    }

    void flushForTest() {
        flushDue(false);
    }

    boolean generationStillCurrent(CompanionExperienceKey key, long generation) {
        return key != null && !deletionFences.contains(key) && generationFor(key) == generation;
    }

    private CompanionExperienceState stateFor(CompanionExperienceKey key) {
        CompanionExperienceState cached = states.get(key);
        if (cached != null) {
            return cached;
        }
        if (server == null) {
            CompanionExperienceState unavailable = CompanionExperienceState.unavailable(key);
            states.put(key, unavailable);
            return unavailable;
        }
        CompanionExperienceStorage.LoadResult result = CompanionExperienceStorage.load(
                server.getWorldPath(LevelResource.ROOT), key, seedEntropy);
        CompanionExperienceState loaded = result.status() == CompanionExperienceStorage.LoadStatus.UNAVAILABLE
                ? CompanionExperienceState.unavailable(key)
                : result.state() == null
                        ? CompanionExperienceState.virtualReadyZero(key)
                        : CompanionExperienceState.ready(key, result.state());
        states.put(key, loaded);
        return loaded;
    }

    /** Detaches the complete live queue before invoking reward code. */
    public void drain() {
        purgeSettledVictimFence();
        if (pendingKills.isEmpty()) {
            return;
        }
        List<PendingKill> detached = new ArrayList<>(pendingKills.values());
        pendingKills.clear();
        detached.forEach(pending -> markSettled(pending.victim()));
        settle(detached);
    }

    private void settle(List<PendingKill> detached) {
        if (detached == null || detached.isEmpty()) {
            return;
        }
        settleCandidates(detached.stream().map(this::candidateFor).toList());
    }

    /** Single settlement core shared by live pending kills and synthetic production fixtures. */
    private void settleCandidates(List<SettlementCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return;
        }
        candidates.forEach(candidate -> {
            if (candidate != null && candidate.key() != null) {
                markSettling(candidate.key());
            }
        });
        List<PositiveDelta> positiveDeltas = new ArrayList<>();
        try {
            for (SettlementCandidate candidate : candidates) {
                PositiveDelta positive = settleCandidate(candidate);
                if (positive != null && positive.amount() > 0L) {
                    positiveDeltas.add(positive);
                }
            }
            applyPositiveDeltas(positiveDeltas);
        } finally {
            candidates.forEach(candidate -> {
                if (candidate != null && candidate.key() != null) {
                    unmarkSettling(candidate.key());
                }
            });
            pruneGenerations();
        }
    }

    private void applyPositiveDeltas(Collection<PositiveDelta> positiveDeltas) {
        long tick = currentTick();
        for (PositiveDelta delta : positiveDeltas) {
            if (delta == null || !generationStillCurrent(delta.key(), delta.generation())) {
                continue;
            }
            if (transactionCoordinator.blocked(delta.key(), CompanionEnchantRecoveryGate.Domain.XP_REWARD)) {
                continue;
            }
            CompanionExperienceState state = stateFor(delta.key());
            if (state.availability() == CompanionExperienceState.Availability.READY) {
                try {
                    applyPositiveDelta(state, delta, tick);
                } catch (RuntimeException unavailable) {
                    // Existing kill settlement remains terminal on a local state/materialization fault.
                }
            }
        }
    }

    private boolean applyPositiveDelta(CompanionExperienceState state, PositiveDelta delta) {
        return applyPositiveDelta(state, delta, currentTick());
    }

    private boolean applyPositiveDelta(
            CompanionExperienceState state, PositiveDelta delta, long tick) {
        if (state == null || delta == null || state.availability() != CompanionExperienceState.Availability.READY) {
            return false;
        }
        if (state.experienceState() == null) {
            state.materialize(seedEntropy);
        }
        return state.addExperience(delta.amount(), tick);
    }

    /** Synthetic inputs adapt into the same production settlement core; they do not reimplement it. */
    void settleDetachedForTest(List<SyntheticDetachedKill> detached) {
        if (detached == null || detached.isEmpty()) {
            return;
        }
        settleCandidates(detached.stream().map(this::candidateFor).toList());
    }

    /** Same owner-close ordering as the lifecycle path, with an injectable detached production seam. */
    void closeOwnerAndSettleSyntheticForTest(
            UUID ownerUuid, List<SyntheticDetachedKill> detached) {
        if (ownerUuid != null) {
            closeOwnerAndFlush(ownerUuid, () -> settleDetachedForTest(detached));
        }
    }

    private static long saturatingLongAdd(long left, long right) {
        return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }

    private SettlementCandidate candidateFor(PendingKill pending) {
        if (pending == null) {
            return null;
        }
        return new SettlementCandidate(
                pending.key(),
                pending.generation(),
                () -> pendingEligible(pending),
                () -> rewardEvaluator.evaluate(
                        pending.victim(),
                        (ServerLevel) pending.victim().level(),
                        pending.rewardKiller()),
                original -> rewardModifier.modify(pending.victim(), original),
                pending.victimUuid());
    }

    private SettlementCandidate candidateFor(SyntheticDetachedKill kill) {
        if (kill == null) {
            return null;
        }
        return new SettlementCandidate(
                kill.key(), kill.generation(), () -> true,
                kill.baseReward(), kill.modifier(), null);
    }

    private boolean pendingEligible(PendingKill pending) {
        if (pending == null || pending.server() != server || pending.victim() == null
                || !(pending.victim().level() instanceof ServerLevel)) {
            return false;
        }
        Mob victim = pending.victim();
        CompanionExperienceState state = stateFor(pending.key());
        boolean dead = victim.isDeadOrDying() && !victim.isAlive();
        boolean doMobLoot = victim.level().getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT);
        if (!settlementAllowed(
                victim.level().getServer() == server,
                dead,
                victim.wasExperienceConsumed(),
                victim.shouldDropExperience(),
                doMobLoot,
                state.availability() == CompanionExperienceState.Availability.READY)) {
            return false;
        }
        return true;
    }

    private PositiveDelta settleCandidate(SettlementCandidate candidate) {
        if (candidate == null || candidate.key() == null
                || candidate.eligibility() == null || candidate.baseReward() == null
                || candidate.modifier() == null
                || !generationStillCurrent(candidate.key(), candidate.generation())) {
            return null;
        }
        try {
            if (!candidate.eligibility().getAsBoolean()) {
                return null;
            }
            int adjusted = evaluateRewardOnce(candidate.baseReward(), candidate.modifier());
            // The callback may synchronously delete the character. Recheck immediately before mutation.
            if (!generationStillCurrent(candidate.key(), candidate.generation())) {
                return null;
            }
            return new PositiveDelta(
                    candidate.key(), candidate.generation(), nonNegativeReward(adjusted));
        } catch (RuntimeException callbackFailure) {
            // The victim is already weak-fenced/detached. Callback failures are terminal, never retried.
            LOGGER.warn("Companion experience reward abandoned owner={} characterId={} victim={}",
                    candidate.key().ownerUuid(), candidate.key().characterId(), candidate.victimUuid());
            return null;
        }
    }

    public void tick() {
        drain();
        flushDue(false);
    }

    /** One startup discovery scan per service, retried with bounded backoff only after scan I/O fails. */
    boolean initialRecoveryScanDue() {
        return !initialRecoveryScanComplete && currentTick() >= nextInitialRecoveryScanTick;
    }

    void noteInitialRecoveryScan(boolean complete) {
        if (complete) {
            initialRecoveryScanComplete = true;
            return;
        }
        long delay = recoveryBackoff(initialRecoveryScanFailures++);
        nextInitialRecoveryScanTick = saturatingLongAdd(currentTick(), delay);
    }

    /** Deduplicated O(1) request used by the controller gate; it performs no persistence work. */
    void requestEnchantingRecovery(CompanionExperienceKey key) {
        if (key == null || transactionCoordinator.recoveryGate().trustedReady(key)) {
            return;
        }
        recoveryRetries.putIfAbsent(key, new RecoveryRetry(0, currentTick()));
    }

    List<CompanionExperienceKey> dueEnchantingRecoveries() {
        long tick = currentTick();
        return recoveryRetries.entrySet().stream()
                .filter(entry -> entry.getValue().nextTick() <= tick)
                .limit(RECOVERY_RETRY_LIMIT_PER_TICK)
                .map(Map.Entry::getKey)
                .toList();
    }

    void noteEnchantingRecovery(CompanionExperienceKey key, boolean complete) {
        if (key == null) {
            return;
        }
        if (complete) {
            recoveryRetries.remove(key);
            return;
        }
        RecoveryRetry prior = recoveryRetries.getOrDefault(key, new RecoveryRetry(0, currentTick()));
        long next = saturatingLongAdd(currentTick(), recoveryBackoff(prior.failures()));
        recoveryRetries.put(key, new RecoveryRetry(Math.min(prior.failures() + 1, 30), next));
    }

    private static long recoveryBackoff(int failures) {
        int shift = Math.max(0, Math.min(failures, 5));
        return Math.min(RECOVERY_RETRY_INITIAL_TICKS << shift, RECOVERY_RETRY_MAX_TICKS);
    }

    int pendingEnchantingRecoveryCountForTest() {
        return recoveryRetries.size();
    }

    long nextEnchantingRecoveryTickForTest(CompanionExperienceKey key) {
        RecoveryRetry retry = recoveryRetries.get(key);
        return retry == null ? -1L : retry.nextTick();
    }

    public void onOwnerJoin(UUID ownerUuid) {
        if (ownerUuid != null && intakeOpen) {
            activeOwners.add(ownerUuid);
        }
    }

    public void onOwnerQuit(ServerPlayer player) {
        if (player == null || player.getServer() != server) {
            return;
        }
        onOwnerQuit(player.getUUID());
    }

    void onOwnerQuit(UUID ownerUuid) {
        if (ownerUuid == null) {
            return;
        }
        purgeSettledVictimFence();
        closeOwnerAndFlush(ownerUuid, () -> {
            List<PendingKill> detached = detachForOwner(ownerUuid);
            settle(detached);
        });
    }

    private void closeOwnerAndFlush(UUID ownerUuid, Runnable detachedDrain) {
        // The intake fence moves first; detached work from this session may still settle exactly once.
        activeOwners.remove(ownerUuid);
        try {
            if (detachedDrain != null) {
                detachedDrain.run();
            }
        } finally {
            flushDue(true, ownerUuid);
            states.entrySet().removeIf(entry -> entry.getKey().ownerUuid().equals(ownerUuid)
                    && (entry.getValue().availability() == CompanionExperienceState.Availability.UNAVAILABLE
                    || !entry.getValue().isDirty()));
            pruneGenerations();
        }
    }

    private List<PendingKill> detachForOwner(UUID ownerUuid) {
        if (ownerUuid == null || pendingKills.isEmpty()) {
            return List.of();
        }
        List<PendingKill> detached = new ArrayList<>();
        var iterator = pendingKills.entrySet().iterator();
        while (iterator.hasNext()) {
            PendingKill pending = iterator.next().getValue();
            if (pending.key().ownerUuid().equals(ownerUuid)) {
                detached.add(pending);
                markSettled(pending.victim());
                iterator.remove();
            }
        }
        return detached;
    }

    public void beginCharacterDelete(CompanionExperienceKey key) {
        if (key == null) {
            return;
        }
        purgeSettledVictimFence();
        beginCharacterDeleteInternal(key);
        pruneGenerations();
    }

    /** Installs one owner-wide fence union before any filesystem/default-state delete callback. */
    Set<CompanionExperienceKey> beginOwnerDelete(
            UUID ownerUuid, Collection<String> durableCharacterIds) {
        if (ownerUuid == null) {
            return Set.of();
        }
        LinkedHashSet<CompanionExperienceKey> union = new LinkedHashSet<>();
        if (durableCharacterIds != null) {
            for (String rawId : durableCharacterIds) {
                CompanionCharacterId.tryParse(rawId)
                        .flatMap(id -> CompanionExperienceKey.tryCreate(ownerUuid, id.value()))
                        .ifPresent(union::add);
            }
        }
        states.keySet().stream()
                .filter(key -> ownerUuid.equals(key.ownerUuid()))
                .forEach(union::add);
        pendingKills.values().stream()
                .map(PendingKill::key)
                .filter(key -> key != null && ownerUuid.equals(key.ownerUuid()))
                .forEach(union::add);
        settlingKeys.keySet().stream()
                .filter(key -> ownerUuid.equals(key.ownerUuid()))
                .forEach(union::add);
        generations.keySet().stream()
                .filter(key -> ownerUuid.equals(key.ownerUuid()))
                .forEach(union::add);
        deletionFences.stream()
                .filter(key -> ownerUuid.equals(key.ownerUuid()))
                .forEach(union::add);

        List<CompanionExperienceKey> ordered = union.stream()
                .sorted(Comparator.comparing(CompanionExperienceKey::characterId))
                .toList();
        ordered.forEach(this::beginCharacterDeleteInternal);
        pruneGenerations();
        return Collections.unmodifiableSet(new LinkedHashSet<>(ordered));
    }

    private void beginCharacterDeleteInternal(CompanionExperienceKey key) {
        // Increment before any filesystem probe; detached/in-flight work observes the new generation.
        if (!deletionFences.contains(key)) {
            generations.put(key, generationFor(key) + 1L);
            deletionFences.add(key);
        }
        states.remove(key);
        transactionCoordinator.recoveryGate().invalidateReady(key);
        recoveryRetries.remove(key);
        pendingKills.entrySet().removeIf(entry -> {
            if (!entry.getValue().key().equals(key)) {
                return false;
            }
            markSettled(entry.getValue().victim());
            return true;
        });
    }

    public void finishCharacterDelete(CompanionExperienceKey key) {
        if (key != null) {
            // A successful (including already-absent) delete is a tombstone for this server lifetime.
            // Only an explicit abort permits a later durable reload; STOPPED clears the fence.
            states.remove(key);
            transactionCoordinator.recoveryGate().invalidateReady(key);
            recoveryRetries.remove(key);
            pruneGenerations();
        }
    }

    public void abortCharacterDelete(CompanionExperienceKey key) {
        if (key != null) {
            deletionFences.remove(key);
            states.remove(key);
            transactionCoordinator.recoveryGate().invalidateReady(key);
            requestEnchantingRecovery(key);
            pruneGenerations();
        }
    }

    private void markSettled(Mob victim) {
        if (victim != null) {
            purgeSettledVictimFence();
            settledVictims.add(victim);
        }
    }

    private void purgeSettledVictimFence() {
        settledVictims.purge();
    }

    long generationFor(CompanionExperienceKey key) {
        return key == null ? 0L : generations.getOrDefault(key, 0L);
    }

    private void pruneGenerations() {
        generations.entrySet().removeIf(entry -> !deletionFences.contains(entry.getKey())
                && !settlingKeys.containsKey(entry.getKey())
                && !states.containsKey(entry.getKey())
                && pendingKills.values().stream().noneMatch(
                        pending -> entry.getKey().equals(pending.key())));
    }

    public TerminalFlushResult stop() {
        terminalFlushResult = closeGlobalAndFlush(() -> {
            purgeSettledVictimFence();
            List<PendingKill> detached = new ArrayList<>(pendingKills.values());
            pendingKills.clear();
            detached.forEach(pending -> markSettled(pending.victim()));
            settle(detached);
        });
        return terminalFlushResult;
    }

    private TerminalFlushResult closeGlobalAndFlush(Runnable stableDrain) {
        // Close intake/session ownership before detaching and draining callbacks.
        intakeOpen = false;
        activeOwners.clear();
        try {
            if (stableDrain != null) {
                stableDrain.run();
            }
        } finally {
            terminalFlushResult = flushDue(true, null, true);
        }
        return terminalFlushResult;
    }

    /** Same server-stop ordering as the lifecycle path with a stable injected detached queue. */
    TerminalFlushResult stopDetachedForTest(List<SyntheticDetachedKill> detached) {
        terminalFlushResult = closeGlobalAndFlush(() -> settleDetachedForTest(detached));
        return terminalFlushResult;
    }

    public boolean clear() {
        if (hasDirtyState() && !terminalFlushResult.safeToClear()) {
            LOGGER.error("Companion experience terminal flush has no durable recovery authority");
            return false;
        }
        intakeOpen = false;
        pendingKills.clear();
        settledVictims.clear();
        states.clear();
        activeOwners.clear();
        generations.clear();
        deletionFences.clear();
        settlingKeys.clear();
        recoveryRetries.clear();
        transactionCoordinator.recoveryGate().clear();
        return true;
    }

    TerminalFlushResult terminalFlushResultForTest() {
        return terminalFlushResult;
    }

    private boolean hasDirtyState() {
        return states.values().stream().anyMatch(state ->
                state.availability() == CompanionExperienceState.Availability.READY && state.isDirty());
    }

    private void markSettling(CompanionExperienceKey key) {
        if (key != null) {
            settlingKeys.merge(key, 1, Integer::sum);
        }
    }

    private void unmarkSettling(CompanionExperienceKey key) {
        if (key == null) {
            return;
        }
        settlingKeys.computeIfPresent(key, (ignored, count) -> count > 1 ? count - 1 : null);
    }

    private long currentTick() {
        if (tickSource != null) {
            return tickSource.getAsLong();
        }
        return server == null ? 0L : server.getTickCount();
    }

    private void flushDue(boolean force) {
        flushDue(force, null);
    }

    private void flushDue(boolean force, UUID ownerFilter) {
        flushDue(force, ownerFilter, false);
    }

    /**
     * Flushes dirty absolute images. A terminal caller gets a durable-authority result: a failed
     * canonical write is acceptable only when the exact same V2 image reaches recovery storage.
     */
    private TerminalFlushResult flushDue(boolean force, UUID ownerFilter, boolean terminal) {
        long tick = currentTick();
        Set<CompanionExperienceKey> recovered = terminal ? new HashSet<>() : Collections.emptySet();
        boolean recoveryPreserved = false;
        for (Map.Entry<CompanionExperienceKey, CompanionExperienceState> entry : states.entrySet()) {
            CompanionExperienceKey key = entry.getKey();
            CompanionExperienceState state = entry.getValue();
            if (ownerFilter != null && !ownerFilter.equals(key.ownerUuid())) {
                continue;
            }
            if (transactionCoordinator.blocked(key, CompanionEnchantRecoveryGate.Domain.ORDINARY_SAVE)) {
                // A prepared transaction owns both XP and inventory authority until its coordinator
                // recovery reaches the terminal after-image; an ordinary dirty flush must not overwrite
                // that receipt or race its XP-first promotion.
                continue;
            }
            if (state.availability() != CompanionExperienceState.Availability.READY
                    || !state.isDirty()
                    || (!force && state.nextEligibleFlushTick() > tick)) {
                continue;
            }
            CompanionEnchantTransaction.ExperienceStateV2 image = state.experienceState();
            try {
                if (image != null && experienceStateWriter != null) {
                    experienceStateWriter.save(key, image);
                } else if (stateWriter != null) {
                    stateWriter.save(key, state.totalExperience());
                } else {
                    throw new IllegalStateException("no experience state writer");
                }
                state.markFlushed();
            } catch (Exception saveFailure) {
                // Keep the same absolute dirty value and one retry deadline; later mutations do not postpone it.
                state.markFlushFailed(tick);
                if (terminal && image != null && recoveryStateWriter != null) {
                    try {
                        recoveryStateWriter.save(key, image);
                        recovered.add(key);
                        recoveryPreserved = true;
                    } catch (Exception recoveryFailure) {
                        // Neither canonical nor recovery authority exists; retain the dirty image.
                    }
                }
                LOGGER.warn("Companion experience save deferred owner={} characterId={}",
                        key.ownerUuid(), key.characterId());
            }
        }
        if (!terminal) {
            return TerminalFlushResult.NOT_ATTEMPTED;
        }
        boolean unresolvedDirty = states.entrySet().stream().anyMatch(entry -> {
            CompanionExperienceState state = entry.getValue();
            return state.availability() == CompanionExperienceState.Availability.READY
                    && state.isDirty() && !recovered.contains(entry.getKey());
        });
        if (unresolvedDirty) {
            return TerminalFlushResult.FAILED;
        }
        return recoveryPreserved ? TerminalFlushResult.RECOVERY_PRESERVED : TerminalFlushResult.SUCCESS;
    }

    CompanionEnchantingSeedEntropy seedEntropy() {
        return seedEntropy;
    }

    CompanionEnchantTransactionCoordinator transactionCoordinator() {
        return transactionCoordinator;
    }

    Object keyLock(CompanionExperienceKey key) {
        return keyLocks.computeIfAbsent(key, ignored -> new Object());
    }

    /** Recovery-only state establishment; real I/O is confined to the lifecycle/retry boundary. */
    CompanionExperienceState stateForRecovery(CompanionExperienceKey key, boolean materialize) {
        java.util.Objects.requireNonNull(key, "key");
        CompanionExperienceState cached = states.get(key);
        if (cached != null && cached.availability() == CompanionExperienceState.Availability.UNAVAILABLE) {
            states.remove(key);
        }
        CompanionExperienceState state = stateFor(key);
        if (materialize && state.availability() == CompanionExperienceState.Availability.READY) {
            try {
                if (state.experienceState() == null) {
                    state.materialize(seedEntropy);
                }
                if (state.experienceState() != null && state.isDirty()
                        && experienceStateWriter != null) {
                    experienceStateWriter.save(key, state.experienceState());
                    state.markFlushed();
                }
            } catch (Exception unavailable) {
                return CompanionExperienceState.unavailable(key);
            }
        }
        return state;
    }

    /** Pure cached view for preview/choose; it never loads or writes experience persistence. */
    CompanionExperienceState cachedStateForEnchanting(CompanionExperienceKey key) {
        if (key == null || transactionCoordinator.blocked(key, CompanionEnchantRecoveryGate.Domain.PREVIEW)) {
            return key == null ? null : CompanionExperienceState.unavailable(key);
        }
        CompanionExperienceState state = states.get(key);
        CompanionEnchantTransaction.ExperienceStateV2 image = state == null ? null : state.experienceState();
        if (state == null || state.availability() != CompanionExperienceState.Availability.READY
                || image == null
                || !transactionCoordinator.recoveryGate().trustedReady(key, image.stateGeneration())) {
            return CompanionExperienceState.unavailable(key);
        }
        return state;
    }

    void installCommittedExperience(CompanionExperienceKey key,
            CompanionEnchantTransaction.ExperienceStateV2 image) {
        if (key == null || image == null) {
            return;
        }
        CompanionExperienceState state = states.get(key);
        if (state == null || state.availability() != CompanionExperienceState.Availability.READY) {
            // Recovery may run before a replacement body is admitted; install the durable after-image
            // into the server-thread cache so the next canonical body cannot resurrect a stale/broken
            // pre-WAL state from memory.
            states.put(key, CompanionExperienceState.ready(key, image));
        } else {
            state.replaceImage(image);
        }
    }
}
