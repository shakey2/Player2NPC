package com.goodbird.player2npc.client.gui.onboarding;

import static com.goodbird.player2npc.client.gui.onboarding.OnboardingFlowSelfTest.check;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.onboarding.AutonomyWiring;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Page half of onboardingAutonomySelfTest; runs without team B's setting writer or catalogue row. */
public final class OnboardingAutonomyPageSelfTest {
    public static void runAll() {
        check(!AutonomySwitchState.read(null).active() && AutonomySwitchState.read(null).reason().endsWith("state.loading"), "no Behavior answer yet");
        for (Map<String, String> fields : List.of(Map.<String, String>of(), Map.of("state", "version_mismatch"),
                Map.of(AutonomyWiring.FIELD, "invalid"))) {
            var view = AutonomySwitchState.read(fields);
            check(!view.active() && (OnboardingPages.KEY + "locked.unavailable").equals(view.reason()), "missing/mismatch unavailable");
        }
        for (boolean on : new boolean[]{false, true}) for (boolean unreadable : new boolean[]{false, true}) {
            Map<String, String> fields = Map.of(AutonomyWiring.FIELD, String.valueOf(on), "settingsLoadFailed.owner", String.valueOf(unreadable));
            var view = AutonomySwitchState.read(fields);
            check(view.on() == on && view.active(), "snapshot's own value without operator permission");
            check((OnboardingPages.KEY + "settings_unreadable").equals(view.reason()) == unreadable, "unreadable stays usable");
            List<String> sent = new ArrayList<>();
            var controls = new OnboardingControls(new OnboardingControls.Port() {
                @Override public void send(Player2NpcTab tab, String action, String value) { sent.add(tab + ":" + action + ":" + value); }
                @Override public void request(Player2NpcTab tab) { }
            });
            controls.accept(Player2NpcTab.BEHAVIOR, fields);
            controls.open(3);
            var flow = OnboardingFlowSelfTest.due(3);
            flow.next(true, false); flow.back(false); flow.next(true, false); flow.next(true, false); flow.next(true, false);
            check(flow.finish(0), "the whole way to Finish");
            check(sent.isEmpty(), "opening/Next/Back/Finish never writes autonomous mode");
            check(controls.press(OnboardingControls.AUTONOMY, 1), "explicit flip");
            check(sent.equals(List.of("BEHAVIOR:" + AutonomyWiring.ACTION + ":" + !on)), "exact agreed tab/action/boolean");
            check(controls.view(OnboardingControls.AUTONOMY).value().equals(String.valueOf(on)), "old value while awaiting reply");
            check(!controls.press(OnboardingControls.AUTONOMY, 2) && sent.size() == 1, "one change at a time");
            controls.accept(Player2NpcTab.UNKNOWN, Map.of("state", "version_mismatch"));
            check(!controls.waiting() && !controls.view(OnboardingControls.AUTONOMY).active(), "UNKNOWN mismatch ends wait");
        }
        System.out.println("onboardingAutonomySelfTest: page cases passed");
    }
}
