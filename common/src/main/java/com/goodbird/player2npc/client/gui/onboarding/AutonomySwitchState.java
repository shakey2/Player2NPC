package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.companion.onboarding.AutonomyWiring;
import java.util.Map;

/** The agreed Behavior snapshot contract, including older servers without the autonomous mode. */
public record AutonomySwitchState(boolean on, boolean active, String reason) {
    public static AutonomySwitchState read(Map<String, String> fields) {
        if (fields == null) return new AutonomySwitchState(false, false, "screen.player2npc.ui.state.loading");
        String value = fields.get(AutonomyWiring.FIELD);
        if ("version_mismatch".equals(fields.get("state")) || !("true".equals(value) || "false".equals(value))) {
            return new AutonomySwitchState(false, false, OnboardingPages.KEY + "locked.unavailable");
        }
        return new AutonomySwitchState("true".equals(value), true,
                "true".equals(fields.get("settingsLoadFailed.owner"))
                        ? OnboardingPages.KEY + "settings_unreadable" : null);
    }
}
