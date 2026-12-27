package com.goodbird.player2npc.companion.autonomy;

import com.mojang.authlib.GameProfile;
import com.player2.playerengine.autonomy.AutonomyService;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.SystemReport;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.debugchart.SampleLogger;
import net.minecraft.world.level.storage.LevelResource;
import sun.misc.Unsafe;

/**
 * The setup guide's message hold (masterplan/autonomous-mode-plan.md, test 33). What the hold does to messages is tested
 * in another piece.
 */
public final class AutonomyMessageHoldSelfTest {
    private static final UUID OWNER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OTHER = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static Path root;

    private AutonomyMessageHoldSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        root = Files.createTempDirectory("player2npc-message-hold-");
        try {
            holdBeforeAnyCompanionExists();
            guidePortHoldsWithoutPlayerList();
            sameValueTwiceChangesNothing();
            holdIsForThatPlayerOnly();
            logoutClearsTheHold();
            serverStopClearsTheHold();
            playerOverloadPassesServerAndUuid();
        } finally {
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
        System.out.println("AutonomyMessageHoldSelfTest: all checks passed");
    }

    private static void holdBeforeAnyCompanionExists() throws Exception {
        TestServer server = server();
        AutonomyMessageHold.setHeld(server, OWNER, true);
        expect(AutonomyService.setupHeld(server, OWNER), true, "hold set before any companion");
        AutonomyMessageHold.setHeld(server, OWNER, false);
        expect(AutonomyService.setupHeld(server, OWNER), false, "hold released");
    }

    /** Exercise the real guide port while no player list exists (join and disconnect boundary). */
    private static void guidePortHoldsWithoutPlayerList() throws Exception {
        TestServer server = server();
        Class<?> type = Class.forName("com.goodbird.player2npc.companion.onboarding.OnboardingService$ServerPort");
        var constructor = type.getDeclaredConstructor(MinecraftServer.class);
        constructor.setAccessible(true);
        Object port = constructor.newInstance(server);
        var setHeld = type.getDeclaredMethod("setHeld", UUID.class, boolean.class);
        setHeld.setAccessible(true);
        setHeld.invoke(port, OWNER, true);
        expect(AutonomyService.setupHeld(server, OWNER), true, "guide holds before player-list registration");
        expect(AutonomyService.setupHeld(server, OTHER), false, "guide leaves another owner alone");
        setHeld.invoke(port, OWNER, false);
        expect(AutonomyService.setupHeld(server, OWNER), false, "guide releases without a registered player");
        AutonomyService.serverStopped(server);
    }

    private static void sameValueTwiceChangesNothing() throws Exception {
        TestServer server = server();
        AutonomyMessageHold.setHeld(server, OWNER, true);
        AutonomyMessageHold.setHeld(server, OWNER, true);
        expect(AutonomyService.setupHeld(server, OWNER), true, "held after the same value twice");
        AutonomyMessageHold.setHeld(server, OWNER, false);
        AutonomyMessageHold.setHeld(server, OWNER, false);
        expect(AutonomyService.setupHeld(server, OWNER), false, "released after the same value twice");
    }

    private static void holdIsForThatPlayerOnly() throws Exception {
        TestServer server = server();
        AutonomyMessageHold.setHeld(server, OWNER, true);
        expect(AutonomyService.setupHeld(server, OTHER), false, "another player is not held");
        expect(AutonomyService.setupHeld(server, OWNER), true, "the player is held");
    }

    private static void logoutClearsTheHold() throws Exception {
        TestServer server = server();
        AutonomyMessageHold.setHeld(server, OWNER, true);
        AutonomyService.ownerLeft(server, OWNER);
        expect(AutonomyService.setupHeld(server, OWNER), false, "logout clears the hold");
    }

    private static void serverStopClearsTheHold() throws Exception {
        TestServer server = server();
        AutonomyMessageHold.setHeld(server, OWNER, true);
        AutonomyService.serverStopped(server);
        expect(AutonomyService.setupHeld(server, OWNER), false, "server stop clears the hold");
    }

    private static void playerOverloadPassesServerAndUuid() throws Exception {
        TestServer server = server();
        TestPlayer player = allocate(TestPlayer.class);
        player.profile = new GameProfile(OWNER, "Owner");
        Field serverField = ServerPlayer.class.getField("server");
        serverField.setAccessible(true);
        serverField.set(player, server);
        AutonomyMessageHold.setHeld(player, true);
        expect(AutonomyService.setupHeld(server, OWNER), true, "player overload holds that player");
        AutonomyMessageHold.setHeld(player, false);
        expect(AutonomyService.setupHeld(server, OWNER), false, "player overload releases that player");
    }

    /** A fresh server per check, so that no state is shared between them. */
    private static TestServer server() throws Exception {
        TestServer server = allocate(TestServer.class);
        server.worldRoot = root;
        return server;
    }

    private static void expect(boolean actual, boolean expected, String what) {
        if (actual != expected) {
            throw new IllegalStateException("AutonomyMessageHoldSelfTest failed: " + what);
        }
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    static final class TestServer extends MinecraftServer {
        Path worldRoot;

        private TestServer() {
            super(null, null, null, null, null, null, null, null);
        }

        @Override
        public Path getWorldPath(LevelResource resource) {
            return worldRoot;
        }

        @Override public boolean isDedicatedServer() { return false; }
        @Override public boolean isSingleplayerOwner(GameProfile profile) { return false; }
        @Override public boolean isPublished() { return false; }
        @Override public CommandSourceStack createCommandSourceStack() { return null; }
        @Override public Commands getCommands() { return null; }
        @Override public PlayerList getPlayerList() { return null; }
        @Override public int getPlayerCount() { return 0; }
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
        @Override public boolean shouldInformAdmins() { return false; }
    }

    static final class TestPlayer extends ServerPlayer {
        GameProfile profile;

        private TestPlayer() {
            super(null, null, null, null);
        }

        @Override
        public UUID getUUID() {
            return profile.getId();
        }
    }
}
