package com.goodbird.player2npc.client.gui;

import java.util.List;
import java.util.UUID;

/** Deterministic stale-snapshot, correlation, debounce, and retry checks. */
public final class CompanionDefaultStateUiReducerSelfTest {
    private CompanionDefaultStateUiReducerSelfTest() {
    }

    public static void main(String[] args) {
        orderingAndCorrelationContract();
        retryAndTimeoutContract();
        applyFailurePresentationContract();
        validationContract();
        System.out.println("CompanionDefaultStateUiReducerSelfTest: all checks passed");
    }

    private static void orderingAndCorrelationContract() {
        CompanionDefaultStateUiReducer reducer = new CompanionDefaultStateUiReducer();
        UUID actionId = UUID.fromString("10000000-0000-0000-0000-000000000001");
        check(reducer.begin("companion-a", "HERO", 7L, actionId).isPresent(), "first action begins");
        check(reducer.begin("companion-a", "IDLE", 7L, UUID.randomUUID()).isEmpty(),
                "same card is debounced while pending");

        check(reducer.acceptSnapshot(5L, null), "first snapshot is accepted");
        check(!reducer.acceptSnapshot(4L, null), "older snapshot is discarded");
        check(reducer.pendingFor("companion-a").isPresent(), "stale snapshot leaves pending action alone");

        CompanionDefaultStateUiReducer.ActionResult unrelated = new CompanionDefaultStateUiReducer.ActionResult(
                UUID.fromString("20000000-0000-0000-0000-000000000002"),
                true, "IDLE", "ACTIVE_IDLE", "OK", 6L);
        check(reducer.acceptSnapshot(6L, unrelated), "new unrelated result snapshot applies");
        check(reducer.pendingFor("companion-a").isPresent(), "unrelated action id cannot resolve pending card");

        CompanionDefaultStateUiReducer.ActionResult mismatchedGeneration =
                new CompanionDefaultStateUiReducer.ActionResult(
                        actionId, true, "HERO", "ACTIVE_HERO", "OK", 6L);
        check(reducer.acceptSnapshot(7L, mismatchedGeneration), "snapshot applies despite detached result");
        check(reducer.pendingFor("companion-a").isPresent(), "detached result generation cannot resolve action");

        CompanionDefaultStateUiReducer.ActionResult matched = new CompanionDefaultStateUiReducer.ActionResult(
                actionId, true, "HERO", "ACTIVE_HERO", "OK", 8L);
        check(reducer.acceptSnapshot(8L, matched), "matching newest snapshot applies");
        check(reducer.pendingFor("companion-a").isEmpty(), "matching action id resolves pending card");
        CompanionDefaultStateUiReducer.Feedback feedback = reducer.feedbackFor("companion-a").orElseThrow();
        check(feedback.accepted() && "HERO".equals(feedback.desiredState()),
                "authoritative result becomes bounded feedback");
        check(reducer.newestSnapshotGeneration() == 8L, "newest generation is retained");
    }

    private static void retryAndTimeoutContract() {
        CompanionDefaultStateUiReducer reducer = new CompanionDefaultStateUiReducer();
        UUID actionId = UUID.fromString("30000000-0000-0000-0000-000000000003");
        reducer.begin("companion-b", "FOLLOW_OWNER", 2L, actionId).orElseThrow();
        List<CompanionDefaultStateUiReducer.PendingAction> retries = List.of();
        for (int tick = 0; tick < CompanionDefaultStateUiReducer.RETRY_TICKS; tick++) {
            retries = reducer.tick();
        }
        check(retries.size() == 1, "one retransmission is emitted at the retry deadline");
        CompanionDefaultStateUiReducer.PendingAction retry = retries.get(0);
        check(retry.actionId().equals(actionId) && retry.transmissionNumber() == 2,
                "retransmission reuses action id and increments only local attempt count");

        for (int tick = 0; tick < CompanionDefaultStateUiReducer.FINAL_TIMEOUT_TICKS; tick++) {
            reducer.tick();
        }
        check(reducer.pendingFor("companion-b").isEmpty(), "bounded retry eventually releases the card");
        check("TIMEOUT".equals(reducer.feedbackFor("companion-b").orElseThrow().reasonToken()),
                "timeout is represented by a fixed token");
    }

    private static void validationContract() {
        CompanionDefaultStateUiReducer reducer = new CompanionDefaultStateUiReducer();
        boolean rejected = false;
        try {
            reducer.begin("", "IDLE", 0L, UUID.randomUUID());
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        check(rejected, "blank stable id is rejected");
    }

    private static void applyFailurePresentationContract() {
        CompanionDefaultStateUiReducer.Feedback failed = new CompanionDefaultStateUiReducer.Feedback(
                true, "LIVE_APPLY_FAILED", "HERO", "APPLY_FAILED");
        check(CompanionDefaultStateUiReducer.presentationFor(failed)
                        == CompanionDefaultStateUiReducer.FeedbackPresentation.APPLY_FAILED,
                "a proven live-apply failure has a distinct presentation");

        CompanionDefaultStateUiReducer.Feedback pending = new CompanionDefaultStateUiReducer.Feedback(
                true, "APPLY_PENDING", "HERO", "APPLY_PENDING");
        check(CompanionDefaultStateUiReducer.presentationFor(pending)
                        == CompanionDefaultStateUiReducer.FeedbackPresentation.APPLY_PENDING,
                "a genuinely pending transition remains pending");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Companion default-state UI reducer self-test failed: " + message);
        }
    }
}
