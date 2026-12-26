package com.goodbird.player2npc.companion;

import com.mojang.brigadier.CommandDispatcher;
import com.player2.playerengine.help.HelpRegistry;
import com.player2.playerengine.player2api.Player2NpcPersistencePaths;
import com.player2.playerengine.player2api.PlayerBudgetConfigHolder;
import com.player2.playerengine.player2api.config.BudgetThresholds;
import com.player2.playerengine.player2api.config.Player2PayerMode;
import com.player2.playerengine.player2api.config.Player2ServerConfigHolder;
import com.player2.playerengine.player2api.config.Player2ServerRuntimeConfig;
import com.player2.playerengine.player2api.config.PlayerBudgetConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;

/**
 * Who can use which {@code /player2npc} command, and who may write the shared settings. The baselines are the
 * executable paths captured on 2026-12-22 from the 1.20.1 command sources before the host rule; a player who is neither
 * host nor operator must still reach exactly those. Argument nodes remain in paths; executable parents are counted as
 * well as terminal leaves. No registration failure is skipped.
 */
public final class CommandAccessSelfTest {
    static final List<String> BASELINE_LEVEL_0 = List.of(
            "player2npc aichat",
            "player2npc aichat all",
            "player2npc aichat named",
            "player2npc aichat off",
            "player2npc botblacklist add <username>",
            "player2npc botblacklist add <username> <character>",
            "player2npc botblacklist list",
            "player2npc botblacklist remove <username>",
            "player2npc botblacklist remove <username> <character>",
            "player2npc botwhitelist add <username>",
            "player2npc botwhitelist add <username> <character>",
            "player2npc botwhitelist list",
            "player2npc botwhitelist remove <username>",
            "player2npc botwhitelist remove <username> <character>",
            "player2npc budget hard <calls>",
            "player2npc budget joules_hard <joules>",
            "player2npc budget joules_refresh <seconds>",
            "player2npc budget joules_soft <joules>",
            "player2npc budget reset",
            "player2npc budget soft <calls>",
            "player2npc budget status",
            "player2npc budget window <minutes>",
            "player2npc cleanup clones",
            "player2npc help",
            "player2npc help <command>",
            "player2npc help <page>",
            "player2npc storage delete all",
            "player2npc storage delete id <id>",
            "player2npc storage delete name <name>",
            "player2npc storage delete short <short>",
            "player2npc user-settings auto-equip off",
            "player2npc user-settings auto-equip on",
            "player2npc user-settings auto-respawn off",
            "player2npc user-settings auto-respawn on",
            "player2npc user-settings bot-permadeath off",
            "player2npc user-settings bot-permadeath on",
            "player2npc user-settings botlistmode blacklist",
            "player2npc user-settings botlistmode whitelist",
            "player2npc user-settings show",
            "player2npc user-settings userlistmode blacklist",
            "player2npc user-settings userlistmode whitelist",
            "player2npc userblacklist add <username>",
            "player2npc userblacklist list",
            "player2npc userblacklist remove <username>",
            "player2npc userwhitelist add <username>",
            "player2npc userwhitelist list",
            "player2npc userwhitelist remove <username>");
    static final List<String> BASELINE_LEVEL_2 = List.of(
            "player2npc aichat",
            "player2npc aichat all",
            "player2npc aichat named",
            "player2npc aichat off",
            "player2npc botblacklist add <username>",
            "player2npc botblacklist add <username> <character>",
            "player2npc botblacklist list",
            "player2npc botblacklist remove <username>",
            "player2npc botblacklist remove <username> <character>",
            "player2npc botwhitelist add <username>",
            "player2npc botwhitelist add <username> <character>",
            "player2npc botwhitelist list",
            "player2npc botwhitelist remove <username>",
            "player2npc botwhitelist remove <username> <character>",
            "player2npc budget hard <calls>",
            "player2npc budget joules_hard <joules>",
            "player2npc budget joules_refresh <seconds>",
            "player2npc budget joules_soft <joules>",
            "player2npc budget reset",
            "player2npc budget soft <calls>",
            "player2npc budget status",
            "player2npc budget window <minutes>",
            "player2npc cleanup clones",
            "player2npc cleanup clones all",
            "player2npc cleanup clones player <targets>",
            "player2npc help",
            "player2npc help <command>",
            "player2npc help <page>",
            "player2npc storage delete all",
            "player2npc storage delete id <id>",
            "player2npc storage delete name <name>",
            "player2npc storage delete short <short>",
            "player2npc storage op delete all player <targets>",
            "player2npc storage op delete id <id> player <targets>",
            "player2npc storage op delete name <name> player <targets>",
            "player2npc storage op delete short <short> player <targets>",
            "player2npc storage op list player <targets>",
            "player2npc storage op list uuid <uuid>",
            "player2npc user-settings auto-equip off",
            "player2npc user-settings auto-equip on",
            "player2npc user-settings auto-respawn off",
            "player2npc user-settings auto-respawn on",
            "player2npc user-settings bot-permadeath off",
            "player2npc user-settings bot-permadeath on",
            "player2npc user-settings botlistmode blacklist",
            "player2npc user-settings botlistmode whitelist",
            "player2npc user-settings server-override off",
            "player2npc user-settings server-override on",
            "player2npc user-settings show",
            "player2npc user-settings userlistmode blacklist",
            "player2npc user-settings userlistmode whitelist",
            "player2npc userblacklist add <username>",
            "player2npc userblacklist list",
            "player2npc userblacklist remove <username>",
            "player2npc userwhitelist add <username>",
            "player2npc userwhitelist list",
            "player2npc userwhitelist remove <username>");
    // The observed level-4 tree is identical to level 2.
    static final List<String> BASELINE_LEVEL_4 = BASELINE_LEVEL_2;

