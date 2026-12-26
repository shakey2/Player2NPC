package com.goodbird.player2npc.client.gui.onboarding;

import static com.goodbird.player2npc.client.gui.onboarding.OnboardingFlowSelfTest.check;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.onboarding.OnboardingLimits.Access;
import com.goodbird.player2npc.client.gui.onboarding.OnboardingLimits.Problem;
import com.goodbird.player2npc.client.gui.settings.NewestAnswer;
import com.goodbird.player2npc.client.gui.settings.SettingResultText;
import com.goodbird.player2npc.companion.onboarding.OnboardingPage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.network.chat.Component;

/** The spending limits page against a scripted server: what it sends, when, and what the player reads. */
final class OnboardingLimitsSelfTest {
    private static final OnboardingLimits.Limit CALLS = OnboardingLimits.CALLS;
    private static final OnboardingLimits.Limit JOULES = OnboardingLimits.JOULES;
    private static final int PAGE = OnboardingPage.LIMITS.number();
    private static final String KEY = OnboardingPages.KEY + "limits.";

    private static final class Port implements OnboardingLimits.Port {
        final List<String> sent = new ArrayList<>();
        int requests;
        @Override public void save(String action, int value) { sent.add(action + "=" + value); }
        @Override public void request() { requests++; }
    }

    static void runAll() {
        optional();
        clicks();
        oneNumberOnly();
        changedMind();
        wrongInput();
        softLimits();
        refusals();
        lateAnswers();
        lateRefusal();
        lateSuccess();
        lateThenTyped();
        twoLateQuestions();
        openedAgain();
        budgetTab();
        leaving();
        otherWindow();
        access();
        texts();
        narration();
        layout();
        field();
        System.out.println("onboardingFlowSelfTest: spending limits cases passed");
    }

    private static void optional() {
        for (int soft : new int[]{0, 10}) for (int hard : new int[]{0, 50}) {
            var port = new Port(); var limits = open(port, server(soft, hard, 0, hard * 2));
            check(port.requests == 1, "the page asks for the current numbers once");
            check(limits.text(CALLS).equals(hard == 0 ? "" : "50") && limits.text(JOULES).equals(hard == 0 ? "" : "100"), "earlier numbers are shown");
            limits.leave(10); limits.open(PAGE + 1); limits.open(PAGE); limits.leave(20);
            check(port.sent.isEmpty() && !limits.tick(500), "going on without typing sends nothing");
        }
        var port = new Port(); var limits = new OnboardingLimits(port);
        limits.open(PAGE); limits.save(CALLS, 0); limits.leave(0);
        for (int page = 1; page <= OnboardingPage.LAST; page++) if (page != PAGE) { limits.open(page); limits.leave(0); }
        check(port.sent.isEmpty() && port.requests == 1, "nothing is sent before the server's numbers are there, nor on other pages");
        port = new Port(); limits = open(port, server(0, 50, 0, 0));
        limits.type(CALLS, "5"); limits.type(CALLS, "50"); limits.type(JOULES, "7"); limits.type(JOULES, "");
        limits.leave(0);
        check(port.sent.isEmpty(), "a number typed back to the saved one is no change");
        port = new Port(); limits = open(port, server(0, 50, 0, 0));
        limits.save(CALLS, 0); limits.type(JOULES, "0"); limits.save(JOULES, 0);
        check(port.sent.isEmpty() && OnboardingLimits.UNCHANGED.equals(limits.result(CALLS)) && OnboardingLimits.UNCHANGED.equals(limits.result(JOULES)),
                "Save without a new number sends no old value back");
        port = new Port(); limits = open(port, server(0, 50, 0, 0));
        limits.type(CALLS, "60");
        limits.reset(); limits.open(PAGE); limits.accept(Player2NpcTab.BUDGET, server(0, 50, 0, 0)); limits.leave(0);
        check(port.sent.isEmpty(), "a number that was typed but not saved is gone after Esc and a rejoin");
    }

    /** The game's text field reports every cursor move as if the text had changed. */
    private static void clicks() {
        for (boolean redrawn : new boolean[]{true, false}) {
            var port = new Port(); var limits = open(port, server(0, 50, 0, 300));
            var field = new OnboardingNumberField(null, 110, Component.literal("calls"));
            Runnable draw = () -> field.show(Component.literal("calls"), limits.text(CALLS), Component.empty(), text -> limits.type(CALLS, text), () -> limits.save(CALLS, 0));
            draw.run();
            field.setFocused(true);
            field.moveCursorTo(1, false);
            check(!limits.changed(CALLS) && limits.text(CALLS).equals("50"), "a click is no change");
            limits.type(JOULES, "400"); limits.save(JOULES, 0);
            limits.accept(Player2NpcTab.BUDGET, answer(server(0, 20, 0, 400), "ok"));
            // Without the redraw the field still holds the old number when the next click comes.
            if (redrawn) draw.run();
            field.moveCursorTo(2, false); field.moveCursorTo(0, false);
            draw.run();
            check(limits.text(CALLS).equals("20") && field.getValue().equals("20"), "the page follows the number somebody else set");
            limits.leave(1);
            check(port.sent.equals(List.of("hardJoules=400")), "Next sends nothing for a field that was only clicked: " + port.sent);
        }
        // The page's own part, without the field: the same text again is no draft, and a number typed back is none either.
        var port = new Port(); var limits = open(port, server(0, 50, 0, 0));
        limits.type(CALLS, "50"); limits.type(JOULES, "");
        limits.type(JOULES, "7"); limits.type(JOULES, "");
        limits.type(CALLS, "5"); limits.type(CALLS, "50");
        limits.accept(Player2NpcTab.BUDGET, server(0, 20, 0, 9));
        limits.leave(0);
        check(port.sent.isEmpty() && limits.saved(CALLS) == 20, "typed back to the saved number, then changed by somebody else: " + port.sent);
        port = new Port(); limits = open(port, server(0, 50, 0, 0));
        limits.save(CALLS, 0);
        limits.type(CALLS, "50");
        check(OnboardingLimits.UNCHANGED.equals(limits.result(CALLS)), "a click keeps the line under the field");
    }

