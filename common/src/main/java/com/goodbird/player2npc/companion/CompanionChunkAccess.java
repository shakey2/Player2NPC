package com.goodbird.player2npc.companion;

import com.player2.playerengine.chunkloading.CompanionChunkHolds;
import com.player2.playerengine.player2api.Character;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Which companions may hold or wake chunks. {@link CompanionActivityGate} knows about an offline owner and a
 * disconnect by hand. This class adds what it can't know: a companion that a join dropped, or whose data was deleted,
 * may not. An unloaded body isn't told about either.
 *
 * <p>The owner's next Connect withdraws that, or a later join that keeps the companion. By itself this allows nothing:
 * from then on only the body that {@link CompanionManager} accepted last may, whatever work of the manager brought it
 * and however long that took. {@link CompanionController} hears the acceptance. The manager's map alone proves nothing.
 * It keeps an unloaded body of a dropped or deleted companion, and it names a body that the manager found before the
 * manager tries to move it. An old body can also load again at any time, with the same UUID and a new controller.
 *
 * <p>In memory and per server: the engine's memory of unloaded bodies doesn't outlive the server either. Server
 * thread only.
 */
public final class CompanionChunkAccess {
    /** Bounds the memory per owner. Over the limit, a companion is denied until the next Connect or join. */
    static final int MAX_CHARACTERS = 256;

    private static final Map<MinecraftServer, Map<UUID, OwnerAccess>> SERVERS = new WeakHashMap<>();
    private static Connect connect;

    private enum Rule { DENIED, ANY_BODY, ACCEPTED_BODY }

    /** The body is null until the manager accepts one. */
    private record Access(Rule rule, UUID body) {
        static final Access DENIED = new Access(Rule.DENIED, null);
        static final Access ANY_BODY = new Access(Rule.ANY_BODY, null);
        static final Access NEXT_ACCEPTED = new Access(Rule.ACCEPTED_BODY, null);
    }

    /** The owner's Connect that is running now, and whether its companion was denied before. */
    private record Connect(MinecraftServer server, UUID ownerUuid, String characterId, boolean denied) {
    }

    private static final class OwnerAccess {
        /**
         * A join or a delete-all settled the whole set, so a character that isn't listed is denied. The join step
         * dismisses companions by name, and their character ids aren't known there.
         */
        private boolean settled;
        /** Oldest change first. */
        private Map<String, Access> characters = new LinkedHashMap<>();

        Access get(String characterId) {
            return characters.getOrDefault(characterId, settled ? Access.DENIED : Access.ANY_BODY);
        }

        boolean denied(String characterId) {
            return get(characterId).rule() == Rule.DENIED;
        }

        void put(String characterId, Access access) {
            characters.remove(characterId);
            characters.put(characterId, access);
            settled |= characters.size() > MAX_CHARACTERS;
            if (settled) {
                characters.values().removeIf(Access.DENIED::equals);
            }
            if (characters.size() > MAX_CHARACTERS) {
                characters.remove(characters.keySet().iterator().next());
            }
        }

        void withdrawDenial(String characterId) {
            if (denied(characterId)) {
                put(characterId, Access.NEXT_ACCEPTED);
            }
        }

        void allowOnly(Collection<String> characterIds) {
            Map<String, Access> kept = new LinkedHashMap<>();
            for (String characterId : characterIds) {
                kept.put(characterId, denied(characterId) ? Access.NEXT_ACCEPTED : get(characterId));
            }
            characters = new LinkedHashMap<>();
            settled = true;
            kept.forEach(this::put);
        }

        /** A denied companion stays denied, and one that was never denied needs no single body. */
        void accept(String characterId, UUID bodyUuid) {
            Access current = get(characterId);
            if (current.rule() == Rule.ACCEPTED_BODY && !bodyUuid.equals(current.body())) {
                put(characterId, new Access(Rule.ACCEPTED_BODY, bodyUuid));
            }
        }
    }

    private CompanionChunkAccess() {
    }

