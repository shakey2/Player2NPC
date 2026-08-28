package com.goodbird.player2npc.companion;

import java.util.Objects;
import java.util.UUID;

/**
 * Bounded, immutable evidence captured at an eligible disconnect boundary.
 *
 * <p>This record intentionally contains location/provenance only. Exact inventory and controller
 * state continue to live in the existing {@link PersistentDataManager} receipt path.</p>
 */
public record DisconnectReturnReceipt(
        int schemaVersion,
        UUID ownerUuid,
        String stableCharacterId,
        UUID receiptId,
        UUID sourceEntityUuid,
        String dimension,
        double x,
        double y,
        double z,
        Float yaw,
        Float pitch,
        CaptureKind captureKind,
        DisconnectCause disconnectCause,
        Eligibility eligibility) {

    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_CHARACTER_ID_LENGTH = 128;
    public static final int MAX_DIMENSION_LENGTH = 256;

    public enum CaptureKind {
        EXACT_LOADED,
        COARSE_HINT
    }

    public enum DisconnectCause {
        MANUAL_DISCONNECT,
        OWNER_LOGOUT,
        SERVER_STOPPING
    }

    public enum Eligibility {
        MANUAL_ONLY,
        AUTO_JOIN
    }

    public DisconnectReturnReceipt {
        if (schemaVersion != SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported disconnect return schema");
        }
        ownerUuid = Objects.requireNonNull(ownerUuid, "ownerUuid");
        stableCharacterId = bounded(stableCharacterId, MAX_CHARACTER_ID_LENGTH, "stableCharacterId");
        receiptId = Objects.requireNonNull(receiptId, "receiptId");
        sourceEntityUuid = Objects.requireNonNull(sourceEntityUuid, "sourceEntityUuid");
        dimension = bounded(dimension, MAX_DIMENSION_LENGTH, "dimension");
        requireFinite(x, "x");
        requireFinite(y, "y");
        requireFinite(z, "z");
        if (yaw != null) {
            requireFinite(yaw, "yaw");
        }
        if (pitch != null) {
            requireFinite(pitch, "pitch");
        }
        captureKind = Objects.requireNonNull(captureKind, "captureKind");
        disconnectCause = Objects.requireNonNull(disconnectCause, "disconnectCause");
        eligibility = Objects.requireNonNull(eligibility, "eligibility");
        if (disconnectCause == DisconnectCause.MANUAL_DISCONNECT
                && eligibility != Eligibility.MANUAL_ONLY) {
            throw new IllegalArgumentException("Manual disconnect receipts are manual-only");
        }
    }

    public DisconnectReturnReceipt(
            UUID ownerUuid,
            String stableCharacterId,
            UUID receiptId,
            UUID sourceEntityUuid,
            String dimension,
            double x,
            double y,
            double z,
            Float yaw,
            Float pitch,
            CaptureKind captureKind,
            DisconnectCause disconnectCause,
            Eligibility eligibility) {
        this(SCHEMA_VERSION, ownerUuid, stableCharacterId, receiptId, sourceEntityUuid, dimension,
                x, y, z, yaw, pitch, captureKind, disconnectCause, eligibility);
    }

    public boolean isExact() {
        return captureKind == CaptureKind.EXACT_LOADED;
    }

    public boolean isCoarse() {
        return captureKind == CaptureKind.COARSE_HINT;
    }

    public boolean matchesOwnerAndCharacter(UUID owner, String characterId) {
        return ownerUuid.equals(owner) && stableCharacterId.equals(characterId);
    }

    public DisconnectReturnReceipt withCapture(
            CaptureKind kind,
            DisconnectCause cause,
            double newX,
            double newY,
            double newZ,
            Float newYaw,
            Float newPitch) {
        return new DisconnectReturnReceipt(
                schemaVersion, ownerUuid, stableCharacterId, receiptId, sourceEntityUuid, dimension,
                newX, newY, newZ, newYaw, newPitch, kind, cause, eligibility);
    }

    private static String bounded(String value, int max, String name) {
        if (value == null || value.isBlank() || value.length() > max || value.indexOf('\u0000') >= 0) {
            throw new IllegalArgumentException("Invalid " + name);
        }
        return value;
    }

    private static void requireFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Non-finite " + name);
        }
    }

    private static void requireFinite(float value, String name) {
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException("Non-finite " + name);
        }
    }
}