    /** The player types another number before the server has answered the last one. */
    private static void changedMind() {
        for (boolean next : new boolean[]{true, false}) {
            var port = new Port(); var limits = open(port, server(0, 50, 0, 0));
            limits.type(CALLS, "0"); limits.save(CALLS, 0);
            limits.type(CALLS, "5"); limits.type(CALLS, "50");
            check(limits.changed(CALLS), "back to 50 is a change while 0 is on its way");
            if (next) { limits.leave(1); limits.open(PAGE + 1); } else limits.save(CALLS, 1);
            check(port.sent.equals(List.of("hardCalls=0", "hardCalls=50")), "the limit is set again: " + port.sent);
            limits.accept(Player2NpcTab.BUDGET, answer(server(0, 0, 0, 0), "ok"));
            check(!limits.lostAfterLeaving() && limits.result(CALLS) == null && limits.text(CALLS).equals("50"), "the first answer decides nothing");
            limits.accept(Player2NpcTab.BUDGET, answer(server(0, 50, 0, 0), "ok"));
            check(!limits.waiting(CALLS) && !limits.lostAfterLeaving() && limits.saved(CALLS) == 50 && OnboardingLimits.OK.equals(limits.result(CALLS)), "50 is saved");
        }
        for (boolean next : new boolean[]{true, false}) {
            var port = new Port(); var limits = open(port, server(0, 50, 0, 0));
            for (String text : new String[]{"60", "70", "60"}) {
                limits.type(CALLS, text);
                if (next && port.sent.size() == 2) limits.leave(3); else limits.save(CALLS, 0);
            }
            check(port.sent.equals(List.of("hardCalls=60", "hardCalls=70", "hardCalls=60")), "the last of three numbers is sent: " + port.sent);
            for (int saved : new int[]{60, 70, 60}) {
                check(limits.waiting(CALLS), "waiting for the last answer");
                limits.accept(Player2NpcTab.BUDGET, answer(server(0, saved, 0, 0), "ok"));
                check(limits.text(CALLS).equals("60"), "the field keeps the last number after the answer for " + saved);
            }
            check(OnboardingLimits.OK.equals(limits.result(CALLS)) && !limits.lostAfterLeaving() && !limits.changed(CALLS), "saved");
        }
        // The answer is overdue, so the page no longer waits, but the 0 can still arrive.
        var port = new Port(); var limits = open(port, server(0, 50, 0, 0));
        limits.type(CALLS, "0"); limits.save(CALLS, 0);
        check(limits.tick(100), "no answer");
        limits.type(CALLS, "50"); limits.leave(120);
        check(port.sent.equals(List.of("hardCalls=0", "hardCalls=50")), "50 is sent although it was the last number seen: " + port.sent);
        // Answered while the player was typing: 50 is new, 0 is what the server has.
        port = new Port(); limits = open(port, server(0, 50, 0, 0));
        limits.type(CALLS, "0"); limits.save(CALLS, 0); limits.type(CALLS, "50");
        limits.accept(Player2NpcTab.BUDGET, answer(server(0, 0, 0, 0), "ok"));
        check(limits.changed(CALLS) && limits.text(CALLS).equals("50") && limits.result(CALLS) == null, "still to be saved");
        limits.leave(1);
        check(port.sent.equals(List.of("hardCalls=0", "hardCalls=50")), "and Next saves it: " + port.sent);
        // An empty field stands for "off" only when that is what the server will have.
        port = new Port(); limits = open(port, server(0, 0, 0, 0));
        limits.type(CALLS, "50"); limits.save(CALLS, 0); limits.type(CALLS, "");
        check(limits.problem(CALLS) == Problem.NOT_A_NUMBER, "cleared while 50 is on its way");
    }

    private static void oneNumberOnly() {
        var port = new Port(); var limits = open(port, server(10, 50, 20, 0));
        limits.type(CALLS, " 060 ");
        check(limits.changed(CALLS) && limits.problem(CALLS) == Problem.NONE && !limits.changed(JOULES), "a typed number is a draft");
        check(limits.saved(CALLS) == 50 && limits.text(CALLS).equals(" 060 "), "the saved number stays the server's");
        limits.save(CALLS, 5); limits.save(CALLS, 6); limits.leave(7);
        check(port.sent.equals(List.of("hardCalls=60")), "one number, once: " + port.sent);
        limits = open(port = new Port(), server(0, 50, 0, 0));
        limits.type(CALLS, "60"); limits.save(CALLS, 5);
        check(limits.waiting(CALLS) && limits.saved(CALLS) == 50 && limits.result(CALLS) == null, "no result before the answer");
        limits.accept(Player2NpcTab.BUDGET, server(0, 50, 0, 0));
        check(limits.waiting(CALLS), "an ordinary snapshot is no answer");
        limits.accept(Player2NpcTab.BUDGET, answer(server(0, 60, 0, 0), "ok"));
        check(!limits.waiting(CALLS) && limits.saved(CALLS) == 60 && limits.text(CALLS).equals("60")
                && !limits.changed(CALLS) && OnboardingLimits.OK.equals(limits.result(CALLS)), "saved");
        limits.type(CALLS, "0"); limits.save(CALLS, 8);
        limits.accept(Player2NpcTab.BUDGET, answer(server(0, 0, 0, 0), "ok"));
        check(port.sent.equals(List.of("hardCalls=60", "hardCalls=0")) && limits.text(CALLS).isEmpty()
                && OnboardingLimits.OK.equals(limits.result(CALLS)), "0 turns it off again");
        limits.type(JOULES, "999999999"); limits.save(JOULES, 9);
        check(port.sent.get(2).equals("hardJoules=999999999"), "the highest number");
    }

