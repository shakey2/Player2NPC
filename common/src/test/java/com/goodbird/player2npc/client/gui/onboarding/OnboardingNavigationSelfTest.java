package com.goodbird.player2npc.client.gui.onboarding;

import static com.goodbird.player2npc.client.gui.onboarding.OnboardingFlowSelfTest.check;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The production page-control lists exercise the exact focus gate used by Screen.init. */
final class OnboardingNavigationSelfTest {
    static void runAll() {
        for (boolean mouse : new boolean[]{false, true}) {
            for (int[] transition : new int[][]{{2, 3}, {3, 4}, {4, 3}, {4, 5}, {5, 4}, {5, 6}, {6, 5}}) {
                int from = transition[0], to = transition[1];
                var context = OnboardingNarrationSelfTest.context(from);
                List<String> old = ids(context);
                String footer = to < from ? "back" : "next";
                var focus = new OnboardingNavigation.Focus(from, old.indexOf(footer), footer);
                var keys = new OnboardingNavigation();
                if (!mouse) check(keys.press(257), "initial Enter dispatches navigation");
                check(to < from ? context.flow.back(false) : context.flow.next(true, false), "adjacent navigation");
                var next = ids(context);
                int restored = OnboardingNavigation.restore(focus, to, next, next.stream().map(id -> true).toList());
                check(restored == -1, (mouse ? "mouse" : "keyboard") + " " + from + " to " + to + " must not inherit focus");
                if (from < 4) check(focus.index() < next.size() && !footer.equals(next.get(focus.index())), "r1 index restoration selects a different control");
                check(context.sent.isEmpty(), "navigation never writes settings or data");
                if (!mouse) {
                    for (int i = 0; i < 20; i++) check(!keys.press(257), "held Enter cannot press through pages or newly enabled settings");
                    keys.release(257); check(keys.press(257), "key release rearms activation");
                }
                // First visit is top; revisiting uses its saved slot. Restoring focus never calls reveal.
                keys.scroll(from, 280);
                check(keys.scroll(to) == 0, "first visit at top after either navigation input");
                keys.scroll(to, 120);
                OnboardingNavigation.restore(focus, to, next, next.stream().map(id -> true).toList());
                check(keys.scroll(from) == 280, "previous page scroll retained");
                check(keys.scroll(to) == 120, "revisit saved scroll retained by focus restoration");
                check(OnboardingNavigation.restore(null, to, next, next.stream().map(id -> true).toList()) == -1,
                        "a late snapshot activating controls must not gain focus");
            }
        }
        var focus = new OnboardingNavigation.Focus(3, 0, "same");
        check(OnboardingNavigation.restore(focus, 3, List.of("same"), List.of(true)) == 0, "same page and identity retains focus");
        check(OnboardingNavigation.restore(focus, 3, List.of("other"), List.of(true)) == -1, "same index different identity drops focus");
        check(OnboardingNavigation.restore(focus, 3, List.of("same"), List.of(false)) == -1, "disabled control loses focus");
        check(OnboardingNavigation.restore(focus, 3, List.of(), List.of()) == -1, "removed control loses focus");
        for (int key : new int[]{257, 335, 32}) {
            var held = new OnboardingNavigation(); check(held.press(key) && !held.press(key), "each activation key has a release fence");
            held.release(key); check(held.press(key), "release rearms each activation key");
            for (String replacement : new String[]{"Details", "link prompt"}) {
                held.shown(down -> false);
                check(held.press(key), "first released-key press works after " + replacement);
                held.shown(down -> down == key);
                for (int i = 0; i < 20; i++) check(!held.press(key), "still-held key cannot activate on return from " + replacement);
                held.release(key); check(held.press(key), "real release rearms after " + replacement);
            }
            held.shown(down -> true);
            for (int other : new int[]{257, 335, 32}) check(!held.press(other), "all physically held activation keys are fenced");
        }
        // Bind the offline policy tests to the real screen integration (no game/font/sound initialization).
        try {
            String screen = Files.readString(Path.of("src/main/java/com/goodbird/player2npc/client/gui/onboarding/OnboardingScreen.java"));
            check(screen.contains("OnboardingNavigation.restore(oldFocus, flow().page()"), "screen uses tested page/ID restoration");
            // 1.20.1's Screen picks no first control by itself; only a call by the screen could.
            check(!screen.contains("setInitialFocus("), "no vanilla first-setting fallback");
            check(screen.contains("navigation.press(key)") && screen.contains("navigation.release(key)"), "real keyboard events use held-key fence");
            check(screen.contains("navigation.shown(key -> InputConstants.isKeyDown(window, key))"), "screen re-entry samples physical keys with the tested reset");
            check(!screen.contains("focus(controls.get(restored))"), "rebuild does not reveal a control over saved page scroll");
        } catch (java.io.IOException failure) { throw new AssertionError(failure); }
        System.out.println("onboardingFlowSelfTest: navigation cases passed");
    }
    private static List<String> ids(OnboardingPageContentSelfTest.Context context) {
        var column = new OnboardingPageContentSelfTest.Column(); OnboardingPages.build(context, column);
        List<String> ids = new ArrayList<>(column.actions.stream().map(OnboardingPageContentSelfTest.Action::id).toList());
        if (context.flow.page() == 4) ids.add("reject");
        if (context.flow.hasBack()) ids.add("back");
        ids.add("next");
        return ids;
    }
}
