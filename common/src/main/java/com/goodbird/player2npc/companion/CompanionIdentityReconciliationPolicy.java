package com.goodbird.player2npc.companion;

import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Pure selection/commit policy for reconciling canonical and duplicate loaded companions. */
final class CompanionIdentityReconciliationPolicy {
    enum Action {
        KEEP_MAPPED,
        ADOPT_LOADED,
        SPAWN_FRESH,
        DEFER_UNRESOLVED,
        DEFER_CONFLICT
    }

    enum MappedAuthority {
        AUTHORITATIVE_RECEIPT,
        DISK_FALLBACK_UNVERIFIED,
        LEGACY_UNKNOWN
    }

    /**
     * Pure world-independent decision. Destructive work is deliberately deferred until
     * {@link #complete(Decision, CanonicalReceipt)} receives a verified canonical receipt.
     */
    record Decision(
            Action action,
            UUID canonicalUuid,
            List<UUID> discardAfterSuccess,
            boolean consumeExactSnapshot) {
        Decision {
            Objects.requireNonNull(action, "action");
            discardAfterSuccess = discardAfterSuccess == null
                    ? List.of()
                    : List.copyOf(discardAfterSuccess);
        }
    }

    /** Exact postcondition receipt: failure never authorizes snapshot consumption or orphan discard. */
    record Completion(
            boolean canonicalReady,
            boolean consumeExactSnapshot,
            List<UUID> discardNow) {
        Completion {
            discardNow = discardNow == null ? List.of() : List.copyOf(discardNow);
        }
    }

    /**
     * A canonical receipt separates the world-add result from authoritative state initialization.
     * Snapshot/death/relocation commits require both; an ordinary fresh spawn has no authoritative
     * state requirement and therefore needs only the entity receipt.
     */
    record CanonicalReceipt(
            boolean entityAvailable,
            boolean authoritativeStateRequired,
            boolean authoritativeStateReady) {
        boolean ready() {
            return entityAvailable && (!authoritativeStateRequired || authoritativeStateReady);
        }

        static CanonicalReceipt existing() {
            return new CanonicalReceipt(true, false, true);
        }

        static CanonicalReceipt spawned(
                boolean entityAdded,
                boolean authoritativeStateRequired,
                boolean authoritativeStateReady) {
            return new CanonicalReceipt(
                    entityAdded,
                    authoritativeStateRequired,
                    authoritativeStateReady);
        }

        static CanonicalReceipt missing() {
            return new CanonicalReceipt(false, false, false);
        }
    }

    record Candidate(
            UUID entityUuid,
            UUID ownerUuid,
            String characterId,
            boolean alive,
            boolean removed,
            boolean sameDimension,
            double distanceSquared) {
        Candidate {
            Objects.requireNonNull(entityUuid, "entityUuid");
        }
    }

    private CompanionIdentityReconciliationPolicy() {
    }

    static List<UUID> select(
            UUID requestedOwnerUuid,
            String requestedCharacterId,
            List<Candidate> candidates) {
        if (requestedOwnerUuid == null
                || requestedCharacterId == null
                || requestedCharacterId.isBlank()
                || candidates == null
                || candidates.isEmpty()) {
            return List.of();
        }
        return candidates.stream()
                .filter(candidate -> matches(requestedOwnerUuid, requestedCharacterId, candidate))
                .sorted(Comparator
                        .comparing(Candidate::sameDimension).reversed()
                        .thenComparingDouble(candidate -> finiteDistance(candidate.distanceSquared()))
                        .thenComparing(candidate -> candidate.entityUuid().toString()))
                .map(Candidate::entityUuid)
                .toList();
    }

    static Decision decide(
            UUID mappedUuid,
            boolean mappedLoadedExact,
            boolean exactSnapshot,
            List<UUID> sortedExactMatches) {
        return decide(
                mappedUuid,
                mappedLoadedExact,
                exactSnapshot,
                sortedExactMatches,
                MappedAuthority.AUTHORITATIVE_RECEIPT,
                true,
                MappedAuthority.AUTHORITATIVE_RECEIPT);
    }