    private static void wrongInput() {
        var wrong = new HashMap<String, Problem>();
        for (String text : new String[]{"", " ", "abc", "-5", "+5", "1.5", "1,000", "5 0", "1e3", "\uFF15\uFF10", "\u0665"}) wrong.put(text, Problem.NOT_A_NUMBER);
        for (String text : new String[]{"1000000", "9999999999", "9999999999999999"}) wrong.put(text, Problem.TOO_HIGH);
        for (var entry : wrong.entrySet()) {
            var port = new Port(); var context = context(server(0, 50, 0, 0), port);
            context.limits.type(CALLS, entry.getKey());
            check(context.limits.problem(CALLS) == entry.getValue(), "problem of '" + entry.getKey() + "'");
            context.limits.save(CALLS, 0);
            var lines = OnboardingPageContentSelfTest.build(context).lines;
            int number = indexOf(lines, "number", KEY + "calls_hour");
            check(number >= 0 && lines.get(number + 1).kind().equals("live-problem") && key(lines.get(number + 1).text())
                    .equals(KEY + (entry.getValue() == Problem.TOO_HIGH ? "error_max" : "error_number")), "said right under the field");
            check(context.flow.next(true, false) && context.flow.page() == PAGE + 1, "wrong input never blocks Next");
            context.limits.leave(1);
            check(port.sent.isEmpty() && context.limits.saved(CALLS) == 50, "nothing wrong is ever sent: '" + entry.getKey() + "'");
            context.limits.open(PAGE + 1); context.limits.open(PAGE);
            check(context.limits.text(CALLS).equals("50") && context.limits.problem(CALLS) == Problem.NONE, "back on the page: the saved number");
        }
        var limits = open(new Port(), server(0, 0, 0, 0));
        limits.type(CALLS, "999999"); limits.type(JOULES, "1000000000");
        check(limits.problem(CALLS) == Problem.NONE && limits.problem(JOULES) == Problem.TOO_HIGH, "each field has its own maximum");
    }

    private static void softLimits() {
        for (int typed : new int[]{0, 1, 49, 50, 51}) {
            var port = new Port(); var context = context(server(50, 0, 0, 0), port);
            context.limits.type(CALLS, String.valueOf(typed)); context.limits.save(CALLS, 0);
            boolean refused = typed > 0 && typed <= 50;
            check((context.limits.problem(CALLS) == Problem.NOT_ABOVE_SOFT) == refused, "against the soft limit: " + typed);
            check(port.sent.equals(refused || typed == 0 ? List.of() : List.of("hardCalls=51")), "sent for " + typed + ": " + port.sent);
            var column = OnboardingPageContentSelfTest.build(context);
            check(column.has(KEY + "error_soft") == refused && column.has(KEY + "soft_note"), "the soft limit is explained");
        }
        // Companions stop below a number of Joules, so there the soft limit is the higher one.
        for (int typed : new int[]{0, 1, 49, 50, 51}) {
            var port = new Port(); var context = context(server(0, 0, 50, 0), port);
            context.limits.type(JOULES, String.valueOf(typed)); context.limits.save(JOULES, 0);
            boolean refused = typed >= 50;
            check((context.limits.problem(JOULES) == Problem.NOT_BELOW_SOFT) == refused, "against the soft Joules limit: " + typed);
            check(port.sent.equals(refused || typed == 0 ? List.of() : List.of("hardJoules=" + typed)), "sent for " + typed + ": " + port.sent);
            var column = OnboardingPageContentSelfTest.build(context);
            check(column.has(KEY + "error_soft_joules") == refused && !column.has(KEY + "error_soft") && column.has(KEY + "soft_note"), "and it is explained");
        }
        // A pair that was saved in the wrong order, as Joules pairs were until now, is in nobody's way.
        var port = new Port(); var limits = open(port, server(50, 40, 100, 200));
        limits.type(CALLS, "30"); limits.save(CALLS, 0); limits.type(JOULES, "300"); limits.save(JOULES, 0);
        check(port.sent.equals(List.of("hardCalls=30", "hardJoules=300")), "either number can still be changed: " + port.sent);
        limits.accept(Player2NpcTab.BUDGET, answer(server(50, 30, 100, 200), "ok"));
        limits.accept(Player2NpcTab.BUDGET, answer(server(50, 30, 100, 300), "ok"));
        limits.type(JOULES, "99"); limits.save(JOULES, 1); limits.type(JOULES, "150");
        check(limits.problem(JOULES) == Problem.NOT_BELOW_SOFT, "once 99 is on its way the pair is in order, and stays so");
        check(!OnboardingPageContentSelfTest.build(context(server(0, 50, 0, 50), new Port())).has(KEY + "soft_note"), "no soft limit, no word about it");
    }

