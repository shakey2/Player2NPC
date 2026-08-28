package com.goodbird.player2npc.client.gui;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure client-side ordering and correlation state for companion default-state actions.
 * Authoritative desired/observed values still come exclusively from server snapshots.
 */
public final class CompanionDefaultStateUiReducer {
    static final int RETRY_TICKS = 100;
    static final int FINAL_TIMEOUT_TICKS = 200;
    static final int FEEDBACK_TICKS = 100;
    private static final int MAX_TRANSMISSIONS = 2;

    private final Map<String, PendingEntry> pendingByCharacter = new LinkedHashMap<>();
    private final Map<String, FeedbackEntry> feedbackByCharacter = new LinkedHashMap<>();
    private long newestSnapshotGeneration = -1L;
    private long changeVersion;

    public Optional<PendingAction> begin(
            String characterId,
            String desiredState,
            long expectedRevision,
            UUID actionId) {
        requireText(characterId, "characterId");
        requireText(desiredState, "desiredState");
        if (expectedRevision < 0L) {
            throw new IllegalArgumentException("expectedRevision must be nonnegative");
        }
        Objects.requireNonNull(actionId, "actionId");
        if (pendingByCharacter.containsKey(characterId) || containsAction(actionId)) {
            return Optional.empty();
        }
        PendingEntry entry = new PendingEntry(characterId, desiredState, expectedRevision, actionId);
        pendingByCharacter.put(characterId, entry);
        feedbackByCharacter.remove(characterId);
        changeVersion++;
        return Optional.of(entry.snapshot());
    }

    /** Returns false only when the complete snapshot must be discarded as stale. */
    public boolean acceptSnapshot(long snapshotGeneration, ActionResult actionResult) {
        if (snapshotGeneration < 0L || snapshotGeneration < newestSnapshotGeneration) {
            return false;
        }
        newestSnapshotGeneration = Math.max(newestSnapshotGeneration, snapshotGeneration);
        if (actionResult == null || actionResult.snapshotGeneration() != snapshotGeneration) {
            return true;
        }

        PendingEntry matched = null;
        for (PendingEntry entry : pendingByCharacter.values()) {
            if (entry.actionId.equals(actionResult.actionId())) {
                matched = entry;
                break;
            }
        }
        if (matched == null) {
            return true;
        }
        pendingByCharacter.remove(matched.characterId);
        feedbackByCharacter.put(matched.characterId,
                new FeedbackEntry(new Feedback(
                        actionResult.accepted(),
                        actionResult.reasonToken(),
                        actionResult.desiredState(),
                        actionResult.observedExecutionStatus()), FEEDBACK_TICKS));
        changeVersion++;
        return true;
    }

    /** Advances debounce timers and returns same-action-id retransmissions that are due this tick. */
    public List<PendingAction> tick() {
        List<PendingAction> retransmissions = new ArrayList<>();
        Iterator<Map.Entry<String, PendingEntry>> pendingIterator = pendingByCharacter.entrySet().iterator();
        while (pendingIterator.hasNext()) {
            PendingEntry entry = pendingIterator.next().getValue();
            entry.ticksSinceTransmission++;
            if (entry.transmissions < MAX_TRANSMISSIONS && entry.ticksSinceTransmission >= RETRY_TICKS) {
                entry.transmissions++;
                entry.ticksSinceTransmission = 0;
                retransmissions.add(entry.snapshot());
            } else if (entry.transmissions >= MAX_TRANSMISSIONS
                    && entry.ticksSinceTransmission >= FINAL_TIMEOUT_TICKS) {
                pendingIterator.remove();
                feedbackByCharacter.put(entry.characterId,
                        new FeedbackEntry(new Feedback(false, "TIMEOUT", entry.desiredState, "APPLY_PENDING"),
                                FEEDBACK_TICKS));
                changeVersion++;
            }
        }

        Iterator<Map.Entry<String, FeedbackEntry>> feedbackIterator = feedbackByCharacter.entrySet().iterator();
        while (feedbackIterator.hasNext()) {
            FeedbackEntry entry = feedbackIterator.next().getValue();
            entry.remainingTicks--;
            if (entry.remainingTicks <= 0) {
                feedbackIterator.remove();
                changeVersion++;
            }
        }
        return List.copyOf(retransmissions);
    }

