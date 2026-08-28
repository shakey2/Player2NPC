package com.goodbird.player2npc.companion;

import com.player2.playerengine.state.CompanionCharacterId;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Canonical durable owner/character identity for companion experience. */
public record CompanionExperienceKey(UUID ownerUuid, String characterId) {
    public CompanionExperienceKey {
        ownerUuid = Objects.requireNonNull(ownerUuid, "ownerUuid");
        if (characterId == null || CompanionCharacterId.tryParse(characterId).isEmpty()) {
            throw new IllegalArgumentException("invalid companion character id");
        }
        characterId = CompanionCharacterId.of(characterId).value();
    }

    public static Optional<CompanionExperienceKey> tryCreate(UUID ownerUuid, String characterId) {
        if (ownerUuid == null || characterId == null || characterId.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(new CompanionExperienceKey(ownerUuid, characterId));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }
}
