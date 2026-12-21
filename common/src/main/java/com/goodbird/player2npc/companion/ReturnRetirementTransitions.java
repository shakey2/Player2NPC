package com.goodbird.player2npc.companion;

import java.util.Objects;
import java.util.UUID;

/**
 * The disconnect-return retirement and recovery transitions (Workstream 1d): the staged retirement of a superseded body
 * (RETIRE_OLD_BODY -> INITIALIZE_REPLACEMENT_CONTROLLER -> AUTHORIZE_REPLACEMENT_BINDING -> READY_FOR_CHECKPOINT_B), the
 * bounded retry driver with its exhaustion into TYPED_RECOVERY, typed recovery (canonical selection, quarantine,
 * controller reuse or clear-and-rebuild, un-quiesce, binding) and quarantine. {@link CompanionManager} owns the records
 * and supplies the live body lookup, controller construction, quiescence and disposal through {@link Env}; the offline
 * self-test drives this exact ordering with fixture bodies and real PlayerEngine histories.
 */
final class ReturnRetirementTransitions {
    static final int MAX_RETRY_ATTEMPTS = 3;
    static final int RETRY_TICKS = 20;

    private ReturnRetirementTransitions() {
    }

    enum Stage {
        RETIRE_OLD_BODY,
        INITIALIZE_REPLACEMENT_CONTROLLER,
        AUTHORIZE_REPLACEMENT_BINDING,
        READY_FOR_CHECKPOINT_B,
        TYPED_RECOVERY
    }

    /** One pending retirement: B body, K character, X restore context. In memory only. */
    static class Record<B, K, X> {
        final K character;
        final B oldBody;
        final UUID replacementUuid;
        final X restoreContext;
        UUID canonicalUuid;
        boolean recoveryConflictReported;
        /** 1d: A's cached close result, held until B's controller exists; reported once, then cleared. */
        final ConversationHandover.HeldHistoryResult heldHistoryResult = new ConversationHandover.HeldHistoryResult();
        Stage stage = Stage.RETIRE_OLD_BODY;
        int ticksLeft = RETRY_TICKS;
        int attemptsLeft = MAX_RETRY_ATTEMPTS;

        Record(K character, B oldBody, UUID replacementUuid, X restoreContext) {
            this.character = Objects.requireNonNull(character, "character");
            this.oldBody = Objects.requireNonNull(oldBody, "oldBody");
            this.replacementUuid = Objects.requireNonNull(replacementUuid, "replacementUuid");
            this.restoreContext = Objects.requireNonNull(restoreContext, "restoreContext");
            this.canonicalUuid = replacementUuid;
        }
    }

    /** A typed reconciliation pass: the admitted canonical body (null when none) and its conflict report. */
    record Reconciled<B>(B canonical, Runnable reportConflict) {
    }

    /** The live operations (production: {@code CompanionManager} with {@code AutomatoneEntity}/{@code PlayerEngineController}). */
    interface Env<B, C, K, X> {
        ConversationHandover.ControllerOps<C> historyOps();

        boolean attemptCurrent(K character, X restoreContext);

        /** True when the character's disconnect-return receipt has already been consumed (checkpoint B committed). */
        boolean receiptConsumed(K character);

        UUID mappedUuid(K character);

        /** The loaded body with this UUID, or null. */
        B resolveLoaded(UUID uuid);

        /** Stable character id, or null when the character has none. */
        String characterId(K character);

        /** Runs typed reconciliation with the retirement record still installed; null when it could not run. */
        Reconciled<B> reconcile(K character, String reason);

        /** Completes the restore against the surviving canonical; true when the completion is retryable. */
        boolean completeRestoreRetryable(Record<B, K, X> record, B canonical);

        UUID uuid(B body);

        /** Alive and not removed. */
        boolean live(B body);

        boolean removed(B body);

        C controller(B body);

        /** Clears the body's Java controller reference. */
        void clearController(B body);

        /** Constructs the body's managed controller (it loads the history on the character's path). */
        void initializeController(B body);

        void finishSpawnInitialization(B body, X restoreContext);

        void reportLifecycleDegradation(B body, K character);

        void reattachOwner(B body);

        void setQuiescent(B body, boolean quiescent);

        /** Conversation despawn of the body. */
        void despawn(B body);

        void clearLocation(B body);

        void recordLocation(B body);

        void discard(B body);

        void stop(C controller);

        boolean authorizeBinding(C controller);

        boolean hasBinding(C controller);

        void warn(String message, K character, String reason);

        void warnBody(String message, B body);
    }