    private CommandAccessSelfTest() {}

    public static void main(String[] args) throws Exception {
        CommandAccessTestHarness.bootstrap();
        verifyTree();
        withTemporaryFolders(CommandAccessSelfTest::sharedWrites);
        withTemporaryFolders(folder -> budgetAnswers(folder, true));
        withTemporaryFolders(folder -> budgetAnswers(folder, false));
        System.out.println("CommandAccessSelfTest: passed");
    }

    static CommandDispatcher<CommandSourceStack> mergedTree() {
        HelpRegistry.clear("player2npc");
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        CharacterStorageCommands.register(dispatcher);
        return dispatcher;
    }

    private static void verifyTree() throws Exception {
        CommandDispatcher<CommandSourceStack> dispatcher = mergedTree();
        AssertionError failures = new AssertionError("Command access");
        for (var source : CommandAccessTestHarness.sources(dispatcher)) {
            try {
                List<String> reached = CommandAccessTestHarness.reachable(dispatcher, source.source());
                System.out.printf("  %s: %d paths, baseline level %d has %d%n", source.name(), reached.size(),
                        source.baselineLevel(), baseline(source.baselineLevel()).size());
                CommandAccessTestHarness.assertPaths(source.name(), baseline(source.baselineLevel()), reached);
                CommandAccessTestHarness.assertHelp("player2npc", source, reached);
            } catch (AssertionError failure) {
                failures.addSuppressed(failure);
            }
        }
        if (failures.getSuppressed().length != 0) throw failures;
    }

    static List<String> baseline(int level) {
        return switch (level) {
            case 0 -> BASELINE_LEVEL_0;
            case 2 -> BASELINE_LEVEL_2;
            case 4 -> BASELINE_LEVEL_4;
            default -> throw new IllegalArgumentException("No recorded baseline for level " + level);
        };
    }

    /** One command that writes a shared value, and how to read that value and the player's own one. */
    private record Write(String command, Object value, Function<Player2ServerRuntimeConfig, Object> shared,
            BiFunction<MinecraftServer, UUID, Object> own) {}

    private static final String LIFECYCLE_REFUSAL = "command.player2npc.user_settings.server_lifecycle_host_or_op_required";
    private static final String BUDGET_REFUSAL = "command.player2npc.budget.shared_host_or_op_required";

    // Every value differs from its default; each case starts from the defaults, which set no limit.
    private static final List<Write> LIFECYCLE = List.of(
            new Write("user-settings auto-respawn off", false, Player2ServerRuntimeConfig::isServerAutoRespawn,
                    (server, id) -> OwnerUserSettingsStorage.load(server, id).autoRespawn()),
            new Write("user-settings bot-permadeath on", true, Player2ServerRuntimeConfig::getServerBotPermadeath,
                    (server, id) -> OwnerUserSettingsStorage.load(server, id).botPermadeath()));
    private static final List<Write> BUDGET = List.of(
            budget("soft 7", 7, BudgetThresholds::getSoftBudgetCallsPerWindow),
            budget("hard 901", 901, BudgetThresholds::getHardBudgetCallsPerWindow),
            budget("window 77", 77, BudgetThresholds::getBudgetWindowMinutes),
            budget("joules_soft 7", 7, BudgetThresholds::getSoftJoulesThreshold),
            budget("joules_hard 3", 3, BudgetThresholds::getHardJoulesThreshold),
            budget("joules_refresh 777", 777, BudgetThresholds::getJoulesRefreshIntervalSeconds));

