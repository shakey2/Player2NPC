package com.goodbird.player2npc.companion;

import java.util.Objects;
import java.util.UUID;

/** Pure lifecycle decisions for disconnect-return receipts. */
public final class DisconnectReturnPolicy {
    public enum CaptureDecision {
        ACCEPT,
        PRESERVE_MANUAL,
        REJECT_INVALID
    }

    public enum RestoreDecision {
        USE_SAVED_TARGET,
        USE_NEAR_OWNER,
        IGNORE_RECEIPT
    }

    public enum CompletionDecision {
        RETAIN,
        CONSUME
    }

    private DisconnectReturnPolicy() {
    }

    public static boolean eligibleTrigger(CompanionRestoreContext.RestoreTrigger trigger) {
        return trigger == CompanionRestoreContext.RestoreTrigger.MANUAL_CONNECT
                || trigger == CompanionRestoreContext.RestoreTrigger.OWNER_JOIN_AUTO;
    }

    public static boolean canClaim(
            DisconnectReturnReceipt receipt,
            CompanionRestoreContext context,
            boolean configEnabled) {
        if (receipt == null || context == null || !eligibleTrigger(context.trigger())
                || !receipt.stableCharacterId().equals(context.stableCharacterId())) {
            return false;
        }
        if (receipt.eligibility() == DisconnectReturnReceipt.Eligibility.MANUAL_ONLY
                && context.trigger() != CompanionRestoreContext.RestoreTrigger.MANUAL_CONNECT) {
            return false;
        }
        return receipt.receiptId().equals(context.receiptId());
    }

    public static RestoreDecision targetDecision(
            DisconnectReturnReceipt receipt,
            CompanionRestoreContext.RestoreTrigger trigger,
            boolean configEnabled,
            boolean targetValid) {
        if (receipt == null || !eligibleTrigger(trigger)) {
            return RestoreDecision.IGNORE_RECEIPT;
        }
        if (!configEnabled || !targetValid) {
            return RestoreDecision.USE_NEAR_OWNER;
        }
        return RestoreDecision.USE_SAVED_TARGET;
    }

    public static CompletionDecision completion(
            DisconnectReturnReceipt receipt,
            CompanionRestoreContext context,
            boolean canonicalReady,
            boolean hintCommitted) {
        return canonicalReady && hintCommitted && canClaim(receipt, context, context != null && context.configEnabled())
                ? CompletionDecision.CONSUME : CompletionDecision.RETAIN;
    }

    public static CaptureDecision captureDecision(
            DisconnectReturnReceipt prior, DisconnectReturnReceipt next) {
        if (next == null) {
            return CaptureDecision.REJECT_INVALID;
        }
        if (prior != null
                && prior.eligibility() == DisconnectReturnReceipt.Eligibility.MANUAL_ONLY
                && next.eligibility() == DisconnectReturnReceipt.Eligibility.AUTO_JOIN
                && !Objects.equals(prior.receiptId(), next.receiptId())) {
            return CaptureDecision.PRESERVE_MANUAL;
        }
        return CaptureDecision.ACCEPT;
    }

    public static boolean sameGeneration(UUID expected, DisconnectReturnReceipt receipt) {
        return expected != null && receipt != null && expected.equals(receipt.receiptId());
    }

    public static boolean triggerMayReadReceipt(CompanionRestoreContext.RestoreTrigger trigger) {
        return eligibleTrigger(trigger);
    }

    public static boolean triggerMustIgnoreReceipt(CompanionRestoreContext.RestoreTrigger trigger) {
        return trigger != null && !eligibleTrigger(trigger);
    }

    public static DisconnectReturnReceipt.Eligibility eligibilityFor(
            DisconnectReturnReceipt.DisconnectCause cause) {
        return cause == DisconnectReturnReceipt.DisconnectCause.MANUAL_DISCONNECT
                ? DisconnectReturnReceipt.Eligibility.MANUAL_ONLY
                : DisconnectReturnReceipt.Eligibility.AUTO_JOIN;
    }

    public static boolean causeEligibilityValid(
            DisconnectReturnReceipt.DisconnectCause cause,
            DisconnectReturnReceipt.Eligibility eligibility) {
        return cause != null && eligibility != null
                && (cause == DisconnectReturnReceipt.DisconnectCause.MANUAL_DISCONNECT
                        ? eligibility == DisconnectReturnReceipt.Eligibility.MANUAL_ONLY
                        : eligibility == DisconnectReturnReceipt.Eligibility.AUTO_JOIN
                                || eligibility == DisconnectReturnReceipt.Eligibility.MANUAL_ONLY);
    }
}