    /** One server tick of a pending retirement: bounded retry, canonical mismatch and exhaustion into typed recovery. */
    static <B, C, K, X> void tick(Record<B, K, X> pending, Env<B, C, K, X> env) {
        if (--pending.ticksLeft > 0) {
            return;
        }
        if (!CompanionManager.retirementRetryCanonicalMatches(pending.canonicalUuid, env.mappedUuid(pending.character))) {
            // A later reconciliation superseded the replacement. Enter typed recovery while the record still fences
            // controller binding; never drop the old/replacement bodies or record merely because the UUID changed.
            pending.stage = Stage.TYPED_RECOVERY;
            if (recover(pending, "canonical_mismatch", env)) {
                B recovered = env.resolveLoaded(env.mappedUuid(pending.character));
                if (recovered != null && env.completeRestoreRetryable(pending, recovered)) {
                    pending.ticksLeft = RETRY_TICKS;
                }
            } else {
                pending.ticksLeft = RETRY_TICKS;
            }
            return;
        }
        if (advance(pending, pending.restoreContext, env)) {
            // Recovery may intentionally adopt a canonical UUID different from the original replacement. Complete B
            // only against the mapping that survived typed recovery.
            B canonical = env.resolveLoaded(env.mappedUuid(pending.character));
            if (canonical != null) {
                if (env.completeRestoreRetryable(pending, canonical)) {
                    pending.ticksLeft = RETRY_TICKS;
                }
            } else {
                pending.ticksLeft = RETRY_TICKS;
            }
            return;
        }
        if (--pending.attemptsLeft <= 0) {
            // Exhaustion is a transition into typed recovery, not permission to discard the record. Recovery either
            // establishes one canonical authority or quarantines both recorded bodies.
            pending.stage = Stage.TYPED_RECOVERY;
            pending.attemptsLeft = MAX_RETRY_ATTEMPTS;
            pending.ticksLeft = 1;
        } else {
            pending.ticksLeft = RETRY_TICKS;
        }
    }

    /** Retires a superseded cross-level body only after checkpoint A has admitted its replacement. */
    static <B, C, K, X> boolean advance(Record<B, K, X> retirement, X restoreContext, Env<B, C, K, X> env) {
        if (retirement.stage == Stage.TYPED_RECOVERY) {
            return recover(retirement, "staged_recovery", env);
        }
        K character = retirement.character;
        UUID expectedCanonicalUuid = retirement.canonicalUuid;
        boolean checkpointBAlreadyCommitted = retirement.stage == Stage.READY_FOR_CHECKPOINT_B
                && env.receiptConsumed(character);
        if ((!checkpointBAlreadyCommitted && !env.attemptCurrent(character, restoreContext))
                || !expectedCanonicalUuid.equals(env.mappedUuid(character))) {
            return false;
        }
        B replacement = env.resolveLoaded(expectedCanonicalUuid);
        if (replacement == null || !env.live(replacement)) {
            return false;
        }
        B oldBody = retirement.oldBody;
        try {
            switch (retirement.stage) {
                case RETIRE_OLD_BODY -> {
                    if (!env.attemptCurrent(character, restoreContext)) {
                        return false;
                    }
                    C oldController = env.controller(oldBody);
                    if (oldController != null) {
                        env.stop(oldController);
                        // 1d: A's preserving close before B's history is built on the same path; result held for B.
                        ConversationHandover.retireReturnBody(
                                oldController, env.historyOps(), retirement.heldHistoryResult);
                    }
                    env.despawn(oldBody);
                    env.clearLocation(oldBody);
                    if (!env.removed(oldBody)) {
                        env.discard(oldBody);
                    }
                    if (!env.removed(oldBody)) {
                        return false;
                    }
                    // The old body is now terminal and no longer a registry authority. Clearing the Java reference
                    // also makes later retries idempotent if vanilla invokes remove hooks.
                    env.clearController(oldBody);
                    retirement.stage = Stage.INITIALIZE_REPLACEMENT_CONTROLLER;
                    return advance(retirement, restoreContext, env);
                }
                case INITIALIZE_REPLACEMENT_CONTROLLER -> {
                    if (!env.attemptCurrent(character, restoreContext)) {
                        return false;
                    }
                    if (env.controller(replacement) == null) {
                        env.initializeController(replacement);
                    }
                    if (env.controller(replacement) == null) {
                        return false;
                    }
                    try {
                        // Controller construction is the durable phase boundary. A lifecycle greeting failure after
                        // construction must not recreate/register a second controller.
                        env.finishSpawnInitialization(replacement, restoreContext);
                    } catch (RuntimeException lifecycleFailure) {
                        env.warn("Replacement lifecycle message failed after controller init", character, null);
                        env.reportLifecycleDegradation(replacement, character);
                    }
                    // 1d: B is the live consumer of A's hand-over result; a refused save is reported once.
                    retirement.heldHistoryResult.deliverTo(env.controller(replacement), env.historyOps());
                    retirement.stage = Stage.AUTHORIZE_REPLACEMENT_BINDING;
                    return advance(retirement, restoreContext, env);
                }
                case AUTHORIZE_REPLACEMENT_BINDING -> {
                    if (!env.attemptCurrent(character, restoreContext) || env.controller(replacement) == null) {
                        return false;
                    }
                    if (!env.authorizeBinding(env.controller(replacement))) {
                        return false;
                    }
                    // All three phases have succeeded. Keep the record until checkpoint B commits.
                    retirement.canonicalUuid = expectedCanonicalUuid;
                    retirement.stage = Stage.READY_FOR_CHECKPOINT_B;
                    return true;
                }
                case READY_FOR_CHECKPOINT_B -> {
                    C controller = env.controller(replacement);
                    if (controller == null || !env.live(replacement)) {
                        return false;
                    }
                    if (!env.hasBinding(controller) && !env.authorizeBinding(controller)) {
                        return false;
                    }
                    // Binding is confirmed by the controller authorization API; no record removal occurs here because
                    // checkpoint B still owns receipt/claim retirement.
                    return env.hasBinding(controller);
                }
                case TYPED_RECOVERY -> {
                    return recover(retirement, "staged_recovery", env);
                }
            }
            return false;
        } catch (RuntimeException retirementFailure) {
            env.warn("Deferred retirement of superseded disconnect-return body", character, null);
            return false;
        }
    }