    static Decision decide(
            UUID mappedUuid,
            boolean mappedLoadedExact,
            boolean exactSnapshot,
            List<UUID> sortedExactMatches,
            MappedAuthority mappedAuthority,
            boolean unverifiedMappedStateUnchanged) {
        return decide(
                mappedUuid,
                mappedLoadedExact,
                exactSnapshot,
                sortedExactMatches,
                mappedAuthority,
                unverifiedMappedStateUnchanged,
                MappedAuthority.AUTHORITATIVE_RECEIPT);
    }

    static Decision decide(
            UUID mappedUuid,
            boolean mappedLoadedExact,
            boolean exactSnapshot,
            List<UUID> sortedExactMatches,
            MappedAuthority mappedAuthority,
            boolean unverifiedMappedStateUnchanged,
            MappedAuthority snapshotAuthority) {
        List<UUID> exact = sortedExactMatches == null
                ? List.of()
                : List.copyOf(new LinkedHashSet<>(sortedExactMatches));
        boolean unverifiedMapped = mappedUuid != null
                && mappedAuthority != MappedAuthority.AUTHORITATIVE_RECEIPT;
        boolean authoritativeSnapshot = exactSnapshot
                && snapshotAuthority == MappedAuthority.AUTHORITATIVE_RECEIPT;
        if (mappedLoadedExact && mappedUuid != null && exact.contains(mappedUuid)) {
            if (unverifiedMapped) {
                List<UUID> predecessors = exact.stream()
                        .filter(uuid -> !mappedUuid.equals(uuid))
                        .toList();
                if (authoritativeSnapshot) {
                    return unverifiedMappedStateUnchanged
                            ? new Decision(Action.SPAWN_FRESH, null, exact, true)
                            : new Decision(Action.DEFER_CONFLICT, mappedUuid, List.of(), false);
                }
                if (exactSnapshot) {
                    return new Decision(Action.DEFER_CONFLICT, mappedUuid, List.of(), false);
                }
                if (predecessors.isEmpty()) {
                    return new Decision(Action.KEEP_MAPPED, mappedUuid, List.of(), false);
                }
                // Provenance retains the fallback baseline, but not the exact displaced body UUID.
                // A sole alternate can still be an older historical clone, so count/order cannot
                // authorize adopting it or deleting the fallback.
                return new Decision(Action.DEFER_CONFLICT, mappedUuid, List.of(), false);
            }
            return new Decision(
                    Action.KEEP_MAPPED,
                    mappedUuid,
                    exact.stream().filter(uuid -> !mappedUuid.equals(uuid)).toList(),
                    exactSnapshot);
        }
        if (mappedUuid != null) {
            if (!exact.isEmpty()) {
                // The mapped body is unresolved, not absent. Loaded alternates cannot supersede that
                // receipt merely because they are observable, regardless of map provenance.
                return new Decision(Action.DEFER_CONFLICT, mappedUuid, List.of(), false);
            }
            // A retained state snapshot must not respawn over an unloaded mapped body. Wait for the
            // mapping to resolve; model-feedback retries live in a separate durable note slot.
            return new Decision(Action.DEFER_UNRESOLVED, mappedUuid, List.of(), false);
        }
        if (authoritativeSnapshot) {
            return new Decision(Action.SPAWN_FRESH, null, exact, true);
        }
        if (exactSnapshot && !exact.isEmpty()) {
            return new Decision(Action.DEFER_CONFLICT, mappedUuid, List.of(), false);
        }
        if (exactSnapshot) {
            return new Decision(Action.SPAWN_FRESH, null, List.of(), true);
        }
        if (exact.size() > 1) {
            // Stable identity proves these bodies belong to the same logical character, not which
            // inventory is newest. Proximity/UUID ordering is never destructive freshness authority.
            return new Decision(Action.DEFER_CONFLICT, null, List.of(), false);
        }
        if (exact.size() == 1) {
            UUID adopted = exact.get(0);
            return new Decision(
                    Action.ADOPT_LOADED,
                    adopted,
                    List.of(),
                    false);
        }
        return new Decision(Action.SPAWN_FRESH, null, List.of(), false);
    }

