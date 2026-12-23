package com.goodbird.player2npc.companion;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.player2.playerengine.help.HelpEntry;
import com.player2.playerengine.help.HelpRegistry;
import com.player2.playerengine.help.HelpRenderer;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.SharedConstants;
import net.minecraft.SystemReport;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.debugchart.SampleLogger;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import sun.misc.Unsafe;

/** Offline command contexts only: constructors never start a server, world, or connection. */
final class CommandAccessTestHarness {
    static final String HOST = "WorldHost";

    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** {@code baselineLevel}: whose recorded tree the source must reach. The host reaches level 4 without cheats. */
    record SourceCase(String name, CapturingStack source, int baselineLevel, boolean host) {
        TestServer server() { return (TestServer) source.getServer(); }
    }

    static List<SourceCase> sources(CommandDispatcher<CommandSourceStack> dispatcher) throws Exception {
        TestServer singleplayer = server(false, false, dispatcher);
        TestServer lan = server(false, true, dispatcher);
        TestServer dedicated = server(true, false, dispatcher);
        return List.of(
                hostCase("singleplayer host", singleplayer),
                hostCase("LAN host (two players)", lan),
                playerCase("LAN guest", lan, "Guest", 0),
                playerCase("dedicated non-operator", dedicated, "Guest", 0),
                playerCase("dedicated named like host", dedicated, HOST, 0),
                playerCase("operator level 2", dedicated, "Operator", 2),
                playerCase("operator level 4", dedicated, "Operator4", 4),
                new SourceCase("console level 4", dedicated.console, 4, false));
    }

    static TestServer server(boolean dedicated, boolean published,
            CommandDispatcher<CommandSourceStack> dispatcher) throws Exception {
        TestServer server = allocate(TestServer.class);
        server.dedicated = dedicated;
        server.published = published;
        server.commands = allocate(TestCommands.class);
        server.commands.dispatcher = dispatcher;
        server.world = allocate(TestLevel.class);
        server.players = allocate(TestPlayers.class);
        List<ServerPlayer> online = new ArrayList<>();
        online.add(player(server, HOST, 0));
        if (published) online.add(player(server, "Guest", 0));
        server.players.online = List.copyOf(online);
        server.console = new CapturingStack(server, null, 4, "Server");
        return server;
    }

    /** Cheats off: the host's own permission level is 0. */
    static SourceCase hostCase(String label, TestServer server) throws Exception {
        return new SourceCase(label, playerCase(label, server, HOST, 0).source(), 4, true);
    }

    static SourceCase playerCase(String label, TestServer server, String name, int level) throws Exception {
        TestPlayer player = player(server, name, level);
        return new SourceCase(label, new CapturingStack(server, player, level, name), level, false);
    }