    /** The engine's question about one body. Its owner and character may be unknown (null); then the answer is no. */
    public static boolean mayHold(MinecraftServer server, UUID ownerUuid, String characterId, UUID bodyUuid) {
        if (CompanionActivityGate.decide(server, ownerUuid, characterId) != CompanionActivityGate.Decision.ACTIVE) {
            return false;
        }
        OwnerAccess access = recorded(server, ownerUuid);
        if (access == null) {
            return true;
        }
        Access allowed = access.get(characterId);
        return switch (allowed.rule()) {
            case DENIED -> false;
            case ANY_BODY -> true;
            case ACCEPTED_BODY -> bodyUuid != null && bodyUuid.equals(allowed.body())
                    && isMapped(server, ownerUuid, bodyUuid);
        };
    }

    /**
     * The map's keys are names, which two characters can share. Its values can't mislead: a body never changes its
     * character, and the engine asks with the body's own character.
     */
    private static boolean isMapped(MinecraftServer server, UUID ownerUuid, UUID bodyUuid) {
        ServerPlayer owner = server.getPlayerList().getPlayer(ownerUuid);
        return owner != null && CompanionManager.get(owner).getCompanionMap().containsValue(bodyUuid);
    }

    /** The join step keeps and summons these characters and dismisses every other companion of the owner. */
    static void joined(MinecraftServer server, UUID ownerUuid, Collection<String> keptCharacterIds) {
        access(server, ownerUuid).allowOnly(keptCharacterIds);
    }

    /** The data is gone, and the engine forgets an unloaded body of it. */
    static void deleted(MinecraftServer server, UUID ownerUuid, String characterId) {
        access(server, ownerUuid).put(characterId, Access.DENIED);
        CompanionChunkHolds.forgetUnloaded(server, ownerUuid, characterId);
    }

    /** Also covers companions that had nothing saved yet. */
    static void allDeleted(MinecraftServer server, UUID ownerUuid) {
        access(server, ownerUuid).allowOnly(List.of());
        CompanionChunkHolds.forgetUnloaded(server, ownerUuid, null);
    }

    /** Runs the owner's own summon of this character. It withdraws a denial if it passes the manager's checks. */
    public static void ownerSummon(ServerPlayer owner, Character character, Runnable summon) {
        String characterId = CompanionSpawnPolicy.characterIdOrEmpty(character);
        OwnerAccess access = recorded(owner.getServer(), owner.getUUID());
        Connect outer = connect;
        connect = new Connect(owner.getServer(), owner.getUUID(), characterId,
                access != null && access.denied(characterId));
        try {
            summon.run();
        } finally {
            connect = outer;
        }
    }

    /**
     * The manager checked a summon. Its background retries and automatic restores run the same check, some of them
     * inside a Connect. Only a check for the requested companion counts. The last one is the request's own, so a
     * refusal also takes back what an earlier check in the same request withdrew.
     */
    static void summonChecked(MinecraftServer server, UUID ownerUuid, String characterId, boolean passed) {
        if (connect == null || !connect.denied() || connect.server() != server
                || !connect.ownerUuid().equals(ownerUuid) || !connect.characterId().equals(characterId)) {
            return;
        }
        if (passed) {
            access(server, ownerUuid).withdrawDenial(characterId);
        } else {
            access(server, ownerUuid).put(characterId, Access.DENIED);
        }
    }

    /** The owner's manager accepted this body as the companion. */
    static void accepted(AutomatoneEntity body, UUID ownerUuid) {
        if (!(body.level() instanceof ServerLevel level) || !body.isAlive()
                || level.getEntity(body.getUUID()) != body) {
            return;
        }
        OwnerAccess access = recorded(level.getServer(), ownerUuid);
        if (access != null && isMapped(level.getServer(), ownerUuid, body.getUUID())) {
            access.accept(CompanionSpawnPolicy.characterIdOrEmpty(body.character), body.getUUID());
        }
    }

    /** Null as long as nothing was denied or settled for this owner. */
    private static OwnerAccess recorded(MinecraftServer server, UUID ownerUuid) {
        Map<UUID, OwnerAccess> owners = SERVERS.get(server);
        return owners == null ? null : owners.get(ownerUuid);
    }

    private static OwnerAccess access(MinecraftServer server, UUID ownerUuid) {
        return SERVERS.computeIfAbsent(server, ignored -> new HashMap<>())
                .computeIfAbsent(ownerUuid, ignored -> new OwnerAccess());
    }
}
