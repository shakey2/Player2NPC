package com.goodbird.player2npc.companion;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.player2.playerengine.agentic.elliegps.EllieGPSMigrationAtomicFiles;
import com.player2.playerengine.autonomy.AutonomyService;
import com.player2.playerengine.player2api.Player2NpcPersistencePaths;
import com.player2.playerengine.state.CompanionCharacterId;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The starting value of autonomous mode in a world: ON, unless the world has companions from before this version.
 * Decided once, at server start and before any player joins, and kept in {@code autonomy_start.json}.
 * {@code user-settings.json} is never evidence, and neither are the folders and files the mods write in worlds without
 * companions.
 */
public final class WorldAutonomyStart {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final int SCHEMA_VERSION = 1;
    private static final String PLAYER_DATA_KEY = "Player2NPC_persistantData";
    private static final List<String> COMPANION_KEYS =
            List.of("companions", "despawnedCompanions", "companionKnownCharacters");

    /** The value of this session, and whether it still has to be written. */
    record Result(boolean value, boolean unwritten) {
    }

    private static final Map<MinecraftServer, Result> UNWRITTEN = new IdentityHashMap<>();

    private WorldAutonomyStart() {
    }

    public static synchronized void serverStarting(MinecraftServer server) {
        Result result = decide(server.getWorldPath(LevelResource.ROOT),
                server.getWorldData().getLoadedPlayerTag());
        if (result.unwritten()) {
            UNWRITTEN.put(server, result);
        }
        AutonomyService.setWorldStart(server, result.value());
    }

    /** The second try for a value that could not be written at start. */
    public static synchronized void serverStopped(MinecraftServer server) {
        Result result = UNWRITTEN.remove(server);
        if (result != null) {
            retry(server.getWorldPath(LevelResource.ROOT), result);
        }
    }

    /**
     * The saved file decides; without one the world is searched for companions and the answer is written.
     *
     * @param levelPlayer the player data inside {@code level.dat}, or null
     */
    static Result decide(Path worldRoot, CompoundTag levelPlayer) {
        Path file = Player2NpcPersistencePaths.autonomyStartFile(worldRoot);
        if (!Files.notExists(file)) {
            return new Result(read(file), false);
        }
        boolean value = !hasCompanions(worldRoot, levelPlayer);
        return new Result(value, !write(file, value));
    }

    static void retry(Path worldRoot, Result result) {
        Path file = Player2NpcPersistencePaths.autonomyStartFile(worldRoot);
        if (Files.notExists(file)) {
            write(file, result.value());
        }
    }

    /** A damaged or newer file is off and stays as it is. */
    private static boolean read(Path file) {
        try {
            JsonObject json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonElement version = json.get("schemaVersion");
            JsonElement value = json.get("startValue");
            // Compared exactly: an int cast would also take 1.5 and 4294967297 for 1.
            if (version.getAsJsonPrimitive().isNumber()
                    && version.getAsBigDecimal().compareTo(BigDecimal.valueOf(SCHEMA_VERSION)) == 0
                    && value.getAsJsonPrimitive().isBoolean()) {
                return value.getAsBoolean();
            }
        } catch (IOException | RuntimeException broken) {
            // Falls through to the one warning below, which carries no file content.
        }
        LOGGER.warn("{} is unreadable or from a newer version; autonomous mode starts off in this world", file);
        return false;
    }

    private static boolean write(Path file, boolean value) {
        JsonObject json = new JsonObject();
        json.addProperty("schemaVersion", SCHEMA_VERSION);
        json.addProperty("startValue", value);
        try {
            EllieGPSMigrationAtomicFiles.writeAtomically(file, json.toString().getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException | RuntimeException failed) {
            LOGGER.warn("Could not save {}", file);
            return false;
        }
    }

    /** Stops at the first companion found. A folder or file that cannot be read counts as found. */
    private static boolean hasCompanions(Path worldRoot, CompoundTag levelPlayer) {
        try {
            Path data = Player2NpcPersistencePaths.persistentDataRoot(worldRoot);
            return hasOwnerCompanion(Player2NpcPersistencePaths.ownersRoot(worldRoot))
                    || hasOlderFolder(data)
                    || hasPlayerData(levelPlayer)
                    || hasSavedPlayer(worldRoot.resolve("playerdata"));
        } catch (IOException | RuntimeException unreadable) {
            LOGGER.warn("Could not search this world for companions; autonomous mode starts off");
            return true;
        }
    }

    /** {@code owners/<uuid>/<character id>/} of any owner. */
    private static boolean hasOwnerCompanion(Path owners) throws IOException {
        for (Path owner : entries(owners, Files::isDirectory)) {
            if (!isUuid(name(owner))) {
                continue;
            }
            for (Path character : entries(owner, Files::isDirectory)) {
                if (CompanionCharacterId.isValid(name(character))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** {@code persistentdata/<uuid>/<id>/} or {@code persistentdata/<id>/} with a companion's files. */
    private static boolean hasOlderFolder(Path data) throws IOException {
        for (Path folder : entries(data, Files::isDirectory)) {
            if (name(folder).equals("owners")) {
                continue;
            }
            if (holdsCompanionFiles(folder)) {
                return true;
            }
            if (isUuid(name(folder))) {
                for (Path character : entries(folder, Files::isDirectory)) {
                    if (holdsCompanionFiles(character)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean holdsCompanionFiles(Path folder) {
        return !Files.notExists(folder.resolve("inventory.dat"))
                || !Files.notExists(folder.resolve("conversation.jsonl"));
    }

    private static boolean hasSavedPlayer(Path playerData) throws IOException {
        for (Path file : entries(playerData, path -> name(path).endsWith(".dat"))) {
            if (hasPlayerData(readPlayerData(file))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasPlayerData(CompoundTag player) {
        if (player == null || !player.contains(PLAYER_DATA_KEY)) {
            return false;
        }
        CompoundTag saved = player.getCompound(PLAYER_DATA_KEY);
        for (String key : COMPANION_KEYS) {
            Tag companions = saved.get(key);
            if (companions != null && !(companions instanceof CompoundTag empty && empty.isEmpty())) {
                return true;
            }
        }
        return false;
    }

    /** The one call that differs between the Minecraft versions. */
    private static CompoundTag readPlayerData(Path file) throws IOException {
        return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
    }

    /** Empty only for a folder that is certainly not there; throws for one that cannot be listed. */
    private static List<Path> entries(Path folder, Predicate<Path> wanted) throws IOException {
        List<Path> found = new ArrayList<>();
        if (Files.notExists(folder)) {
            return found;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder)) {
            stream.forEach(path -> {
                if (wanted.test(path)) {
                    found.add(path);
                }
            });
        }
        return found;
    }

    private static String name(Path path) {
        return path.getFileName().toString();
    }

    private static boolean isUuid(String name) {
        try {
            return UUID.fromString(name).toString().equalsIgnoreCase(name);
        } catch (IllegalArgumentException notOne) {
            return false;
        }
    }
}
