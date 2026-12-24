package com.goodbird.player2npc.companion.autonomy;

import com.player2.playerengine.autonomy.AutonomyService;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * The setup guide's hold on autonomous mode for one player (masterplan/autonomous-mode-plan.md, "Setup guide"). While it
 * is set, that player's companions send no autonomy message and no lookup. The hold itself is kept by
 * {@link AutonomyService}, per owner, so it works before the first companion exists; logout and server stop clear it
 * there. This class adds no state of its own.
 */
public final class AutonomyMessageHold {
    private AutonomyMessageHold() {
    }

    /** Server thread only. Sets or releases the hold for {@code player} alone. */
    public static void setHeld(ServerPlayer player, boolean held) {
        setHeld(player.server, player.getUUID(), held);
    }

    /** The same as {@link #setHeld(ServerPlayer, boolean)}, with the server and owner given directly. */
    public static void setHeld(MinecraftServer server, UUID owner, boolean held) {
        AutonomyService.setSetupHold(server, owner, held);
    }
}
