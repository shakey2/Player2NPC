package com.goodbird.player2npc.companion;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Deterministic owner-incarnation and owned-NBT transfer checks; no world runtime required. */
public final class CompanionOwnerIncarnationPolicySelfTest {
    private CompanionOwnerIncarnationPolicySelfTest() {
    }

    public static void main(String[] args) {
        runAll();
    }

    public static void runAll() {
        UUID owner = UUID.fromString("00000000-0000-0000-0000-000000000301");
        UUID otherOwner = UUID.fromString("00000000-0000-0000-0000-000000000302");

        require(CompanionOwnerIncarnationPolicy.decide(owner, owner, true, true, true)
                        == CompanionOwnerIncarnationPolicy.Action.KEEP,
                "the same live player object must keep its manager binding");
        require(CompanionOwnerIncarnationPolicy.decide(owner, owner, false, true, true)
                        == CompanionOwnerIncarnationPolicy.Action.REBIND,
                "a current same-UUID replacement object must receive the existing manager");
        require(CompanionOwnerIncarnationPolicy.decide(owner, owner, false, true, false)
                        == CompanionOwnerIncarnationPolicy.Action.IGNORE_STALE,
                "an obsolete same-UUID object must never rebind the manager backward");
        require(CompanionOwnerIncarnationPolicy.decide(owner, owner, false, false, true)
                        == CompanionOwnerIncarnationPolicy.Action.REPLACE_MANAGER,
                "a different server must not inherit the previous world's manager state");
        require(CompanionOwnerIncarnationPolicy.decide(owner, otherOwner, false, true, true)
                        == CompanionOwnerIncarnationPolicy.Action.REPLACE_MANAGER,
                "a different stable owner must never inherit another owner's manager");
        require(CompanionOwnerIncarnationPolicy.exactStableIdentityMatches(
                        owner, owner, "character-a", "character-a"),
                "owner reattachment must accept an independently expected exact stable identity");
        require(!CompanionOwnerIncarnationPolicy.exactStableIdentityMatches(
                        owner, owner, null, "character-a"),
                "a legacy body must not self-authorize reattachment when expected identity is absent");
        require(!CompanionOwnerIncarnationPolicy.exactStableIdentityMatches(
                        owner, owner, "character-a", "character-b"),
                "a same-name body with a different stable character id must be rejected");
        require(!CompanionOwnerIncarnationPolicy.exactStableIdentityMatches(
                        owner, otherOwner, "character-a", "character-a"),
                "a body belonging to another owner must be rejected even when character ids match");
        require(CompanionOwnerIncarnationPolicy.mappedPersistenceCharacterMatches(
                        null, "character-a"),
                "a legacy exact mapped body may save when no independent character id exists yet");
        require(CompanionOwnerIncarnationPolicy.mappedPersistenceCharacterMatches(
                        "character-a", "character-a"),
                "an expected exact character id must authorize its mapped body's unload backup");
        require(!CompanionOwnerIncarnationPolicy.mappedPersistenceCharacterMatches(
                        "character-a", "character-b"),
                "a same-name mapped body with a conflicting expected id must not overwrite storage");

        CompoundTag source = new CompoundTag();
        CompoundTag companions = new CompoundTag();
        companions.putUUID("Maria", UUID.fromString("00000000-0000-0000-0000-000000000303"));
        source.put("companions", companions);
        CompoundTag provenance = new CompoundTag();
        CompoundTag mariaProvenance = new CompoundTag();
        mariaProvenance.putString("source", "DISK_FALLBACK_UNVERIFIED");
        provenance.put("Maria", mariaProvenance);
        source.put("companionCanonicalProvenance", provenance);
        CompoundTag pendingNotes = new CompoundTag();
        CompoundTag mariaNote = new CompoundTag();
        mariaNote.putString("note", "bounded recovery note");
        pendingNotes.put("Maria", mariaNote);
        source.put("companionPendingModelNotes", pendingNotes);
        CompoundTag reportedQuarantines = new CompoundTag();
        String quarantineUuid = "00000000-0000-0000-0000-000000000305";
        reportedQuarantines.putBoolean(quarantineUuid, true);
        source.put("companionReportedQuarantineTombstones", reportedQuarantines);
        CompoundTag destination = new CompoundTag();
        destination.putString("another_mod", "keep");
        destination.put("despawnedCompanions", new CompoundTag());
        CompanionManager.copyOwnedPlayerData(source, destination);
        companions.putUUID("Maria", UUID.fromString("00000000-0000-0000-0000-000000000304"));
        mariaProvenance.putString("source", "AUTHORITATIVE_RECEIPT");
        mariaNote.putString("note", "changed after copy");
        reportedQuarantines.putBoolean(quarantineUuid, false);
        require(destination.getString("another_mod").equals("keep"),
                "owner handoff must not overwrite loader-wide data owned by another mod");
        require(destination.getCompound("companions").getUUID("Maria")
                        .equals(UUID.fromString("00000000-0000-0000-0000-000000000303")),
                "Player2NPC owner data must be deep-copied rather than aliased");
        require(!destination.contains("despawnedCompanions"),
                "an absent authoritative owned key must clear a stale destination value");
        require(destination.getCompound("companionCanonicalProvenance")
                        .getCompound("Maria").getString("source")
                        .equals("DISK_FALLBACK_UNVERIFIED"),
                "unverified canonical provenance must survive owner clone as a deep copy");
        require(destination.getCompound("companionPendingModelNotes")
                        .getCompound("Maria").getString("note")
                        .equals("bounded recovery note"),
                "pending model feedback must survive owner clone without aliasing");
        require(destination.getCompound("companionReportedQuarantineTombstones")
                        .getBoolean(quarantineUuid),
                "one-time quarantine reporting receipts must survive owner clone without aliasing");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