    private static void refusals() {
        for (String result : new String[]{"invalid_value", "soft_calls_not_below_hard", "soft_joules_not_above_hard", "save_failed",
                "load_failed", "op_required", "no_server", "ok"}) {
            var context = context(server(0, 50, 0, 0), new Port());
            context.limits.type(CALLS, "60"); context.limits.save(CALLS, 0);
            // "ok" without the new number is what older servers answer when a player's file can't be written.
            context.limits.accept(Player2NpcTab.BUDGET, answer(server(0, 50, 0, 0), result));
            check((result.equals("ok") ? "save_failed" : result).equals(context.limits.result(CALLS)), "result of " + result);
            check(context.limits.text(CALLS).equals("60") && context.limits.saved(CALLS) == 50, "the draft stays to try again");
            var column = OnboardingPageContentSelfTest.build(context);
            check(column.lines.stream().anyMatch(line -> line.kind().equals("warning")) && !column.has(OnboardingPages.UI + "settings.status.saved"),
                    "a refusal is never shown as saved: " + result);
            check(!result.equals("invalid_value") || column.hasKind("warning", KEY + "refused"), "a pair that doesn't fit is explained");
            check(!SettingResultText.isLimitOrder(result) || column.hasKind("warning", OnboardingPages.UI + "budget." + result), "in plain words");
            context.limits.type(CALLS, "61");
            check(context.limits.result(CALLS) == null, "typing takes the old result away");
        }
    }

    private static void lateAnswers() {
        var port = new Port(); var limits = open(port, server(0, 50, 0, 0));
        limits.type(CALLS, "60"); limits.save(CALLS, 10);
        check(!limits.tick(109) && limits.tick(110) && port.requests == 2 && OnboardingLimits.UNAVAILABLE.equals(limits.result(CALLS)), "5 seconds without an answer");
        limits.accept(Player2NpcTab.BUDGET, answer(server(0, 60, 0, 0), "ok"));
        check(OnboardingLimits.OK.equals(limits.result(CALLS)) && limits.text(CALLS).equals("60") && !limits.changed(CALLS), "a late answer still counts");
        limits.accept(Player2NpcTab.BUDGET, server(0, 60, 0, 0));
        limits.type(CALLS, "70"); limits.save(CALLS, 200); limits.tick(300);
        limits.accept(Player2NpcTab.BUDGET, server(0, 60, 0, 0));
        check(limits.result(CALLS) == null && limits.changed(CALLS), "a lost update shows as not saved yet");
        limits = open(port = new Port(), server(0, 0, 0, 0));
        limits.type(CALLS, "5"); limits.save(CALLS, 0); limits.type(JOULES, "7"); limits.save(JOULES, 0); limits.type(CALLS, "6");
        check(port.sent.equals(List.of("hardCalls=5", "hardJoules=7")), "two fields wait side by side");
        limits.accept(Player2NpcTab.BUDGET, answer(server(0, 5, 0, 0), "ok"));
        check(limits.text(CALLS).equals("6") && limits.result(CALLS) == null && limits.changed(CALLS), "what was typed since then stays a draft");
        limits.accept(Player2NpcTab.BUDGET, answer(server(0, 5, 0, 0), "save_failed"));
        check("save_failed".equals(limits.result(JOULES)) && limits.result(CALLS) == null, "answers belong to their field");
        var failing = new OnboardingLimits(new OnboardingLimits.Port() {
            @Override public void save(String action, int value) { throw new IllegalStateException("no channel"); }
            @Override public void request() { }
        });
        failing.open(PAGE); failing.accept(Player2NpcTab.BUDGET, server(0, 0, 0, 0));
        failing.type(CALLS, "5"); failing.save(CALLS, 0);
        check(!failing.waiting(CALLS) && OnboardingLimits.UNAVAILABLE.equals(failing.result(CALLS)), "a failed send doesn't wait");
    }

    /** 60, 70, 60 with all answers overdue: the first 60 says nothing about the last one. */
    private static void lateRefusal() {
        for (boolean next : new boolean[]{true, false}) for (int middle : new int[]{70, 0}) for (String last : new String[]{"ok", "invalid_value", "unanswered"}) {
            var context = context(server(0, 50, 0, 0), new Port()); var limits = context.limits;
            limits.type(CALLS, "60"); limits.save(CALLS, 0);
            limits.type(CALLS, String.valueOf(middle)); limits.save(CALLS, 1);
            limits.type(CALLS, "60");
            if (next) {
                check(context.flow.next(true, false), "Next");
                limits.leave(2); limits.open(PAGE + 1);
            } else limits.save(CALLS, 2);
            check(limits.tick(100) && !limits.tick(101), "the time limit is told once");
            int end = last.equals("ok") ? 60 : middle;
            for (int saved : new int[]{60, middle}) {
                limits.accept(Player2NpcTab.BUDGET, answer(server(0, saved, 0, 0), "ok"));
                check(OnboardingLimits.UNAVAILABLE.equals(limits.result(CALLS)), "the late answer for " + saved + " belongs to an older save: " + limits.result(CALLS));
            }
            if (!last.equals("unanswered")) limits.accept(Player2NpcTab.BUDGET, answer(server(0, end, 0, 0), last));
            limits.accept(Player2NpcTab.BUDGET, server(0, end, 0, 0));
            check(OnboardingLimits.OK.equals(limits.result(CALLS)) == last.equals("ok"), last + " after all: " + limits.result(CALLS));
            check(limits.lostAfterLeaving() == (next && !last.equals("ok")), "the next page tells it");
            var column = OnboardingPageContentSelfTest.build(context);
            if (next) check(column.hasKind("warning", KEY + "not_saved") == !last.equals("ok"), "a warning when it is lost, and only then");
            else check(limits.changed(CALLS) == !last.equals("ok") && column.has(OnboardingPages.UI + "settings.status.saved") == last.equals("ok"), "the page says saved only when it is");
        }
    }
    /** The 0 arrives late, but the field holds a 50 that was never sent. */
    private static void lateSuccess() {
        var context = context(server(0, 50, 0, 0), new Port()); var limits = context.limits;
        limits.type(CALLS, "0"); limits.save(CALLS, 0); limits.type(CALLS, "50");
        check(limits.tick(100), "no answer");
        limits.accept(Player2NpcTab.BUDGET, answer(server(0, 0, 0, 0), "ok"));
        var column = OnboardingPageContentSelfTest.build(context);
        check(limits.text(CALLS).equals("50") && column.hasKind("live", KEY + "unsaved") && !column.has(OnboardingPages.UI + "settings.status.saved"),
                "never saved next to another number: " + limits.result(CALLS));
    }
    /** A late answer for the first of two saves doesn't confirm the second one. */
    private static void lateThenTyped() {
        var port = new Port(); var limits = open(port, server(0, 50, 0, 0));
        limits.type(CALLS, "0"); limits.save(CALLS, 0); limits.type(CALLS, "50"); limits.save(CALLS, 1);
        check(limits.tick(100), "no answer");
        limits.accept(Player2NpcTab.BUDGET, answer(server(0, 0, 0, 0), "ok"));
        limits.type(CALLS, "0"); limits.leave(120); limits.open(PAGE + 1);
        check(port.sent.equals(List.of("hardCalls=0", "hardCalls=50", "hardCalls=0")), "0 is sent again, because the 50 can still land: " + port.sent);
        limits.accept(Player2NpcTab.BUDGET, answer(server(0, 50, 0, 0), "ok"));
        limits.accept(Player2NpcTab.BUDGET, server(0, 50, 0, 0));
        check(limits.waiting(CALLS) && limits.result(CALLS) == null, "the answer to the earlier question doesn't end the newer save");
        limits.accept(Player2NpcTab.BUDGET, answer(server(0, 0, 0, 0), "ok"));
        check(!limits.waiting(CALLS) && OnboardingLimits.OK.equals(limits.result(CALLS)) && !limits.lostAfterLeaving(), "saved in the end");
        // The newer save is overdue as well: it is told too.
        limits = open(port = new Port(), server(0, 50, 0, 0));
        limits.type(CALLS, "60"); limits.save(CALLS, 0);
        check(limits.tick(100), "the first one");
        limits.type(CALLS, "70"); limits.save(CALLS, 120);
        check(limits.waiting(CALLS) && !limits.tick(219) && limits.tick(220) && OnboardingLimits.UNAVAILABLE.equals(limits.result(CALLS)) && port.requests == 3, "then the second one");
    }