    /**
     * Explicit terminal saved-target fallback. This is intentionally narrower than ordinary
     * absence: the mapped UUID must still be unresolved, with no loaded exact identity or exact
     * snapshot competing for authority, and the caller must have independently installed the
     * matching receipt/attempt fence. The unresolved mapped UUID remains an input to this decision
     * so a later identity observation can reconcile it as an extra rather than treating it as absent.
     */
    static Decision decideTerminalReturnFallback(
            UUID mappedUuid,
            boolean mappedLoadedExact,
            boolean exactSnapshot,
            List<UUID> sortedExactMatches,
            boolean authorized) {
        List<UUID> exact = sortedExactMatches == null
                ? List.of()
                : List.copyOf(new LinkedHashSet<>(sortedExactMatches));
        if (authorized
                && mappedUuid != null
                && !mappedLoadedExact
                && !exactSnapshot
                && exact.isEmpty()) {
            return new Decision(Action.SPAWN_FRESH, null, List.of(), false);
        }
        return decide(
                mappedUuid,
                mappedLoadedExact,
                exactSnapshot,
                exact,
                MappedAuthority.AUTHORITATIVE_RECEIPT,
                true,
                MappedAuthority.AUTHORITATIVE_RECEIPT);
    }

    /**
     * Death-specific precedence. A mapped, exact dying entity owns its post-death inventory semantics,
     * so it is replaced from that state and any historical live copies are retired only after success.
     * A noncanonical dying duplicate has no such authority and falls through to the normal live/snapshot
     * reconciliation rules.
     */
    static Decision decideAfterDeath(
            UUID mappedUuid,
            UUID dyingUuid,
            boolean dyingIdentityExact,
            boolean mappedLoadedExact,
            boolean exactSnapshot,
            List<UUID> sortedExactMatches) {
        return decideAfterDeath(
                mappedUuid,
                dyingUuid,
                dyingIdentityExact,
                mappedLoadedExact,
                exactSnapshot,
                sortedExactMatches,
                MappedAuthority.AUTHORITATIVE_RECEIPT,
                true,
                MappedAuthority.AUTHORITATIVE_RECEIPT);
    }

    static Decision decideAfterDeath(
            UUID mappedUuid,
            UUID dyingUuid,
            boolean dyingIdentityExact,
            boolean mappedLoadedExact,
            boolean exactSnapshot,
            List<UUID> sortedExactMatches,
            MappedAuthority mappedAuthority,
            boolean unverifiedMappedStateUnchanged) {
        return decideAfterDeath(
                mappedUuid,
                dyingUuid,
                dyingIdentityExact,
                mappedLoadedExact,
                exactSnapshot,
                sortedExactMatches,
                mappedAuthority,
                unverifiedMappedStateUnchanged,
                MappedAuthority.AUTHORITATIVE_RECEIPT);
    }

    static Decision decideAfterDeath(
            UUID mappedUuid,
            UUID dyingUuid,
            boolean dyingIdentityExact,
            boolean mappedLoadedExact,
            boolean exactSnapshot,
            List<UUID> sortedExactMatches,
            MappedAuthority mappedAuthority,
            boolean unverifiedMappedStateUnchanged,
            MappedAuthority snapshotAuthority) {
        List<UUID> exact = sortedExactMatches == null
                ? List.of()
                : List.copyOf(new LinkedHashSet<>(sortedExactMatches));
        if (dyingIdentityExact && mappedUuid != null && mappedUuid.equals(dyingUuid)) {
            List<UUID> safeDiscards = mappedAuthority == MappedAuthority.AUTHORITATIVE_RECEIPT
                    ? exact : List.of();
            return new Decision(Action.SPAWN_FRESH, null, safeDiscards, exactSnapshot);
        }
        return decide(
                mappedUuid,
                mappedLoadedExact,
                exactSnapshot,
                exact,
                mappedAuthority,
                unverifiedMappedStateUnchanged,
                snapshotAuthority);
    }