    private static Write budget(String arguments, int value, Function<BudgetThresholds, Object> read) {
        return new Write("budget " + arguments, value, read::apply,
                (server, id) -> read.apply(PlayerBudgetConfigHolder.load(server, id)));
    }

    /**
     * Shared values are written by the hosts and operators and refused to everyone else; a player's own values stay
     * open. On a dedicated server the lifecycle values are shared with server-override on, and the budget limits when
     * the owner pays.
     */
    private static void sharedWrites(Path folder) throws Exception {
        CommandDispatcher<CommandSourceStack> dispatcher = mergedTree();
        int refused = 0;
        for (boolean dedicatedShares : new boolean[]{true, false}) {
            for (var source : CommandAccessTestHarness.sources(dispatcher)) {
                if (source.source().getPlayer() == null) continue; // these commands need a player
                source.server().worldRoot = folder.resolve(dedicatedShares + "-" + source.name().replaceAll("\\W+", "-"));
                boolean shared = !source.server().dedicated || dedicatedShares;
                boolean allowed = source.baselineLevel() >= 2;
                for (Write write : LIFECYCLE) {
                    refused += verifyWrite(dispatcher, source, write, dedicatedShares, shared, allowed, LIFECYCLE_REFUSAL);
                }
                for (Write write : BUDGET) {
                    refused += verifyWrite(dispatcher, source, write, dedicatedShares, shared, allowed, BUDGET_REFUSAL);
                }
            }
        }
        // The LAN guest in both passes, and the two dedicated non-operators where the values are shared.
        check(refused == 4 * 8, "refused writes: " + refused);
    }

    private static int verifyWrite(CommandDispatcher<CommandSourceStack> dispatcher,
            CommandAccessTestHarness.SourceCase source, Write write, boolean dedicatedShares, boolean shared,
            boolean allowed, String refusal) throws Exception {
        String label = source.name() + (dedicatedShares ? ", shared: " : ", per player: ") + write.command();
        Player2ServerRuntimeConfig previous = Player2ServerConfigHolder.copyCurrent();
        try {
            Player2ServerRuntimeConfig config = new Player2ServerRuntimeConfig();
            config.setServerOverridesPlayerConfig(dedicatedShares);
            config.setPayerMode(dedicatedShares ? Player2PayerMode.OWNER_PAYS_ALL : Player2PayerMode.PROMPTER_PAYS);
            check(Player2ServerConfigHolder.setAndSaveChecked(config), "config saved for " + label);
            Object before = write.shared().apply(Player2ServerConfigHolder.get());
            UUID id = source.source().getPlayer().getUUID();
            PlayerBudgetConfigHolder.save(source.server(), id, PlayerBudgetConfigHolder.load(source.server(), id),
                    new PlayerBudgetConfig()); // the cache is per player only
            Object ownBefore = write.own().apply(source.server(), id);
            check(!write.value().equals(before) && !write.value().equals(ownBefore), "a new value for " + label);

            source.source().messages.clear();
            int result = dispatcher.execute("player2npc " + write.command(), source.source());
            List<String> keys = source.source().messages.stream().map(CommandAccessTestHarness::key).toList();

            boolean refusedHere = shared && !allowed;
            check(result == (refusedHere ? 0 : 1) && keys.size() == 1 && refusal.equals(keys.get(0)) == refusedHere,
                    label + " returned " + result + " with " + keys);
            Object expectedShared = shared && allowed ? write.value() : before;
            check(Objects.equals(expectedShared, write.shared().apply(Player2ServerConfigHolder.get()))
                    && Objects.equals(expectedShared, write.shared().apply(Player2ServerConfigHolder.freshLoadResult().config())),
                    "shared value after " + label);
            check(Objects.equals(shared ? ownBefore : write.value(), write.own().apply(source.server(), id)),
                    "own value after " + label);
            return refusedHere ? 1 : 0;
        } finally {
            check(Player2ServerConfigHolder.setAndSaveChecked(previous), "config restored after " + label);
        }
    }

