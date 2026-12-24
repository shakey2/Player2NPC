package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.Player2NPC;
import com.goodbird.player2npc.client.gui.ExternalLinks;
import com.goodbird.player2npc.client.gui.GuiSnapshotRouter;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.AutomatoneEntity;
import com.goodbird.player2npc.companion.onboarding.OnboardingFields;
import com.goodbird.player2npc.network.GuiSnapshotPacket;
import com.goodbird.player2npc.network.GuiSnapshotRequestPacket;
import com.goodbird.player2npc.network.GuiUpdatePacket;
import com.player2.playerengine.player2api.auth.AuthenticationManager;
import com.player2.playerengine.player2api.utils.LocalAPIDiscovery;
import dev.architectury.event.events.client.ClientPlayerEvent;
import dev.architectury.event.events.client.ClientTickEvent;
import dev.architectury.networking.NetworkManager;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Tick-deferred opening: join events can run after the first server snapshot. */
public final class OnboardingClient {
    private static final Logger LOGGER = LogManager.getLogger();
    private static OnboardingClient instance;
    private static final ExecutorService CHECKS = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "player2npc-onboarding-check");
        thread.setDaemon(true); return thread;
    });
    final OnboardingFlow flow = new OnboardingFlow();
    final OnboardingControls controls;
    final OnboardingConnectionProbe probe;
    long ticks;
    private Map<String, String> guideFields = Map.of();
    private OnboardingScreen screen;
    private boolean displayed;

    private OnboardingClient() {
        controls = new OnboardingControls(new OnboardingControls.Port() {
            @Override public void send(Player2NpcTab tab, String action, String value) {
                sendText(tab, action, value);
            }
            @Override public void request(Player2NpcTab tab) { OnboardingClient.this.request(tab); }
        });
        probe = new OnboardingConnectionProbe(new OnboardingConnectionProbe.Port() {
            @Override public OnboardingConnectionProbe.Connection check() {
                var player = Minecraft.getInstance().player;
                boolean connected = player != null && AuthenticationManager.getInstance()
                        .hasApiConnection(player, AutomatoneEntity.PLAYER2_GAME_ID);
                return new OnboardingConnectionProbe.Connection(connected, connected && LocalAPIDiscovery.isLocalAppRunning());
            }
            @Override public void serverCheck() { sendText(Player2NpcTab.GETTING_STARTED, OnboardingFields.CHECK, ""); }
            @Override public void authorize(boolean server, Consumer<String> link, Consumer<Boolean> done) {
                if (server) { sendText(Player2NpcTab.GETTING_STARTED, OnboardingFields.AUTHORIZE, ""); return; }
                var player = Minecraft.getInstance().player;
                if (player == null) { done.accept(false); return; }
                AuthenticationManager.getInstance().authenticate(player, AutomatoneEntity.PLAYER2_GAME_ID, link)
                        .whenComplete((token, failure) -> done.accept(failure == null && token != null));
            }
            @Override public void openLink(String link, boolean server) {
                Minecraft client = Minecraft.getInstance();
                if (screen == null || !screen.ownsDisplay() || flow.page() != 1) return;
                if (!server) { ExternalLinks.openUrl(link); return; }
                OnboardingScreen parent = screen;
                client.setScreen(new ConfirmLinkScreen(yes -> {
                    try { if (yes) ExternalLinks.openUrl(link); }
                    finally {
                        client.setScreen(linkParentAvailable(screen == parent, flow, client.level != null) ? parent : null);
                    }
                }, link, false));
            }
            @Override public void warning(Throwable failure) {
                LOGGER.warn("Setup guide connection check failed; it will be retried.");
            }
        }, () -> ticks, CHECKS, action -> Minecraft.getInstance().execute(action), this::refresh);
    }
    public static void register() {
        if (instance != null) return;
        instance = new OnboardingClient();
        GuiSnapshotRouter.setGuideReceiver(instance::accept);
        ClientTickEvent.CLIENT_POST.register(client -> instance.tick(client));
        ClientPlayerEvent.CLIENT_PLAYER_QUIT.register(player -> instance.quit());
    }
    private void accept(GuiSnapshotPacket packet) {
        controls.accept(packet.tab(), packet.fields());
        if (packet.tab() == Player2NpcTab.GETTING_STARTED) {
            flow.accept(packet.fields());
            if (packet.fields().containsKey(OnboardingFields.DUE)) {
                guideFields = packet.fields();
                if (screen != null && screen.ownsDisplay() && flow.page() == 1
                        && flow.state() != OnboardingFlow.State.CLOSED) {
                    probe.show(guideFields.getOrDefault(OnboardingFields.CHECKED_BY, ""));
                    probe.accept(guideFields);
                }
            }
        }
        refresh();
    }
    private void tick(Minecraft client) {
        ticks++;
        boolean controlTimeout = controls.tick(ticks);
        boolean finishTimeout = flow.tick(ticks);
        if (controlTimeout || finishTimeout) {
            if (flow.finishFailed()) request(Player2NpcTab.GETTING_STARTED);
            refresh();
        }
        if (flow.state() == OnboardingFlow.State.CLOSED) {
            if (client.screen == screen && screen != null) client.setScreen(null);
            probe.stop(); displayed = false;
            return;
        }
        if (client.screen == screen && screen != null) {
            shown();
            probe.tick();
            return;
        }
        if (displayed) { displayed = false; flow.replaced(); probe.stop(); }
        if (!flow.canOpen(client.player != null && client.player.isAlive(), client.level != null,
                client.getOverlay() != null, client.screen != null)) return;
        openScreen(() -> {
            if (screen == null) screen = new OnboardingScreen(this);
            return screen;
        }, client::setScreen, candidate -> client.screen == candidate, this::shown, failure -> {
            LOGGER.warn("Setup guide could not open; it will be offered on the next join.");
            try {
                OnboardingScreen.onClose(flow, this::send, () -> {
                    if (screen != null && client.screen == screen) client.setScreen(null);
                }, true);
            } catch (RuntimeException | Error closeFailure) {
                LOGGER.warn("Setup guide close reporting failed; the session will stay closed.");
            } finally {
                flow.openingFailed(); probe.stop(); displayed = false;
                if (screen != null) screen.openingFailed();
            }
        });
    }
    private void shown() {
        if (!displayed) {
            displayed = true; flow.shown(); send(OnboardingFields.OPENED, flow.page()); pageOpened();
        }
    }
    static boolean linkParentAvailable(boolean same, OnboardingFlow flow, boolean level) {
        return same && level && flow.state() != OnboardingFlow.State.IDLE && flow.state() != OnboardingFlow.State.CLOSED;
    }
    /** Display hooks can cancel/replace a screen; construction and initialization can both throw. */
    static <T> void openScreen(Supplier<T> factory, Consumer<T> display, Predicate<T> onDisplay,
                               Runnable opened, Consumer<Throwable> failed) {
        try {
            T candidate = factory.get();
            display.accept(candidate);
            if (onDisplay.test(candidate)) opened.run();
        } catch (RuntimeException | Error failure) { failed.accept(failure); }
    }
    void pageOpened() {
        controls.open(flow.page());
        if (flow.page() == 1 && screen != null && screen.ownsDisplay()) {
            probe.show(guideFields.getOrDefault(OnboardingFields.CHECKED_BY, ""));
            probe.accept(guideFields);
        } else probe.stop();
    }
    void finish() {
        if (flow.finish(ticks)) { send(OnboardingFields.FINISH, 5); refresh(); }
    }
    void send(String action, int page) {
        Minecraft client = Minecraft.getInstance();
        if (client.level != null) NetworkManager.sendToServer(Player2NPC.GUI_UPDATE_PACKET_ID,
                pagePacket(client.level.registryAccess(), action, page));
    }
    static net.minecraft.network.RegistryFriendlyByteBuf pagePacket(net.minecraft.core.RegistryAccess access, String action, int page) {
        return GuiUpdatePacket.createText(access, Player2NpcTab.GETTING_STARTED, action, String.valueOf(page));
    }
    private void sendText(Player2NpcTab tab, String action, String value) {
        Minecraft client = Minecraft.getInstance();
        if (client.level != null) NetworkManager.sendToServer(Player2NPC.GUI_UPDATE_PACKET_ID,
                GuiUpdatePacket.createText(client.level.registryAccess(), tab, action, value));
    }
    private void request(Player2NpcTab tab) {
        Minecraft client = Minecraft.getInstance();
        if (client.level != null) NetworkManager.sendToServer(Player2NPC.GUI_SNAPSHOT_REQUEST_PACKET_ID,
                GuiSnapshotRequestPacket.create(client.level.registryAccess(), tab));
    }
    private void refresh() { if (screen != null) screen.refresh(); }
    boolean current(OnboardingScreen candidate) { return screen == candidate; }
    void added() { displayed = false; }
    private void quit() {
        probe.reset(); controls.reset(); flow.quit(); guideFields = Map.of(); screen = null; displayed = false;
    }
}