    /** The numbers are asked for twice before any answer comes: the first of the two answers says nothing about later saves. */
    private static void twoLateQuestions() {
        for (boolean next : new boolean[]{true, false}) for (String last : new String[]{"ok", "soft_calls_not_below_hard", "save_failed"}) {
            var context = context(server(0, 50, 0, 0), new Port()); var limits = context.limits;
            limits.type(CALLS, "60"); limits.save(CALLS, 0);
            check(limits.tick(100), "the first question");
            limits.type(CALLS, "0"); limits.save(CALLS, 120);
            limits.type(CALLS, "60");
            if (next) {
                check(context.flow.next(true, false), "Next");
                limits.leave(121); limits.open(PAGE + 1);
            } else limits.save(CALLS, 121);
            check(limits.tick(221), "the second question");
            limits.accept(Player2NpcTab.BUDGET, answer(server(0, 60, 0, 0), "ok"));
            limits.accept(Player2NpcTab.BUDGET, server(0, 60, 0, 0));
            check(!OnboardingLimits.OK.equals(limits.result(CALLS)), "the 0 and the last 60 are still on their way");
            limits.accept(Player2NpcTab.BUDGET, answer(server(0, 0, 0, 0), "ok"));
            int end = last.equals("ok") ? 60 : 0;
            limits.accept(Player2NpcTab.BUDGET, answer(server(0, end, 0, 0), last));
            limits.accept(Player2NpcTab.BUDGET, server(0, end, 0, 0));
            check(last.equals(limits.result(CALLS)), last + " in the end: " + limits.result(CALLS));
            check(limits.lostAfterLeaving() == (next && !last.equals("ok")), "the next page tells it");
        }
    }

    /**
     * The page is opened a second time and its question is answered only after 0 and 50 were sent and are overdue.
     * That answer still shows the 50 from before both.
     */
    private static void openedAgain() {
        for (boolean next : new boolean[]{true, false}) for (String last : new String[]{"ok", "save_failed"}) {
            var context = context(server(0, 50, 0, 0), new Port()); var limits = context.limits;
            limits.leave(0); limits.open(PAGE);
            limits.type(CALLS, "0"); limits.save(CALLS, 1);
            limits.type(CALLS, "50");
            if (next) {
                check(context.flow.next(true, false), "Next");
                limits.leave(2); limits.open(PAGE + 1);
            } else limits.save(CALLS, 2);
            check(limits.tick(102), "both are overdue");
            limits.accept(Player2NpcTab.BUDGET, server(0, 50, 0, 0));
            limits.accept(Player2NpcTab.BUDGET, answer(server(0, 0, 0, 0), "ok"));
            check(!OnboardingLimits.OK.equals(limits.result(CALLS)), "off, so the 50 isn't saved");
            int end = last.equals("ok") ? 50 : 0;
            limits.accept(Player2NpcTab.BUDGET, answer(server(0, end, 0, 0), last));
            limits.accept(Player2NpcTab.BUDGET, server(0, end, 0, 0));
            check(last.equals("ok") || !OnboardingLimits.OK.equals(limits.result(CALLS)), "never saved after a refusal: " + limits.result(CALLS));
            check(limits.lostAfterLeaving() == (next && !last.equals("ok")), "the next page tells it, " + last);
            var column = OnboardingPageContentSelfTest.build(context);
            if (next) check(column.hasKind("warning", KEY + "not_saved") == !last.equals("ok"), "a warning when it is lost, and only then");
            else check(limits.text(CALLS).equals("50") && column.hasKind("live", KEY + "unsaved") == !last.equals("ok")
                    && (last.equals("ok") || !column.has(OnboardingPages.UI + "settings.status.saved")), "the page: " + limits.result(CALLS));
        }
        // Saved for certain, then changed in the mod menu: "saved" goes, and nothing was lost.
        var limits = open(new Port(), server(0, 50, 0, 0));
        limits.type(CALLS, "60"); limits.leave(0); limits.open(PAGE + 1);
        limits.accept(Player2NpcTab.BUDGET, answer(server(0, 60, 0, 0), "ok"));
        check(OnboardingLimits.OK.equals(limits.result(CALLS)), "saved");
        limits.accept(Player2NpcTab.BUDGET, answer(server(0, 70, 0, 0), "ok"));
        check(limits.result(CALLS) == null && !limits.lostAfterLeaving(), "no false alarm: " + limits.result(CALLS));
    }

