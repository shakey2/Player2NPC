package com.goodbird.player2npc.companion;

import com.goodbird.player2npc.Player2NPC;
import com.goodbird.player2npc.mixins.IEntityPersistentData;
import com.goodbird.player2npc.network.AutomatoneSpawnRequestPacket;
import com.mojang.authlib.GameProfile;
import com.player2.playerengine.PlayerEngineController;
import com.player2.playerengine.automaton.utils.accessor.ServerChunkManagerAccessor;
import com.player2.playerengine.chunkloading.CompanionChunkHolds;
import com.player2.playerengine.chunkloading.TicketClock;
import com.player2.playerengine.player2api.Character;
import com.player2.playerengine.player2api.config.Player2ServerConfigHolder;
import com.player2.playerengine.player2api.utils.CharacterUtils;
import com.player2.playerengine.state.CompanionCharacterId;
import com.player2.playerengine.state.CompanionDefaultStateAuthorization;
import com.player2.playerengine.state.CompanionDefaultStateServiceRegistry;
import com.player2.playerengine.trackers.SimpleChunkTracker;
import dev.architectury.networking.NetworkManager;
import dev.architectury.registry.registries.RegistrySupplier;
import dev.architectury.utils.Env;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.SystemReport;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.RandomSource;
import net.minecraft.util.debugchart.SampleLogger;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import sun.misc.Unsafe;

/**
 * Which companions may hold or wake chunks after a join, a deletion and a summon. Everything between the owner's
 * action and the ticket is the real code: {@link CompanionManager}'s join step with the join filter, the delete
 * operations on a temporary world folder, the Connect packet's handler with the summon check, the registered host,
 * the engine's manager and its ledger. Faked: the server, its two dimensions with their ticket stores, and the bodies
 * that the manager needn't recognise. Not run, because they need a game or the network: the request for the assigned
 * characters (the list is put in), the constructor of a controller, and the loading and unloading of chunks with their
 * entities.
 *
 * <p>The spawn, move, reload, return and respawn cases run the real manager from Connect to its acceptance: it
 * teleports a real {@link AutomatoneEntity}, or creates one, loads its state, adds it and reads it back, and then calls
 * the real {@link CompanionController}, which reports the body. In the others {@link Scene#accept} maps the body and
 * makes that call.
 */
public final class CompanionChunkAccessSelfTest {
    /** More than the engine's one-second eligibility check plus the time to fill or drain a default area. */
    private static final int SETTLE = 60;
    private static final Character ALPHA = character("alpha", "Alpha");
    private static final Character BETA = character("beta", "Beta");
    private static final Character GAMMA = character("gamma", "Gamma");

    private interface Member {
        void run() throws Exception;
    }

