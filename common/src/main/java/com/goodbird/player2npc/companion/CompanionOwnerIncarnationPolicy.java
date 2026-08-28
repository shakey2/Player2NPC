package com.goodbird.player2npc.companion;

import java.util.UUID;

/** Pure policy for a UUID-stable owner whose runtime {@code ServerPlayer} object can be replaced. */
final class CompanionOwnerIncarnationPolicy {
    enum Action {
        KEEP,
        REBIND,
        REPLACE_MANAGER,
        IGNORE_STALE
    }

    private CompanionOwnerIncarnationPolicy() {
    }

    static Action decide(
            UUID cachedOwnerUuid,
            UUID incomingOwnerUuid,
            boolean samePlayerObject,
            boolean sameServer,
            boolean incomingIsCurrentPlayer) {
        if (cachedOwnerUuid == null || incomingOwnerUuid == null
                || !cachedOwnerUuid.equals(incomingOwnerUuid) || !sameServer) {
            return Action.REPLACE_MANAGER;
        }
        if (samePlayerObject) {
            return Action.KEEP;
        }
        return incomingIsCurrentPlayer ? Action.REBIND : Action.IGNORE_STALE;
    }

    static boolean exactStableIdentityMatches(
            UUID expectedOwnerUuid,
            UUID bodyOwnerUuid,
            String expectedCharacterId,
            String bodyCharacterId) {
        return expectedOwnerUuid != null
                && expectedOwnerUuid.equals(bodyOwnerUuid)
                && expectedCharacterId != null
                && !expectedCharacterId.isBlank()
                && expectedCharacterId.equals(bodyCharacterId);
    }

    static boolean mappedPersistenceCharacterMatches(
            String expectedCharacterId, String bodyCharacterId) {
        return bodyCharacterId != null
                && !bodyCharacterId.isBlank()
                && (expectedCharacterId == null
                        || expectedCharacterId.equals(bodyCharacterId));
    }
}