    static boolean mayUseDyingState(
            UUID mappedUuid,
            UUID dyingUuid,
            boolean dyingIdentityExact,
            Decision decision) {
        return decision != null
                && decision.action() == Action.SPAWN_FRESH
                && dyingIdentityExact
                && mappedUuid != null
                && mappedUuid.equals(dyingUuid);
    }

    static boolean deathSpawnAuthorized(Decision decision, boolean authoritativeStateReady) {
        return decision != null
                && (decision.action() != Action.SPAWN_FRESH || authoritativeStateReady);
    }

    static boolean authoritativeSnapshotMayOverrideDyingState(
            MappedAuthority mappedAuthority,
            MappedAuthority snapshotAuthority,
            boolean unverifiedMappedStateUnchanged) {
        return mappedAuthority != MappedAuthority.AUTHORITATIVE_RECEIPT
                && snapshotAuthority == MappedAuthority.AUTHORITATIVE_RECEIPT
                && unverifiedMappedStateUnchanged;
    }

    static Completion complete(Decision decision, CanonicalReceipt receipt) {
        Objects.requireNonNull(decision, "decision");
        if (receipt == null || !receipt.ready()) {
            return new Completion(false, false, List.of());
        }
        return new Completion(
                true,
                decision.consumeExactSnapshot(),
                decision.discardAfterSuccess());
    }

    /** Successful canonicals always get a bounded observation pass; policy still gates every discard. */
    static boolean mayScheduleIdentityObservation(Decision decision) {
        return decision != null
                && decision.action() != Action.DEFER_UNRESOLVED
                && decision.action() != Action.DEFER_CONFLICT;
    }

    static boolean snapshotIdentityMatches(
            UUID requestedOwnerUuid,
            String requestedCharacterId,
            UUID snapshotOwnerUuid,
            String snapshotCharacterId) {
        return requestedOwnerUuid != null
                && requestedOwnerUuid.equals(snapshotOwnerUuid)
                && requestedCharacterId != null
                && !requestedCharacterId.isBlank()
                && requestedCharacterId.equals(snapshotCharacterId);
    }

    static boolean matches(
            UUID requestedOwnerUuid,
            String requestedCharacterId,
            Candidate candidate) {
        return candidate != null
                && candidate.alive()
                && !candidate.removed()
                && requestedOwnerUuid != null
                && requestedOwnerUuid.equals(candidate.ownerUuid())
                && requestedCharacterId != null
                && !requestedCharacterId.isBlank()
                && requestedCharacterId.equals(candidate.characterId());
    }

    static UUID ownerUuidForStorage(UUID attachedOwnerUuid, UUID cachedOwnerUuid) {
        return attachedOwnerUuid != null ? attachedOwnerUuid : cachedOwnerUuid;
    }

    static boolean shouldPersistInventoryForRemoval(boolean killed, boolean discarded) {
        return !killed && !discarded;
    }

    static boolean shouldPersistCanonicalInventoryForRemoval(
            boolean killed, boolean discarded, boolean exactMappedAuthority) {
        return shouldPersistInventoryForRemoval(killed, discarded)
                && exactMappedAuthority;
    }

    static boolean shouldQuarantineNoncanonicalDeath(
            boolean exactIdentity, boolean mappedAuthority, boolean stateReady) {
        return exactIdentity && !mappedAuthority && stateReady;
    }

    static boolean terminalCleanupAuthorized(
            boolean preserveForManualSummon, boolean snapshotReady) {
        return !preserveForManualSummon || snapshotReady;
    }

    private static double finiteDistance(double value) {
        return Double.isFinite(value) && value >= 0.0D
                ? value
                : Double.POSITIVE_INFINITY;
    }
}