    private CompanionChunkAccessSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Player2NPC.registerChunkHost();
        // The mod's own type can't be registered offline. Only its size and attributes are used here.
        @SuppressWarnings("unchecked")
        RegistrySupplier<EntityType<AutomatoneEntity>> type = (RegistrySupplier<EntityType<AutomatoneEntity>>)
                Proxy.newProxyInstance(CompanionChunkAccessSelfTest.class.getClassLoader(),
                        new Class<?>[] {RegistrySupplier.class}, (proxy, method, arguments) -> EntityType.ZOMBIE);
        Player2NPC.AUTOMATONE = type;
        AssertionError failures = new AssertionError("Companion chunk access self-test failed");
        run(failures, "new, never saved", CompanionChunkAccessSelfTest::neverSaved);
        run(failures, "still assigned at join", CompanionChunkAccessSelfTest::stillAssigned);
        run(failures, "H1 not assigned at join, unloaded", CompanionChunkAccessSelfTest::unassignedUnloaded);
        run(failures, "H1 not assigned at join, loaded", CompanionChunkAccessSelfTest::unassignedLoaded);
        run(failures, "H1 banned, nothing left of the list", CompanionChunkAccessSelfTest::bannedAtJoin);
        run(failures, "H1 over the limit", CompanionChunkAccessSelfTest::overLimitAtJoin);
        run(failures, "H1 dropped while its wake is under way", CompanionChunkAccessSelfTest::droppedWhileWaking);
        run(failures, "join list empty from the start", CompanionChunkAccessSelfTest::emptyJoinList);
        run(failures, "H2 deleted, folder never seen", CompanionChunkAccessSelfTest::deletedUnseen);
        run(failures, "H2 deleted, folder seen", CompanionChunkAccessSelfTest::deletedSeen);
        run(failures, "deleted without a folder", CompanionChunkAccessSelfTest::deletedNeverSaved);
        run(failures, "delete-all", CompanionChunkAccessSelfTest::deletedAll);
        run(failures, "deletion refused", CompanionChunkAccessSelfTest::deletionRefused);
        run(failures, "deletion failed", CompanionChunkAccessSelfTest::deletionFailed);
        run(failures, "H2 summoned again after deletion", CompanionChunkAccessSelfTest::summonedAfterDeletion);
        run(failures, "old body after deletion and summon", CompanionChunkAccessSelfTest::oldBodyStaysAsleep);
        run(failures, "H1 old body loads again after its replacement", CompanionChunkAccessSelfTest::oldBodyLoadsAgain);
        run(failures, "replacement replaced", CompanionChunkAccessSelfTest::replacementReplaced);
        run(failures, "kept by a later join", CompanionChunkAccessSelfTest::keptByLaterJoin);
        for (SpawnFault fault : SpawnFault.values()) {
            run(failures, "H2 spawn fails: " + fault, () -> spawnFails(fault));
        }
        run(failures, "spawn succeeds", CompanionChunkAccessSelfTest::spawnSucceeds);
        run(failures, "reload succeeds later", CompanionChunkAccessSelfTest::reloadSucceeds);
        run(failures, "reload never succeeds", CompanionChunkAccessSelfTest::reloadNeverSucceeds);
        for (SpawnFault fault : SpawnFault.values()) {
            for (Loss loss : Loss.values()) {
                for (Arrival arrival : Arrival.values()) {
                    String name = fault + ", lost by " + loss + ", " + arrival;
                    run(failures, "move between dimensions fails: " + name, () -> moveFails(fault, loss, arrival));
                    for (int wait : new int[] {0, 700}) {
                        run(failures, "move fails, then a respawn after " + wait + " ticks: " + name,
                                () -> respawnAfterFailedMove(fault, loss, arrival, wait));
                    }
                }
            }
            run(failures, "adopted, then the move fails: " + fault, () -> adoptedMoveFails(fault, false));
            run(failures, "old body adopted after its replacement, then the move fails: " + fault,
                    () -> adoptedMoveFails(fault, true));
        }
        for (Loss loss : Loss.values()) {
            run(failures, "old body loads before the manager decides, lost by " + loss, () -> loadsEarly(loss));
            run(failures, "teleport succeeds, lost by " + loss, () -> teleportSucceeds(loss));
            run(failures, "move between dimensions succeeds, lost by " + loss, () -> moveSucceeds(loss));
            run(failures, "return to a saved position succeeds, lost by " + loss, () -> returnSucceeds(loss));
            run(failures, "return to another dimension succeeds, lost by " + loss, () -> returnElsewhere(loss));
            run(failures, "kept without a move, no saved location, lost by " + loss, () -> keptWithoutMove(loss, false));
            run(failures, "kept without a move, loaded late, lost by " + loss, () -> keptWithoutMove(loss, true));
            for (int wait : new int[] {100, 150}) {
                run(failures, "loaded " + wait + " ticks after the Connect, lost by " + loss,
                        () -> loadedTooLate(loss, wait));
            }
            for (boolean refused : new boolean[] {false, true}) {
                String name = (refused ? "refused Connect" : "no Connect") + ", lost by " + loss;
                run(failures, "automatic respawn, " + name, () -> respawnWithoutConnect(loss, refused));
                run(failures, "background check, " + name, () -> checkedWithoutConnect(loss, refused));
            }
            run(failures, "refused after an earlier check passed, lost by " + loss, () -> refusedAtLast(loss));
            run(failures, "exception before the acceptance, lost by " + loss, () -> failsBefore(loss));
            run(failures, "exception in the binding, lost by " + loss, () -> failsAfter(loss, false));
            run(failures, "exception after the binding, lost by " + loss, () -> failsAfter(loss, true));
        }
        run(failures, "respawn after a death", CompanionChunkAccessSelfTest::respawnAfterDeath);
        run(failures, "two attempts of one owner", CompanionChunkAccessSelfTest::twoCharacters);
        run(failures, "two attempts of two owners", CompanionChunkAccessSelfTest::twoOwners);
        run(failures, "two characters with one name", CompanionChunkAccessSelfTest::sharedName);
        run(failures, "bounded records", CompanionChunkAccessSelfTest::bounded);
        run(failures, "automatic respawn inside a Connect", CompanionChunkAccessSelfTest::nestedRespawn);
        run(failures, "a refused summon and a retry give nothing back", CompanionChunkAccessSelfTest::notASummon);
        run(failures, "offline or disconnected by hand", CompanionChunkAccessSelfTest::offlineOrDisconnected);
        run(failures, "others are not affected", CompanionChunkAccessSelfTest::othersUnaffected);
        if (failures.getSuppressed().length != 0) {
            for (Throwable failure : failures.getSuppressed()) {
                System.out.println("FAILED " + failure.getMessage() + ": " + failure.getCause());
            }
            throw failures;
        }
        System.out.println("CompanionChunkAccessSelfTest: all checks passed");
    }

    private static void run(AssertionError failures, String name, Member member) {
        try {
            member.run();
        } catch (Throwable failure) {
            failures.addSuppressed(new AssertionError(name, failure));
        }
    }

    // ---- Join ----

    private static void neverSaved() throws Exception {
        try (Scene s = new Scene()) {
            s.join();
            s.summon(ALPHA);
            Body body = s.body(ALPHA, 0);
            s.ticks(SETTLE);
            check(s.area(body), "a new companion without a folder holds its area");
            s.unload(body);
            s.ticks(SETTLE);
            check(s.woken(body), "and is woken after its chunk unloaded");
        }
    }

    private static void stillAssigned() throws Exception {
        try (Scene s = new Scene()) {
            Body body = s.dormant(ALPHA, 0);
            s.join(ALPHA, BETA);
            s.ticks(SETTLE);
            check(s.woken(body), "an assigned companion in an unloaded chunk is woken");
        }
    }

    private static void unassignedUnloaded() throws Exception {
        try (Scene s = new Scene()) {
            Body body = s.dormant(ALPHA, 0);
            s.join(BETA);
            s.neverHeld(body, "dropped at join");
            s.summon(ALPHA);
            s.neverHeld(body, "summoned again, but not accepted yet");
            Body arrived = s.companion(ALPHA, body.uuid, 0);
            s.accept(ALPHA, arrived);
            s.ticks(SETTLE);
            check(s.area(arrived), "summoned again by the owner");
            s.unload(arrived);
            s.ticks(SETTLE);
            check(s.woken(arrived), "and woken after its chunk unloaded");
        }
    }

    private static void unassignedLoaded() throws Exception {
        try (Scene s = new Scene()) {
            Body body = s.body(ALPHA, 0);
            s.map(ALPHA, body);
            s.ticks(SETTLE);
            check(s.area(body), "held before the join list arrives");
            s.join(BETA);
            s.ticks(SETTLE);
            check(s.held(body).isEmpty(), "a loaded companion that was dropped drains");
            s.unload(body);
            s.neverHeld(body, "unloaded after it was dropped");
        }
    }

    private static void bannedAtJoin() throws Exception {
        try (Scene s = new Scene()) {
            Body body = s.dormant(ALPHA, 0);
            PermadeathBanStorage.addBan(s.server, s.owner, ALPHA.id());
            s.join(ALPHA);
            s.neverHeld(body, "banned, so the filtered list is empty");
        }
    }

    private static void overLimitAtJoin() throws Exception {
        var config = Player2ServerConfigHolder.get();
        int before = config.getMaxSpawnedCompanionsPerPlayer();
        config.setMaxSpawnedCompanionsPerPlayer(1);
        try (Scene s = new Scene()) {
            Body dropped = s.dormant(ALPHA, 0);
            Body kept = s.dormant(BETA, 1000);
            CompanionLocationTracker.record(kept.uuid, Level.OVERWORLD, new BlockPos(16000, 64, 0));
            s.join(ALPHA, BETA);
            s.neverHeld(dropped, "over the limit");
            check(s.woken(kept), "the companion inside the limit is woken");
        } finally {
            config.setMaxSpawnedCompanionsPerPlayer(before);
        }
    }

    private static void droppedWhileWaking() throws Exception {
        try (Scene s = new Scene()) {
            Body body = s.dormant(ALPHA, 0);
            s.online(true);
            s.ticks(SETTLE);
            check(s.woken(body), "the wake starts before the join list arrives");
            s.join(BETA);
            s.ticks(SETTLE);
            check(s.held(body).isEmpty(), "the wake drains");
            Body arrived = s.body(ALPHA, body.uuid, 0);
            s.neverHeld(arrived, "the body that still arrives");
        }
    }

    private static void emptyJoinList() throws Exception {
        try (Scene s = new Scene()) {
            Body body = s.dormant(ALPHA, 0);
            s.join();
            check(CompanionSpawnPolicy.filterForJoin(s.player, List.of(), s.manager).isEmpty(), "nothing to filter");
            s.ticks(SETTLE);
            check(s.woken(body), "nothing was dismissed, so nothing is revoked");
        }
    }

    // ---- Deletion ----

    private static void deletedUnseen() throws Exception {
        try (Scene s = new Scene()) {
            // The owner is offline while the folder exists, so no eligibility check ever looks at the companion's data.
            Body body = s.dormant(ALPHA, 0);
            s.folder(ALPHA);
            check(CharacterStorageOperations.deleteCharacterData(s.server, s.owner, ALPHA.id()), "deleted");
            s.online(true);
            s.neverHeld(body, "deleted before its folder was seen");
        }
    }

    private static void deletedSeen() throws Exception {
        try (Scene s = new Scene()) {
            s.folder(ALPHA);
            Body body = s.wakingUnloaded(ALPHA, 0);
            check(CharacterStorageOperations.deleteCharacterData(s.server, s.owner, ALPHA.id()), "deleted");
            s.ticks(SETTLE);
            check(s.held(body).isEmpty(), "the wake of a deleted companion drains");
            s.neverHeld(body, "deleted after its folder was seen");
        }
    }

    private static void deletedNeverSaved() throws Exception {
        try (Scene s = new Scene()) {
            Body body = s.wakingUnloaded(ALPHA, 0);
            check(!Files.exists(s.folderPath(ALPHA)), "nothing on disk");
            CharacterStorageOperations.deleteCharacterData(s.server, s.owner, ALPHA.id());
            s.ticks(SETTLE);
            s.neverHeld(body, "deleted without a folder");
        }
    }

    private static void deletedAll() throws Exception {
        try (Scene s = new Scene()) {
            s.folder(ALPHA);
            Body saved = s.wakingUnloaded(ALPHA, 0);
            Body unsaved = s.wakingUnloaded(BETA, 1000);
            CharacterStorageOperations.deleteAllCharacterData(s.server, s.owner);
            s.ticks(SETTLE);
            s.neverHeld(saved, "delete-all, saved");
            s.neverHeld(unsaved, "delete-all, never saved");
            s.join(BETA);
            Body again = s.companion(BETA, UUID.randomUUID(), 2000);
            s.accept(BETA, again);
            s.ticks(SETTLE);
            check(s.area(again), "a companion that the next join summons holds again");
            s.neverHeld(unsaved, "its old body");
            s.neverHeld(saved, "the companion that wasn't summoned again");
        }
    }

    private static void deletionRefused() throws Exception {
        try (Scene s = new Scene()) {
            s.folder(ALPHA);
            Body saved = s.wakingUnloaded(ALPHA, 0);
            Body unsaved = s.wakingUnloaded(BETA, 1000);
            // Enchanting recovery can't converge outside the server thread, so both operations refuse.
            s.server.sameThread = false;
            expectFailure(() -> CharacterStorageOperations.deleteCharacterData(s.server, s.owner, ALPHA.id()));
            expectFailure(() -> CharacterStorageOperations.deleteCharacterData(s.server, s.owner, BETA.id()));
            expectFailure(() -> CharacterStorageOperations.deleteAllCharacterData(s.server, s.owner));
            s.server.sameThread = true;
            s.ticks(SETTLE);
            check(s.woken(saved) && s.woken(unsaved), "a refused deletion changes nothing");
        }
    }

    private static void deletionFailed() throws Exception {
        if (!System.getProperty("os.name").startsWith("Windows")) {
            System.out.println("  deletion failed: SKIPPED, an open file blocks a deletion on Windows only");
            return;
        }
        try (Scene s = new Scene()) {
            Path locked = Files.writeString(s.folder(BETA).resolve("inventory.dat"), "x");
            s.folder(ALPHA);
            Body first = s.wakingUnloaded(ALPHA, 0);
            Body second = s.wakingUnloaded(BETA, 1000);
            try (FileInputStream open = new FileInputStream(locked.toFile())) {
                expectFailure(() -> CharacterStorageOperations.deleteCharacterData(s.server, s.owner, BETA.id()));
                s.ticks(SETTLE);
                check(s.woken(first) && s.woken(second), "a failed deletion changes nothing");
                expectFailure(() -> CharacterStorageOperations.deleteAllCharacterData(s.server, s.owner));
            }
            s.ticks(SETTLE);
            s.neverHeld(first, "deleted before delete-all failed");
            check(s.woken(second), "the companion whose data is still there");
        }
    }

    private static void summonedAfterDeletion() throws Exception {
        try (Scene s = new Scene()) {
            s.folder(ALPHA);
            s.join();
            Body old = s.body(ALPHA, 0);
            s.ticks(SETTLE);
            check(s.area(old), "held, and its folder was seen");
            s.discard(old);
            check(CharacterStorageOperations.deleteCharacterData(s.server, s.owner, ALPHA.id()), "deleted");
            s.summon(ALPHA);
            // The recovery check of a summon leaves a folder with a lock file behind. The answer must not depend on it.
            deleteTree(s.folderPath(ALPHA));
            Body again = s.companion(ALPHA, UUID.randomUUID(), 1000);
            s.accept(ALPHA, again);
            s.ticks(2);
            check(!s.held(again).isEmpty(), "holds at once, without a save");
            s.ticks(SETTLE);
            check(s.area(again), "and gets its whole area");
        }
    }

    private static void oldBodyStaysAsleep() throws Exception {
        // How far the unload got when the data is deleted: known to the engine; known, with the old controller still
        // registered; and not yet seen by the engine.
        for (String unload : new String[] {"seen", "still registered", "not yet seen"}) {
            try (Scene s = new Scene()) {
                s.folder(ALPHA);
                s.join();
                Body old = s.body(ALPHA, 0);
                s.ticks(SETTLE);
                s.unload(old);
                if (unload.equals("still registered")) {
                    PlayerEngineController.staticControllers.put(old.uuid, old.controller);
                }
                if (!unload.equals("not yet seen")) {
                    s.ticks(SETTLE);
                }
                CharacterStorageOperations.deleteCharacterData(s.server, s.owner, ALPHA.id());
                s.summon(ALPHA);
                Body again = s.companion(ALPHA, UUID.randomUUID(), 1000);
                s.accept(ALPHA, again);
                s.ticks(SETTLE);
                check(s.area(again), "the new companion holds, unload " + unload);
                s.neverHeld(old, "the old body, unload " + unload);
            }
        }
    }

    private static void notASummon() throws Exception {
        try (Scene s = new Scene()) {
            Body body = s.dormant(ALPHA, 0);
            s.join(BETA);
            s.backgroundCheck(ALPHA);
            s.neverHeld(body, "after a background retry");
            PermadeathBanStorage.addBan(s.server, s.owner, ALPHA.id());
            s.summon(ALPHA);
            s.neverHeld(body, "after a refused summon");
            Body loaded = s.companion(ALPHA, body.uuid, 0);
            s.accept(ALPHA, loaded);
            s.neverHeld(loaded, "a loaded and mapped body after a refused summon");
        }
    }

    // ---- The body that a summon brings ----

    /** Deleted while unloaded, and replaced by the new body that is returned second. */
    private static Body[] replaced(Scene s) throws Exception {
        s.folder(ALPHA);
        Body old = s.body(ALPHA, 0);
        s.map(ALPHA, old);
        s.join();
        s.ticks(SETTLE);
        s.unload(old);
        s.ticks(SETTLE);
        check(s.woken(old), "setup: remembered");
        CharacterStorageOperations.deleteCharacterData(s.server, s.owner, ALPHA.id());
        s.summon(ALPHA);
        Body again = s.companion(ALPHA, UUID.randomUUID(), 1000);
        s.accept(ALPHA, again);
        s.ticks(SETTLE);
        check(s.area(again), "the replacement holds");
        return new Body[] {old, again};
    }

    private static void oldBodyLoadsAgain() throws Exception {
        try (Scene s = new Scene()) {
            Body[] bodies = replaced(s);
            Body old = s.body(ALPHA, bodies[0].uuid, 0);
            check(old.controller != bodies[0].controller, "the old body has a new controller");
            s.neverHeld(old, "the old body, loaded again");
            s.unload(old);
            s.neverHeld(old, "the old body, unloaded again");
            check(s.area(bodies[1]), "the replacement still holds");
            s.unload(bodies[1]);
            s.ticks(SETTLE);
            check(s.woken(bodies[1]), "the replacement is woken");
            s.neverHeld(old, "the old body, while the replacement is woken");
        }
    }

    private static void replacementReplaced() throws Exception {
        try (Scene s = new Scene()) {
            Body earlier = replaced(s)[1];
            Body later = s.companion(ALPHA, UUID.randomUUID(), 2000);
            s.accept(ALPHA, later);
            s.ticks(SETTLE);
            check(s.area(later), "the new body holds");
            s.neverHeld(earlier, "the earlier body, still loaded");
            s.unload(earlier);
            s.neverHeld(earlier, "the earlier body, unloaded");
        }
    }

    private static void keptByLaterJoin() throws Exception {
        try (Scene s = new Scene()) {
            Body[] bodies = replaced(s);
            s.manager.writeToNbt();
            s.online(false);
            s.unload(bodies[1]);
            s.ticks(SETTLE);
            check(s.held(bodies[1]).isEmpty(), "offline");
            s.join(ALPHA);
            s.ticks(SETTLE);
            check(s.woken(bodies[1]), "the accepted body is woken at once after the next join");
            s.neverHeld(s.body(ALPHA, bodies[0].uuid, 0), "the old body after the next join");
        }
    }

    private enum SpawnFault { STATE_REJECTED, NOT_ADDED, READBACK }

    /** The real manager creates the body; the world folder or the fake level makes it fail. */
    private static void spawnFails(SpawnFault fault) throws Exception {
        try (Scene s = new Scene()) {
            Body body = s.dormant(ALPHA, 0);
            s.player.data.remove("companions");
            s.join(BETA);
            if (fault == SpawnFault.STATE_REJECTED) {
                Files.writeString(s.folder(ALPHA).resolve("inventory.dat"), "x");
            }
            s.world.spawnFault = fault;
            s.player.world = s.world;
            s.summon(ALPHA);
            check(s.world.spawnCalls == (fault == SpawnFault.STATE_REJECTED ? 0 : 1),
                    "the manager got as far as expected, added " + s.world.spawnCalls);
            check(s.player.messages.stream().anyMatch(m -> m.contains("relocate_failed")),
                    "the manager reported the failed spawn: " + s.player.messages);
            check(!s.manager.getCompanionMap().containsKey(ALPHA.name()), "nothing was mapped");
            s.neverHeld(body, "remembered body after the failed spawn");
            s.neverHeld(s.body(ALPHA, body.uuid, 0), "reloaded body after the failed spawn");
        }
    }

    private static void spawnSucceeds() throws Exception {
        try (Scene s = new Scene()) {
            // The new body appears next to its owner, in chunk 0.
            Body body = s.dormant(ALPHA, 1000);
            s.player.data.remove("companions");
            s.join(BETA);
            s.player.world = s.world;
            s.summon(ALPHA);
            Body created = s.created(ALPHA);
            s.ticks(SETTLE);
            check(s.area(created), "the created body holds its area");
            s.neverHeld(body, "the old body");
        }
    }

    /** Dropped at join in an unloaded chunk; the Connect makes the manager wait for that chunk. */
    private static Body waitingForReload(Scene s) throws Exception {
        Body body = s.dormant(ALPHA, 0);
        s.join(BETA);
        CompanionLocationTracker.record(body.uuid, Level.OVERWORLD, new BlockPos(8, 64, 8));
        s.player.world = s.world;
        s.summon(ALPHA);
        check(s.waiting("_pendingReloads"), "the manager waits for the reload");
        return body;
    }

    private static void reloadSucceeds() throws Exception {
        // The manager waits 100 ticks for a reload.
        for (int wait : new int[] {30, 95}) {
            try (Scene s = new Scene()) {
                Body body = waitingForReload(s);
                for (int i = 0; i < wait; i++) {
                    s.managedTick();
                    check(s.held(body).isEmpty(), "held before the body was accepted, tick " + i);
                }
                check(s.waiting("_pendingReloads") || s.waiting("_pendingUnresolved"), "still waiting after " + wait);
                Body arrived = s.companion(ALPHA, body.uuid, 0);
                s.managedTick();
                check(!s.waiting("_pendingReloads") && !s.waiting("_pendingUnresolved"), "the manager accepted it");
                for (int i = 0; i < SETTLE; i++) {
                    s.managedTick();
                }
                check(s.area(arrived), "holds after it was accepted, waited " + wait);
                s.neverHeld(s.body(ALPHA, 1000), "another body of the character: only the accepted one holds");
            }
        }
    }

    private static void reloadNeverSucceeds() throws Exception {
        try (Scene s = new Scene()) {
            Body body = waitingForReload(s);
            for (int i = 0; i < 700; i++) {
                s.managedTick();
                check(s.held(body).isEmpty(), "held without a body, tick " + i);
                if (i == 450) {
                    check(!s.waiting("_pendingReloads") && !s.waiting("_pendingUnresolved"), "the manager gave up");
                }
            }
            check(body.uuid.equals(s.manager.getCompanionMap().get(ALPHA.name())), "the manager still maps the body");
            Body late = s.companion(ALPHA, body.uuid, 0);
            s.neverHeld(late, "a body that only loads, after the manager gave up");
            s.summon(ALPHA);
            s.ticks(SETTLE);
            check(s.area(late), "a new Connect brings it");
        }
    }

    // ---- A mapped body isn't an accepted one ----

    /** How the companion lost its chunks. Both leave the unloaded body in the manager's map. */
    private enum Loss { JOIN, DELETION }

    /** How the old body meets the manager: loaded before the Connect, loaded by it, or at a later join. */
    private enum Arrival { LOADED, LOADED_BY_CONNECT, LATER_JOIN }

    /** Unloaded, mapped and denied; from here on its owner is in the overworld. */
    private static Body lost(Scene s, Loss loss, TestWorld where, int chunkX) throws Exception {
        Body body = s.dormant(ALPHA, chunkX, where);
        if (loss == Loss.JOIN) {
            s.join(BETA);
        } else {
            s.join();
            CharacterStorageOperations.deleteCharacterData(s.server, s.owner, ALPHA.id());
        }
        check(body.uuid.equals(s.mapped(ALPHA)), "setup: the manager still maps the unloaded body");
        CompanionLocationTracker.record(body.uuid, where.dimension, body.chunk().getMiddleBlockPosition(64));
        s.player.world = s.world;
        return body;
    }

    private static void breakSpawn(Scene s, SpawnFault fault, Body old) {
        if (fault == SpawnFault.STATE_REJECTED) {
            // The old body's state can be read, but no new body takes it over.
            ((AutomatoneEntity) old.mob).getLivingInventory().selectedSlot = 9;
        } else {
            s.world.spawnFault = fault;
        }
    }

    private static void checkFailedMove(Scene s, SpawnFault fault, Body old, String when) throws Exception {
        check(s.world.spawnCalls == (fault == SpawnFault.STATE_REJECTED ? 0 : 1),
                "the manager got as far as expected, added " + s.world.spawnCalls);
        check(s.player.messages.stream().anyMatch(m -> m.contains("relocate_failed")),
                "the manager reported the failed move: " + s.player.messages);
        check(old.uuid.equals(s.mapped(ALPHA)) && old.mob.isAlive(), "the old body is alive and mapped");
        for (int i = 0; i < SETTLE; i++) {
            s.managedTick();
            check(s.held(old).isEmpty(), when + ", held after " + i + " ticks of the manager");
        }
        s.neverHeld(old, when);
        s.unload(old);
        s.neverHeld(old, when + ", unloaded again");
    }

    /** The old body after the manager failed to move it, and the server is still running normally. */
    private static Body failedMove(Scene s, SpawnFault fault, Loss loss, Arrival arrival) throws Exception {
        Body body = lost(s, loss, s.nether, 500);
        if (arrival == Arrival.LOADED_BY_CONNECT) {
            s.summon(ALPHA);
            check(s.waiting("_pendingReloads"), "the manager waits for the reload");
        }
        Body old = s.companion(ALPHA, body.uuid, 500, s.nether);
        breakSpawn(s, fault, old);
        switch (arrival) {
            case LOADED -> s.summon(ALPHA);
            case LOADED_BY_CONNECT -> s.managedTick();
            case LATER_JOIN -> s.join(ALPHA);
        }
        return old;
    }

    private static void moveFails(SpawnFault fault, Loss loss, Arrival arrival) throws Exception {
        try (Scene s = new Scene()) {
            checkFailedMove(s, fault, failedMove(s, fault, loss, arrival), "the move failed");
        }
    }

    /** The owner asked for the companion, so the body that the manager accepts later is the companion. */
    private static void respawnAfterFailedMove(SpawnFault fault, Loss loss, Arrival arrival, int wait)
            throws Exception {
        try (Scene s = new Scene()) {
            Body old = failedMove(s, fault, loss, arrival);
            for (int i = 0; i < wait; i++) {
                s.managedTick();
                check(s.held(old).isEmpty(), "the old body after the failed move, tick " + i);
            }
            s.world.spawnFault = null;
            ((AutomatoneEntity) old.mob).getLivingInventory().selectedSlot = 0;
            Body created = s.respawn(old);
            check(CompanionChunkAccess.mayHold(s.server, s.owner, ALPHA.id(), created.uuid), "allowed at once");
            s.ticks(SETTLE);
            check(s.area(created), "the respawned body holds");
            Body back = s.companion(ALPHA, old.uuid, 500, s.nether);
            s.neverHeld(back, "the old UUID appears again");
            s.unload(back);
            s.neverHeld(back, "the old UUID, unloaded again");
        }
    }

    /** The manager maps a loaded body that it finds, and only then tries to move it. */
    private static void adoptedMoveFails(SpawnFault fault, boolean replacedBefore) throws Exception {
        try (Scene s = new Scene()) {
            UUID uuid;
            if (replacedBefore) {
                Body[] bodies = replaced(s);
                uuid = bodies[0].uuid;
                s.discard(bodies[1]);
                s.manager.removeCompanionMapping(ALPHA.name());
            } else {
                uuid = s.dormant(ALPHA, 0).uuid;
                s.player.data.remove("companions");
                s.join(BETA);
            }
            check(s.mapped(ALPHA) == null, "setup: nothing is mapped");
            s.player.world = s.world;
            Body found = s.companion(ALPHA, uuid, 500, s.nether);
            breakSpawn(s, fault, found);
            s.summon(ALPHA);
            checkFailedMove(s, fault, found, "adopted, but not moved");
        }
    }

    private static void loadsEarly(Loss loss) throws Exception {
        try (Scene s = new Scene()) {
            Body body = lost(s, loss, s.world, 500);
            s.summon(ALPHA);
            check(s.waiting("_pendingReloads"), "the manager waits for the reload");
            Body old = s.companion(ALPHA, body.uuid, 500);
            check(old.controller != body.controller, "the old body has a new controller");
            s.notHeldYet(old, "loaded, but the manager hasn't decided");
            old.mob.teleportTo(300 * 16 + 8, 64, 8);
            s.notHeldYet(old, "moved by something else than the manager");
            s.managedTick();
            check(CompanionChunkAccess.mayHold(s.server, s.owner, ALPHA.id(), old.uuid), "allowed at once");
            s.ticks(SETTLE);
            check(s.area(old), "holds after the manager placed it");
        }
    }

    private static void teleportSucceeds(Loss loss) throws Exception {
        try (Scene s = new Scene()) {
            Body body = lost(s, loss, s.world, 500);
            Body old = s.companion(ALPHA, body.uuid, 500);
            s.summon(ALPHA);
            check(old.chunk().x == 0 && body.uuid.equals(s.mapped(ALPHA)), "the manager teleported it to its owner");
            s.ticks(2);
            check(!s.held(old).isEmpty(), "holds at once");
            s.ticks(SETTLE);
            check(s.area(old), "and gets its whole area");
            s.neverHeld(s.companion(ALPHA, UUID.randomUUID(), 1000), "another body: only the accepted one holds");
            s.unload(old);
            s.ticks(SETTLE);
            check(s.woken(old), "and is woken after its chunk unloaded");
        }
    }

    private static void moveSucceeds(Loss loss) throws Exception {
        try (Scene s = new Scene()) {
            Body body = lost(s, loss, s.nether, 500);
            Body old = s.companion(ALPHA, body.uuid, 500, s.nether);
            s.summon(ALPHA);
            check(!old.mob.isAlive(), "the manager removed the old body: " + s.player.messages);
            s.discard(old);
            Body created = s.created(ALPHA);
            check(!created.uuid.equals(old.uuid), "the manager mapped a new body");
            s.ticks(2);
            check(!s.held(created).isEmpty(), "holds at once");
            s.ticks(SETTLE);
            check(s.area(created), "and gets its whole area");
            Body back = s.companion(ALPHA, old.uuid, 500, s.nether);
            s.neverHeld(back, "the old UUID appears again");
            s.unload(back);
            s.neverHeld(back, "the old UUID, unloaded again");
            check(s.area(created), "the new body still holds");
        }
    }

    /** The manager waits for the unloaded body, to bring it to a saved position away from the owner. */
    private static DisconnectReturnStore waitingForReturn(Scene s, Body body, TestWorld target) throws Exception {
        UUID receipt = UUID.randomUUID();
        Vec3 saved = new Vec3(700 * 16 + 8, 64, 8);
        DisconnectReturnStore store =
                (DisconnectReturnStore) field(CompanionManager.class, "_disconnectReturnStore").get(s.manager);
        check(store.capture(new DisconnectReturnReceipt(s.owner, ALPHA.id(), receipt, body.uuid,
                target.dimension.location().toString(), saved.x, saved.y, saved.z, 0.0F, 0.0F,
                DisconnectReturnReceipt.CaptureKind.EXACT_LOADED,
                DisconnectReturnReceipt.DisconnectCause.OWNER_LOGOUT,
                DisconnectReturnReceipt.Eligibility.AUTO_JOIN)), "setup: a saved position");
        s.summon(ALPHA);
        // The fake level has no blocks, so the search for a safe spot can't run. Its result is put in.
        Object pending = ((Map<?, ?>) field(CompanionManager.class, "_pendingReloads").get(s.manager))
                .get(ALPHA.name());
        CompanionRestoreContext waiting =
                (CompanionRestoreContext) field(pending.getClass(), "restoreContext").get(pending);
        Method queue = CompanionManager.class.getDeclaredMethod(
                "queuePendingReload", Character.class, String.class, CompanionRestoreContext.class);
        queue.setAccessible(true);
        queue.invoke(s.manager, ALPHA, null, waiting.withReceipt(receipt).withTarget(
                new CompanionRestoreContext.SpawnTarget(target, saved, 0.0F, 0.0F)));
        return store;
    }

    private static void returnSucceeds(Loss loss) throws Exception {
        try (Scene s = new Scene()) {
            Body body = lost(s, loss, s.nether, 500);
            DisconnectReturnStore store = waitingForReturn(s, body, s.nether);
            Body old = s.companion(ALPHA, body.uuid, 500, s.nether);
            s.notHeldYet(old, "before the manager returned it");
            s.managedTick();
            check(old.chunk().x == 700, "the manager moved it to the saved position: " + old.chunk());
            check(store.receipt(ALPHA.id()).isEmpty(), "and finished the return");
            // The engine asks again about a body that it already knows once a second.
            check(CompanionChunkAccess.mayHold(s.server, s.owner, ALPHA.id(), old.uuid), "allowed at once");
            s.ticks(SETTLE);
            check(s.area(old), "and gets its whole area");
        }
    }

    /** The manager accepts the new body only after it retired the old one, in a later step. */
    private static void returnElsewhere(Loss loss) throws Exception {
        try (Scene s = new Scene()) {
            Body body = lost(s, loss, s.world, 500);
            DisconnectReturnStore store = waitingForReturn(s, body, s.nether);
            Body old = s.companion(ALPHA, body.uuid, 500);
            s.managedTick();
            check(!old.mob.isAlive(), "the manager retired the old body: " + s.player.messages);
            s.discard(old);
            UUID replacement = s.mapped(ALPHA);
            check(!replacement.equals(old.uuid) && s.nether.getEntity(replacement) != null, "and mapped a new one");
            check(!CompanionChunkAccess.mayHold(s.server, s.owner, ALPHA.id(), replacement),
                    "the new body has no controller yet, so the manager hasn't accepted it");
            Body created = s.created(ALPHA, s.nether);
            s.notHeldYet(created, "before the manager accepted it");
            s.managedTick();
            check(store.receipt(ALPHA.id()).isEmpty(), "the manager finished the return");
            check(CompanionChunkAccess.mayHold(s.server, s.owner, ALPHA.id(), created.uuid), "allowed at once");
            s.ticks(SETTLE);
            check(s.area(created), "and gets its whole area");
            Body back = s.companion(ALPHA, old.uuid, 500);
            s.neverHeld(back, "the old UUID appears again");
            s.unload(back);
            s.neverHeld(back, "the old UUID, unloaded again");
        }
    }

    /**
     * The manager keeps the body where it is when it has no saved location, or when the body loads after the first 100
     * ticks and the Connect hasn't expired. It expires by game time, so the latter needs a frozen game.
     */
    private static void keptWithoutMove(Loss loss, boolean loadedLate) throws Exception {
        try (Scene s = new Scene()) {
            Body body = lost(s, loss, s.world, 500);
            if (!loadedLate) {
                CompanionLocationTracker.clear(body.uuid);
            }
            s.summon(ALPHA);
            for (int i = 0; loadedLate && i < 150; i++) {
                s.manager.serverTick();
            }
            check(s.waiting("_pendingUnresolved"), "the manager waits for the mapped body");
            Body old = s.companion(ALPHA, body.uuid, 500);
            s.notHeldYet(old, "loaded, but the manager hasn't decided");
            s.managedTick();
            check(!s.waiting("_pendingUnresolved") && old.chunk().x == 500, "the manager kept it where it is");
            check(CompanionChunkAccess.mayHold(s.server, s.owner, ALPHA.id(), old.uuid), "allowed at once");
            s.ticks(SETTLE);
            check(s.area(old), "and gets its whole area, without a second Connect");
            s.neverHeld(s.companion(ALPHA, UUID.randomUUID(), 1000), "another body");
        }
    }

    /** With the game time running, the manager doesn't accept a body that loads after 100 ticks. */
    private static void loadedTooLate(Loss loss, int wait) throws Exception {
        try (Scene s = new Scene()) {
            Body body = lost(s, loss, s.world, 500);
            s.summon(ALPHA);
            for (int i = 0; i < wait; i++) {
                s.managedTick();
            }
            Body old = s.companion(ALPHA, body.uuid, 500);
            for (int i = 0; i < 3 * SETTLE; i++) {
                s.managedTick();
                check(!old.accepted() && s.held(old).isEmpty(), "accepted or held after " + i + " ticks");
            }
            s.summon(ALPHA);
            check(old.accepted(), "the next Connect brings it");
            s.ticks(SETTLE);
            check(s.area(old), "and it holds");
        }
    }

    private static void respawnAfterDeath() throws Exception {
        try (Scene s = new Scene()) {
            Body dying = replaced(s)[1];
            s.player.world = s.world;
            Body created = s.respawn(dying);
            s.ticks(SETTLE);
            check(s.area(created), "the respawned body holds");
            s.neverHeld(dying, "the dead body");
        }
    }

    // ---- Accepted, but not asked for ----

    /** Denied, loaded again, and at most a refused Connect. */
    private static Body notAskedFor(Scene s, Loss loss, boolean refused) throws Exception {
        Body old = s.companion(ALPHA, lost(s, loss, s.world, 500).uuid, 500);
        if (refused) {
            PermadeathBanStorage.addBan(s.server, s.owner, ALPHA.id());
            s.summon(ALPHA);
            s.liftBans();
        }
        check(!old.accepted(), "setup: the manager hasn't accepted the body");
        return old;
    }

    private static void respawnWithoutConnect(Loss loss, boolean refused) throws Exception {
        try (Scene s = new Scene()) {
            Body created = s.respawn(notAskedFor(s, loss, refused));
            check(created.accepted(), "the manager accepted the respawned body");
            s.neverHeld(created, "respawned, but not asked for");
            s.unload(created);
            s.neverHeld(created, "respawned, but not asked for, unloaded");
        }
    }

    private static void checkedWithoutConnect(Loss loss, boolean refused) throws Exception {
        try (Scene s = new Scene()) {
            Body old = notAskedFor(s, loss, refused);
            s.backgroundCheck(ALPHA);
            check(old.accepted(), "the manager accepted the body in its background check");
            s.neverHeld(old, "accepted, but not asked for");
        }
    }

    /** A restore inside the Connect can pass the check first. Then the Connect's own check decides. */
    private static void refusedAtLast(Loss loss) throws Exception {
        try (Scene s = new Scene()) {
            Body old = s.companion(ALPHA, lost(s, loss, s.world, 500).uuid, 500);
            CompanionChunkAccess.ownerSummon(s.player, ALPHA, () -> {
                check(CompanionSpawnPolicy.denial(s.player, ALPHA, s.manager).isEmpty(), "the first check passes");
                PermadeathBanStorage.recordTerminalBan(s.server, s.owner, ALPHA.id());
                check(CompanionSpawnPolicy.denial(s.player, ALPHA, s.manager).isPresent(), "the last one refuses");
            });
            s.liftBans();
            s.backgroundCheck(ALPHA);
            check(old.accepted(), "the manager accepted the body in its background check");
            s.neverHeld(old, "accepted after a refused Connect");
        }
    }

    // ---- Exceptions inside the manager ----

    private static void summonThrows(Scene s) {
        try {
            s.summon(ALPHA);
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("the Connect was expected to fail");
    }

    private static void failsBefore(Loss loss) throws Exception {
        try (Scene s = new Scene()) {
            Body old = s.companion(ALPHA, lost(s, loss, s.world, 500).uuid, 500);
            // The manager reads it for the position next to the owner, right before it moves the body.
            s.player.randomFails = true;
            summonThrows(s);
            s.player.randomFails = false;
            check(!old.accepted() && old.uuid.equals(s.mapped(ALPHA)), "mapped, but not accepted");
            s.neverHeld(old, "the manager failed before it accepted the body");
        }
    }

    private static void failsAfter(Loss loss, boolean bound) throws Exception {
        try (Scene s = new Scene()) {
            Body old = s.companion(ALPHA, lost(s, loss, s.world, 500).uuid, 500);
            // Either the binding itself fails, or the save that follows it.
            old.controller.onBinding = () -> {
                if (!bound) {
                    throw new IllegalStateException("binding");
                }
                s.player.dataFails = true;
            };
            summonThrows(s);
            old.controller.onBinding = null;
            s.player.dataFails = false;
            check(old.accepted(), "the manager accepted the body before it failed");
            s.ticks(SETTLE);
            check(s.area(old), "the accepted body holds");
        }
    }

    private static void twoCharacters() throws Exception {
        try (Scene s = new Scene()) {
            Body first = s.dormant(ALPHA, 500);
            Body second = s.dormant(BETA, 1000);
            s.join(GAMMA);
            s.player.world = s.world;
            Body firstLoaded = s.companion(ALPHA, first.uuid, 500);
            Body secondLoaded = s.companion(BETA, second.uuid, 1000);
            s.summon(ALPHA);
            s.ticks(SETTLE);
            check(s.area(firstLoaded), "the summoned character");
            s.neverHeld(secondLoaded, "the character that wasn't summoned");
            s.summon(BETA);
            s.ticks(SETTLE);
            check(s.area(firstLoaded) && s.area(secondLoaded), "each after its own Connect");
        }
    }

    private static void twoOwners() throws Exception {
        try (Scene s = new Scene()) {
            TestPlayer neighbour = s.addPlayer(UUID.randomUUID());
            field(Entity.class, "position").set(neighbour, new Vec3(1000 * 16 + 8, 64, 8));
            CharacterStorageOperations.deleteCharacterData(s.server, s.owner, ALPHA.id());
            CharacterStorageOperations.deleteCharacterData(s.server, neighbour.getUUID(), ALPHA.id());
            Body mine = s.companion(ALPHA, UUID.randomUUID(), 500);
            Body theirs = s.companion(neighbour, ALPHA, UUID.randomUUID(), 1500, s.world);
            commit(CompanionManager.get(s.player), ALPHA, mine);
            commit(CompanionManager.get(neighbour), ALPHA, theirs);
            s.player.world = s.world;
            neighbour.world = s.world;
            try {
                summon(neighbour, ALPHA);
                s.ticks(SETTLE);
                check(s.area(theirs), "the owner who pressed Connect");
                s.neverHeld(mine, "the other owner's companion");
                summon(s.player, ALPHA);
                s.ticks(SETTLE);
                check(s.area(mine) && s.area(theirs), "each after its own Connect");
            } finally {
                CompanionManager.remove(neighbour);
            }
        }
    }

    private static void sharedName() throws Exception {
        try (Scene s = new Scene()) {
            Character namesake = character("other-alpha", ALPHA.name());
            Body body = s.dormant(ALPHA, 0);
            s.join(BETA);
            Body loaded = s.companion(ALPHA, body.uuid, 0);
            Body other = s.companion(namesake, UUID.randomUUID(), 1000);
            s.summon(ALPHA);
            s.accept(namesake, other);
            loaded.controller.authorizeCompanionDefaultStateBinding(s.owner, "Owner");
            s.neverHeld(loaded, "the map entry belongs to the character with the same name");
            s.neverHeld(other, "the mapped character, which wasn't summoned");
        }
    }

    private static void bounded() throws Exception {
        try (Scene s = new Scene()) {
            int many = 2 * CompanionChunkAccess.MAX_CHARACTERS;
            for (int i = 0; i < many; i++) {
                CompanionChunkAccess.deleted(s.server, s.owner, "c" + i);
            }
            Object access = ((Map<?, ?>) ((Map<?, ?>) field(CompanionChunkAccess.class, "SERVERS").get(null))
                    .get(s.server)).get(s.owner);
            Map<?, ?> characters = (Map<?, ?>) field(access.getClass(), "characters").get(access);
            check(characters.size() <= CompanionChunkAccess.MAX_CHARACTERS, "deletions: " + characters.size());
            for (int i = 0; i < many; i++) {
                check(!CompanionChunkAccess.mayHold(s.server, s.owner, "c" + i, UUID.randomUUID()), "still denied: " + i);
                CompanionChunkAccess.ownerSummon(s.player, character("c" + i, "C" + i), () -> { });
            }
            check(characters.isEmpty(), "a Connect without the manager's check withdraws nothing");
            for (int i = 0; i < many; i++) {
                s.checkedSummon(character("c" + i, "C" + i));
            }
            check(characters.size() == CompanionChunkAccess.MAX_CHARACTERS, "withdrawn: " + characters.size());
            for (int i : new int[] {0, many - 1}) {
                Character character = character("c" + i, "C" + i);
                Body body = s.companion(character, UUID.randomUUID(), 0);
                s.accept(character, body);
                check(CompanionChunkAccess.mayHold(s.server, s.owner, character.id(), body.uuid) == (i != 0),
                        "the oldest Connect is forgotten, the latest isn't: " + i);
                s.unload(body);
            }
            List<UUID> accepted = new ArrayList<>();
            for (int i = 0; i < many; i++) {
                Character character = character("c" + i, "C" + i);
                s.checkedSummon(character);
                Body body = s.companion(character, UUID.randomUUID(), 0);
                s.accept(character, body);
                accepted.add(body.uuid);
                check(CompanionChunkAccess.mayHold(s.server, s.owner, character.id(), body.uuid), "accepted: " + i);
                s.unload(body);
            }
            check(characters.size() <= CompanionChunkAccess.MAX_CHARACTERS, "accepted bodies: " + characters.size());
            for (int i = 0; i < many; i++) {
                check(CompanionChunkAccess.mayHold(s.server, s.owner, "c" + i, accepted.get(i))
                        == i >= many - CompanionChunkAccess.MAX_CHARACTERS, "only the latest stay: " + i);
                check(!CompanionChunkAccess.mayHold(s.server, s.owner, "c" + i, UUID.randomUUID()),
                        "forgetting a body allows no other: " + i);
            }
        }
    }

    /** Connect first restores a companion that died with its owner. That isn't a summon of it. */
    private static void nestedRespawn() throws Exception {
        try (Scene s = new Scene()) {
            Body dropped = s.dormant(ALPHA, 500);
            Body summoned = s.dormant(BETA, 1000);
            s.player.data.getCompound("companions").remove(ALPHA.name());
            s.join(GAMMA);
            Body summonedLoaded = s.companion(BETA, summoned.uuid, 1000);
            @SuppressWarnings("unchecked")
            Map<String, CompoundTag> snapshots =
                    (Map<String, CompoundTag>) field(CompanionManager.class, "_despawnedCompanionData").get(s.manager);
            snapshots.put(ALPHA.name(), deathSnapshot(s.owner, ALPHA));
            Method due = CompanionManager.class.getDeclaredMethod("exactAutomaticDeathSnapshots");
            due.setAccessible(true);
            check(((List<?>) due.invoke(s.manager)).size() == 1, "setup: the automatic respawn is due");
            field(CompanionManager.class, "_ownerHandoffPending").set(s.manager, true);
            s.player.world = s.world;
            s.summon(BETA);
            Body respawned = s.created(ALPHA);
            s.ticks(SETTLE);
            check(s.area(summonedLoaded), "the summoned companion");
            s.neverHeld(respawned, "the companion that was only respawned automatically");
            s.neverHeld(dropped, "its old body");
        }
    }

    private static CompoundTag deathSnapshot(UUID owner, Character character) {
        CompoundTag state = new CompoundTag();
        state.putInt("StateSchemaVersion", 2);
        state.put("Inventory", new ListTag());
        state.putInt("SelectedItemSlot", 0);
        CompoundTag hunger = new CompoundTag();
        hunger.putInt("foodLevel", 20);
        hunger.putInt("foodTickTimer", 0);
        hunger.putFloat("foodSaturationLevel", 5.0F);
        hunger.putFloat("foodExhaustionLevel", 0.0F);
        state.put("HungerState", hunger);
        state.putString("follow_mode", "NORMAL");
        state.putFloat("head_yaw", 0.0F);
        state.putUUID("owner_uuid", owner);
        CompoundTag stored = new CompoundTag();
        CharacterUtils.writeToNBT(stored, character);
        state.put("character", stored);
        state.putBoolean("lifecycle_death_restore", true);
        return state;
    }

    // ---- Unchanged rules ----

    private static void offlineOrDisconnected() throws Exception {
        try (Scene s = new Scene()) {
            Body body = s.wakingUnloaded(ALPHA, 0);
            s.online(false);
            s.ticks(SETTLE);
            s.neverHeld(body, "owner offline");
            s.online(true);
            s.ticks(SETTLE);
            check(s.woken(body), "owner back");
            s.join(ALPHA);
            s.manager.disconnectCompanionManually(ALPHA);
            s.ticks(SETTLE);
            s.neverHeld(body, "disconnected by hand");
        }
    }

    private static void othersUnaffected() throws Exception {
        try (Scene s = new Scene(); Scene elsewhere = new Scene(s.owner)) {
            Body dropped = s.dormant(ALPHA, 0);
            Body sibling = s.dormant(BETA, 1000);
            Body otherServer = elsewhere.wakingUnloaded(ALPHA, 0);
            Player neighbour = s.addPlayer(UUID.randomUUID());
            Body otherOwner = s.body(neighbour.getUUID(), ALPHA, UUID.randomUUID(), 2000);
            s.ticks(3);
            s.unload(otherOwner);
            s.join(BETA);
            s.folder(ALPHA);
            CharacterStorageOperations.deleteCharacterData(s.server, s.owner, ALPHA.id());
            s.ticks(SETTLE);
            elsewhere.ticks(SETTLE);
            s.neverHeld(dropped, "dropped and deleted");
            check(s.woken(sibling), "another character of the same owner");
            check(s.woken(otherOwner), "the same character of another owner");
            check(elsewhere.woken(otherServer), "the same pair on another server");
        }
    }

    // ---- Fixture ----

    private static void summon(TestPlayer owner, Character character) {
        AutomatoneSpawnRequestPacket.handle(
                AutomatoneSpawnRequestPacket.create(RegistryAccess.EMPTY, character), new PacketContext(owner));
    }

    private static void commit(CompanionManager manager, Character character, Body body) throws Exception {
        Method commit = CompanionManager.class.getDeclaredMethod("commitCanonical", Character.class, UUID.class,
                CompanionCanonicalProvenance.Source.class, CompoundTag.class);
        commit.setAccessible(true);
        commit.invoke(manager, character, body.uuid, CompanionCanonicalProvenance.Source.LEGACY_UNKNOWN, null);
    }

    private interface Attempt {
        void run() throws IOException;
    }

    private static void expectFailure(Attempt attempt) {
        try {
            attempt.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("the deletion was expected to fail");
    }

    /** One server with two dimensions, its owner and their companions. */
    private static final class Scene implements AutoCloseable {
        final Path root = Files.createTempDirectory("chunk-access").toRealPath();
        final UUID owner;
        final TestServer server = stub(TestServer.class);
        /** The owner's dimension. */
        final TestWorld world = stub(TestWorld.class);
        final TestWorld nether = stub(TestWorld.class);
        final TestPlayer player;
        final List<Body> bodies = new ArrayList<>();
        CompanionManager manager;

        Scene() throws Exception {
            this(UUID.randomUUID());
        }

        Scene(UUID owner) throws Exception {
            this.owner = owner;
            server.worldRoot = root;
            server.levels = List.of(world, nether);
            server.sameThread = true;
            server.players = stub(TestPlayers.class);
            server.players.online = new HashMap<>();
            world.dimension = Level.OVERWORLD;
            nether.dimension = Level.NETHER;
            for (TestWorld level : server.levels) {
                level.server = server;
                level.entities = new HashMap<>();
                level.chunks = stub(TestChunks.class);
                level.chunks.tickets = new HashMap<>();
            }
            player = addPlayer(owner);
        }

        TestPlayer addPlayer(UUID uuid) throws Exception {
            TestPlayer added = stub(TestPlayer.class);
            added.profile = new GameProfile(uuid, "Owner");
            added.testServer = server;
            added.data = new CompoundTag();
            added.messages = new ArrayList<>();
            field(Entity.class, "position").set(added, new Vec3(8, 64, 8));
            server.players.online.put(uuid, added);
            return added;
        }

        void online(boolean online) {
            if (online) {
                server.players.online.put(owner, player);
            } else {
                server.players.online.remove(owner);
            }
        }

        /** The join step of a new session, from the arrival of the assigned characters on. */
        void join(Character... assigned) throws Exception {
            online(true);
            CompanionManager.remove(player);
            manager = CompanionManager.get(player);
            field(CompanionManager.class, "_assignedCharacters").set(manager, new ArrayList<>(List.of(assigned)));
            field(CompanionManager.class, "_needsToSummon").set(manager, true);
            manager.serverTick();
        }

        /** The owner presses Connect: the packet as the client writes it. */
        void summon(Character character) {
            CompanionChunkAccessSelfTest.summon(player, character);
        }

        /** A summon that ends after the real check, without the disk recovery: for many characters. */
        void checkedSummon(Character character) {
            CompanionChunkAccess.ownerSummon(player, character, () -> CompanionSpawnPolicy.denial(
                    player, character, CompanionManager.get(player)));
        }

        /** Stands in for the manager's work on a body: its own step maps it, then it authorizes the controller. */
        void accept(Character character, Body body) throws Exception {
            commit(CompanionManager.get(player), character, body);
            body.controller.authorizeCompanionDefaultStateBinding(owner, "Owner");
        }

        /** The mod has no way to do this. It stands for any refusal that no longer applies later. */
        void liftBans() throws Exception {
            ((Set<?>) field(PermadeathBanStorage.class, "VOLATILE_DENIALS").get(null)).clear();
            Files.deleteIfExists(PermadeathBanStorage.fileFor(server, owner));
        }

        /** The manager's delayed look for duplicate bodies. It runs the summon check without any summon. */
        void backgroundCheck(Character character) throws Exception {
            Method rescan = CompanionManager.class.getDeclaredMethod("cleanupDelayedIdentityExtras", Character.class);
            rescan.setAccessible(true);
            rescan.invoke(manager, character);
        }

        /** The body dies, and the manager respawns it as {@link AutomatoneEntity#die} makes it do. */
        Body respawn(Body dying) throws Exception {
            AutomatoneEntity entity = (AutomatoneEntity) dying.mob;
            entity.setHealth(0.0F);
            CompanionManager.DeathStateReceipt state = manager.capturePostDeathState(entity);
            manager.reconcileAfterDeath(entity, ALPHA, "", state, false);
            discard(dying);
            Body created = created(ALPHA);
            check(!created.uuid.equals(dying.uuid), "the manager respawned it");
            return created;
        }

        UUID mapped(Character character) {
            return manager.getCompanionMap().get(character.name());
        }

        /** The body that the real manager created next to the owner and mapped. */
        Body created(Character character) throws Exception {
            return created(character, world);
        }

        Body created(Character character, TestWorld where) throws Exception {
            UUID uuid = mapped(character);
            check(uuid != null && where.getEntity(uuid) instanceof AutomatoneEntity,
                    "the manager created and mapped a body: " + player.messages);
            return register((AutomatoneEntity) where.getEntity(uuid), owner, character, uuid, where);
        }

        boolean waiting(String pending) throws Exception {
            return !((Map<?, ?>) field(CompanionManager.class, pending).get(manager)).isEmpty();
        }

        void managedTick() {
            ticks(1);
            manager.serverTick();
        }

        void map(Character character, Body body) {
            CompoundTag companions = player.data.getCompound("companions");
            companions.putUUID(character.name(), body.uuid);
            player.data.put("companions", companions);
        }

        Body body(Character character, int chunkX) throws Exception {
            return body(character, UUID.randomUUID(), chunkX);
        }

        Body body(Character character, UUID uuid, int chunkX) throws Exception {
            return body(owner, character, uuid, chunkX);
        }

        /** A loaded body with its registered controller. */
        Body body(UUID bodyOwner, Character character, UUID uuid, int chunkX) throws Exception {
            return body(bodyOwner, character, uuid, chunkX, world);
        }

        Body body(UUID bodyOwner, Character character, UUID uuid, int chunkX, TestWorld where) throws Exception {
            TestMob mob = stub(TestMob.class);
            mob.world = where;
            mob.uuid = uuid;
            field(Entity.class, "position").set(mob, new Vec3(chunkX * 16 + 8, 64, 8));
            return register(mob, bodyOwner, character, uuid, where);
        }

        /** The same, but the real manager recognises this body: it is an {@link AutomatoneEntity}. */
        Body companion(Character character, UUID uuid, int chunkX) throws Exception {
            return companion(character, uuid, chunkX, world);
        }

        Body companion(Character character, UUID uuid, int chunkX, TestWorld where) throws Exception {
            return companion(player, character, uuid, chunkX, where);
        }

        Body companion(TestPlayer bodyOwner, Character character, UUID uuid, int chunkX, TestWorld where)
                throws Exception {
            // It doesn't construct its own controller: that needs a mod loader.
            AutomatoneEntity mob =
                    new AutomatoneEntity(where, character, bodyOwner, SpawnReason.RETURNING, null, true, true);
            mob.setUUID(uuid);
            mob.moveTo(chunkX * 16 + 8, 64, 8);
            return register(mob, bodyOwner.getUUID(), character, uuid, where);
        }

        Body register(LivingEntity mob, UUID bodyOwner, Character character, UUID uuid, TestWorld where)
                throws Exception {
            TestController controller = mob instanceof AutomatoneEntity body && body.controller != null
                    ? (TestController) body.controller : TestController.of(mob, bodyOwner, character, where);
            where.entities.put(uuid, mob);
            PlayerEngineController.staticControllers.put(uuid, controller);
            Body body = new Body(uuid, mob, controller);
            bodies.add(body);
            return body;
        }

        /** The body unloads with its chunk and its controller unregisters. */
        void unload(Body body) throws Exception {
            remove(body, Entity.RemovalReason.UNLOADED_TO_CHUNK);
        }

        void discard(Body body) throws Exception {
            remove(body, Entity.RemovalReason.DISCARDED);
        }

        private void remove(Body body, Entity.RemovalReason reason) throws Exception {
            field(Entity.class, "removalReason").set(body.mob, reason);
            body.world().entities.remove(body.uuid);
            PlayerEngineController.staticControllers.remove(body.uuid);
        }

        /** Mapped to its owner, in an unloaded chunk that the engine remembers; the owner is offline. */
        Body dormant(Character character, int chunkX) throws Exception {
            return dormant(character, chunkX, world);
        }

        Body dormant(Character character, int chunkX, TestWorld where) throws Exception {
            Body body = body(owner, character, UUID.randomUUID(), chunkX, where);
            map(character, body);
            ticks(3);
            online(false);
            unload(body);
            ticks(SETTLE);
            check(held(body).isEmpty(), "offline: " + character.id());
            return body;
        }

        /** The same with the owner online, so that its wake is under way. */
        Body wakingUnloaded(Character character, int chunkX) throws Exception {
            Body body = body(character, chunkX);
            map(character, body);
            ticks(3);
            unload(body);
            ticks(SETTLE);
            check(woken(body), "setup: woken " + character.id());
            return body;
        }

        Path folderPath(Character character) {
            return OwnerCharacterStoragePaths.ownerCharacterDir(root, owner, character.id());
        }

        Path folder(Character character) throws IOException {
            return Files.createDirectories(folderPath(character));
        }

        void ticks(int count) {
            for (int i = 0; i < count; i++) {
                server.ticks++;
                server.levels.forEach(level -> level.chunks.clock++);
                CompanionChunkHolds.tick(server);
            }
        }

        List<ChunkPos> held(Body body) {
            return CompanionChunkHolds.heldChunks(body.uuid, body.world());
        }

        /** One ticket on its own chunk: the engine's wake. */
        boolean woken(Body body) {
            return held(body).equals(List.of(body.chunk()))
                    && body.world().chunks.tickets.containsKey(body.chunk());
        }

        boolean area(Body body) {
            return held(body).size() > 1 && body.world().chunks.tickets.keySet().containsAll(held(body));
        }

        /** Over two eligibility checks. The manager drops a waiting Connect after 100 ticks. */
        void notHeldYet(Body body, String when) {
            for (int i = 0; i < 45; i++) {
                ticks(1);
                check(held(body).isEmpty(), when + ": holds or wakes after " + i + " ticks");
            }
        }

        /** Not once, over several eligibility checks. Allows the first second for a drain. */
        void neverHeld(Body body, String when) {
            for (int i = 0; i < 3 * SETTLE; i++) {
                ticks(1);
                check(held(body).isEmpty(), when + ": holds or wakes after " + i + " ticks");
            }
            boolean shared = bodies.stream().anyMatch(
                    other -> other.world() == body.world() && held(other).contains(body.chunk()));
            check(shared || !body.world().chunks.tickets.containsKey(body.chunk()),
                    when + ": no ticket is left on its chunk");
        }

        @Override
        public void close() throws IOException {
            for (Body body : bodies) {
                PlayerEngineController.staticControllers.remove(body.uuid);
                CompanionLocationTracker.clear(body.uuid);
            }
            CompanionManager.remove(player);
            CompanionChunkHolds.serverStopping(server);
            CompanionExperienceRegistry.serverStopped(server);
            CompanionDefaultStateServiceRegistry.shutdown(server);
            deleteTree(root);
        }
    }

    private record Body(UUID uuid, LivingEntity mob, TestController controller) {
        /** The engine stored the owner's name, so the manager's call went through the real controller code. */
        boolean accepted() {
            return controller.getStableOwnerName() != null && controller.getStableOwnerName().isPresent();
        }

        TestWorld world() {
            return controller.world;
        }

        ChunkPos chunk() {
            return mob.chunkPosition();
        }
    }

    private record PacketContext(Player player) implements NetworkManager.PacketContext {
        @Override
        public Player getPlayer() {
            return player;
        }

        @Override
        public void queue(Runnable task) {
            task.run();
        }

        @Override
        public Env getEnvironment() {
            return Env.SERVER;
        }

        @Override
        public RegistryAccess registryAccess() {
            return RegistryAccess.EMPTY;
        }
    }

    private static void deleteTree(Path folder) throws IOException {
        try (Stream<Path> paths = Files.walk(folder)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        }
    }

    private static Character character(String id, String name) {
        return new Character(id, name, name, "", "", "", new String[0]);
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    /** Skips constructors that need a running server. Only the overridden members are used. */
    private static <T> T stub(Class<T> type) throws Exception {
        return type.cast(((Unsafe) field(Unsafe.class, "theUnsafe").get(null)).allocateInstance(type));
    }

    /**
     * Made without its constructor, which needs a mod loader. The manager's acceptance runs through the real
     * {@link CompanionController} into the engine's real authorization. Only the store behind it is missing.
     */
    private static final class TestController extends CompanionController {
        LivingEntity mob;
        TestWorld world;
        UUID ownerUuid;
        CompanionCharacterId characterId;
        Runnable onBinding;

        private TestController() {
            super(null, null);
        }

        static TestController of(LivingEntity mob, UUID owner, Character character, TestWorld world) throws Exception {
            TestController controller = stub(TestController.class);
            controller.mob = mob;
            controller.world = world;
            controller.ownerUuid = owner;
            controller.characterId = CompanionCharacterId.of(character.id());
            field(PlayerEngineController.class, "defaultStateAuthorization")
                    .set(controller, new CompanionDefaultStateAuthorization(controller.characterId));
            if (mob instanceof AutomatoneEntity body) {
                body.controller = controller;
            }
            return controller;
        }

        @Override public LivingEntity getEntity() { return mob; }
        @Override public LivingEntity getPlayer() { return mob; }
        @Override public ServerLevel getWorld() { return world; }
        @Override public boolean hasCanonicalDefaultStateBinding() {
            if (onBinding != null) {
                onBinding.run();
            }
            return true;
        }
        @Override public boolean hasActiveNonIdleUserTask() { return false; }
        @Override public void stop() { }
        @Override public void stopWithRespawnNotification(ServerPlayer owner) { }
        @Override public void unregisterFromGlobalRegistryWithReason(String reason) {
            PlayerEngineController.staticControllers.remove(mob.getUUID(), this);
        }
        @Override public SimpleChunkTracker getChunkTracker() { return null; }
        @Override public UUID getCompanionOwnerUuid() { return ownerUuid; }
        @Override public CompanionCharacterId getCompanionCharacterId() { return characterId; }
    }

    private static final class TestMob extends Zombie {
        TestWorld world;
        UUID uuid;

        private TestMob() {
            super(null);
        }

        @Override public UUID getUUID() { return uuid; }
        @Override public float getHealth() { return 20.0F; }
        @Override public ServerLevel level() { return world; }
        @Override public ChunkPos chunkPosition() { return new ChunkPos(BlockPos.containing(position())); }
    }

    /** Without a level, a summon ends after its checks. With one, the real manager looks for or creates a body. */
    private static final class TestPlayer extends ServerPlayer implements IEntityPersistentData {
        GameProfile profile;
        TestServer testServer;
        CompoundTag data;
        TestWorld world;
        List<String> messages;
        boolean randomFails;
        boolean dataFails;

        private TestPlayer() {
            super(null, null, null, null);
        }

        @Override public GameProfile getGameProfile() { return profile; }
        @Override public UUID getUUID() { return profile.getId(); }
        @Override public Component getName() { return Component.literal(profile.getName()); }
        @Override public MinecraftServer getServer() { return testServer; }
        @Override public ServerLevel level() { return world; }
        @Override public ServerLevel serverLevel() { return world; }
        @Override public BlockPos blockPosition() { return BlockPos.containing(position()); }
        @Override public RandomSource getRandom() {
            failIf(randomFails);
            return RandomSource.create(1);
        }
        /** The manager reads it right before it creates a body. */
        @Override public float getYRot() {
            world.skipControllers(true);
            return 0.0F;
        }
        @Override public CompoundTag getPersistentData() {
            failIf(dataFails);
            return data;
        }
        private static void failIf(boolean fails) {
            if (fails) {
                throw new IllegalStateException("the owner's data is unavailable");
            }
        }
        @Override public void sendSystemMessage(Component message) { messages.add(message.toString()); }
    }

    private static final class TestPlayers extends PlayerList {
        Map<UUID, ServerPlayer> online;

        private TestPlayers() {
            super(null, null, null, 2);
        }

        @Override public ServerPlayer getPlayer(UUID uuid) { return online.get(uuid); }
        @Override public List<ServerPlayer> getPlayers() { return List.copyOf(online.values()); }
    }

    private static final class TestWorld extends ServerLevel {
        TestServer server;
        ResourceKey<Level> dimension;
        TestChunks chunks;
        Map<UUID, Entity> entities;
        SpawnFault spawnFault;
        int spawnCalls;
        boolean spawned;

        private TestWorld() {
            super(null, null, null, null, null, null, null, false, 0, null, false, null);
        }

        @Override public MinecraftServer getServer() { return server; }
        @Override public Entity getEntity(UUID id) {
            Entity entity = entities.get(id);
            return entity == null || entity.isRemoved() ? null : entity;
        }
        @Override public Iterable<Entity> getAllEntities() {
            return entities.values().stream().filter(entity -> !entity.isRemoved()).toList();
        }
        /** Nobody stands in the way of a new body. */
        @Override public <T extends Entity> List<T> getEntities(
                EntityTypeTest<Entity, T> type, AABB area, Predicate<? super T> filter) { return List.of(); }
        @Override public RegistryAccess registryAccess() { return RegistryAccess.EMPTY; }
        @Override public ServerChunkCache getChunkSource() { return chunks; }
        @Override public ResourceKey<Level> dimension() { return dimension; }
        @Override public void resetEmptyTime() { }
        /** The manager's attempt check reads it right after it created a body. */
        @Override public long getGameTime() {
            skipControllers(spawned);
            return chunks.clock;
        }

        /** A real controller needs a mod loader. A body creates none on a level that says it is the client's. */
        void skipControllers(boolean skip) {
            try {
                field(Level.class, "isClientSide").setBoolean(this, skip);
            } catch (ReflectiveOperationException impossible) {
                throw new AssertionError(impossible);
            }
        }

        @Override public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) { return null; }
        @Override public boolean addFreshEntity(Entity entity) {
            spawnCalls++;
            if (spawnFault == null) {
                entities.put(entity.getUUID(), entity);
                spawned = true;
                skipControllers(true);
                // The manager would now let the body construct its controller, except when an old body goes first.
                AutomatoneEntity body = (AutomatoneEntity) entity;
                try {
                    if (!field(AutomatoneEntity.class, "deferControllerInitialization").getBoolean(body)) {
                        PlayerEngineController.staticControllers.put(body.getUUID(), TestController.of(
                                body, OwnerCharacterStoragePaths.ownerUuidOrNull(body), body.character, this));
                    }
                } catch (Exception impossible) {
                    throw new AssertionError(impossible);
                }
            }
            return spawnFault != SpawnFault.NOT_ADDED;
        }
    }

    /** The ticket store. A chunk is ready as soon as it has a ticket. */
    private static final class TestChunks extends ServerChunkCache implements ServerChunkManagerAccessor, TicketClock {
        Map<ChunkPos, Set<Object>> tickets;
        long clock;

        private TestChunks() {
            super(null, null, null, null, null, null, 0, 0, false, null, null, null);
        }

        @Override public long playerengine$ticketClock() { return clock; }
        @Override public <T> void addRegionTicket(TicketType<T> type, ChunkPos pos, int distance, T key) {
            tickets.computeIfAbsent(pos, ignored -> new HashSet<>()).add(key);
        }
        @Override public <T> void removeRegionTicket(TicketType<T> type, ChunkPos pos, int distance, T key) {
            tickets.computeIfPresent(pos, (ignored, keys) -> {
                keys.remove(key);
                return keys.isEmpty() ? null : keys;
            });
        }
        @Override public LevelChunk automatone$getChunkNow(int x, int z) { return null; }
        @Override public boolean hasChunk(int x, int z) { return tickets.containsKey(new ChunkPos(x, z)); }
    }

    private static final class TestServer extends MinecraftServer {
        int ticks;
        boolean sameThread;
        Path worldRoot;
        List<TestWorld> levels;
        TestPlayers players;

        private TestServer() {
            super(null, null, null, null, null, null, null, null);
        }

        @Override public int getTickCount() { return ticks; }
        @Override public boolean isSameThread() { return sameThread; }
        @Override public Path getWorldPath(LevelResource resource) { return worldRoot; }
        @Override public PlayerList getPlayerList() { return players; }
        @Override public Iterable<ServerLevel> getAllLevels() { return List.copyOf(levels); }
        @Override public ServerLevel getLevel(ResourceKey<Level> dimension) {
            return levels.stream().filter(level -> level.dimension == dimension).findFirst().orElse(null);
        }
        @Override public boolean isDedicatedServer() { return false; }
        @Override protected boolean initServer() { throw new AssertionError("No live server"); }
        @Override public int getOperatorUserPermissionLevel() { return 4; }
        @Override public int getFunctionCompilationLevel() { return 2; }
        @Override public boolean shouldRconBroadcast() { return false; }
        @Override protected SampleLogger getTickTimeLogger() { return null; }
        @Override public boolean isTickTimeLoggingEnabled() { return false; }
        @Override public SystemReport fillServerSystemReport(SystemReport report) { return report; }
        @Override public int getRateLimitPacketsPerSecond() { return 0; }
        @Override public boolean isEpollEnabled() { return false; }
        @Override public boolean isCommandBlockEnabled() { return false; }
        @Override public boolean isPublished() { return false; }
        @Override public boolean shouldInformAdmins() { return false; }
        @Override public boolean isSingleplayerOwner(GameProfile profile) { return false; }
    }
}
