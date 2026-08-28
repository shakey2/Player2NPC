package com.goodbird.player2npc.companion;

import com.goodbird.player2npc.mixins.IEntityPersistentData;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Non-creating, read-only activity gate used by retained companion entities. */
public final class CompanionActivityGate {
    public static final String KEY_MANUAL_DISMISS_BARRIERS = "companionManualDismissBarriers";
    public static final String KEY_BARRIER_OWNER = "ownerUuid";
    public static final String KEY_BARRIER_CHARACTER_ID = "characterId";

    public enum Decision {
        OWNER_OFFLINE,
        MANUAL_DISCONNECTED,
        ACTIVE
    }

    private CompanionActivityGate() {
    }

    public static Decision decide(MinecraftServer server, UUID ownerUuid, String stableCharacterId) {
        if (server == null || ownerUuid == null || stableCharacterId == null || stableCharacterId.isBlank()) {
            return Decision.OWNER_OFFLINE;
        }
        ServerPlayer owner = server.getPlayerList().getPlayer(ownerUuid);
        if (owner == null) {
            return Decision.OWNER_OFFLINE;
        }
        if (hasManualBarrier(owner, stableCharacterId)) {
            return Decision.MANUAL_DISCONNECTED;
        }
        return Decision.ACTIVE;
    }

    public static boolean isQuiescent(Decision decision) {
        return decision == Decision.OWNER_OFFLINE || decision == Decision.MANUAL_DISCONNECTED;
    }

    public static Decision decideOnline(boolean manualBarrierPresent) {
        return manualBarrierPresent ? Decision.MANUAL_DISCONNECTED : Decision.ACTIVE;
    }

    private static boolean hasManualBarrier(ServerPlayer owner, String stableCharacterId) {
        if (!(owner instanceof IEntityPersistentData persistent)) {
            return false;
        }
        CompoundTag barriers = persistent.getPersistentData().getCompound(KEY_MANUAL_DISMISS_BARRIERS);
        for (String key : barriers.getAllKeys()) {
            if (!barriers.contains(key, 10)) {
                continue;
            }
            CompoundTag barrier = barriers.getCompound(key);
            if (barrier.hasUUID(KEY_BARRIER_OWNER)
                    && owner.getUUID().equals(barrier.getUUID(KEY_BARRIER_OWNER))
                    && barrier.contains(KEY_BARRIER_CHARACTER_ID, 8)
                    && stableCharacterId.equals(barrier.getString(KEY_BARRIER_CHARACTER_ID))) {
                return true;
            }
        }
        return false;
    }
}