    /** What a player reads after /player2npc budget: saved, the number that has to be higher, or not saved. */
    private static void budgetAnswers(Path folder, boolean shared) throws Exception {
        CommandDispatcher<CommandSourceStack> dispatcher = mergedTree();
        CommandAccessTestHarness.TestServer server = CommandAccessTestHarness.server(true, false, dispatcher);
        server.worldRoot = folder.resolve("world");
        var operator = CommandAccessTestHarness.playerCase("operator", server, "Operator", 2).source();
        UUID id = operator.getPlayer().getUUID();
        Player2ServerRuntimeConfig previous = Player2ServerConfigHolder.copyCurrent();
        try {
            Player2ServerRuntimeConfig config = new Player2ServerRuntimeConfig();
            config.setPayerMode(shared ? Player2PayerMode.OWNER_PAYS_ALL : Player2PayerMode.PROMPTER_PAYS);
            check(Player2ServerConfigHolder.setAndSaveChecked(config), "config saved");
            PlayerBudgetConfigHolder.invalidate(id); // the cache is per player only
            check(PlayerBudgetConfigHolder.save(server, id, PlayerBudgetConfigHolder.load(server, id), new PlayerBudgetConfig()),
                    "own limits saved");
            String[][] answers = {{"hard 40", "hard.set"}, {"soft 10", "soft.set"},
                    {"soft 40", "soft_calls_not_below_hard"}, {"hard 10", "soft_calls_not_below_hard"},
                    {"joules_hard 100", "joules_hard.set"}, {"joules_soft 200", "joules_soft.set"},
                    {"joules_soft 100", "soft_joules_not_above_hard"}, {"joules_soft 50", "soft_joules_not_above_hard"},
                    {"joules_hard 200", "soft_joules_not_above_hard"}, {"joules_soft 0", "joules_soft.disabled"},
                    {"joules_hard 300", "joules_hard.set"}, {"joules_soft 400", "joules_soft.set"}};
            for (String[] answer : answers) budgetAnswer(dispatcher, operator, answer[0], answer[1]);
            BudgetThresholds now = shared ? Player2ServerConfigHolder.get() : PlayerBudgetConfigHolder.load(server, id);
            check(List.of(10, 40, 400, 300).equals(List.of(now.getSoftBudgetCallsPerWindow(), now.getHardBudgetCallsPerWindow(),
                    now.getSoftJoulesThreshold(), now.getHardJoulesThreshold())), "a refused number changes nothing");

            Path file = shared ? folder.resolve("playerengine").resolve("server_player2.json")
                    : Player2NpcPersistencePaths.playerBudgetFile(server, id);
            check(Files.deleteIfExists(file), "the limits are in " + file);
            Files.createDirectories(file.resolve("in the way"));
            for (String command : List.of("soft 9", "hard 39", "window 5", "joules_soft 500", "joules_hard 200", "joules_refresh 60")) {
                budgetAnswer(dispatcher, operator, command, "save_failed");
            }
            Files.delete(file.resolve("in the way"));
            Files.delete(file);
            budgetAnswer(dispatcher, operator, "soft 9", "soft.set");
        } finally {
            check(Player2ServerConfigHolder.setAndSaveChecked(previous), "config restored");
        }
    }

    private static void budgetAnswer(CommandDispatcher<CommandSourceStack> dispatcher,
            CommandAccessTestHarness.CapturingStack source, String command, String expected) throws Exception {
        source.messages.clear();
        int result = dispatcher.execute("player2npc budget " + command, source);
        List<String> keys = source.messages.stream().map(CommandAccessTestHarness::key).toList();
        boolean saved = expected.endsWith(".set") || expected.endsWith(".disabled");
        check(result == (saved ? 1 : 0) && keys.equals(List.of("command.player2npc.budget." + expected)),
                "budget " + command + " returned " + result + " with " + keys + ", not " + expected);
    }

    private interface FolderTest {
        void run(Path folder) throws Exception;
    }

    /** The server config file and the players' files go to a temporary folder, never to a game folder. */
    private static void withTemporaryFolders(FolderTest test) throws Exception {
        String enabledProperty = "playerengine.selftest.paths";
        String rootProperty = "playerengine.selftest.root";
        String previousEnabled = System.getProperty(enabledProperty);
        String previousRoot = System.getProperty(rootProperty);
        Path folder = Files.createTempDirectory("player2npc-command-access-selftest-");
        try {
            System.setProperty(enabledProperty, "true");
            System.setProperty(rootProperty, folder.resolve("playerengine").toString());
            test.run(folder);
        } finally {
            restore(enabledProperty, previousEnabled);
            restore(rootProperty, previousRoot);
            try (var paths = Files.walk(folder)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void restore(String property, String previous) {
        if (previous == null) System.clearProperty(property);
        else System.setProperty(property, previous);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("Command access: " + message);
    }
}
