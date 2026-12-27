package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.companion.onboarding.OnboardingFields;
import com.goodbird.player2npc.companion.onboarding.OnboardingPage;
import java.util.Map;

/** Offline checks of the actual state machine and geometry used by the screen. */
public final class OnboardingFlowSelfTest {
    public static void main(String[] args) {
        for (String by : new String[]{"client", "server"}) {
            for (boolean connected : new boolean[]{false, true}) {
                var flow = due(1);
                check(flow.next(connected, false) == connected, by + " first Next");
                check(flow.close(), "Esc remains available");
            }
        }
        var flow = due(1);
        check(!flow.back(false) && !flow.finish(0), "page 1 has no Back/Finish");
        check(flow.next(true, false) && flow.page() == 2, "1 to 2");
        check(!flow.back(false) && !flow.finish(0), "page 2 has no Back/Finish");
        for (int page = 3; page <= 6; page++) {
            check(flow.next(true, false) && flow.page() == page, "forward order");
            check(flow.back(false) && flow.page() == page - 1, "one back");
            check(flow.next(true, false), "forward again");
        }
        check(!flow.next(true, false), "no seventh page");
        check(flow.finish(10), "Finish on page 6");
        flow.accept(Map.of(OnboardingFields.DUE, "true", "actionResult", "ok"));
        check(flow.finishing() && flow.state() != OnboardingFlow.State.CLOSED, "late page ok cannot close");
        check(!flow.tick(109) && flow.tick(110) && flow.finishFailed(), "100 tick Finish timeout");
        check(flow.finish(111), "explicit retry");
        flow.accept(Map.of(OnboardingFields.DUE, "true", "actionResult", "save_failed"));
        check(!flow.finishing() && flow.finishFailed(), "failed save stays");
        flow.accept(Map.of(OnboardingFields.DUE, "false", "actionResult", "ok"));
        check(flow.state() == OnboardingFlow.State.CLOSED, "only server due=false finishes");

        flow = due(4);
        flow.shown(); flow.replaced();
        check(flow.page() == 4 && flow.state() == OnboardingFlow.State.DUE, "replacement/Details preserves page");
        for (boolean alive : new boolean[]{false, true}) for (boolean level : new boolean[]{false, true})
            for (boolean overlay : new boolean[]{false, true}) for (boolean other : new boolean[]{false, true}) {
                check(flow.canOpen(alive, level, overlay, other) == (alive && level && !overlay && !other), "opening gates");
            }
        check(!flow.next(true, true) && flow.page() == 4, "telemetry save stays");
        check(flow.next(true, false) && flow.page() == 5, "successful reject goes on");
        check(OnboardingPage.of(5) == OnboardingPage.LIMITS && !flow.finish(0) && !flow.lastPage(), "spending limits come before the last page");
        check(OnboardingPage.of(6) == OnboardingPage.HELP && OnboardingPage.LAST == 6, "keys and help close the guide");
        check(due(9).page() == 6 && due(0).page() == 1, "a page number out of range stays inside the guide");
        flow = due(4);
        flow.accept(Map.of(OnboardingFields.DUE, "true", OnboardingFields.PAGE_SAVED, "false"));
        check(!flow.pageSaved(), "unsaved page warning");
        flow.accept(Map.of(OnboardingFields.DUE, "true", OnboardingFields.PAGE_SAVED, "true"));
        check(flow.pageSaved(), "warning clears");
        check(flow.close(), "Esc");
        flow.accept(Map.of(OnboardingFields.DUE, "true"));
        check(!flow.canOpen(true, true, false, false), "closed until rejoin");
        flow.quit(); flow.accept(Map.of(OnboardingFields.DUE, "true", OnboardingFields.PAGE, "4", OnboardingFields.PAGE_SAVED, "false"));
        check(flow.page() == 4 && !flow.pageSaved(), "rejoin carries unsaved page");
        smallWindow();
        OnboardingPageContentSelfTest.runAll();
        OnboardingNavigationSelfTest.runAll();
        OnboardingNarrationSelfTest.runAll();
        OnboardingOpeningSelfTest.runAll();
        OnboardingLimitsSelfTest.runAll();
        System.out.println("onboardingFlowSelfTest: passed");
    }
    private static void smallWindow() {
        for (int page = 1; page <= 6; page++) {
            // A two-line rejection label models text expanded by 40%; the screen measures actual translated lines.
            var box = OnboardingLayout.at(320, 240, page == 4 ? 32 : 0);
            check(box.x() == 8 && box.y() == 8 && box.width() == 304 && box.height() == 224, "frame");
            check(box.columnX() == 20 && box.columnY() == 32 && box.columnWidth() == 280, "column");
            check(box.columnHeight() == (page == 4 ? 138 : 170) && box.footerY() == 206, "page layout");
            int total = 1400; int scroll = 0;
            for (int top = 0; top < total - 30; top += 30) {
                scroll = OnboardingLayout.clampScroll(OnboardingLayout.reveal(scroll, top, 20, box.columnHeight()), total, box.columnHeight());
                check(top >= scroll && top + 20 <= scroll + box.columnHeight(), "keyboard focus reveals every row");
            }
            check(OnboardingLayout.clampScroll(9000, total, box.columnHeight()) == total - box.columnHeight(), "bottom clamps");
            check(OnboardingLayout.clampScroll(-1, total, box.columnHeight()) == 0, "top clamps");
            if (page == 4) check(box.rejectY() + 28 <= box.footerY(), "full-width reject stays outside column and footer");
        }
        // Fixed reasons have measured, reserved space below each locked footer/reject button.
        for (int reasonHeight : new int[]{14, 24, 34}) {
            var box = OnboardingLayout.at(320, 240, 32 + reasonHeight, reasonHeight);
            check(box.columnHeight() > 0 && box.columnY() + box.columnHeight() <= box.rejectY(), "reason rows do not overlap the scrolling column");
            check(box.rejectY() + 28 + reasonHeight <= box.footerY(), "reject reason fits before footer");
            check(box.footerY() + 20 + reasonHeight <= box.y() + box.height(), "footer reason fits inside window");
        }
    }
    static OnboardingFlow due(int page) {
        var flow = new OnboardingFlow();
        flow.accept(Map.of(OnboardingFields.DUE, "true", OnboardingFields.PAGE, String.valueOf(page)));
        return flow;
    }
    static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
