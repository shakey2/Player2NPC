package com.goodbird.player2npc.companion.onboarding;

import com.goodbird.player2npc.companion.autonomy.AutonomyMessageHold;
import net.minecraft.server.level.ServerPlayer;

/** The names agreed with the autonomous mode (ZAR-1519), and the only call from the setup guide into it. */
public final class AutonomyWiring {
    /** {@code BEHAVIOR} snapshot field: {@code "true"} / {@code "false"}; missing without the autonomous mode. */
    public static final String FIELD = "setting.owner.autonomousModeOverride";
    /** {@code BEHAVIOR} update action with the text {@code "true"} / {@code "false"}. */
    public static final String ACTION = "set.owner.autonomousModeOverride";

    private AutonomyWiring() {
    }

    /**
     * While held, the player's companions send no autonomy messages. Server thread. Connected at the join of the two
     * features (pair1-implement): the hold is the autonomous mode's {@link AutonomyMessageHold}.
     */
    static void setHeld(ServerPlayer player, boolean held) {
        AutonomyMessageHold.setHeld(player, held);
    }
}
