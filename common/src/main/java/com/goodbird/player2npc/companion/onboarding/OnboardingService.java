package com.goodbird.player2npc.companion.onboarding;

import com.goodbird.player2npc.Player2NPC;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.AutomatoneEntity;
import com.goodbird.player2npc.companion.OwnerCharacterStoragePaths;
import com.goodbird.player2npc.companion.gui.GuiActionResult;
import com.goodbird.player2npc.companion.gui.Player2NpcGuiSnapshot;
import com.goodbird.player2npc.companion.gui.Player2NpcGuiStateService;
import com.goodbird.player2npc.companion.gui.settings.Player2NpcConfigService;
import com.goodbird.player2npc.network.GuiSnapshotPacket;
import com.player2.playerengine.agentic.elliegps.EllieGPSMigrationAtomicFiles;
import com.player2.playerengine.player2api.auth.AuthenticationManager;
import com.player2.playerengine.player2api.config.Player2ServerConfigHolder;
import com.player2.playerengine.player2api.config.Player2ServerRuntimeConfig;
import dev.architectury.networking.NetworkManager;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The server side of the setup guide: whether it is due, the page it opens at, when it is finished, and what depends
 * on it (the hold on autonomy messages and the first guide's protection). Server thread only. The player always comes
 * from the connection, never from a packet.
 */
public final class OnboardingService {
    /** The hold's limit and the window for protection, counted from the join: 60 s. */
    static final int LIMIT_TICKS = 1_200;
    /** From here on the player has been past the autonomy warning, which stands on the page before. */
    private static final int FIRST_PAGE_AFTER_WARNING = OnboardingPage.COMPANIONS.number() + 1;
    private static final String MENU_KEY = "key.player2npc.open_character_screen";
    static final String EARLY_CLOSE_KEY = "screen.player2npc.ui.onboarding.early_close.autonomous";
    static final String NO_GUIDE_KEY = "screen.player2npc.ui.onboarding.no_guide.autonomous";
    /** The {@code en_us.json} text: an older client doesn't have the key. */
    static final String NO_GUIDE_ENGLISH = "Autonomous mode is on. Companions keep making AI calls on their own, which "
            + "can use a lot of Joules. Turn it off in the mod menu (%s), under Behavior. If it isn't there, update "
            + "Player2NPC.";

    private static final Logger LOGGER = LogManager.getLogger();

    private static MinecraftServer activeServer;
    private static Sessions active;

    private OnboardingService() {
    }

    /** Before the player's companions are summoned, so that the hold comes first. Never throws. */
    public static void onJoin(ServerPlayer player) {
        onJoin(player, new ServerPort(player.getServer()));
    }

    /** Package seam: tests replace game services while retaining the real session lifecycle. */
    static void onJoin(ServerPlayer player, Port port) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        try {
            if (activeServer != server) {
                if (active != null) {
                    // The last server of this game ended without its stopping event.
                    active.clear();
                }
                active = new Sessions(port,
                        new OnboardingStorage(EllieGPSMigrationAtomicFiles.productionWriter()));
                activeServer = server;
            }
            UUID id = player.getUUID();
            active.join(id, OwnerCharacterStoragePaths.onboardingFile(server.getWorldPath(LevelResource.ROOT), id));
        } catch (RuntimeException failed) {
            LOGGER.warn("Setup guide: the join of {} failed; the guide doesn't open this time", player.getUUID(),
                    failed);
        }
    }

    public static void onQuit(ServerPlayer player) {
        if (active != null) {
            active.quit(player.getUUID());
        }
    }

    public static void clearServer(MinecraftServer server) {
        if (active != null && activeServer == server) {
            active.clear();
            active = null;
            activeServer = null;
        }
    }

    public static void serverPost(MinecraftServer server) {
        if (active != null && activeServer == server) {
            active.tick();
        }
    }

    /** Adds the {@code onboarding.*} fields of an ordinary {@code GETTING_STARTED} snapshot. */
    public static void appendFields(MinecraftServer server, ServerPlayer player, Map<String, String> fields) {
        if (active != null && activeServer == server) {
            active.appendFields(player.getUUID(), fields);
        }
    }

    /** The {@code onboarding.*} actions of the {@code GETTING_STARTED} tab. */
    public static GuiActionResult applyUpdate(MinecraftServer server, ServerPlayer player, String action, String text) {
        return active != null && activeServer == server
                ? active.applyUpdate(player.getUUID(), action, text)
                : GuiActionResult.rejected("no_server");
    }

    /** Where this player's Player2 requests are made, so where page 1 checks and signs in. */
    public static String checkedBy(MinecraftServer server, ServerPlayer player) {
        return checkedBy(server.isSingleplayerOwner(player.getGameProfile()), Player2ServerConfigHolder.get());
    }

    static String checkedBy(boolean singleplayerOwner, Player2ServerRuntimeConfig config) {
        return singleplayerOwner || config.isDedicatedClientProxy()
                ? OnboardingFields.CHECKED_BY_CLIENT : OnboardingFields.CHECKED_BY_SERVER;
    }

    /** Why the first guide's protection ends, as far as the guide itself decides it. */
    enum ProtectionEnd { CLOSED, FINISH }

    /** The two chat lines about autonomous mode, for a player who hasn't been past the warning on the companions page. */
    enum ChatLine {
        /** The guide was closed before the page after that warning. */
        EARLY_CLOSE {
            @Override
            Component text() {
                return Component.translatable(EARLY_CLOSE_KEY, Component.keybind(MENU_KEY));
            }
        },
        /** The guide didn't open. */
        NO_GUIDE {
            @Override
            Component text() {
                return Component.translatableWithFallback(NO_GUIDE_KEY, NO_GUIDE_ENGLISH, Component.keybind(MENU_KEY));
            }
        };

        abstract Component text();
    }

    /** What the session logic needs from the game. */
    interface Port {
        String checkedBy(UUID player);

        /** Sends an ordinary {@code GETTING_STARTED} snapshot. */
        void sendSnapshot(UUID player);

        void setHeld(UUID player, boolean held);

        boolean autonomousModeOn(UUID player);

        void sendLine(UUID player, ChatLine line);

        /** Called only after the protection mark is saved. When it throws, the player must not be protected. */
        void startProtection(UUID player);

        /** Called for every close and Finish, also for a player who isn't protected. */
        void endProtection(UUID player, ProtectionEnd reason);

        OnboardingServerConnection.Port connection(UUID player);

        void warn(String message, Throwable cause);
    }

    /** The guide's sessions on one server, without any Minecraft object. One session is one join of one player. */
    static final class Sessions {
        private static final class Session {
            final UUID player;
            final Path file;
            final OnboardingServerConnection connection;
            /** What the file holds, as far as known. Only a save that worked changes it. */
            OnboardingRecord record;
            int page;
            int ticks;
            boolean opened;
            boolean closed;
            boolean held;
            boolean warningSeen;

            Session(UUID player, Path file, OnboardingRecord record, int page,
                    OnboardingServerConnection connection) {
                this.player = player;
                this.file = file;
                this.record = record;
                this.page = page;
                this.warningSeen = page >= FIRST_PAGE_AFTER_WARNING;
                this.connection = connection;
            }

            boolean due() {
                return !record.finished();
            }
        }

        private final Port port;
        private final OnboardingStorage storage;
        private final Map<UUID, Session> sessions = new HashMap<>();
        /** Pages that couldn't be saved. They outlive the session, until a save works or the server stops. */
        private final Map<UUID, Integer> unsavedPages = new HashMap<>();
        /** Per player, across sessions: whether a connection check runs. */
        private final Map<UUID, AtomicBoolean> runningChecks = new HashMap<>();
        private final Set<UUID> pageWarnings = new HashSet<>();
        private final Set<UUID> finishWarnings = new HashSet<>();

        Sessions(Port port, OnboardingStorage storage) {
            this.port = port;
            this.storage = storage;
        }

        void join(UUID player, Path file) {
            // A session is only left here when the quit listener didn't get this far.
            quit(player);
            OnboardingRecord record = load(player, file);
            Session session = new Session(player, file, record, unsavedPages.getOrDefault(player, record.page()),
                    new OnboardingServerConnection(port.connection(player),
                            runningChecks.computeIfAbsent(player, ignored -> new AtomicBoolean())));
            sessions.put(player, session);
            if (!session.due()) {
                return;
            }
            hold(session);
            try {
                port.sendSnapshot(player);
            } catch (RuntimeException failed) {
                port.warn("Setup guide: could not tell " + player + " that the guide is due", failed);
            }
        }

        private OnboardingRecord load(UUID player, Path file) {
            try {
                OnboardingStorage.Loaded loaded = storage.load(file);
                if (loaded.problem() != null) {
                    port.warn("Setup guide: the record of " + player + " can't be used (" + loaded.problem()
                            + "); the guide starts at page 1", null);
                }
                return loaded.record();
            } catch (RuntimeException failed) {
                port.warn("Setup guide: could not read the record of " + player + "; the guide starts at page 1",
                        failed);
                return OnboardingRecord.unreadable();
            }
        }

        /** An unsaved page stays in memory. No chat line: nobody reads it any more. */
        void quit(UUID player) {
            Session session = sessions.remove(player);
            if (session != null) {
                end(session);
            }
        }

        void clear() {
            sessions.values().forEach(this::end);
            sessions.clear();
            unsavedPages.clear();
            runningChecks.clear();
            pageWarnings.clear();
            finishWarnings.clear();
        }

        private void end(Session session) {
            session.connection.close();
            release(session, null);
        }

        /** One server tick. Every due session counts, held or not. */
        void tick() {
            for (Session session : sessions.values()) {
                if (!session.due() || session.ticks >= LIMIT_TICKS) {
                    continue;
                }
                session.ticks++;
                if (session.ticks == LIMIT_TICKS && !session.opened) {
                    release(session, ChatLine.NO_GUIDE);
                }
            }
        }

        void appendFields(UUID player, Map<String, String> fields) {
            Session session = sessions.get(player);
            if (session == null) {
                return;
            }
            String checkedBy = port.checkedBy(player);
            fields.put(OnboardingFields.DUE, String.valueOf(session.due()));
            fields.put(OnboardingFields.PAGE, String.valueOf(session.page));
            fields.put(OnboardingFields.PAGE_SAVED, String.valueOf(!unsavedPages.containsKey(player)));
            fields.put(OnboardingFields.CHECKED_BY, checkedBy);
            if (OnboardingFields.CHECKED_BY_SERVER.equals(checkedBy)) {
                fields.put(OnboardingFields.CONNECTION_STATE, session.connection.state());
            }
        }

        GuiActionResult applyUpdate(UUID player, String action, String text) {
            // Protection ends as the action arrives, whatever the action's own result is.
            if (OnboardingFields.CLOSED.equals(action)) {
                endProtection(player, ProtectionEnd.CLOSED);
            } else if (OnboardingFields.FINISH.equals(action)) {
                endProtection(player, ProtectionEnd.FINISH);
            }
            Session session = sessions.get(player);
            if (session == null) {
                return invalidValue();
            }
            return switch (action) {
                case OnboardingFields.OPENED -> opened(session);
                case OnboardingFields.PAGE -> page(session, OnboardingRecord.parsePage(text));
                case OnboardingFields.CLOSED -> closed(session);
                case OnboardingFields.CHECK -> connection(session, session.connection::check);
                case OnboardingFields.AUTHORIZE -> connection(session, session.connection::authorize);
                case OnboardingFields.FINISH -> finish(session, text);
                default -> GuiActionResult.rejected("unsupported_action");
            };
        }

        private GuiActionResult opened(Session session) {
            if (session.closed || !session.due()) {
                return GuiActionResult.ok();
            }
            boolean first = !session.opened;
            session.opened = true;
            // A delayed client may open after the no-show timeout released the initial hold.
            hold(session);
            if (first && session.due() && !session.record.protectionUsed()) {
                firstOpening(session);
            }
            return GuiActionResult.ok();
        }

        /** The player's first guide in this world. The mark is on disk before protection starts. */
        private void firstOpening(Session session) {
            try {
                save(session, session.record.withPage(session.page).withProtectionUsed());
            } catch (IOException | RuntimeException failed) {
                port.warn("Setup guide: could not save that the first guide of " + session.player
                        + " opened, so it gives no protection", failed);
                return;
            }
            if (session.ticks >= LIMIT_TICKS) {
                return;
            }
            try {
                port.startProtection(session.player);
            } catch (RuntimeException failed) {
                port.warn("Setup guide: could not protect " + session.player, failed);
            }
        }

        private GuiActionResult page(Session session, int page) {
            if (!session.due() || page == 0 || Math.abs(page - session.page) > 1) {
                return invalidValue();
            }
            boolean saved = !unsavedPages.containsKey(session.player);
            if (page != session.page || !saved) {
                session.page = page;
                try {
                    save(session, session.record.withPage(page));
                } catch (IOException | RuntimeException failed) {
                    unsavedPages.put(session.player, page);
                    if (pageWarnings.add(session.player)) {
                        port.warn("Setup guide: could not save the page of " + session.player
                                + "; it is kept until the server stops", failed);
                    }
                }
            }
            session.warningSeen |= page >= FIRST_PAGE_AFTER_WARNING;
            return GuiActionResult.ok();
        }

        private GuiActionResult closed(Session session) {
            session.closed = true;
            release(session, !session.opened ? ChatLine.NO_GUIDE
                    : session.warningSeen ? null : ChatLine.EARLY_CLOSE);
            return GuiActionResult.ok();
        }

        private GuiActionResult finish(Session session, String text) {
            if (!session.due()) {
                return GuiActionResult.ok();
            }
            // An older client has five pages: its last page is number 5 here too, and its Finish says so.
            boolean fivePageClient = session.page == OnboardingPage.LAST_OF_FIVE
                    && String.valueOf(OnboardingPage.LAST_OF_FIVE).equals(text);
            if (session.page != OnboardingRecord.LAST_PAGE && !fivePageClient) {
                return invalidValue();
            }
            try {
                save(session, session.record.withPage(session.page).withFinished().withProtectionUsed());
                release(session, null);
            } catch (IOException | RuntimeException failed) {
                if (finishWarnings.add(session.player)) {
                    port.warn("Setup guide: could not save that " + session.player + " finished", failed);
                }
                return GuiActionResult.rejected("save_failed");
            }
            return GuiActionResult.ok();
        }

        /** The check and the sign-in on the server: only on page 1, and only if the requests are made here. */
        private GuiActionResult connection(Session session, Runnable action) {
            if (!session.due() || session.page != OnboardingRecord.FIRST_PAGE
                    || !OnboardingFields.CHECKED_BY_SERVER.equals(port.checkedBy(session.player))) {
                return invalidValue();
            }
            action.run();
            return GuiActionResult.ok();
        }

        /** Every write carries the session's page, so one that works also ends an unsaved page. */
        private void save(Session session, OnboardingRecord record) throws IOException {
            storage.save(session.file, record);
            session.record = record;
            unsavedPages.remove(session.player);
        }

        private void hold(Session session) {
            if (!session.held) {
                session.held = true;
                setHeld(session, true);
            }
        }

        /** Ends the hold, if there is one, and then sends {@code line} if autonomous mode is on. */
        private void release(Session session, ChatLine line) {
            if (!session.held) {
                return;
            }
            session.held = false;
            setHeld(session, false);
            if (line == null) {
                return;
            }
            try {
                if (port.autonomousModeOn(session.player)) {
                    port.sendLine(session.player, line);
                }
            } catch (Throwable failed) {
                // The hold is already cleared; optional warning services must not escape the server tick.
                warnSafely("Setup guide: could not tell " + session.player + " about autonomous mode", failed);
            }
        }

        private void setHeld(Session session, boolean held) {
            try {
                port.setHeld(session.player, held);
            } catch (Throwable failed) {
                // The engine removes the hold before notifying companion pulses; those callbacks may fail.
                warnSafely("Setup guide: could not " + (held ? "hold" : "release") + " the autonomy messages of "
                        + session.player, failed);
            }
        }

        private void warnSafely(String message, Throwable cause) {
            try {
                port.warn(message, cause);
            } catch (Throwable ignored) {
                // A failed diagnostic must not turn a best-effort warning into a tick failure.
            }
        }

        private void endProtection(UUID player, ProtectionEnd reason) {
            try {
                port.endProtection(player, reason);
            } catch (RuntimeException failed) {
                port.warn("Setup guide: could not end the protection of " + player, failed);
            }
        }

        private static GuiActionResult invalidValue() {
            return GuiActionResult.rejected("invalid_value");
        }
    }

    /** The real server. Players are looked up each time, because the player object changes on death. */
    static class ServerPort implements Port {
        private final MinecraftServer server;

        ServerPort(MinecraftServer server) {
            this.server = server;
        }
        private ServerPlayer player(UUID id) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) {
                throw new IllegalStateException("the player is not on the server");
            }
            return player;
        }

        @Override
        public String checkedBy(UUID id) {
            return OnboardingService.checkedBy(server, player(id));
        }

        @Override
        public void sendSnapshot(UUID id) {
            sendSnapshot(id, Map.of());
        }

        private void sendSnapshot(UUID id, Map<String, String> answerFields) {
            ServerPlayer player = player(id);
            Player2NpcGuiSnapshot snapshot =
                    Player2NpcGuiStateService.snapshot(player, Player2NpcTab.GETTING_STARTED, "", answerFields);
            NetworkManager.sendToPlayer(player, Player2NPC.GUI_SNAPSHOT_PACKET_ID,
                    GuiSnapshotPacket.create(player.level().registryAccess(), snapshot));
        }

        @Override
        public void setHeld(UUID id, boolean held) {
            AutonomyWiring.setHeld(server, id, held);
        }

        @Override
        public boolean autonomousModeOn(UUID id) {
            Map<String, String> fields = new LinkedHashMap<>();
            Player2NpcConfigService.appendSnapshot(server, player(id), Player2NpcTab.BEHAVIOR, fields, null);
            return "true".equals(fields.get(AutonomyWiring.FIELD));
        }

        @Override
        public void sendLine(UUID id, ChatLine line) {
            player(id).sendSystemMessage(line.text());
        }

        @Override
        public void startProtection(UUID id) {
            FirstGuideProtection.start(player(id));
        }

        /** By UUID, so that it also works when the player can't be looked up. */
        @Override
        public void endProtection(UUID id, ProtectionEnd reason) {
            FirstGuideProtection.end(id, switch (reason) {
                case CLOSED -> FirstGuideProtectionState.End.CLOSED;
                case FINISH -> FirstGuideProtectionState.End.FINISH;
            });
        }

        @Override
        public OnboardingServerConnection.Port connection(UUID id) {
            return new OnboardingServerConnection.Port() {
                @Override
                public Callable<Boolean> connectionCheck() {
                    ServerPlayer player = player(id);
                    return () -> AuthenticationManager.getInstance()
                            .hasApiConnection(player, AutomatoneEntity.PLAYER2_GAME_ID);
                }

                @Override
                public CompletableFuture<?> authenticate(Consumer<String> onLink) {
                    return AuthenticationManager.getInstance()
                            .authenticate(player(id), AutomatoneEntity.PLAYER2_GAME_ID, onLink);
                }

                @Override
                public void runOffThread(Runnable task) {
                    AuthenticationManager.getExecutor().execute(task);
                }

                @Override
                public void runOnServer(Runnable task) {
                    server.execute(task);
                }

                @Override
                public void sendSnapshot(Map<String, String> answerFields) {
                    ServerPort.this.sendSnapshot(id, answerFields);
                }

                @Override
                public void warn(String message, Throwable cause) {
                    ServerPort.this.warn(message + " for " + id, cause);
                }
            };
        }

        @Override
        public void warn(String message, Throwable cause) {
            if (cause == null) {
                LOGGER.warn(message);
            } else {
                LOGGER.warn("{}: {}", message, cause.toString());
            }
        }
    }
}
