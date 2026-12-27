package com.goodbird.player2npc.client.gui.onboarding;

import static com.goodbird.player2npc.client.gui.onboarding.OnboardingFlowSelfTest.check;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.onboarding.OnboardingLimits.Access;
import com.goodbird.player2npc.companion.gui.Player2NpcGuiStateService;
import com.goodbird.player2npc.companion.onboarding.OnboardingPage;
import com.goodbird.player2npc.companion.onboarding.OnboardingServiceSelfTest;
import com.goodbird.player2npc.companion.onboarding.OnboardingServiceSelfTest.TestPlayer;
import com.goodbird.player2npc.companion.onboarding.OnboardingServiceSelfTest.TestServer;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.player2.playerengine.PlayerEnginePaths;
import com.player2.playerengine.player2api.Player2NpcPersistencePaths;
import com.player2.playerengine.player2api.PlayerBudgetConfigHolder;
import com.player2.playerengine.player2api.config.Player2ServerConfigHolder;
import com.player2.playerengine.player2api.config.Player2ServerRuntimeConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The spending limits page against the server's real Budget service and real files: the page's own logic on one side,
 * {@code player-budget.json} or {@code server_player2.json} on the other. No network, no window.
 */
public final class OnboardingLimitsSaveSelfTest {
    private static final OnboardingLimits.Limit CALLS = OnboardingLimits.CALLS;
    private static final OnboardingLimits.Limit JOULES = OnboardingLimits.JOULES;

    /** One player's page, whose updates reach the service at once. */
    private static final class Page {
        final TestPlayer player;
        final OnboardingLimits limits;
        final ArrayDeque<String> answers = new ArrayDeque<>();
        int saves;
        /** While true the player's numbers stay as old as they are. */
        boolean stale;

        Page(TestPlayer player) {
            this.player = player;
            limits = new OnboardingLimits(new OnboardingLimits.Port() {
                @Override public void save(String action, int value) {
                    saves++;
                    answers.add(Player2NpcGuiStateService.applyUpdate(player, Player2NpcTab.BUDGET, action, value).reasonCode());
                }
                @Override public void request() { if (!stale) refresh(); }
            });
        }
        void refresh() { limits.accept(Player2NpcTab.BUDGET, budget(player)); }
        Page open() { limits.open(OnboardingPage.LIMITS.number()); refresh(); return this; }
        /** The server's answers, each with the snapshot that comes with it. */
        String answer() {
            String last = "";
            while (!answers.isEmpty()) {
                var fields = new HashMap<>(budget(player)); last = answers.remove(); fields.put("actionResult", last);
                limits.accept(Player2NpcTab.BUDGET, fields);
            }
            return last;
        }
        String save(OnboardingLimits.Limit limit, String text) { limits.type(limit, text); limits.save(limit, 0); return answer(); }
    }