    /**
     * Typed recovery for a retirement whose canonical UUID changed or whose bounded phase retries were exhausted. The
     * record is not dropped as a side effect: reconciliation first chooses a current canonical (or queues a typed
     * unresolved/conflict outcome), then every recorded body is either retained as an explicitly controller-less
     * quarantine or discarded as a noncanonical.
     */
    static <B, C, K, X> boolean recover(Record<B, K, X> retirement, String reason, Env<B, C, K, X> env) {
        K character = retirement.character;
        if (env.characterId(character) == null) {
            return false;
        }
        Reconciled<B> reconciled = env.reconcile(character, reason);
        if (reconciled == null) {
            return false;
        }
        B canonical = reconciled.canonical();
        if (canonical == null) {
            // No body was admitted. Stop both recorded controllers and leave their stable identities loaded but
            // quarantined for the next typed reconciliation; retain this record as the recovery owner so quarantining
            // cannot create a zero-authority/drop-record terminal path.
            if (!retirement.recoveryConflictReported) {
                reconciled.reportConflict().run();
                retirement.recoveryConflictReported = true;
            }
            boolean oldQuarantined = quarantine(retirement.oldBody, env);
            B replacement = env.resolveLoaded(retirement.replacementUuid);
            boolean replacementQuarantined = replacement == null || quarantine(replacement, env);
            if (!oldQuarantined || !replacementQuarantined) {
                return false;
            }
            retirement.stage = Stage.TYPED_RECOVERY;
            retirement.ticksLeft = RETRY_TICKS;
            return false;
        }
        try {
            if (!quarantineIfNoncanonical(retirement.oldBody, canonical, env)
                    || !quarantineIfNoncanonical(env.resolveLoaded(retirement.replacementUuid), canonical, env)) {
                return false;
            }
            // 1d: an open canonical controller is reused; one a partial retirement closed but left attached gets the
            // idempotent non-saving close and is replaced by a fresh controller below, never reopened.
            boolean controllerCreated = ConversationHandover.recoveryNeedsFreshController(
                    env.controller(canonical), env.historyOps());
            if (controllerCreated) {
                env.clearController(canonical);
                env.initializeController(canonical);
            }
            if (env.controller(canonical) == null || !env.live(canonical)) {
                return false;
            }
            if (controllerCreated) {
                try {
                    env.finishSpawnInitialization(canonical, retirement.restoreContext);
                } catch (RuntimeException lifecycleFailure) {
                    env.reportLifecycleDegradation(canonical, character);
                }
            }
            env.reattachOwner(canonical);
            env.setQuiescent(canonical, false);
            if (!env.authorizeBinding(env.controller(canonical))) {
                return false;
            }
            // 1d: a refusal held since RETIRE_OLD_BODY that never reached B goes once to the recovered canonical.
            retirement.heldHistoryResult.deliverTo(env.controller(canonical), env.historyOps());
            retirement.canonicalUuid = env.uuid(canonical);
            retirement.stage = Stage.READY_FOR_CHECKPOINT_B;
            return true;
        } catch (RuntimeException recoveryFailure) {
            env.warn("Typed retirement canonical recovery failed", character, reason);
            return false;
        }
    }

    /** Quarantines a body without deleting its inventory receipt or stable identity. */
    static <B, C, K, X> boolean quarantine(B body, Env<B, C, K, X> env) {
        if (body == null || env.removed(body)) {
            return true;
        }
        try {
            env.setQuiescent(body, true);
            C controller = env.controller(body);
            if (controller != null) {
                env.stop(controller);
                // 1d: an ambiguous or noncanonical body never overwrites canonical history. The tail since the last
                // periodic save may be lost even if this body is later recovered as canonical (accepted).
                ConversationHandover.discardHistory(controller, env.historyOps());
                env.clearController(body);
            }
            env.despawn(body);
            env.recordLocation(body);
            return true;
        } catch (RuntimeException quarantineFailure) {
            env.warnBody("Could not quarantine retirement body", body);
            return false;
        }
    }

    static <B, C, K, X> boolean quarantineIfNoncanonical(B body, B canonical, Env<B, C, K, X> env) {
        return body == null || body == canonical || quarantine(body, env);
    }
}