    public Optional<PendingAction> pendingFor(String characterId) {
        PendingEntry entry = pendingByCharacter.get(characterId);
        return entry == null ? Optional.empty() : Optional.of(entry.snapshot());
    }

    public Optional<Feedback> feedbackFor(String characterId) {
        FeedbackEntry entry = feedbackByCharacter.get(characterId);
        return entry == null ? Optional.empty() : Optional.of(entry.feedback);
    }

    public long newestSnapshotGeneration() {
        return newestSnapshotGeneration;
    }

    public long changeVersion() {
        return changeVersion;
    }

    /**
     * Classifies authoritative action feedback without depending on Minecraft client classes.
     * Keeping this decision in the reducer makes it impossible for the screen to present a
     * proven live-apply failure as a merely pending transition.
     */
    static FeedbackPresentation presentationFor(Feedback feedback) {
        Objects.requireNonNull(feedback, "feedback");
        if (feedback.accepted()) {
            if ("APPLY_FAILED".equals(feedback.observedExecutionStatus())
                    || "LIVE_APPLY_FAILED".equals(feedback.reasonToken())) {
                return FeedbackPresentation.APPLY_FAILED;
            }
            if ("UNCHANGED".equals(feedback.reasonToken())) {
                return FeedbackPresentation.UNCHANGED;
            }
            if ("APPLY_PENDING".equals(feedback.reasonToken())
                    || "APPLY_PENDING".equals(feedback.observedExecutionStatus())) {
                return FeedbackPresentation.APPLY_PENDING;
            }
            if (feedback.observedExecutionStatus().startsWith("ACTIVE_")) {
                return FeedbackPresentation.SAVED_ACTIVE;
            }
            return FeedbackPresentation.SAVED_DEFERRED;
        }
        if ("STALE_REVISION".equals(feedback.reasonToken())) {
            return FeedbackPresentation.STALE_REVISION;
        }
        if ("TIMEOUT".equals(feedback.reasonToken())) {
            return FeedbackPresentation.TIMEOUT;
        }
        return FeedbackPresentation.REJECTED;
    }

    private boolean containsAction(UUID actionId) {
        for (PendingEntry entry : pendingByCharacter.values()) {
            if (entry.actionId.equals(actionId)) {
                return true;
            }
        }
        return false;
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }

    public record PendingAction(
            String characterId,
            String desiredState,
            long expectedRevision,
            UUID actionId,
            int transmissionNumber) {
    }

    public record ActionResult(
            UUID actionId,
            boolean accepted,
            String desiredState,
            String observedExecutionStatus,
            String reasonToken,
            long snapshotGeneration) {
        public ActionResult {
            Objects.requireNonNull(actionId, "actionId");
            requireText(desiredState, "desiredState");
            requireText(observedExecutionStatus, "observedExecutionStatus");
            requireText(reasonToken, "reasonToken");
        }
    }

    public record Feedback(
            boolean accepted,
            String reasonToken,
            String desiredState,
            String observedExecutionStatus) {
    }

    enum FeedbackPresentation {
        SAVED_ACTIVE,
        SAVED_DEFERRED,
        APPLY_PENDING,
        APPLY_FAILED,
        UNCHANGED,
        STALE_REVISION,
        TIMEOUT,
        REJECTED
    }

    private static final class PendingEntry {
        private final String characterId;
        private final String desiredState;
        private final long expectedRevision;
        private final UUID actionId;
        private int ticksSinceTransmission;
        private int transmissions = 1;

        private PendingEntry(String characterId, String desiredState, long expectedRevision, UUID actionId) {
            this.characterId = characterId;
            this.desiredState = desiredState;
            this.expectedRevision = expectedRevision;
            this.actionId = actionId;
        }

        private PendingAction snapshot() {
            return new PendingAction(characterId, desiredState, expectedRevision, actionId, transmissions);
        }
    }

    private static final class FeedbackEntry {
        private final Feedback feedback;
        private int remainingTicks;

        private FeedbackEntry(Feedback feedback, int remainingTicks) {
            this.feedback = feedback;
            this.remainingTicks = remainingTicks;
        }
    }
}
