package com.goodbird.player2npc.companion;

import com.player2.playerengine.player2api.AgentConversationData;
import com.player2.playerengine.player2api.ConversationHistory;

/**
 * Workstream 1d history steps of the three hand-overs (disconnect-return retirement, cross-dimension relocation, return
 * recovery and quarantine). The controller operations are injected so the offline self-test drives this exact code
 * with real PlayerEngine histories, conversations and close chains; {@link CompanionManager} supplies the live
 * controller operations. The close mode and the report receiver of each hand-over are decided here.
 */
final class ConversationHandover {
    private ConversationHandover() {
    }

    /** History operations on one controller (production: {@code PlayerEngineController}). */
    interface ControllerOps<C> {
        /**
         * The controller's ordered lifecycle close: preserving makes the one checked flush, otherwise the
         * non-persisting close. Returns the controller's (first) close result.
         */
        ConversationHistory.SaveResult close(C controller, boolean preserveHistory, String reasonToken);

        boolean isClosed(C controller);

        /** The refused-save report to this receiver (player line + model note when it is still live). */
        boolean report(C receiver, ConversationHistory.SaveResult result);
    }

    /**
     * A's close result, held from RETIRE_OLD_BODY until B's controller exists (or typed recovery admits a canonical);
     * delivered at most once.
     */
    static final class HeldHistoryResult {
        private ConversationHistory.SaveResult result;

        void hold(ConversationHistory.SaveResult closeResult) {
            this.result = closeResult;
        }

        ConversationHistory.SaveResult held() {
            return result;
        }

        /** Hands the held result to its live consumer once and clears it, whatever the report does. */
        <C> boolean deliverTo(C receiver, ControllerOps<C> ops) {
            ConversationHistory.SaveResult handover = result;
            result = null;
            return handover != null && receiver != null && ops.report(receiver, handover);
        }
    }

    /**
     * RETIRE_OLD_BODY: A's preserving close (fence, one checked flush, unregister; reason {@code return_retire})
     * before B's history is built on the same path, so B reads the saved tail. Every result continues; it is held
     * for B. A controller already closed keeps its first result.
     */
    static <C> void retireReturnBody(C oldController, ControllerOps<C> ops, HeldHistoryResult held) {
        if (oldController == null) {
            return;
        }
        held.hold(ops.close(oldController, true, "return_retire"));
    }

    /**
     * Return recovery: an open canonical controller is reused (false). A controller a partial retirement closed but
     * left attached gets the idempotent non-saving close and must be replaced by a fresh one, never reopened (true).
     * A missing controller also needs a fresh one (true).
     */
    static <C> boolean recoveryNeedsFreshController(C controller, ControllerOps<C> ops) {
        if (controller == null) {
            return true;
        }
        if (!ops.isClosed(controller)) {
            return false;
        }
        ops.close(controller, false, "discard");
        return true;
    }

    /**
     * Quarantine (and every other thrown-away body): the non-persisting close, so an ambiguous or noncanonical body
     * never overwrites canonical history. The tail since the last periodic save may be lost (accepted).
     */
    static <C> ConversationHistory.SaveResult discardHistory(C controller, ControllerOps<C> ops) {
        return controller == null ? null : ops.close(controller, false, "discard");
    }

    /** The live steps of one relocation (production: {@code CompanionManager#relocateAcrossDimension}). */
    interface RelocationSteps<C, S, B> {
        /** The combined state save with its one checked, non-closing history attempt. */
        PersistentDataManager.RelocationSaveOutcome save();

        S carryLineage();

        /** Builds and verifies B; null when the replacement was rejected. */
        B spawnReplacement(S lineageState);

        C replacementController(B replacement);

        /** Player-facing failure report. */
        void reportSpawnFailure(RuntimeException failure);

        /** Model-facing note that A stayed in its dimension. */
        void noteOldStayed(C oldController);

        void stopOld(C oldController);

        /** Despawn, location-tracker clear and discard of A's body. */
        void removeOldBody();

        /** Model-facing note on B (for example an interrupted task). */
        void noteReplacement(B replacement);

        void complete(B replacement);
    }

    /**
     * Relocation (1d). The temporary fence on A (admission, model and command callbacks, compaction) starts only after
     * the caller's inventory-readiness check, immediately before the state save. Failure (save, lineage, spawn, a
     * rejected B, or a fault after B's construction): the fence is released once with fresh authority before any
     * reporting; the player report runs, and the model note and the history report to A run even if it throws; A
     * stays open. Success: A stays fenced and is retired with the non-persisting close (B already holds the saved
     * snapshot, so no stale post-spawn save), then the history result is reported to B.
     *
     * <p>Accepted limitation: a B whose construction took the path's write authority before a later fault leaves A
     * open but without disk authority (its later saves report STALE_AUTHORITY); reopening A does not restore it.
     */
    static <C, S, B> B relocate(
            AgentConversationData oldConversation,
            C oldController,
            ControllerOps<C> ops,
            RelocationSteps<C, S, B> steps) {
        if (oldConversation != null) {
            oldConversation.beginRelocationFence();
        }
        boolean oldRetired = false;
        try {
            ConversationHistory.SaveResult historyResult = null;
            B replacement = null;
            RuntimeException relocationFailure = null;
            try {
                historyResult = steps.save().historyResult();
                S lineageState = steps.carryLineage();
                replacement = steps.spawnReplacement(lineageState);
            } catch (RuntimeException failure) {
                relocationFailure = failure;
            }
            if (relocationFailure != null || replacement == null) {
                if (oldConversation != null) {
                    oldConversation.releaseRelocationFence();
                }
                try {
                    steps.reportSpawnFailure(relocationFailure);
                } finally {
                    if (oldController != null) {
                        steps.noteOldStayed(oldController);
                        ops.report(oldController, historyResult);
                    }
                }
                return null;
            }
            if (oldController != null) {
                steps.stopOld(oldController);
                ops.close(oldController, false, "discard");
            }
            oldRetired = true;
            steps.removeOldBody();
            steps.noteReplacement(replacement);
            C replacementController = steps.replacementController(replacement);
            if (replacementController != null) {
                ops.report(replacementController, historyResult);
            }
            steps.complete(replacement);
            return replacement;
        } finally {
            if (!oldRetired && oldConversation != null) {
                oldConversation.releaseRelocationFence();
            }
        }
    }
}
