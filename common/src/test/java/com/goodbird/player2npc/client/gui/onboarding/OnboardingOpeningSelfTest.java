package com.goodbird.player2npc.client.gui.onboarding;

import static com.goodbird.player2npc.client.gui.onboarding.OnboardingFlowSelfTest.check;
import com.goodbird.player2npc.companion.onboarding.OnboardingFields;
import java.util.ArrayList;
import java.util.List;

final class OnboardingOpeningSelfTest {
    static void runAll() {
        for (boolean constructor : new boolean[]{true, false}) for (boolean error : new boolean[]{true, false}) {
            var flow = OnboardingFlowSelfTest.due(1);
            List<String> sent = new ArrayList<>(); int[] dismissed = {0};
            Runnable fail = () -> { if (error) throw new LinkageError("fixture"); throw new IllegalStateException("fixture"); };
            OnboardingClient.openScreen(() -> { if (constructor) fail.run(); return new Object(); },
                    screen -> { if (!constructor) fail.run(); }, screen -> true,
                    () -> sent.add(OnboardingFields.OPENED), failure -> OnboardingScreen.onClose(flow,
                            (action, page) -> sent.add(action), () -> dismissed[0]++, true));
            check(sent.equals(List.of(OnboardingFields.CLOSED)) && dismissed[0] == 1, "constructor/init exception reports only close");
            OnboardingScreen.onClose(flow, (action, page) -> sent.add(action), () -> dismissed[0]++);
            check(sent.size() == 1 && dismissed[0] == 1 && flow.state() == OnboardingFlow.State.CLOSED, "failure close once, no retry this join");
        }
        for (boolean displayed : new boolean[]{false, true}) {
            List<String> events = new ArrayList<>();
            OnboardingClient.openScreen(Object::new, candidate -> events.add("display"), candidate -> displayed,
                    () -> events.add("opened"), failure -> { throw new AssertionError(failure); });
            check(events.equals(displayed ? List.of("display", "opened") : List.of("display")), "opened exactly once and only after confirmed display");
        }
        var flow = OnboardingFlowSelfTest.due(1);
        int[] dismissed = {0};
        try {
            OnboardingScreen.onClose(flow, (action, page) -> { throw new IllegalStateException("send failed after dispatch"); }, () -> dismissed[0]++);
            throw new AssertionError("fixture send must throw");
        } catch (IllegalStateException expected) { }
        check(dismissed[0] == 1 && flow.state() == OnboardingFlow.State.CLOSED, "post-send failure still dismisses/fences closed");
        var finishing = OnboardingFlowSelfTest.due(6); finishing.shown(); finishing.finish(0); finishing.replaced();
        check(!finishing.close(), "ordinary Esc stays locked during Finish");
        List<String> sent = new ArrayList<>();
        OnboardingClient.openScreen(Object::new, candidate -> { throw new LinkageError("resume failed"); }, candidate -> true,
                () -> sent.add(OnboardingFields.OPENED), failure -> OnboardingScreen.onClose(finishing,
                        (action, page) -> sent.add(action), () -> { }, true));
        check(sent.equals(List.of(OnboardingFields.CLOSED)) && !finishing.finishing()
                && finishing.state() == OnboardingFlow.State.CLOSED, "failed resume reports close even with Finish in flight");
        var shown = OnboardingFlowSelfTest.due(1); sent.clear();
        OnboardingClient.openScreen(Object::new, candidate -> { }, candidate -> true, () -> {
            shown.shown(); sent.add(OnboardingFields.OPENED); throw new IllegalStateException("page request failed after opened");
        }, failure -> OnboardingScreen.onClose(shown, (action, page) -> sent.add(action), () -> { }, true));
        check(sent.equals(List.of(OnboardingFields.OPENED, OnboardingFields.CLOSED)) && shown.state() == OnboardingFlow.State.CLOSED,
                "exception after opened dispatch still closes session");
        flow = OnboardingFlowSelfTest.due(1);
        check(OnboardingClient.linkParentAvailable(true, flow, true), "link prompt returns to live guide");
        check(!OnboardingClient.linkParentAvailable(false, flow, true) && !OnboardingClient.linkParentAvailable(true, flow, false), "lost parent/level closes prompt");
        flow.accept(java.util.Map.of(OnboardingFields.DUE, "false"));
        check(!OnboardingClient.linkParentAvailable(true, flow, true), "finished guide closes prompt");
        System.out.println("onboardingFlowSelfTest: opening cases passed");
    }
}