    private static TestPlayer player(TestServer server, String name, int permission) throws Exception {
        TestPlayer player = allocate(TestPlayer.class);
        player.profile = new GameProfile(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)), name);
        player.permission = permission;
        player.world = server.world;
        return player;
    }

    /** Count executable nodes, including executable parents; keep argument names in each canonical path. */
    static List<String> reachable(CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source) {
        TreeSet<String> result = new TreeSet<>();
        walk(dispatcher.getRoot(), source, "", true, result);
        return List.copyOf(result);
    }

    private static void walk(CommandNode<CommandSourceStack> node, CommandSourceStack source,
            String parentPath, boolean ancestorsAllow, TreeSet<String> result) {
        // AND every ancestor requirement, rather than testing a leaf in isolation.
        boolean allowed = ancestorsAllow && node.canUse(source);
        String token = node instanceof ArgumentCommandNode<?, ?> ? "<" + node.getName() + ">" : node.getName();
        String path = token.isEmpty() ? parentPath : parentPath.isEmpty() ? token : parentPath + " " + token;
        if (allowed && node.getCommand() != null) result.add(path);
        for (CommandNode<CommandSourceStack> child : node.getChildren()) {
            walk(child, source, path, allowed, result);
        }
    }

    static void assertPaths(String label, List<String> expected, List<String> actual) {
        if (expected.equals(actual)) return;
        TreeSet<String> missing = new TreeSet<>(expected);
        missing.removeAll(actual);
        TreeSet<String> unexpected = new TreeSet<>(actual);
        unexpected.removeAll(expected);
        throw new AssertionError(label + ": expected=" + expected.size() + ", actual=" + actual.size()
                + ", missing=" + missing.stream().limit(12).toList()
                + ", unexpected=" + unexpected.stream().limit(12).toList());
    }

    /**
     * {@code HelpRenderer.index} over all its pages must list exactly the entries whose command the walk reached, and
     * the host line first, for a host only.
     */
    static void assertHelp(String root, SourceCase source, List<String> reached) {
        TreeSet<String> expected = new TreeSet<>();
        for (String path : reached) {
            // Arguments aren't part of an entry's path; the --category chain is documented by its "rag retrieve".
            String command = path.substring(root.length()).replaceAll("<[^>]*>|--category", " ").trim().replaceAll(" +", " ");
            if (!command.isEmpty()) expected.add(command); // empty: the undocumented <command> relay
        }
        java.util.Map<String, String> pathByUsage = new java.util.HashMap<>();
        for (HelpEntry entry : HelpRegistry.entriesFor(root)) {
            if (pathByUsage.put(entry.usage(), entry.path()) != null) {
                throw new AssertionError("two help entries share the usage " + entry.usage());
            }
        }
        TreeSet<String> listed = new TreeSet<>();
        int pages = Math.max(1, (pathByUsage.size() + HelpRenderer.PAGE_SIZE - 1) / HelpRenderer.PAGE_SIZE);
        for (int page = 1; page <= pages; page++) {
            source.source().messages.clear();
            HelpRenderer.index(root, page, source.source());
            List<Component> lines = source.source().messages;
            long hostLines = lines.stream().filter(line -> "help.playerengine.host_access".equals(key(line))).count();
            if (hostLines != (source.host() ? 1 : 0)
                    || source.host() && !"help.playerengine.host_access".equals(key(lines.get(0)))) {
                throw new AssertionError(source.name() + ": " + hostLines + " host lines on page " + page + " of " + root);
            }
            for (Component line : lines) {
                if (line.getContents() instanceof PlainTextContents text && pathByUsage.containsKey(text.text())) {
                    listed.add(pathByUsage.get(text.text()));
                }
            }
        }
        source.source().messages.clear();
        assertPaths(source.name() + " help for " + root, List.copyOf(expected), List.copyOf(listed));
    }

    /** The translation key of a message, or null for other content. */
    static String key(Component message) {
        return message.getContents() instanceof TranslatableContents text ? text.getKey() : null;
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    /** Keeps every message, so that a test can read refusals and help lines. */
    static final class CapturingStack extends CommandSourceStack {
        final List<Component> messages = new ArrayList<>();
        CapturingStack(TestServer server, TestPlayer player, int permission, String name) {
            super(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, server.world, permission, name,
                    Component.literal(name), server, player);
        }
        @Override public void sendSuccess(Supplier<Component> message, boolean broadcast) { messages.add(message.get()); }
        @Override public void sendFailure(Component message) { messages.add(message); }
        @Override public void sendSystemMessage(Component message) { messages.add(message); }
    }

    static final class TestPlayer extends ServerPlayer {
        GameProfile profile;
        int permission;
        TestLevel world;
        private TestPlayer() { super(null, null, null, null); }
        @Override protected int getPermissionLevel() { return permission; }
        @Override public GameProfile getGameProfile() { return profile; }
        @Override public UUID getUUID() { return profile.getId(); }
        @Override public ServerLevel serverLevel() { return world; }
        @Override public ServerLevel level() { return world; }
    }

    static final class TestLevel extends ServerLevel {
        private TestLevel() { super(null, null, null, null, null, null, null, false, 0, null, false, null); }
        @Override public net.minecraft.resources.ResourceKey<Level> dimension() { return Level.OVERWORLD; }
    }

    static final class TestCommands extends Commands {
        CommandDispatcher<CommandSourceStack> dispatcher;
        private TestCommands() { super(null, null); }
        @Override public CommandDispatcher<CommandSourceStack> getDispatcher() { return dispatcher; }
    }

    static final class TestPlayers extends PlayerList {
        List<ServerPlayer> online;
        private TestPlayers() { super(null, null, null, 2); }
        @Override public List<ServerPlayer> getPlayers() { return online; }
        @Override public int getPlayerCount() { return online.size(); }
    }

    static final class TestServer extends MinecraftServer {
        boolean dedicated;
        boolean published;
        Path worldRoot;
        TestCommands commands;
        TestLevel world;
        TestPlayers players;
        CapturingStack console;
        private TestServer() { super(null, null, null, null, null, null, null, null); }
        @Override public boolean isDedicatedServer() { return dedicated; }
        @Override public Path getWorldPath(LevelResource resource) { return worldRoot; }
        // Same name comparison as IntegratedServer; DedicatedServer always answers false.
        @Override public boolean isSingleplayerOwner(GameProfile profile) {
            return !dedicated && profile != null && HOST.equalsIgnoreCase(profile.getName());
        }
        @Override public boolean isPublished() { return published; }
        @Override public CommandSourceStack createCommandSourceStack() { return console; }
        @Override public Commands getCommands() { return commands; }
        @Override public PlayerList getPlayerList() { return players; }
        @Override public int getPlayerCount() { return players.getPlayerCount(); }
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
}

