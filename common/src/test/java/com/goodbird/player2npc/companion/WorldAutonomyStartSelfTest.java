package com.goodbird.player2npc.companion;

import com.player2.playerengine.player2api.Player2NpcPersistencePaths;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

/**
 * The starting value of autonomous mode in a world (masterplan/autonomous-mode-plan.md, "Starting value of a world"),
 * one world folder for each row of the table.
 */
public final class WorldAutonomyStartSelfTest {
    private static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static Path root;
    private static int worlds;

    private WorldAutonomyStartSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        root = Files.createTempDirectory("player2npc-autonomy-start-");
        try {
            worldsWithoutCompanionsStartOn();
            worldsWithCompanionsStartOff();
            whatCannotBeReadCountsAsFound();
            theSavedFileDecides();
            aDamagedOrNewerFileIsOffAndStays();
            aValueThatCannotBeWrittenIsTriedAgain();
        } finally {
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
        System.out.println("WorldAutonomyStartSelfTest: all checks passed");
    }

    private static void worldsWithoutCompanionsStartOn() throws Exception {
        Path world = world();
        expect(world, null, true, "a new world");

        world = world();
        playerData(world, new CompoundTag());
        expect(world, new CompoundTag(), true, "an old world that never had this mod");

        world = world();
        Path data = Player2NpcPersistencePaths.persistentDataRoot(world);
        touch(data.resolve("migrations").resolve("elliegps.json"));
        touch(data.resolve("server_username_uuid_cache.json"));
        touch(data.resolve("elliegps").resolve("waypoints.json"));
        expect(world, null, true, "a world with this mod's own files and no companion");

        world = world();
        touch(Player2NpcPersistencePaths.userSettingsFile(world, OWNER));
        playerData(world, saved("companions", new CompoundTag()));
        CompoundTag empty = saved("despawnedCompanions", new CompoundTag());
        empty.getCompound("Player2NPC_persistantData").put("companionKnownCharacters", new CompoundTag());
        expect(world, empty, true, "user settings and empty player data are no evidence");
    }

    private static void worldsWithCompanionsStartOff() throws Exception {
        Path world = world();
        Files.createDirectories(Player2NpcPersistencePaths.ownersRoot(world).resolve(OWNER.toString()).resolve("c1"));
        expect(world, null, false, "an owner's companion folder");

        world = world();
        Path data = Player2NpcPersistencePaths.persistentDataRoot(world);
        touch(data.resolve(UUID.randomUUID().toString()).resolve("c1").resolve("inventory.dat"));
        expect(world, null, false, "an older <uuid>/<id> folder");

        world = world();
        touch(Player2NpcPersistencePaths.persistentDataRoot(world).resolve("c1").resolve("conversation.jsonl"));
        expect(world, null, false, "an older <id> folder");

        for (String key : List.of("companions", "despawnedCompanions", "companionKnownCharacters")) {
            CompoundTag one = new CompoundTag();
            one.putString("name", "value");

            world = world();
            playerData(world, saved(key, one));
            expect(world, null, false, "playerdata only: " + key);

            expect(world(), saved(key, one), false, "level.dat player only: " + key);
        }
    }

    private static void whatCannotBeReadCountsAsFound() throws Exception {
        Path world = world();
        touch(world.resolve("playerdata").resolve(OWNER + ".dat"));
        expect(world, null, false, "player data that cannot be read");

        world = world();
        touch(Player2NpcPersistencePaths.ownersRoot(world));
        expect(world, null, false, "a folder that cannot be listed");
    }