    /** The Budget tab: "saved" and "not saved" stand for the newest change only. */
    private static void budgetTab() {
        var newest = new NewestAnswer();
        Map<String, String> shown = newest.accept(server(0, 0, 0, 0));
        shown = newest.sent(shown);
        check(!shown.containsKey("actionResult"), "nothing before an answer");
        shown = newest.accept(answer(server(0, 40, 0, 0), "ok"));
        check("ok".equals(shown.get("actionResult")), "the answer to the only change");
        shown = newest.sent(shown);
        check(!shown.containsKey("actionResult") && "40".equals(shown.get("hardCalls")), "the next change takes only the old result away: " + shown);
        shown = newest.accept(server(0, 40, 0, 0));
        check(!shown.containsKey("actionResult"), "a snapshot without a result answers nothing");
        shown = newest.accept(answer(server(0, 40, 0, 0), "save_failed"));
        check("save_failed".equals(shown.get("actionResult")), "a refusal is shown for its change");
        newest.sent(shown); shown = newest.sent(shown);
        check(!shown.containsKey("actionResult"), "two changes on their way");
        shown = newest.accept(answer(server(0, 60, 0, 0), "ok"));
        check(!shown.containsKey("actionResult") && "60".equals(shown.get("hardCalls")), "the first answer brings its numbers, not its result");
        shown = newest.accept(answer(server(0, 60, 0, 0), "save_failed"));
        check("save_failed".equals(shown.get("actionResult")), "the second answer counts");
        check("ok".equals(new NewestAnswer().accept(answer(server(0, 60, 0, 0), "ok")).get("actionResult")), "opened again before an answer came");
    }

    private static void leaving() {
        for (boolean works : new boolean[]{true, false}) {
            var port = new Port(); var context = context(server(0, 50, 0, 0), port);
            context.limits.type(CALLS, "60"); context.limits.type(JOULES, "100");
            check(context.flow.next(true, false), "Next");
            context.limits.leave(0); context.limits.open(PAGE + 1);
            check(port.sent.equals(List.of("hardCalls=60", "hardJoules=100")), "Next saves what was typed: " + port.sent);
            check(!OnboardingPageContentSelfTest.build(context).has(KEY + "not_saved"), "no alarm while waiting");
            context.limits.accept(Player2NpcTab.BUDGET, answer(server(0, 60, 0, 0), "ok"));
            context.limits.accept(Player2NpcTab.BUDGET, answer(server(0, 60, 0, works ? 100 : 0), works ? "ok" : "save_failed"));
            check(context.limits.lostAfterLeaving() == !works
                    && OnboardingPageContentSelfTest.build(context).hasKind("warning", KEY + "not_saved") == !works, "a failure is told on the next page");
            check(context.flow.back(false), "Back");
            context.limits.leave(1); context.limits.open(PAGE);
            check(!context.limits.lostAfterLeaving() && context.limits.text(CALLS).equals("60"), "back on the page: the real numbers");
        }
        var port = new Port(); var limits = open(port, server(0, 50, 0, 0));
        limits.type(CALLS, "60"); limits.save(CALLS, 0); limits.leave(1);
        check(port.sent.size() == 1, "a number on its way isn't sent twice");
        check(limits.tick(100) && limits.lostAfterLeaving(), "no answer after leaving");
        limits.accept(Player2NpcTab.BUDGET, server(0, 60, 0, 0));
        check(!limits.lostAfterLeaving(), "the server has it after all");
        limits = open(port = new Port(), server(0, 50, 0, 0));
        limits.type(CALLS, "60"); limits.open(PAGE); limits.accept(Player2NpcTab.BUDGET, server(0, 50, 0, 0));
        check(limits.text(CALLS).equals("60") && port.sent.isEmpty(), "a death screen in between keeps the draft and saves nothing");
    }

    private static void otherWindow() {
        var port = new Port(); var limits = open(port, server(0, 50, 0, 300));
        limits.type(CALLS, "60");
        limits.accept(Player2NpcTab.BUDGET, server(5, 80, 0, 400));
        check(limits.text(CALLS).equals("60") && limits.saved(CALLS) == 80 && limits.text(JOULES).equals("400"), "a command changed the numbers meanwhile");
        limits.leave(0);
        check(port.sent.equals(List.of("hardCalls=60")), "only the typed number goes out, no old ones: " + port.sent);
        // The server now keeps the limits elsewhere: a number typed for the old place is dropped.
        for (boolean own : new boolean[]{true, false}) {
            var before = server(0, 50, 0, 0); var after = server(0, 90, 0, 0);
            (own ? before : after).put("source", "player-budget.json");
            limits = open(port = new Port(), before);
            limits.type(CALLS, "0");
            limits.accept(Player2NpcTab.BUDGET, after);
            check(limits.text(CALLS).equals("90"), "the page shows the other place's number");
            limits.leave(0);
            check(port.sent.isEmpty(), "nothing typed for a player's own limits reaches everyone's, or the other way round: " + port.sent);
        }
    }

