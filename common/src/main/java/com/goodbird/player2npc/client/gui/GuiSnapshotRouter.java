package com.goodbird.player2npc.client.gui;

import com.goodbird.player2npc.network.GuiSnapshotPacket;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Where every GUI snapshot packet arrives on the client: the guide receiver gets it first, then the hub. The hub
 * ignores it unless it is on screen, so the guide can be answered while no hub is open.
 */
public final class GuiSnapshotRouter {
    private static volatile Consumer<GuiSnapshotPacket> guideReceiver = packet -> { };

    private GuiSnapshotRouter() {
    }

    /** Sets the one receiver of the setup guide. Until then the router only feeds the hub. */
    public static void setGuideReceiver(Consumer<GuiSnapshotPacket> receiver) {
        guideReceiver = Objects.requireNonNull(receiver, "receiver");
    }

    /** Call on the client thread. */
    public static void receive(GuiSnapshotPacket packet) {
        guideReceiver.accept(packet);
        Player2NpcHubScreen.acceptSnapshot(packet);
    }
}
