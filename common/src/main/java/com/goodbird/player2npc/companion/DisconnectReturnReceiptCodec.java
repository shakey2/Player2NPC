package com.goodbird.player2npc.companion;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

/** Strict NBT codec for optional disconnect-return entries. */
public final class DisconnectReturnReceiptCodec {
    public static final String KEY_SCHEMA_VERSION = "schemaVersion";
    public static final String KEY_OWNER_UUID = "ownerUuid";
    public static final String KEY_CHARACTER_ID = "stableCharacterId";
    public static final String KEY_RECEIPT_ID = "receiptId";
    public static final String KEY_SOURCE_ENTITY_UUID = "sourceEntityUuid";
    public static final String KEY_DIMENSION = "dimension";
    public static final String KEY_X = "x";
    public static final String KEY_Y = "y";
    public static final String KEY_Z = "z";
    public static final String KEY_YAW = "yaw";
    public static final String KEY_PITCH = "pitch";
    public static final String KEY_CAPTURE_KIND = "captureKind";
    public static final String KEY_DISCONNECT_CAUSE = "disconnectCause";
    public static final String KEY_ELIGIBILITY = "eligibility";
    public static final int MAX_RECEIPTS = 256;
    public static final int MAX_MAP_KEY_LENGTH = DisconnectReturnReceipt.MAX_CHARACTER_ID_LENGTH;

    private DisconnectReturnReceiptCodec() {
    }

    public static CompoundTag encode(DisconnectReturnReceipt receipt) {
        if (receipt == null) {
            throw new IllegalArgumentException("receipt");
        }
        CompoundTag tag = new CompoundTag();
        tag.putInt(KEY_SCHEMA_VERSION, receipt.schemaVersion());
        tag.putUUID(KEY_OWNER_UUID, receipt.ownerUuid());
        tag.putString(KEY_CHARACTER_ID, receipt.stableCharacterId());
        tag.putUUID(KEY_RECEIPT_ID, receipt.receiptId());
        tag.putUUID(KEY_SOURCE_ENTITY_UUID, receipt.sourceEntityUuid());
        tag.putString(KEY_DIMENSION, receipt.dimension());
        tag.putDouble(KEY_X, receipt.x());
        tag.putDouble(KEY_Y, receipt.y());
        tag.putDouble(KEY_Z, receipt.z());
        if (receipt.yaw() != null) {
            tag.putFloat(KEY_YAW, receipt.yaw());
        }
        if (receipt.pitch() != null) {
            tag.putFloat(KEY_PITCH, receipt.pitch());
        }
        tag.putString(KEY_CAPTURE_KIND, receipt.captureKind().name());
        tag.putString(KEY_DISCONNECT_CAUSE, receipt.disconnectCause().name());
        tag.putString(KEY_ELIGIBILITY, receipt.eligibility().name());
        return tag;
    }

    /** Decodes one entry, returning empty for malformed optional data. */
    public static Optional<DisconnectReturnReceipt> decode(
            CompoundTag tag, UUID expectedOwnerUuid, String mapKey) {
        try {
            if (tag == null || expectedOwnerUuid == null || mapKey == null
                    || mapKey.isBlank() || mapKey.length() > MAX_MAP_KEY_LENGTH
                    || !tag.contains(KEY_SCHEMA_VERSION, 3)
                    || tag.getInt(KEY_SCHEMA_VERSION) != DisconnectReturnReceipt.SCHEMA_VERSION
                    || !tag.hasUUID(KEY_OWNER_UUID)
                    || !expectedOwnerUuid.equals(tag.getUUID(KEY_OWNER_UUID))
                    || !tag.hasUUID(KEY_RECEIPT_ID)
                    || !tag.hasUUID(KEY_SOURCE_ENTITY_UUID)
                    || !tag.contains(KEY_CHARACTER_ID, 8)
                    || !tag.contains(KEY_DIMENSION, 8)
                    || !tag.contains(KEY_X, 6)
                    || !tag.contains(KEY_Y, 6)
                    || !tag.contains(KEY_Z, 6)
                    || !tag.contains(KEY_CAPTURE_KIND, 8)
                    || !tag.contains(KEY_DISCONNECT_CAUSE, 8)
                    || !tag.contains(KEY_ELIGIBILITY, 8)) {
                return Optional.empty();
            }
            String characterId = tag.getString(KEY_CHARACTER_ID);
            if (!mapKey.equals(characterId)) {
                return Optional.empty();
            }
            String dimension = tag.getString(KEY_DIMENSION);
            ResourceLocation parsedDimension = ResourceLocation.tryParse(dimension);
            if (parsedDimension == null || dimension.length() > DisconnectReturnReceipt.MAX_DIMENSION_LENGTH) {
                return Optional.empty();
            }
            Float yaw = tag.contains(KEY_YAW, 5) ? tag.getFloat(KEY_YAW) : null;
            Float pitch = tag.contains(KEY_PITCH, 5) ? tag.getFloat(KEY_PITCH) : null;
            DisconnectReturnReceipt receipt = new DisconnectReturnReceipt(
                    tag.getInt(KEY_SCHEMA_VERSION),
                    expectedOwnerUuid,
                    characterId,
                    tag.getUUID(KEY_RECEIPT_ID),
                    tag.getUUID(KEY_SOURCE_ENTITY_UUID),
                    parsedDimension.toString(),
                    tag.getDouble(KEY_X),
                    tag.getDouble(KEY_Y),
                    tag.getDouble(KEY_Z),
                    yaw,
                    pitch,
                    DisconnectReturnReceipt.CaptureKind.valueOf(tag.getString(KEY_CAPTURE_KIND)),
                    DisconnectReturnReceipt.DisconnectCause.valueOf(tag.getString(KEY_DISCONNECT_CAUSE)),
                    DisconnectReturnReceipt.Eligibility.valueOf(tag.getString(KEY_ELIGIBILITY)));
            return Optional.of(receipt);
        } catch (RuntimeException malformed) {
            return Optional.empty();
        }
    }

    /** Decodes a bounded map, skipping only malformed entries. */
    public static Map<String, DisconnectReturnReceipt> decodeMap(
            CompoundTag map, UUID expectedOwnerUuid) {
        Map<String, DisconnectReturnReceipt> decoded = new LinkedHashMap<>();
        if (map == null || expectedOwnerUuid == null) {
            return decoded;
        }
        int count = 0;
        for (String key : map.getAllKeys()) {
            if (++count > MAX_RECEIPTS) {
                break;
            }
            if (!map.contains(key, 10)) {
                continue;
            }
            decode(map.getCompound(key), expectedOwnerUuid, key)
                    .ifPresent(receipt -> decoded.put(key, receipt));
        }
        return decoded;
    }

    public static CompoundTag encodeMap(Map<String, DisconnectReturnReceipt> receipts) {
        CompoundTag encoded = new CompoundTag();
        if (receipts == null) {
            return encoded;
        }
        int count = 0;
        for (Map.Entry<String, DisconnectReturnReceipt> entry : receipts.entrySet()) {
            if (++count > MAX_RECEIPTS || entry.getKey() == null
                    || entry.getKey().length() > MAX_MAP_KEY_LENGTH
                    || entry.getValue() == null) {
                break;
            }
            encoded.put(entry.getKey(), encode(entry.getValue()));
        }
        return encoded;
    }
}
