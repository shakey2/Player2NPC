package com.goodbird.player2npc.companion;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Fixed-code deferred communication for a disconnect-return capture/degradation. */
public record DisconnectReturnNotice(
        int schemaVersion,
        UUID ownerUuid,
        String stableCharacterId,
        UUID returnGenerationId,
        NoticeCode noticeCode,
        boolean playerPending,
        boolean modelPending) {

    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_CHARACTER_ID_LENGTH = DisconnectReturnReceipt.MAX_CHARACTER_ID_LENGTH;

    public enum NoticeCode {
        CAPTURE_UNAVAILABLE_ON_MANUAL,
        CAPTURE_UNAVAILABLE_ON_LOGOUT,
        CAPTURE_UNAVAILABLE_ON_SERVER_STOP,
        DEFERRED_CAPTURE_FAILED,
        SAVED_TARGET_UNAVAILABLE
    }

    public DisconnectReturnNotice {
        if (schemaVersion != SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported notice schema");
        }
        ownerUuid = Objects.requireNonNull(ownerUuid, "ownerUuid");
        if (stableCharacterId == null || stableCharacterId.isBlank()
                || stableCharacterId.length() > MAX_CHARACTER_ID_LENGTH) {
            throw new IllegalArgumentException("Invalid stableCharacterId");
        }
        returnGenerationId = Objects.requireNonNull(returnGenerationId, "returnGenerationId");
        noticeCode = Objects.requireNonNull(noticeCode, "noticeCode");
    }

    public DisconnectReturnNotice(
            UUID ownerUuid,
            String stableCharacterId,
            UUID returnGenerationId,
            NoticeCode noticeCode,
            boolean playerPending,
            boolean modelPending) {
        this(SCHEMA_VERSION, ownerUuid, stableCharacterId, returnGenerationId, noticeCode,
                playerPending, modelPending);
    }

    public DisconnectReturnNotice acknowledgePlayer() {
        return new DisconnectReturnNotice(
                schemaVersion, ownerUuid, stableCharacterId, returnGenerationId,
                noticeCode, false, modelPending);
    }

    public DisconnectReturnNotice acknowledgeModel() {
        return new DisconnectReturnNotice(
                schemaVersion, ownerUuid, stableCharacterId, returnGenerationId,
                noticeCode, playerPending, false);
    }

    public boolean complete() {
        return !playerPending && !modelPending;
    }

    public String playerMessageKey() {
        return switch (noticeCode) {
            case CAPTURE_UNAVAILABLE_ON_MANUAL, CAPTURE_UNAVAILABLE_ON_LOGOUT,
                    CAPTURE_UNAVAILABLE_ON_SERVER_STOP ->
                    "message.player2npc.companion.disconnect_return.capture_failed";
            case DEFERRED_CAPTURE_FAILED ->
                    "message.player2npc.companion.disconnect_return.deferred_capture_failed";
            case SAVED_TARGET_UNAVAILABLE ->
                    "message.player2npc.companion.disconnect_return.fallback";
        };
    }

    /** Curated, bounded model-facing phrase; no diagnostics or NBT are included. */
    public String modelPhrase() {
        return switch (noticeCode) {
            case CAPTURE_UNAVAILABLE_ON_MANUAL ->
                    "Manual disconnect-return capture failed; the companion was kept safe and may be summoned again.";
            case CAPTURE_UNAVAILABLE_ON_LOGOUT ->
                    "Disconnect return capture was unavailable during owner logout; restoration will use the safe owner fallback.";
            case CAPTURE_UNAVAILABLE_ON_SERVER_STOP ->
                    "Disconnect return capture was unavailable during server shutdown; restoration will use the safe owner fallback.";
            case DEFERRED_CAPTURE_FAILED ->
                    "Disconnect return capture remained unavailable after a bounded retry; no companion state was discarded.";
            case SAVED_TARGET_UNAVAILABLE ->
                    "The saved disconnect location was not safe or available, so the companion used the safe owner fallback.";
        };
    }

    public CompoundTag encode() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("schemaVersion", schemaVersion);
        tag.putUUID("ownerUuid", ownerUuid);
        tag.putString("stableCharacterId", stableCharacterId);
        tag.putUUID("returnGenerationId", returnGenerationId);
        tag.putString("noticeCode", noticeCode.name());
        tag.putBoolean("playerPending", playerPending);
        tag.putBoolean("modelPending", modelPending);
        return tag;
    }

    public static java.util.Optional<DisconnectReturnNotice> decode(
            CompoundTag tag, UUID expectedOwner, String mapKey) {
        try {
            if (tag == null || expectedOwner == null || mapKey == null
                    || mapKey.isBlank() || mapKey.length() > MAX_CHARACTER_ID_LENGTH
                    || !tag.contains("schemaVersion", 3)
                    || tag.getInt("schemaVersion") != SCHEMA_VERSION
                    || !tag.hasUUID("ownerUuid") || !expectedOwner.equals(tag.getUUID("ownerUuid"))
                    || !tag.contains("stableCharacterId", 8)
                    || !mapKey.equals(tag.getString("stableCharacterId"))
                    || !tag.hasUUID("returnGenerationId")
                    || !tag.contains("noticeCode", 8)
                    || !tag.contains("playerPending", 1)
                    || !tag.contains("modelPending", 1)) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(new DisconnectReturnNotice(
                    SCHEMA_VERSION,
                    expectedOwner,
                    mapKey,
                    tag.getUUID("returnGenerationId"),
                    NoticeCode.valueOf(tag.getString("noticeCode")),
                    tag.getBoolean("playerPending"),
                    tag.getBoolean("modelPending")));
        } catch (RuntimeException malformed) {
            return java.util.Optional.empty();
        }
    }
}
