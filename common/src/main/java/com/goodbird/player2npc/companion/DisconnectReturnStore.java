package com.goodbird.player2npc.companion;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * Server-thread owner-data store for disconnect-return receipts and notices.
 * Generic save/clone callers use {@link #copyRawFeatureTags(CompoundTag, CompoundTag)} only; that
 * operation intentionally treats both feature roots as opaque NBT.
 */
public final class DisconnectReturnStore {
    public static final String KEY_DISCONNECT_RETURN_RECEIPTS = "disconnectReturnReceipts";
    public static final String KEY_DISCONNECT_RETURN_NOTICES = "disconnectReturnNotices";
    public static final int MAX_NOTICES = DisconnectReturnReceiptCodec.MAX_RECEIPTS;

    private final UUID ownerUuid;
    private final Map<String, DisconnectReturnReceipt> receipts = new LinkedHashMap<>();
    private final Map<String, DisconnectReturnNotice> notices = new LinkedHashMap<>();
    private CompoundTag rawReceipts = new CompoundTag();
    private CompoundTag rawNotices = new CompoundTag();
    private boolean dirty;

    /** Complete Java-side checkpoint used by the manager's detached owner-data transaction. */
    public record StateSnapshot(
            Map<String, DisconnectReturnReceipt> receipts,
            Map<String, DisconnectReturnNotice> notices,
            CompoundTag rawReceipts,
            CompoundTag rawNotices,
            boolean dirty) {
        public StateSnapshot {
            receipts = Map.copyOf(receipts == null ? Map.of() : receipts);
            notices = Map.copyOf(notices == null ? Map.of() : notices);
            rawReceipts = rawReceipts == null ? new CompoundTag() : rawReceipts.copy();
            rawNotices = rawNotices == null ? new CompoundTag() : rawNotices.copy();
        }
    }

    public record Claim(
            String stableCharacterId,
            UUID receiptId,
            UUID attemptGeneration,
            CompanionRestoreContext.RestoreTrigger trigger,
            long ownerConnectionEpoch) {
        public Claim {
            if (stableCharacterId == null || receiptId == null || attemptGeneration == null
                    || trigger == null) {
                throw new IllegalArgumentException("Incomplete disconnect-return claim");
            }
        }
    }

    public DisconnectReturnStore(UUID ownerUuid) {
        this.ownerUuid = ownerUuid;
    }

    public UUID ownerUuid() {
        return ownerUuid;
    }

    public Map<String, DisconnectReturnReceipt> receipts() {
        return Map.copyOf(receipts);
    }

    public Map<String, DisconnectReturnNotice> notices() {
        return Map.copyOf(notices);
    }

    public StateSnapshot snapshot() {
        return new StateSnapshot(receipts, notices, rawReceipts, rawNotices, dirty);
    }

    public void restore(StateSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        receipts.clear();
        receipts.putAll(snapshot.receipts());
        notices.clear();
        notices.putAll(snapshot.notices());
        rawReceipts = snapshot.rawReceipts().copy();
        rawNotices = snapshot.rawNotices().copy();
        dirty = snapshot.dirty();
    }

    public Optional<DisconnectReturnReceipt> receipt(String characterId) {
        return Optional.ofNullable(receipts.get(characterId));
    }

    public Optional<DisconnectReturnNotice> notice(String characterId) {
        return Optional.ofNullable(notices.get(characterId));
    }

    public static DisconnectReturnStore load(CompoundTag ownerData, UUID ownerUuid) {
        DisconnectReturnStore store = new DisconnectReturnStore(ownerUuid);
        if (ownerData == null || ownerUuid == null) {
            return store;
        }
        store.receipts.putAll(DisconnectReturnReceiptCodec.decodeMap(
                ownerData.getCompound(KEY_DISCONNECT_RETURN_RECEIPTS), ownerUuid));
        CompoundTag noticeTag = ownerData.getCompound(KEY_DISCONNECT_RETURN_NOTICES);
        store.rawReceipts = ownerData.contains(KEY_DISCONNECT_RETURN_RECEIPTS, 10)
                ? ownerData.getCompound(KEY_DISCONNECT_RETURN_RECEIPTS).copy() : new CompoundTag();
        store.rawNotices = ownerData.contains(KEY_DISCONNECT_RETURN_NOTICES, 10)
                ? noticeTag.copy() : new CompoundTag();
        int count = 0;
        for (String key : noticeTag.getAllKeys()) {
            if (++count > MAX_NOTICES || !noticeTag.contains(key, 10)) {
                break;
            }
            DisconnectReturnNotice.decode(noticeTag.getCompound(key), ownerUuid, key)
                    .ifPresent(notice -> store.notices.put(key, notice));
        }
        return store;
    }

    /** Replaces only the receipt for a character. Invalid input leaves the previous receipt intact. */
    public boolean capture(DisconnectReturnReceipt receipt) {
        if (receipt == null || !ownerUuid.equals(receipt.ownerUuid())) {
            return false;
        }
        DisconnectReturnReceipt prior = receipts.get(receipt.stableCharacterId());
        if (prior != null && prior.eligibility() == DisconnectReturnReceipt.Eligibility.MANUAL_ONLY
                && receipt.eligibility() == DisconnectReturnReceipt.Eligibility.AUTO_JOIN
                && !prior.receiptId().equals(receipt.receiptId())) {
            return false;
        }
        receipts.put(receipt.stableCharacterId(), receipt);
        dirty = true;
        return true;
    }

    public boolean captureIfSameGeneration(
            DisconnectReturnReceipt receipt, UUID expectedGeneration) {
        return receipt != null && expectedGeneration != null
                && expectedGeneration.equals(receipt.receiptId()) && capture(receipt);
    }

    public Optional<Claim> claim(CompanionRestoreContext context) {
        if (context == null || !context.canInspectReceipt()) {
            return Optional.empty();
        }
        UUID receiptId = context.receiptId();
        if (receiptId == null) {
            return Optional.empty();
        }
        DisconnectReturnReceipt receipt = receipts.get(context.stableCharacterId());
        if (receipt == null || !receipt.receiptId().equals(receiptId)
                || !DisconnectReturnPolicy.canClaim(receipt, context, context.configEnabled())) {
            return Optional.empty();
        }
        return Optional.of(new Claim(
                context.stableCharacterId(), receipt.receiptId(), context.attemptGeneration(),
                context.trigger(), context.ownerConnectionEpoch()));
    }

    public boolean consume(Claim claim) {
        if (claim == null) {
            return false;
        }
        DisconnectReturnReceipt current = receipts.get(claim.stableCharacterId());
        if (current == null || !current.receiptId().equals(claim.receiptId())) {
            return false;
        }
        receipts.remove(claim.stableCharacterId());
        dirty = true;
        return true;
    }

    public void putNotice(DisconnectReturnNotice notice) {
        if (notice != null && ownerUuid.equals(notice.ownerUuid())) {
            notices.put(notice.stableCharacterId(), notice);
            dirty = true;
        }
    }

    public boolean acknowledgePlayer(String characterId) {
        DisconnectReturnNotice notice = notices.get(characterId);
        if (notice == null) {
            return false;
        }
        DisconnectReturnNotice updated = notice.acknowledgePlayer();
        if (updated.complete()) {
            notices.remove(characterId);
        } else {
            notices.put(characterId, updated);
        }
        dirty = true;
        return true;
    }

    public boolean acknowledgeModel(String characterId) {
        DisconnectReturnNotice notice = notices.get(characterId);
        if (notice == null) {
            return false;
        }
        DisconnectReturnNotice updated = notice.acknowledgeModel();
        if (updated.complete()) {
            notices.remove(characterId);
        } else {
            notices.put(characterId, updated);
        }
        dirty = true;
        return true;
    }

    public void writeTo(CompoundTag ownerData) {
        if (ownerData == null) {
            return;
        }
        if (!dirty) {
            if (!rawReceipts.isEmpty() || ownerData.contains(KEY_DISCONNECT_RETURN_RECEIPTS, 10)) {
                ownerData.put(KEY_DISCONNECT_RETURN_RECEIPTS, rawReceipts.copy());
            }
            if (!rawNotices.isEmpty() || ownerData.contains(KEY_DISCONNECT_RETURN_NOTICES, 10)) {
                ownerData.put(KEY_DISCONNECT_RETURN_NOTICES, rawNotices.copy());
            }
            return;
        }
        ownerData.put(KEY_DISCONNECT_RETURN_RECEIPTS,
                DisconnectReturnReceiptCodec.encodeMap(receipts));
        CompoundTag encodedNotices = new CompoundTag();
        int count = 0;
        for (Map.Entry<String, DisconnectReturnNotice> entry : notices.entrySet()) {
            if (++count > MAX_NOTICES || entry.getKey() == null || entry.getValue() == null) {
                break;
            }
            encodedNotices.put(entry.getKey(), entry.getValue().encode());
        }
        ownerData.put(KEY_DISCONNECT_RETURN_NOTICES, encodedNotices);
        rawReceipts = ownerData.getCompound(KEY_DISCONNECT_RETURN_RECEIPTS).copy();
        rawNotices = encodedNotices.copy();
        dirty = false;
    }

    /** Opaque pass-through for generic owner save/clone code; no receipt entry is inspected. */
    public static void copyRawFeatureTags(CompoundTag source, CompoundTag destination) {
        if (source == null || destination == null) {
            return;
        }
        copyOpaque(source, destination, KEY_DISCONNECT_RETURN_RECEIPTS);
        copyOpaque(source, destination, KEY_DISCONNECT_RETURN_NOTICES);
    }

    private static void copyOpaque(CompoundTag source, CompoundTag destination, String key) {
        Tag value = source.get(key);
        if (value == null) {
            destination.remove(key);
        } else {
            destination.put(key, value.copy());
        }
    }
}