    private static void access() {
        Map<String, String> guest = server(0, 50, 0, 0); guest.put("canManage", "false"); guest.put("canManageGlobal", "false");
        Map<String, String> damaged = server(0, 50, 0, 0); damaged.put("canManage", "false");
        for (var fields : List.of(guest, damaged)) {
            var port = new Port(); var context = context(fields, port);
            boolean readOnly = fields == guest;
            check(context.limits.access() == (readOnly ? Access.READ_ONLY : Access.LOAD_FAILED), "access");
            var column = OnboardingPageContentSelfTest.build(context);
            check(column.actions.isEmpty() && column.numbers.isEmpty(), "no dead controls");
            check(column.lines.stream().anyMatch(line -> line.kind().equals("intro") && line.text().getString().equals("50")) && column.hasKind("intro", KEY + "none"),
                    "the numbers are shown");
            check(column.hasKind("warning", readOnly ? "command.player2npc.budget.shared_host_or_op_required"
                    : OnboardingPages.UI + "settings.status.load_failed"), "and the reason");
            context.limits.type(CALLS, "60"); context.limits.save(CALLS, 0); context.limits.leave(0);
            check(port.sent.isEmpty(), "nothing is sent without the right to change it");
            check(!column.has(KEY + "later") && !column.has(KEY + "intro"), "no word about changing them");
        }
        var limits = new OnboardingLimits(new Port());
        check(limits.access() == Access.LOADING, "loading");
        limits.accept(Player2NpcTab.BEHAVIOR, server(0, 0, 0, 0));
        check(limits.access() == Access.LOADING, "another tab's snapshot is ignored");
        for (var fields : List.of(Map.of("state", "no_server"), Map.of("canManage", "true", "hardCalls", "5", "hardJoules", "x"))) {
            limits.accept(Player2NpcTab.BUDGET, fields);
            check(limits.access() == Access.UNAVAILABLE, "unusable snapshot");
        }
        limits = open(new Port(), server(0, 0, 0, 0));
        limits.type(CALLS, "5"); limits.save(CALLS, 0);
        limits.accept(Player2NpcTab.UNKNOWN, Map.of("state", "version_mismatch"));
        check(limits.access() == Access.UNAVAILABLE && !limits.waiting(CALLS), "version mismatch ends the wait");
        for (String state : new String[]{"loading", "unavailable"}) {
            var context = new OnboardingPageContentSelfTest.Context(PAGE);
            if (state.equals("unavailable")) context.limits.accept(Player2NpcTab.BUDGET, Map.of("state", "no_server"));
            var column = OnboardingPageContentSelfTest.build(context);
            check(column.actions.isEmpty() && column.has(state.equals("loading") ? OnboardingPages.UI + "state.loading" : OnboardingPages.KEY + "locked.unavailable")
                    && !column.has(KEY + "later") && column.has(KEY + "intro") == state.equals("loading"), state + " is said");
        }
        var port = new Port(); var context = new OnboardingPageContentSelfTest.Context(PAGE);
        context.limits = new OnboardingLimits(port); context.limits.open(PAGE);
        check(!context.limits.tick(1_000) && !context.limits.tick(1_099) && context.limits.access() == Access.LOADING, "loading");
        check(context.limits.tick(1_100) && !context.limits.tick(1_101) && port.requests == 2, "after 5 seconds it asks once more");
        check(OnboardingPageContentSelfTest.build(context).has(OnboardingPages.KEY + "locked.unavailable"), "and no longer says that it loads");
        context.limits.accept(Player2NpcTab.BUDGET, server(0, 50, 0, 0));
        check(context.limits.access() == Access.EDITABLE, "a late answer still opens the fields");
    }

    private static void texts() {
        var column = OnboardingPageContentSelfTest.build(context(server(0, 0, 0, 0), new Port()));
        check(column.has(KEY + "intro") && column.has(KEY + "zero") && column.has(KEY + "later"), "optional, off, and where to change it later");
        check(column.hasKind("heading", KEY + "calls_hour") && column.hasKind("heading", KEY + "joules"), "two headed limits");
        check(column.has(KEY + "scope_shared") && !column.has(KEY + "scope_server") && !column.has(KEY + "scope_own"), "the host's limits count in all their worlds");
        var operator = context(server(0, 0, 0, 0), new Port()); operator.host = false;
        var there = OnboardingPageContentSelfTest.build(operator);
        check(there.has(KEY + "scope_server") && !there.has(KEY + "scope_shared") && !there.has(KEY + "scope_own"), "an operator elsewhere reads nothing about their own worlds");
        check(column.numbers.size() == 2 && column.numbers.stream().allMatch(number -> number.shown().isEmpty()
                && key(number.empty()).equals(KEY + "none") && key(number.saved()).equals(KEY + "none")), "a limit that is off is an empty field that says so");
        Map<String, String> own = server(0, 50, 0, 0); own.put("source", "player-budget.json"); own.put("windowMinutes", "1");
        column = OnboardingPageContentSelfTest.build(context(own, new Port()));
        check(column.has(KEY + "scope_own") && !column.has(KEY + "scope_shared"), "a player's own file");
        check(column.hasKind("heading", KEY + "calls_minutes") && !column.has(KEY + "calls_hour"), "a changed length of time isn't called an hour");
        check(column.numbers.get(0).shown().equals("50") && column.numbers.get(0).empty().getString().isEmpty(), "a set limit shows its number");
        var context = context(server(0, 0, 0, 0), new Port());
        column = OnboardingPageContentSelfTest.build(context);
        column.numbers.get(0).typed().accept("50");
        check(OnboardingPageContentSelfTest.build(context).hasKind("live", KEY + "unsaved"), "a draft says it isn't saved");
        column.numbers.get(0).save().run();
        context.limits.accept(Player2NpcTab.BUDGET, answer(server(0, 50, 0, 0), "ok"));
        check(OnboardingPageContentSelfTest.build(context).hasKind("good", OnboardingPages.UI + "settings.status.saved"), "saved is said once the server has it");
        context.limits.type(CALLS, "6");
        context.limits.save(CALLS, 0);
        check(OnboardingPageContentSelfTest.build(context).hasKind("live", OnboardingPages.UI + "state.loading"), "a number on its way");
        context.limits.type(CALLS, "7");
        check(OnboardingPageContentSelfTest.build(context).hasKind("live", KEY + "unsaved"), "another number typed meanwhile isn't saved yet");
    }

