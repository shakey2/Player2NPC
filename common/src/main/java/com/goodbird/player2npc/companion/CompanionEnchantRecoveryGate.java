package com.goodbird.player2npc.companion;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Synchronous, nonthrowing quarantine gate for a prepared enchanting transaction.
 *
 * <p>The gate is deliberately independent of entity lifecycle classes.  Serial integration asks
 * {@link #admission(CompanionExperienceKey, Domain)} before every mutable body/scheduler path and
 * releases it only after durable XP/inventory, live cache, commit marker, and journal cleanup all
 * agree on the after-images.
 */
public final class CompanionEnchantRecoveryGate {
    public enum Domain {
        CONTROLLER_TICK,
        NAVIGATION,
        PATHING,
        INPUT,
        TASK,
        AI,
        BODY_LANGUAGE,
        DEFENSE,
        DEATH,
        FOLLOW,
        INVENTORY,
        CURSOR,
        SELECTED_SLOT,
        HUNGER,
        FOOD,
        XP_REWARD,
        COMMAND_MUTATION,
        ORDINARY_SAVE,
        UNLOAD,
        BODY_ADMISSION,
        PREVIEW,
        CHOOSE,
        DELETE_FINALIZATION,
        RECOVERY,
        PRESENTATION
    }

    private static final Set<Domain> BLOCKED_DOMAINS;

    static {
        EnumSet<Domain> blocked = EnumSet.allOf(Domain.class);
        blocked.remove(Domain.RECOVERY);
        blocked.remove(Domain.PRESENTATION);
        BLOCKED_DOMAINS = Collections.unmodifiableSet(blocked);
    }

    public record Admission(boolean allowed, String status) {
        public Admission {
            status = status == null ? "identity_mismatch" : switch (status) {
                case "allowed", "recovery_quarantined", "identity_mismatch", "invalid_domain" -> status;
                default -> "identity_mismatch";
            };
        }
    }

    private record Fence(UUID transactionId, UUID stateGeneration) {
        private Fence {
            // A null/null fence is an intentionally opaque quarantine.  It is armed as soon as a
            // journal leaf is discovered, before its bytes are parsed.  Only an exact parsed fence
            // may ever be released; malformed/neither-image leaves therefore remain blocked.
            if ((transactionId == null) != (stateGeneration == null)) {
                throw new IllegalArgumentException("opaque fence must omit both identities");
            }
        }

        private boolean opaque() {
            return transactionId == null;
        }
    }

    private record TrustedReady(UUID stateGeneration) {
        private TrustedReady {
            Objects.requireNonNull(stateGeneration, "stateGeneration");
        }
    }

    private final Map<CompanionExperienceKey, Fence> fences = new ConcurrentHashMap<>();
    private final Map<CompanionExperienceKey, TrustedReady> trustedReady = new ConcurrentHashMap<>();

    public Set<Domain> blockedDomains() {
        return BLOCKED_DOMAINS;
    }

    /** Arms once; a different transaction for the same key cannot replace a pending fence. */
    public boolean arm(CompanionExperienceKey key, UUID stateGeneration, UUID transactionId) {
        if (key == null || stateGeneration == null || transactionId == null) {
            return false;
        }
        try {
            trustedReady.remove(key);
            Fence requested = new Fence(transactionId, stateGeneration);
            Fence existing = fences.putIfAbsent(key, requested);
            if (existing == null || existing.equals(requested)) {
                return true;
            }
            // Replace only an opaque discovery fence.  A different parsed transaction remains busy.
            return existing.opaque() && fences.replace(key, existing, requested);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /** Arms an identity-opaque fence before any journal parse. */
    public boolean armOpaque(CompanionExperienceKey key) {
        if (key == null) {
            return false;
        }
        try {
            trustedReady.remove(key);
            // An existing exact fence is already opaque to ordinary domains; discovery is idempotent
            // regardless of whether parsing has upgraded it yet.
            fences.putIfAbsent(key, new Fence(null, null));
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    public boolean isQuarantined(CompanionExperienceKey key) {
        return key != null && fences.containsKey(key);
    }

    /** Returns true only for an exact generation whose clean state was established at a recovery boundary. */
    public boolean trustedReady(CompanionExperienceKey key, UUID stateGeneration) {
        if (key == null || stateGeneration == null || fences.containsKey(key)) {
            return false;
        }
        TrustedReady ready = trustedReady.get(key);
        return ready != null && ready.stateGeneration().equals(stateGeneration);
    }

    /** O(1) hot-path readiness; generation binding is rechecked by snapshot/commit authorities. */
    public boolean trustedReady(CompanionExperienceKey key) {
        return key != null && !fences.containsKey(key) && trustedReady.containsKey(key);
    }

    /** Establishes clean readiness only after the caller has loaded/materialized the canonical state. */
    public boolean establishTrustedReady(CompanionExperienceKey key, UUID stateGeneration) {
        if (key == null || stateGeneration == null || fences.containsKey(key)) {
            return false;
        }
        try {
            trustedReady.put(key, new TrustedReady(stateGeneration));
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    public boolean matches(CompanionExperienceKey key, UUID stateGeneration, UUID transactionId) {
        if (key == null || stateGeneration == null || transactionId == null) {
            return false;
        }
        Fence fence = fences.get(key);
        return fence != null && !fence.opaque() && fence.transactionId().equals(transactionId)
                && fence.stateGeneration().equals(stateGeneration);
    }

    /**
     * Returns a bounded admission decision.  Every domain in the frozen blocked-domain contract is
     * denied while pending; no exception or transaction/WAL bytes escape this method.
     */
    public Admission admission(CompanionExperienceKey key, Domain domain) {
        if (domain == null) {
            return new Admission(false, "invalid_domain");
        }
        if (key == null) {
            return new Admission(false, "identity_mismatch");
        }
        if (isQuarantined(key)) {
            return BLOCKED_DOMAINS.contains(domain)
                    ? new Admission(false, "recovery_quarantined")
                    : new Admission(true, "allowed");
        }
        if (!BLOCKED_DOMAINS.contains(domain)) {
            return new Admission(true, "allowed");
        }
        return !trustedReady.containsKey(key)
                ? new Admission(false, "recovery_quarantined")
                : new Admission(true, "allowed");
    }

    /** Nonthrowing convenience used from catch/finally paths. */
    public boolean blocked(CompanionExperienceKey key, Domain domain) {
        return !admission(key, domain).allowed();
    }

    /** Releases only the exact fence after the coordinator proves durable/live convergence. */
    public boolean release(CompanionExperienceKey key, UUID stateGeneration, UUID transactionId,
            boolean afterImagesReconciled) {
        if (!afterImagesReconciled || key == null || stateGeneration == null || transactionId == null) {
            return false;
        }
        Fence expected = new Fence(transactionId, stateGeneration);
        if (!fences.remove(key, expected)) {
            return false;
        }
        return establishTrustedReady(key, stateGeneration);
    }

    /** Clears only an opaque discovery fence when the leaf disappeared before parsing. */
    public boolean releaseOpaqueIfAbsent(CompanionExperienceKey key) {
        return key != null && fences.remove(key, new Fence(null, null));
    }

    /** Invalidates only clean readiness; a pending WAL fence must never be discarded here. */
    public void invalidateReady(CompanionExperienceKey key) {
        if (key != null) {
            trustedReady.remove(key);
        }
    }

    /** Server lifecycle invalidates readiness without discarding a pending WAL fence. */
    public void invalidateAllReady() {
        trustedReady.clear();
    }

    public void clear() {
        fences.clear();
        trustedReady.clear();
    }

    public boolean clearForServerStop(CompanionExperienceKey key, UUID stateGeneration,
            UUID transactionId) {
        return release(key, stateGeneration, transactionId, true);
    }

    public int quarantinedKeyCount() {
        return fences.size();
    }
}
