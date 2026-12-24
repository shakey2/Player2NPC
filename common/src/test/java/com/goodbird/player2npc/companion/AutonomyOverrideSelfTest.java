package com.goodbird.player2npc.companion;

import com.google.gson.JsonPrimitive;
import com.player2.playerengine.autonomy.AutonomyOrder;
import com.player2.playerengine.autonomy.AutonomyPolicy;
import com.player2.playerengine.autonomy.CompanionAutonomy;
import com.player2.playerengine.autonomy.CompanionAutonomyStore;
import com.player2.playerengine.autonomy.OwnerOverride;
import com.player2.playerengine.player2api.Player2NpcOwnerSettingsReader;
import com.player2.playerengine.player2api.Player2NpcPersistencePaths;
import com.player2.playerengine.state.CompanionDefaultState;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * The owner's override as Player2NPC writes it and the engine reads it: flips, own values beside them, and what
 * happens to a damaged {@code user-settings.json}. Every effective value is read with the engine's own code, so the
 * two mods agree on the file.
 */
public final class AutonomyOverrideSelfTest {
    private static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final List<String> COMPANIONS = List.of("c1", "c2", "c3", "c4", "not-loaded");

    private AutonomyOverrideSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        Path world = Files.createTempDirectory("player2npc-autonomy-override-");
        try {
            flipsReachEveryCompanionAndTouchNoCompanionFile(Files.createDirectory(world.resolve("flips")));
            onlyABooleanIsSavedAndAlwaysWithAFlipId(Files.createDirectory(world.resolve("values")));
            anotherSettingSavedOverADamagedFileKeepsAutonomyOff(Files.createDirectory(world.resolve("damaged-other")));
            theOverrideSavedOverADamagedFileIsAFlip(Files.createDirectory(world.resolve("damaged-flip")));
        } finally {
            try (Stream<Path> paths = Files.walk(world)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
        System.out.println("AutonomyOverrideSelfTest: all checks passed");
    }

    private static void flipsReachEveryCompanionAndTouchNoCompanionFile(Path world) throws Exception {
        OwnerUserSettingsStorage.flipAutonomy(settings(world, OWNER), false);
        OwnerUserSettingsStorage.flipAutonomy(settings(world, OTHER), false);
        own(world, OWNER, "c1", false);
        own(world, OWNER, "c2", true);
        own(world, OTHER, "theirs", true);
        check(!effective(world, OWNER, "c1") && effective(world, OWNER, "c2"), "own values count");
        check(!effective(world, OWNER, "c3"), "a companion without a file follows the override");

        String flip = override(world, OWNER).flipId();
        List<String> before = files(world);
        OwnerUserSettingsStorage.flipAutonomy(settings(world, OWNER), true);
        check(!override(world, OWNER).flipId().equals(flip), "a new flip id");
        for (String companion : COMPANIONS) {
            check(effective(world, OWNER, companion), "a flip on reaches " + companion);
            check(!Files.exists(file(world, OWNER, "c3")), "a flip creates no companion file");
        }
        check(files(world).equals(before), "a flip changes no companion file");
        check(effective(world, OTHER, "theirs") && !effective(world, OTHER, "c3"), "the other owner is unchanged");

        own(world, OWNER, "c1", false);
        check(!effective(world, OWNER, "c1") && effective(world, OWNER, "c2"),
                "a companion changed by hand keeps its own value, also when read again after a restart");

        before = files(world);
        OwnerUserSettingsStorage.flipAutonomy(settings(world, OWNER), false);
        for (String companion : COMPANIONS) {
            check(!effective(world, OWNER, companion), "the next flip reaches " + companion);
        }
        OwnerUserSettingsStorage.flipAutonomy(settings(world, OWNER), true);
        check(effective(world, OWNER, "c1"), "the value from before the flips stays outdated");
        check(files(world).equals(before), "flips change no companion file");
        check(effective(world, OTHER, "theirs") && !effective(world, OTHER, "c3"), "the other owner is unchanged");
    }

    private static void onlyABooleanIsSavedAndAlwaysWithAFlipId(Path world) throws Exception {
        Path path = settings(world, OWNER);
        for (JsonPrimitive wrong : new JsonPrimitive[] {new JsonPrimitive("true"), new JsonPrimitive(1), null}) {
            try {
                OwnerUserSettingsStorage.savePlainKey(path,
                        OwnerUserSettingsStorage.KEY_AUTONOMOUS_MODE_OVERRIDE, wrong);
                throw new AssertionError("accepted " + wrong);
            } catch (IOException expected) {
                check("invalid_value".equals(expected.getMessage()), "invalid_value");
            }
        }
        check(Files.notExists(path), "nothing is written for a wrong value");
        try {
            OwnerUserSettingsStorage.savePlainKey(path,
                    OwnerUserSettingsStorage.KEY_AUTONOMOUS_MODE_FLIP_ID, new JsonPrimitive("mine"));
            throw new AssertionError("the flip id is not a setting of its own");
        } catch (IOException expected) {
            check(Files.notExists(path), "the flip id alone is never saved");
        }

        OwnerUserSettingsStorage.savePlainKey(path,
                OwnerUserSettingsStorage.KEY_AUTONOMOUS_MODE_OVERRIDE, new JsonPrimitive(true));
        OwnerOverride first = override(world, OWNER);
        check(first.value() && !first.flipId().equals("initial"), "savePlainKey writes value and flip id");
        OwnerUserSettingsStorage.flipAutonomy(path, true);
        check(!override(world, OWNER).flipId().equals(first.flipId()), "flipAutonomy always writes");
    }

    private static void anotherSettingSavedOverADamagedFileKeepsAutonomyOff(Path world) throws Exception {
        Path path = settings(world, OWNER);
        OwnerUserSettingsStorage.flipAutonomy(path, true);
        String flip = override(world, OWNER).flipId();
        own(world, OWNER, "c1", true);
        for (Runnable2 save : new Runnable2[] {
                () -> OwnerUserSettingsStorage.savePlainKey(path,
                        OwnerUserSettingsStorage.KEY_SURGE_ROUTING, new JsonPrimitive(false)),
                () -> OwnerUserSettingsStorage.saveSnapshot(path, OwnerUserSettingsStorage.Snapshot.defaults())}) {
            Files.writeString(path, "{damaged", StandardCharsets.UTF_8);
            check(!effective(world, OWNER, "c1") && !effective(world, OWNER, "c2"),
                    "damaged: off, also with an own value");
            save.run();
            OwnerOverride replaced = override(world, OWNER);
            check(!replaced.unreadable() && Boolean.FALSE.equals(replaced.value()), "the new file starts off");
            check(!replaced.flipId().equals(flip) && !replaced.flipId().equals("initial"), "with a new flip id");
            check(!effective(world, OWNER, "c1") && !effective(world, OWNER, "c2"),
                    "no companion changes, and own values from before the damage do not come back");
            check(Files.exists(path.resolveSibling("user-settings.json.corrupt")), "the damaged bytes are kept");
            flip = replaced.flipId();
        }
    }

    private static void theOverrideSavedOverADamagedFileIsAFlip(Path world) throws Exception {
        Path path = settings(world, OWNER);
        for (boolean value : new boolean[] {false, true}) {
            own(world, OWNER, "c1", !value);
            write(file(world, OWNER, "ordered"), new CompanionAutonomy(null, null, new AutonomyOrder(
                    CompanionDefaultState.IDLE, override(world, OWNER).flipId(), null),
                    CompanionAutonomy.State.CURRENT));
            Files.createDirectories(path.getParent());
            Files.writeString(path, "[damaged", StandardCharsets.UTF_8);
            OwnerUserSettingsStorage.flipAutonomy(path, value);
            check(override(world, OWNER).value() == value, "saved over a damaged file: " + value);
            check(effective(world, OWNER, "c1") == value && effective(world, OWNER, "c2") == value,
                    "and applied as a flip: " + value);
            check(AutonomyPolicy.activeOrder(override(world, OWNER),
                    CompanionAutonomyStore.read(world, OWNER, "ordered")).isEmpty(), "old orders are over");
        }
    }

    @FunctionalInterface
    private interface Runnable2 {
        void run() throws IOException;
    }

    private static Path settings(Path world, UUID owner) {
        return Player2NpcPersistencePaths.userSettingsFile(world, owner);
    }

    private static Path file(Path world, UUID owner, String characterId) {
        return Player2NpcPersistencePaths.autonomyFile(world, owner, characterId);
    }

    private static OwnerOverride override(Path world, UUID owner) {
        return Player2NpcOwnerSettingsReader.autonomyOverride(world, owner);
    }

    private static boolean effective(Path world, UUID owner, String characterId) {
        // The starting value is on: a saved override has to beat it, and a damaged file has to ignore it.
        return AutonomyPolicy.effective(override(world, owner),
                CompanionAutonomyStore.read(world, owner, characterId), true);
    }

    /** A card switch: the value with the owner's current flip id. */
    private static void own(Path world, UUID owner, String characterId, boolean value) {
        write(file(world, owner, characterId), new CompanionAutonomy(value, override(world, owner).flipId(), null,
                CompanionAutonomy.State.CURRENT));
    }

    private static void write(Path file, CompanionAutonomy value) {
        check(CompanionAutonomyStore.write(file, value), "companion file written");
    }

    /** Every companion file of the world with its content. */
    private static List<String> files(Path world) throws IOException {
        List<String> found = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(world)) {
            for (Path path : paths.filter(p -> p.getFileName().toString().equals("autonomy.json")).sorted().toList()) {
                found.add(path + " " + Files.getLastModifiedTime(path) + " " + Files.readString(path));
            }
        }
        return found;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("AutonomyOverrideSelfTest failed: " + message);
        }
    }
}