    public static void runAll() throws Exception {
        Path root = Files.createTempDirectory("onboarding-limits");
        String oldPaths = System.getProperty("playerengine.selftest.paths"), oldRoot = System.getProperty("playerengine.selftest.root");
        System.setProperty("playerengine.selftest.paths", "true");
        System.setProperty("playerengine.selftest.root", root.resolve("config").toAbsolutePath().toString());
        Files.createDirectories(root.resolve("config"));
        try {
            ownFile(root);
            sharedFile(root);
        } finally {
            restore("playerengine.selftest.paths", oldPaths); restore("playerengine.selftest.root", oldRoot);
            try (var files = Files.walk(root)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
        System.out.println("onboardingServiceSelfTest: spending limits files passed");
    }

    /** A dedicated server where everyone pays for themselves. */
    private static void ownFile(Path root) throws Exception {
        TestServer server = server(root.resolve("dedicated"), true);
        TestPlayer player = player(server, "Player"), other = player(server, "Other");
        Path file = Player2NpcPersistencePaths.playerBudgetFile(server, player.getUUID());
        Path shared = PlayerEnginePaths.userFile("server_player2.json");

        Page page = new Page(player).open();
        check(page.limits.access() == Access.EDITABLE && !page.limits.shared(), "a player changes their own limits without being an operator");
        check(page.limits.saved(CALLS) == 0 && page.limits.saved(JOULES) == 0, "no limit is set by default");
        page.limits.save(CALLS, 0); page.limits.leave(0); page.limits.open(6); page.limits.open(5); page.limits.leave(0);
        check(page.saves == 0 && !Files.exists(file) && !Files.exists(file.getParent()) && !Files.exists(shared), "skipping the page creates no file");

        page.open();
        check(page.save(CALLS, "50").equals("ok") && page.limits.saved(CALLS) == 50, "saved");
        check(numbers(file).equals(Map.of("softCalls", 0, "hardCalls", 50, "windowMinutes", 60, "softJoules", 0, "hardJoules", 0, "refresh", 300)),
                "one number is set, the others keep their defaults: " + numbers(file));
        check(!Files.exists(Player2NpcPersistencePaths.playerBudgetFile(server, other.getUUID())) && new Page(other).open().limits.saved(CALLS) == 0
                && !Files.exists(shared), "nobody else is touched");

        // The page is open while a second window and a command change other numbers, and this one too.
        page.stale = true;
        for (String[] change : new String[][]{{"softCalls", "20"}, {"windowMinutes", "30"}, {"softJoules", "800"}, {"hardJoules", "700"}, {"hardCalls", "80"}, {"joulesRefreshSeconds", "120"}}) {
            check(Player2NpcGuiStateService.applyUpdate(player, Player2NpcTab.BUDGET, change[0], Integer.parseInt(change[1])).success(), change[0]);
        }
        check(page.limits.saved(CALLS) == 50 && page.limits.saved(JOULES) == 0, "the page still shows the old numbers");
        page.limits.leave(0);
        check(page.answer().isEmpty() && page.saves == 1 && numbers(file).get("hardCalls") == 80, "leaving brings no old number back");
        page.limits.open(5); page.limits.type(CALLS, "60"); page.limits.leave(0);
        check(page.answer().equals("ok") && page.saves == 2, "one update");
        check(numbers(file).equals(Map.of("softCalls", 20, "hardCalls", 60, "windowMinutes", 30, "softJoules", 800, "hardJoules", 700, "refresh", 120)),
                "only the typed number changed: " + numbers(file));
        PlayerBudgetConfigHolder.invalidate(player.getUUID());
        page.stale = false;
        check(page.open().limits.saved(CALLS) == 60 && page.limits.saved(JOULES) == 700, "after a restart");

        byte[] before = Files.readAllBytes(file);
        for (String wrong : new String[]{"-1", "1.5", "x", "", "1000000", "20", "7"}) check(page.save(CALLS, wrong).isEmpty(), "not sent: " + wrong);
        page.limits.leave(0); page.open();
        check(Arrays.equals(before, Files.readAllBytes(file)), "wrong input changes no file");
        // The same bounds as the tab's, checked by the server itself.
        for (var limit : OnboardingLimits.ALL) {
            pairCheck(player, limit);
            update(player, limit.softId(), 0);
            update(player, limit.id(), Integer.MAX_VALUE);
            check(numbers(file).get(limit.id()) == limit.maximum(), "highest " + limit.id());
            update(player, limit.id(), -5);
            check(numbers(file).get(limit.id()) == 0, "nothing below 0");
        }
        check(update(player, "softCalls", 9).equals("ok") && page.open().save(CALLS, "10").equals("ok") && page.save(CALLS, "0").equals("ok")
                && numbers(file).get("hardCalls") == 0 && numbers(file).get("softCalls") == 9, "0 turns the limit off and leaves the soft one");

        // A pair in the order that was asked for until now keeps working, and every number can still be changed.
        Files.writeString(file, "{\"softBudgetCallsPerWindow\":0,\"hardBudgetCallsPerWindow\":0,\"budgetWindowMinutes\":60,"
                + "\"softJoulesThreshold\":100,\"hardJoulesThreshold\":200,\"joulesRefreshIntervalSeconds\":300}");
        PlayerBudgetConfigHolder.invalidate(player.getUUID());
        check(page.open().limits.saved(JOULES) == 200 && page.save(CALLS, "50").equals("ok") && page.save(JOULES, "300").equals("ok"), "an earlier pair");
        check(numbers(file).equals(Map.of("softCalls", 0, "hardCalls", 50, "windowMinutes", 60, "softJoules", 100, "hardJoules", 300, "refresh", 300)),
                "only the typed numbers changed: " + numbers(file));

        // The file can't be written: the service and the page say so, and the earlier limits stay.
        Files.delete(file); Files.createDirectories(file.resolve("in the way"));
        check(page.save(JOULES, "400").equals("save_failed"), "the service tells a failed save");
        check("save_failed".equals(page.limits.result(JOULES)) && page.limits.text(JOULES).equals("400") && page.limits.saved(JOULES) == 300,
                "and the page: " + page.limits.result(JOULES));
        PlayerBudgetConfigHolder.invalidate(player.getUUID());
    }

    private static String update(TestPlayer player, String action, int value) {
        return Player2NpcGuiStateService.applyUpdate(player, Player2NpcTab.BUDGET, action, value).reasonCode();
    }
    /** Calls: the soft limit is the lower number. Joules: it is the higher one. The answer says which. */
    private static void pairCheck(TestPlayer player, OnboardingLimits.Limit limit) {
        boolean joules = limit == JOULES;
        String refused = joules ? "soft_joules_not_above_hard" : "soft_calls_not_below_hard";
        update(player, limit.softId(), 0); update(player, limit.id(), 9);
        for (int wrong : new int[]{9, joules ? 8 : 10}) check(update(player, limit.softId(), wrong).equals(refused), "soft " + wrong + ", " + limit);
        int soft = joules ? 10 : 8;
        check(update(player, limit.softId(), soft).equals("ok"), "soft " + soft + ", " + limit);
        for (int wrong : new int[]{soft, joules ? soft + 1 : soft - 1}) check(update(player, limit.id(), wrong).equals(refused), "hard " + wrong + ", " + limit);
        var now = budget(player);
        check(now.get(limit.softId()).equals(String.valueOf(soft)) && now.get(limit.id()).equals("9"), "a refusal changes nothing: " + now);
        update(player, limit.id(), 0); update(player, limit.softId(), 0);
    }

    /** One's own world: the settings of all worlds, in the server's file. */
    private static void sharedFile(Path root) throws Exception {
        TestServer server = server(root.resolve("own world"), false);
        server.owner = true;
        TestPlayer host = player(server, "Host");
        Path file = PlayerEnginePaths.userFile("server_player2.json");
        Page page = new Page(host).open();
        check(page.limits.access() == Access.EDITABLE && page.limits.shared(), "the host, without cheats");
        page.limits.leave(0);
        check(!Files.exists(file), "skipping the page creates no file");

        Player2ServerRuntimeConfig config = new Player2ServerRuntimeConfig();
        config.setSoftBudgetCallsPerWindow(10); config.setHardBudgetCallsPerWindow(40); config.setCallByNameChat(!config.isCallByNameChat());
        config.setMaxSpawnedCompanionsPerPlayer(7);
        check(Player2ServerConfigHolder.setAndSaveChecked(config), "earlier settings");
        JsonObject expected = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        page.open();
        check(page.limits.saved(CALLS) == 40 && page.limits.saved(JOULES) == 0, "earlier numbers are shown");
        byte[] before = Files.readAllBytes(file);
        page.limits.leave(0);
        check(Arrays.equals(before, Files.readAllBytes(file)), "skipping leaves the file byte for byte");
        page.open();
        check(page.save(JOULES, "300").equals("ok"), "saved");
        expected.addProperty("hardJoulesThreshold", 300);
        check(JsonParser.parseString(Files.readString(file)).equals(expected), "only the one number in the whole file");
        check(!Files.exists(Player2NpcPersistencePaths.playerBudgetFile(server, host.getUUID())), "no second copy per player");
        check(update(host, "hardCalls", 10).equals("soft_calls_not_below_hard") && update(host, "softJoules", 300).equals("soft_joules_not_above_hard")
                && JsonParser.parseString(Files.readString(file)).equals(expected), "the same pair check for the shared limits");
        for (var limit : OnboardingLimits.ALL) pairCheck(host, limit);
        update(host, "hardCalls", 40); update(host, "softCalls", 10); update(host, "hardJoules", 300);
        check(JsonParser.parseString(Files.readString(file)).equals(expected), "as before");

        server.owner = false;
        Page guest = new Page(player(server, "Guest")).open();
        check(guest.limits.access() == Access.READ_ONLY && guest.limits.saved(CALLS) == 40, "a guest sees the numbers");
        check(guest.save(CALLS, "50").isEmpty() && guest.saves == 0, "and can't send one");
        check(Player2NpcGuiStateService.applyUpdate(guest.player, Player2NpcTab.BUDGET, "hardCalls", 50).reasonCode().equals("op_required"), "nor would the server take it");
        guest.player.operator = true;
        check(guest.open().limits.access() == Access.EDITABLE, "an operator can");

        server.owner = true;
        Files.writeString(file, "{broken");
        check(page.open().limits.access() == Access.LOAD_FAILED && page.save(CALLS, "50").isEmpty() && Files.readString(file).equals("{broken"), "a damaged file is left alone");
    }

    private static Map<String, String> budget(TestPlayer player) {
        return Player2NpcGuiStateService.snapshot(player, Player2NpcTab.BUDGET).fields();
    }
    /** What a restart would read. */
    private static Map<String, Integer> numbers(Path file) throws Exception {
        JsonObject json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        return Map.of("softCalls", json.get("softBudgetCallsPerWindow").getAsInt(), "hardCalls", json.get("hardBudgetCallsPerWindow").getAsInt(),
                "windowMinutes", json.get("budgetWindowMinutes").getAsInt(), "softJoules", json.get("softJoulesThreshold").getAsInt(),
                "hardJoules", json.get("hardJoulesThreshold").getAsInt(), "refresh", json.get("joulesRefreshIntervalSeconds").getAsInt());
    }
    private static TestServer server(Path world, boolean dedicated) throws Exception {
        TestServer server = OnboardingServiceSelfTest.stub(TestServer.class);
        server.worldRoot = world; server.dedicated = dedicated;
        return server;
    }
    private static TestPlayer player(TestServer server, String name) throws Exception {
        TestPlayer player = OnboardingServiceSelfTest.stub(TestPlayer.class);
        player.profile = new GameProfile(UUID.nameUUIDFromBytes(("limits " + name).getBytes(java.nio.charset.StandardCharsets.UTF_8)), name);
        player.testServer = server;
        return player;
    }
    private static void restore(String property, String value) {
        if (value == null) System.clearProperty(property); else System.setProperty(property, value);
    }
}