    private static void narration() {
        var context = context(server(0, 50, 0, 0), new Port());
        var before = OnboardingNarrationSelfTest.build(context);
        String field = "limits." + CALLS.id();
        check(OnboardingNarrationSelfTest.keys(before.message()).containsAll(List.of(KEY + "calls_hour", KEY + "joules", KEY + "joules_help", "gui.narrate.editBox",
                OnboardingPages.UI + "action.save")), "the page tells its fields");
        check(OnboardingNarrationSelfTest.keys(before.explanation(OnboardingPages.saveId(field))).contains(KEY + "calls_hour"), "each Save says what it saves");
        for (String typed : new String[]{"5", "5x", "600"}) {
            context.limits.type(CALLS, typed);
            var now = OnboardingNarrationSelfTest.build(context);
            check(now.message().equals(before.message()), "typing doesn't read the whole page again");
            check(OnboardingNarrationSelfTest.keys(now.explanation(field)).contains(KEY + (typed.equals("5x") ? "error_number" : "unsaved")), "the field tells its state");
        }
        context.limits.save(CALLS, 0);
        context.limits.accept(Player2NpcTab.BUDGET, answer(server(0, 600, 0, 0), "ok"));
        var saved = OnboardingNarrationSelfTest.build(context);
        check(!saved.message().equals(before.message()) && OnboardingNarrationSelfTest.keys(saved.message()).contains(OnboardingPages.UI + "settings.status.saved"),
                "the outcome is told");
    }

    private static void layout() {
        for (int width : new int[]{176, 320, 900}) for (int save : new int[]{20, 60, 200}) {
            int available = OnboardingLayout.at(width, 240, 0).columnWidth() - 6;
            int button = OnboardingLayout.saveWidth(available, save), field = OnboardingLayout.fieldWidth(available, button);
            check(button >= 50 && field >= 54 && field + OnboardingLayout.ROW_GAP + button <= available, "field and Save share the row at " + width + "/" + save);
        }
    }

    /** The real text field, without a font or a window. */
    private static void field() {
        List<String> typed = new ArrayList<>(); int[] saves = {0};
        var field = new OnboardingNumberField(null, 110, Component.literal("title"));
        field.show(Component.literal("title"), "", Component.literal("none"), typed::add, () -> saves[0]++);
        check(typed.isEmpty(), "showing a number isn't typing");
        field.setFocused(true);
        for (char c : "1.5".toCharArray()) field.charTyped(c, 0);
        check(field.getValue().equals("1.5") && typed.equals(List.of("1", "1.", "1.5")), "wrong characters stay visible: " + typed);
        field.moveCursorTo(1, false);
        check(typed.size() == 3, "a cursor move isn't typing: " + typed);
        field.show(Component.literal("title"), "1.5", Component.empty(), typed::add, () -> saves[0]++);
        check(field.getCursorPosition() == 1 && typed.size() == 3, "a rebuild leaves the cursor alone");
        check(field.keyPressed(257, 0, 0) && field.keyPressed(335, 0, 0) && saves[0] == 2 && field.isFocused(), "Enter saves and stays in the field");
        field.setFocused(false);
        check(saves[0] == 2, "leaving the field saves nothing");
        field.show(Component.literal("title"), "60", Component.empty(), typed::add, () -> { });
        check(field.getValue().equals("60") && typed.size() == 3, "the server's number replaces the text without counting as typed");
    }

    /** The Budget tab's snapshot for the host of a world. */
    private static Map<String, String> server(int softCalls, int hardCalls, int softJoules, int hardJoules) {
        Map<String, String> fields = new HashMap<>(Map.of("source", "server_player2.json", "canManage", "true", "canManageGlobal", "true",
                "windowMinutes", "60"));
        fields.put("softCalls", String.valueOf(softCalls)); fields.put("hardCalls", String.valueOf(hardCalls));
        fields.put("softJoules", String.valueOf(softJoules)); fields.put("hardJoules", String.valueOf(hardJoules));
        return fields;
    }
    private static Map<String, String> answer(Map<String, String> fields, String result) { fields.put("actionResult", result); return fields; }
    private static OnboardingLimits open(Port port, Map<String, String> fields) {
        var limits = new OnboardingLimits(port); limits.open(PAGE); limits.accept(Player2NpcTab.BUDGET, fields); return limits;
    }
    private static OnboardingPageContentSelfTest.Context context(Map<String, String> fields, Port port) {
        var context = new OnboardingPageContentSelfTest.Context(PAGE);
        context.limits = open(port, fields);
        return context;
    }
    private static String key(Component text) { return OnboardingPageContentSelfTest.key(text); }
    private static int indexOf(List<OnboardingPageContentSelfTest.Line> lines, String kind, String key) {
        for (int i = 0; i < lines.size(); i++) if (lines.get(i).kind().equals(kind) && key(lines.get(i).text()).equals(key)) return i;
        return -1;
    }
}
