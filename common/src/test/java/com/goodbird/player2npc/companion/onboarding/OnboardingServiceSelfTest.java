package com.goodbird.player2npc.companion.onboarding;

import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.check;
import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.equal;
import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.text;

import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.OwnerCharacterStoragePaths;
import com.goodbird.player2npc.companion.gui.Player2NpcGuiStateService;
import com.mojang.authlib.GameProfile;
import com.player2.playerengine.player2api.config.Player2PayerMode;
import com.player2.playerengine.player2api.config.Player2ServerConfigHolder;
import com.player2.playerengine.player2api.config.Player2ServerRuntimeConfig;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.SystemReport;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.debugchart.SampleLogger;
import net.minecraft.world.level.storage.LevelResource;
import sun.misc.Unsafe;

/**
 * The server's part of the setup guide: when it is due, its page, Finish, and when the first guide protects. The
 * session logic runs with real files and a fake port; the last case runs the menu's real packet service on a server
 * made without its constructor.
 */
public final class OnboardingServiceSelfTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    /** As the guide with five pages wrote it, without a page name. */
    private static final String OLD_FINISHED =
            "{\"schemaVersion\":1,\"page\":5,\"finished\":true,\"protectionUsed\":true}";

    private static final OnboardingTestSupport.Cases CASES =
            new OnboardingTestSupport.Cases("onboardingServiceSelfTest");

    private interface ServerCase {
        void run(OnboardingTestSupport.Server server) throws Exception;
    }

    private OnboardingServiceSelfTest() {
    }

    private static void run(String title, ServerCase body) {
        CASES.run(title, () -> {
            try (OnboardingTestSupport.Server server = new OnboardingTestSupport.Server()) {
                body.run(server);
            }
        });
    }

    public static void main(String[] args) throws Exception {
        checkedBy();
        pages();
        finish();
        fivePages();
        unsavedPage();
        otherFilesAndPlayers();
        protectionStarts();
        protectionEnds();
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        CASES.run("the menu's packets reach the guide", OnboardingServiceSelfTest::menuPackets);
        CASES.finish();
        com.goodbird.player2npc.client.gui.onboarding.OnboardingLimitsSaveSelfTest.runAll();
    }

    private static void checkedBy() {
        for (Player2PayerMode payer : Player2PayerMode.values()) {
            for (boolean proxy : new boolean[] {false, true}) {
                Player2ServerRuntimeConfig config = new Player2ServerRuntimeConfig();
                config.setPayerMode(payer);
                config.setDedicatedClientProxy(proxy);
                String row = ", " + payer + ", players' own computers " + proxy;
                CASES.run("checkedBy, singleplayer or LAN host" + row,
                        () -> equal("client", OnboardingService.checkedBy(true, config), "checkedBy"));
                CASES.run("checkedBy, LAN guest or dedicated" + row,
                        () -> equal(proxy ? "client" : "server", OnboardingService.checkedBy(false, config), "checkedBy"));
            }
        }
    }

    private static void pages() {
        run("a new player: due at page 1, nothing written", server -> {
            server.join(A);
            server.shows(A, true, 1, true);
            equal(List.of("snapshot true"), server.of(A, "snapshot"), "the client is told once");
            check(!Files.exists(server.file(A)), "no file on join");
        });
        run("a finished player gets nothing", server -> {
            server.stored(A, 6, true, true);
            server.join(A);
            equal(List.of(), server.events, "events");
            server.shows(A, false, 6, true);
        });
        run("the page is saved and the guide comes back to it", server -> {
            server.join(A);
            server.opened(A);
            server.page(A, 2, 3, 4);
            equal(text(4, false, true), server.read(A), "file");
            server.closed(A);
            server.rejoin(A);
            server.shows(A, true, 4, true);
            server.page(A, 3);
            equal(text(3, false, true), server.read(A), "one back");
        });
        run("only the page itself and its neighbours", server -> {
            server.stored(A, 3, false, true);
            server.join(A);
            for (String text : List.of("1", "5", "0", "6", "7", "-1", "", "x", "33", "3 ")) {
                equal("invalid_value", server.send(A, OnboardingFields.PAGE, text).reasonCode(), "page " + text);
            }
            server.shows(A, true, 3, true);
            server.events.clear();
            server.page(A, 3);
            equal(List.of(), server.events, "the same page is no change");
        });
        run("an unknown action, and a player without a session", server -> {
            server.join(A);
            equal("unsupported_action", server.send(A, "onboarding.other", "").reasonCode(), "unknown action");
            for (String action : List.of(OnboardingFields.OPENED, OnboardingFields.PAGE, OnboardingFields.CLOSED,
                    OnboardingFields.CHECK, OnboardingFields.AUTHORIZE, OnboardingFields.FINISH)) {
                equal("invalid_value", server.send(B, action, "1").reasonCode(), action);
            }
            check(server.fields(B).isEmpty(), "no fields, so no guide");
        });
        run("a damaged record: due at page 1, one warning", server -> {
            server.write(A, "{broken");
            server.join(A);
            server.shows(A, true, 1, true);
            equal(1, server.warnings.size(), "warnings");
            equal("{broken", server.read(A), "the join writes nothing");
            server.page(A, 2);
            equal(text(2, false, true), server.read(A), "the next save replaces it");
        });
        run("the message on join fails", server -> {
            server.snapshotFails = true;
            server.join(A);
            equal(1, server.warnings.size(), "warnings");
            server.shows(A, true, 1, true);
            server.ticks(1_200);
            equal(List.of("held true", "held false"), server.of(A, "held"), "the limit ends the hold");
        });
    }

    private static void finish() {
        run("nothing but Finish sets the finished mark", server -> {
            server.join(A);
            server.opened(A);
            server.page(A, 2, 3, 4, 5, 6);
            server.closed(A);
            server.rejoin(A);
            server.opened(A);
            server.page(A, 5, 6);
            server.closed(A);
            equal(text(6, false, true), server.read(A), "file");
            server.shows(A, true, 6, true);
        });
        run("Finish on pages 1-5 is refused", server -> {
            server.join(A);
            server.opened(A);
            for (int page = 1; page <= 5; page++) {
                server.page(A, page);
                equal("invalid_value", server.send(A, OnboardingFields.FINISH, 6).reasonCode(), "page " + page);
                check(server.read(A).contains("\"finished\":false"), "not finished on page " + page);
            }
        });
        run("Finish on page 6 writes, and twice is harmless", server -> {
            server.stored(A, 6, false, false);
            server.join(A);
            server.ok(A, OnboardingFields.FINISH, 6);
            equal(text(6, true, true), server.read(A), "file, with the protection mark");
            server.shows(A, false, 6, true);
            server.events.clear();
            server.ok(A, OnboardingFields.FINISH, 6);
            equal(List.of(), server.of(A, "saved"), "no second write");
            check(!server.events.contains("saved"), "no second write");
            equal("invalid_value", server.send(A, OnboardingFields.PAGE, 4).reasonCode(), "a page after Finish");
            server.opened(A);
            server.closed(A);
            equal(text(6, true, true), server.read(A), "file unchanged");
            server.events.clear();
            server.rejoin(A);
            equal(List.of(), server.events, "the next join shows no guide");
        });
        run("a failed Finish", server -> {
            server.stored(A, 6, false, true);
            server.join(A);
            server.saveFails = true;
            equal("save_failed", server.send(A, OnboardingFields.FINISH, 6).reasonCode(), "answer");
            equal("save_failed", server.send(A, OnboardingFields.FINISH, 6).reasonCode(), "second answer");
            server.shows(A, true, 6, true);
            equal(text(6, false, true), server.read(A), "file");
            server.rejoin(A);
            server.shows(A, true, 6, true);
            server.saveFails = false;
            server.ok(A, OnboardingFields.FINISH, 6);
            server.shows(A, false, 6, true);
        });
    }

    /** Records and clients of the guide with five pages, whose page 5 was "Keys and help". */
    private static void fivePages() {
        run("an old finished record stays finished", server -> {
            server.write(A, OLD_FINISHED);
            server.join(A);
            equal(List.of(), server.events, "no guide, no hold");
            equal("false", server.fields(A).get(OnboardingFields.DUE), "due");
            equal(OLD_FINISHED, server.read(A), "file unchanged");
        });
        run("an old unfinished record opens at the page the player left", server -> {
            for (int page = 1; page <= 5; page++) {
                server.write(A, OLD_FINISHED.replace("true}", "false}").replace("\"finished\":true", "\"finished\":false")
                        .replace("\"page\":5", "\"page\":" + page));
                server.rejoin(A);
                server.shows(A, true, page == 5 ? 6 : page, true);
            }
        });
        run("an old client finishes on its page 5", server -> {
            server.join(A);
            server.opened(A);
            server.page(A, 2, 3, 4, 5);
            server.ok(A, OnboardingFields.FINISH, 5);
            equal(text(5, true, true), server.read(A), "file");
            server.rejoin(A);
            equal("false", server.fields(A).get(OnboardingFields.DUE), "due");
        });
        run("an old client that opens at page 6 shows its page 5 and can finish", server -> {
            server.stored(A, 6, false, true);
            server.join(A);
            server.opened(A);
            server.ok(A, OnboardingFields.FINISH, 5);
            server.shows(A, false, 6, true);
        });
        run("an old client that opens at page 6 can go back and finish", server -> {
            server.stored(A, 6, false, true);
            server.join(A);
            server.opened(A);
            equal("invalid_value", server.send(A, OnboardingFields.PAGE, 4).reasonCode(), "its page 4 is two away");
            server.page(A, 5);
            server.ok(A, OnboardingFields.FINISH, 5);
        });
        run("an old client's Finish counts on its last page only", server -> {
            server.join(A);
            server.opened(A);
            for (int page = 1; page <= 4; page++) {
                server.page(A, page);
                equal("invalid_value", server.send(A, OnboardingFields.FINISH, 5).reasonCode(), "page " + page);
            }
        });
    }

    private static void unsavedPage() {
        run("an unsaved page outlives the session, not the server", server -> {
            server.stored(A, 3, false, true);
            server.join(A);
            server.join(B);
            server.opened(A);
            server.saveFails = true;
            server.page(A, 4);
            server.shows(A, true, 4, false);
            server.shows(B, true, 1, true);
            server.closed(A);
            server.events.clear();
            server.rejoin(A);
            server.shows(A, true, 4, false);
            equal(List.of("held true"), server.of(A, "held"), "hold restored on page 4");
            server.page(A, 5, 4);
            equal(1, server.warnings.size(), "one warning per player");
            server.sessions.clear();
            server.join(A);
            server.shows(A, true, 3, true);
        });
        run("a later save that works", server -> {
            server.stored(A, 3, false, true);
            server.join(A);
            server.saveFails = true;
            server.page(A, 4);
            server.saveFails = false;
            server.rejoin(A);
            server.page(A, 5);
            server.shows(A, true, 5, true);
            equal(text(5, false, true), server.read(A), "file");
            server.stored(A, 2, false, true);
            server.rejoin(A);
            server.shows(A, true, 2, true);
        });
        run("Finish saves an unsaved page too", server -> {
            server.stored(A, 5, false, true);
            server.join(A);
            server.saveFails = true;
            server.page(A, 6);
            server.shows(A, true, 6, false);
            server.saveFails = false;
            server.ok(A, OnboardingFields.FINISH, 6);
            server.shows(A, false, 6, true);
            equal(text(6, true, true), server.read(A), "file");
        });
        run("the first opening saves an unsaved page too", server -> {
            server.join(A);
            server.saveFails = true;
            server.page(A, 2);
            server.saveFails = false;
            server.opened(A);
            server.shows(A, true, 2, true);
            equal(text(2, false, true), server.read(A), "file");
        });
    }

    private static void otherFilesAndPlayers() {
        run("a world from before the guide", server -> {
            Path folder = server.file(A).getParent();
            Files.createDirectories(folder.resolve("companion"));
            Map<Path, String> before = Map.of(folder.resolve("user-settings.json"), "{\"autoRespawn\":true}",
                    folder.resolve("companion").resolve("display.json"), "{\"characterId\":\"companion\"}");
            for (Map.Entry<Path, String> file : before.entrySet()) {
                Files.writeString(file.getKey(), file.getValue());
            }
            server.join(A);
            server.shows(A, true, 1, true);
            server.opened(A);
            equal(List.of("start"), server.of(A, "start"), "its first guide protects");
            server.page(A, 2, 3, 4, 5, 6);
            server.ok(A, OnboardingFields.FINISH, 6);
            for (Map.Entry<Path, String> file : before.entrySet()) {
                equal(file.getValue(), Files.readString(file.getKey()), file.getKey().toString());
            }
            try (var files = Files.list(folder)) {
                equal(3L, files.count(), "only the record was added");
            }
        });
        run("two players", server -> {
            server.join(A);
            server.join(B);
            server.opened(A);
            server.page(A, 2);
            server.shows(B, true, 1, true);
            check(!Files.exists(server.file(B)), "B's record");
            server.opened(B);
            server.page(B, 2, 3);
            server.events.clear();
            server.page(A, 3, 4, 5, 6);
            server.ok(A, OnboardingFields.FINISH, 6);
            server.sessions.quit(A);
            check(server.events.stream().noneMatch(event -> event.endsWith(B.toString())), "nothing happens to B");
            server.shows(B, true, 3, true);
            equal(text(3, false, true), server.read(B), "B's file");
            server.rejoin(B);
            server.shows(B, true, 3, true);
        });
    }

    private static void protectionStarts() {
        run("the first opening saves the mark, then starts once", server -> {
            server.join(A);
            server.events.clear();
            server.opened(A);
            equal(List.of("saved", "start " + A), server.events, "order");
            equal(text(1, false, true), server.read(A), "file");
            server.opened(A);
            server.closed(A);
            server.opened(A);
            equal(1, server.of(A, "start").size(), "starts in this session");
            server.rejoin(A);
            server.opened(A);
            equal(1, server.of(A, "start").size(), "starts after a rejoin");
        });
        run("a finished record shown again", server -> {
            server.stored(A, 6, true, false);
            server.join(A);
            server.opened(A);
            equal(List.of(), server.events, "events");
        });
        for (String record : List.of("{broken", "{\"schemaVersion\":2,\"page\":3,\"protectionUsed\":false}")) {
            run("no start with " + record, server -> {
                server.write(A, record);
                server.join(A);
                server.opened(A);
                equal(List.of(), server.of(A, "start"), "starts");
                server.page(A, 2);
                equal(text(2, false, true), server.read(A), "the next write carries the mark");
            });
        }
        run("the mark can't be saved", server -> {
            server.join(A);
            server.saveFails = true;
            server.opened(A);
            equal(List.of(), server.of(A, "start"), "starts");
            equal(1, server.warnings.size(), "warnings");
            server.saveFails = false;
            server.opened(A);
            equal(List.of(), server.of(A, "start"), "only the session's first opening counts");
            server.page(A, 2);
            equal(text(2, false, false), server.read(A), "the mark is still not set");
            server.rejoin(A);
            server.opened(A);
            equal(List.of("start"), server.of(A, "start"), "the next session's first opening");
            equal(text(2, false, true), server.read(A), "file");
        });
        for (int page : new int[] {1, 4}) {
            run("the 60 seconds from the join, stored page " + page, server -> {
                for (UUID player : List.of(A, B)) {
                    server.stored(player, page, false, false);
                    server.join(player);
                }
                equal(1, server.of(A, "held").size(), "held on every unfinished page");
                server.ticks(1_199);
                server.opened(A);
                equal(List.of("start"), server.of(A, "start"), "at tick 1,199");
                server.ticks(1);
                server.opened(B);
                equal(List.of(), server.of(B, "start"), "at tick 1,200");
                equal(text(page, false, true), server.read(B), "the mark is saved all the same");
            });
        }
    }

    private static void protectionEnds() {
        run("closing ends it", server -> {
            server.join(A);
            server.opened(A);
            server.events.clear();
            server.closed(A);
            equal("end CLOSED " + A, server.events.get(0), "first event");
        });
        run("Finish ends it before the save", server -> {
            server.stored(A, 6, false, false);
            server.join(A);
            server.opened(A);
            server.events.clear();
            server.ok(A, OnboardingFields.FINISH, 6);
            equal(List.of("end FINISH " + A, "saved", "held false " + A), server.events, "order");
        });
        run("Finish ends it also when the save fails", server -> {
            server.stored(A, 6, false, false);
            server.join(A);
            server.opened(A);
            server.events.clear();
            server.saveFails = true;
            server.send(A, OnboardingFields.FINISH, 6);
            equal(List.of("end FINISH " + A, "save failed"), server.events, "order");
        });
        run("Finish ends it also when it is refused", server -> {
            server.join(A);
            server.opened(A);
            server.events.clear();
            equal("invalid_value", server.send(A, OnboardingFields.FINISH, 6).reasonCode(), "answer");
            equal(List.of("end FINISH " + A), server.events, "events");
        });
    }

    /** From the packet's service to the file, with the server and the player reduced to what they are asked for. */
    private static void menuPackets() throws Exception {
        Path root = Files.createTempDirectory("onboarding-menu");
        TestServer server = stub(TestServer.class);
        server.worldRoot = root;
        server.players = stub(TestPlayers.class);
        server.players.online = new HashMap<>();
        TestPlayer player = stub(TestPlayer.class);
        player.profile = new GameProfile(A, "Player");
        player.testServer = server;
        player.messages = new ArrayList<>();
        server.players.online.put(A, player);
        Path file = OwnerCharacterStoragePaths.onboardingFile(root, A);
        try {
            check(!guide(player).containsKey(OnboardingFields.DUE), "no guide before the join");
            // There is no network here, so the message at the end of the join fails; the join must go on.
            OnboardingService.onJoin(player);
            Map<String, String> fields = guide(player);
            equal("true 1 true", fields.get(OnboardingFields.DUE) + " " + fields.get(OnboardingFields.PAGE) + " "
                    + fields.get(OnboardingFields.PAGE_SAVED), "due, page, pageSaved");
            boolean proxy = Player2ServerConfigHolder.get().isDedicatedClientProxy();
            equal(proxy ? "client" : "server", fields.get(OnboardingFields.CHECKED_BY), "a guest");
            server.owner = true;
            equal("client", guide(player).get(OnboardingFields.CHECKED_BY), "the host");
            check(!guide(player).containsKey(OnboardingFields.CONNECTION_STATE), "no server state for the host");

            equal("ok", update(player, OnboardingFields.OPENED, "1"), "opened");
            equal(text(1, false, true), Files.readString(file), "file");
            for (int page = 2; page <= 6; page++) {
                equal("ok", update(player, OnboardingFields.PAGE, String.valueOf(page)), "page " + page);
            }
            equal("unsupported_action", update(player, "other", ""), "another action of the tab");
            equal("ok", update(player, OnboardingFields.FINISH, "6"), "finish");
            equal(text(6, true, true), Files.readString(file), "file");
            equal("false", guide(player).get(OnboardingFields.DUE), "due");

            OnboardingService.onQuit(player);
            check(!guide(player).containsKey(OnboardingFields.DUE), "no session after the quit");
            Files.delete(file);
            OnboardingService.onJoin(player);
            for (int tick = 0; tick < 1_199; tick++) {
                OnboardingService.serverPost(server);
            }
            equal("ok", update(player, OnboardingFields.OPENED, "1"), "opened");
            OnboardingService.clearServer(server);
            check(!guide(player).containsKey(OnboardingFields.DUE), "no session after the server stopped");
            equal("no_server", update(player, OnboardingFields.PAGE, "2"), "page after the server stopped");
        } finally {
            OnboardingService.clearServer(server);
            OnboardingTestSupport.delete(root);
        }
    }

    private static Map<String, String> guide(TestPlayer player) {
        return Player2NpcGuiStateService.snapshot(player, Player2NpcTab.GETTING_STARTED).fields();
    }

    private static String update(TestPlayer player, String action, String text) {
        return Player2NpcGuiStateService.applyUpdate(player, Player2NpcTab.GETTING_STARTED, action, 0, text)
                .reasonCode();
    }

    /** Skips constructors that need a running server. Only the overridden members are used. */
    public static <T> T stub(Class<T> type) throws Exception {
        Field unsafe = Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        return type.cast(((Unsafe) unsafe.get(null)).allocateInstance(type));
    }

    public static final class TestPlayer extends ServerPlayer {
        public GameProfile profile;
        public TestServer testServer;
        public boolean operator;
        List<Component> messages;

        private TestPlayer() {
            super(null, null, null, null);
        }

        @Override public GameProfile getGameProfile() { return profile; }
        @Override public UUID getUUID() { return profile.getId(); }
        @Override public Component getName() { return Component.literal(profile.getName()); }
        @Override public MinecraftServer getServer() { return testServer; }
        @Override public boolean hasPermissions(int level) { return operator; }
        @Override public void sendSystemMessage(Component message) { messages.add(message); }
    }

    private static final class TestPlayers extends PlayerList {
        Map<UUID, ServerPlayer> online;

        private TestPlayers() {
            super(null, null, null, 2);
        }

        @Override public ServerPlayer getPlayer(UUID uuid) { return online.get(uuid); }
        @Override public List<ServerPlayer> getPlayers() { return List.copyOf(online.values()); }
    }

    public static final class TestServer extends MinecraftServer {
        public Path worldRoot;
        TestPlayers players;
        public boolean owner;
        public boolean dedicated;

        private TestServer() {
            super(null, null, null, null, null, null, null, null);
        }

        @Override public Path getWorldPath(LevelResource resource) { return worldRoot; }
        @Override public PlayerList getPlayerList() { return players; }
        @Override public boolean isDedicatedServer() { return dedicated; }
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
        @Override public boolean isSingleplayerOwner(GameProfile profile) { return owner; }
    }
}
