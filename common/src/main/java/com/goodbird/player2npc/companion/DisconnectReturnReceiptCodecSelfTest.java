package com.goodbird.player2npc.companion;

import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Deterministic codec and opaque-copy checks; no Minecraft world is required. */
public final class DisconnectReturnReceiptCodecSelfTest {
    private DisconnectReturnReceiptCodecSelfTest() {
    }

    public static void run() {
        UUID owner = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID receiptId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        DisconnectReturnReceipt exact = new DisconnectReturnReceipt(
                owner, "character-1", receiptId,
                UUID.fromString("00000000-0000-0000-0000-000000000003"),
                "minecraft:overworld", 1.25D, 64.0D, -2.5D, 90.0F, 0.0F,
                DisconnectReturnReceipt.CaptureKind.EXACT_LOADED,
                DisconnectReturnReceipt.DisconnectCause.MANUAL_DISCONNECT,
                DisconnectReturnReceipt.Eligibility.MANUAL_ONLY);
        CompoundTag encoded = DisconnectReturnReceiptCodec.encode(exact);
        require(DisconnectReturnReceiptCodec.decode(encoded, owner, "character-1").orElseThrow().equals(exact),
                "exact receipt round-trip");
        CompoundTag coarseTag = encoded.copy();
        coarseTag.putString(DisconnectReturnReceiptCodec.KEY_CAPTURE_KIND,
                DisconnectReturnReceipt.CaptureKind.COARSE_HINT.name());
        DisconnectReturnReceipt coarse = DisconnectReturnReceiptCodec.decode(
                coarseTag, owner, "character-1").orElseThrow();
        require(coarse.isCoarse(), "coarse receipt round-trip");
        CompoundTag malformed = encoded.copy();
        malformed.putDouble(DisconnectReturnReceiptCodec.KEY_X, Double.NaN);
        require(DisconnectReturnReceiptCodec.decode(malformed, owner, "character-1").isEmpty(),
                "non-finite receipt rejected");
        CompoundTag wrongKey = encoded.copy();
        require(DisconnectReturnReceiptCodec.decode(wrongKey, owner, "other").isEmpty(),
                "map-key mismatch rejected");
        CompoundTag map = new CompoundTag();
        map.put("character-1", encoded);
        map.put("bad", malformed);
        Map<String, DisconnectReturnReceipt> decoded =
                DisconnectReturnReceiptCodec.decodeMap(map, owner);
        require(decoded.size() == 1 && decoded.containsKey("character-1"),
                "malformed entry skipped independently");
        CompoundTag source = new CompoundTag();
        source.put("disconnectReturnReceipts", map.copy());
        source.put("disconnectReturnNotices", new CompoundTag());
        CompoundTag destination = new CompoundTag();
        DisconnectReturnStore.copyRawFeatureTags(source, destination);
        require(source.get("disconnectReturnReceipts").equals(destination.get("disconnectReturnReceipts")),
                "opaque receipt copy");
    }

    public static void main(String[] args) {
        run();
    }

    private static void require(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }
}