    private static void theSavedFileDecides() throws Exception {
        for (boolean value : new boolean[] {true, false}) {
            Path world = world();
            write(start(world), "{\"schemaVersion\":1,\"startValue\":" + value + "}");
            check(WorldAutonomyStart.decide(world, null).value() == value, "opened before: as saved");
            Files.createDirectories(Player2NpcPersistencePaths.ownersRoot(world)
                    .resolve(OWNER.toString()).resolve("c1"));
            check(WorldAutonomyStart.decide(world, null).value() == value,
                    "companions made since, also by an older version, change nothing");
            Path copy = world();
            Files.createDirectories(start(copy).getParent());
            Files.copy(start(world), start(copy));
            check(WorldAutonomyStart.decide(copy, null).value() == value, "a copy of a world");
        }
        Path world = world();
        Path companion = Player2NpcPersistencePaths.ownersRoot(world).resolve(OWNER.toString()).resolve("c1");
        Files.createDirectories(companion);
        check(!WorldAutonomyStart.decide(world, null).value(), "first start");
        Files.delete(companion);
        check(!WorldAutonomyStart.decide(world, null).value(), "all companions deleted after the first start");
    }

    private static void aDamagedOrNewerFileIsOffAndStays() throws Exception {
        for (String content : List.of("not json", "[]", "{}", "{\"schemaVersion\":1}",
                "{\"schemaVersion\":1,\"startValue\":\"true\"}", "{\"schemaVersion\":2,\"startValue\":true}",
                "{\"schemaVersion\":1.5,\"startValue\":true}", "{\"schemaVersion\":4294967297,\"startValue\":true}")) {
            Path world = world();
            write(start(world), content);
            WorldAutonomyStart.Result result = WorldAutonomyStart.decide(world, null);
            check(!result.value() && !result.unwritten(), "off: " + content);
            WorldAutonomyStart.retry(world, result);
            check(content.equals(Files.readString(start(world))), "not rewritten: " + content);
        }
    }

    private static void aValueThatCannotBeWrittenIsTriedAgain() throws Exception {
        // A file where the mod's folder belongs: nothing can be saved below it.
        Path world = world();
        Path inTheWay = world.resolve("player2npc");
        touch(inTheWay);
        WorldAutonomyStart.Result result = WorldAutonomyStart.decide(world, null);
        check(result.value() && result.unwritten(), "the computed value is used for this session");
        Files.delete(inTheWay);
        WorldAutonomyStart.retry(world, result);
        check(Files.exists(start(world)) && WorldAutonomyStart.decide(world, null).value(),
                "written at server stop");

        world = world();
        inTheWay = world.resolve("player2npc");
        touch(inTheWay);
        result = WorldAutonomyStart.decide(world, null);
        WorldAutonomyStart.retry(world, result);
        check(result.value() && result.unwritten() && Files.isRegularFile(inTheWay), "not at start, not at stop");
        Files.delete(inTheWay);
        Files.createDirectories(Player2NpcPersistencePaths.ownersRoot(world).resolve(OWNER.toString()).resolve("c1"));
        check(!WorldAutonomyStart.decide(world, null).value(),
                "the next start looks again, finds the companion made in between and says off");
    }

    /** The first start of a world gives the value and saves it; the second reads it instead of looking again. */
    private static void expect(Path world, CompoundTag levelPlayer, boolean value, String row) throws IOException {
        WorldAutonomyStart.Result result = WorldAutonomyStart.decide(world, levelPlayer);
        check(result.value() == value && !result.unwritten(), row);
        check(("{\"schemaVersion\":1,\"startValue\":" + value + "}").equals(Files.readString(start(world))),
                "saved: " + row);
        check(WorldAutonomyStart.decide(world, levelPlayer).value() == value, "second start: " + row);
    }

    private static Path world() throws IOException {
        return Files.createDirectory(root.resolve("world" + worlds++));
    }

    private static Path start(Path world) {
        return Player2NpcPersistencePaths.autonomyStartFile(world);
    }

    private static CompoundTag saved(String key, CompoundTag companions) {
        CompoundTag data = new CompoundTag();
        data.put(key, companions);
        CompoundTag player = new CompoundTag();
        player.put("Player2NPC_persistantData", data);
        return player;
    }

    private static void playerData(Path world, CompoundTag player) throws IOException {
        Path file = world.resolve("playerdata").resolve(OWNER + ".dat");
        Files.createDirectories(file.getParent());
        NbtIo.writeCompressed(player, file.toFile());
    }

    private static void touch(Path file) throws IOException {
        write(file, "x");
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("WorldAutonomyStartSelfTest failed: " + message);
        }
    }
}
