package com.goodbird.player2npc.client.gui;

import com.goodbird.player2npc.companion.gui.GuiProtocol;
import com.goodbird.player2npc.companion.gui.Player2NpcGuiSnapshot;
import com.player2.playerengine.autonomy.AutonomyService;
import com.player2.playerengine.state.CompanionDefaultState;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The autonomous-mode switch of the companion cards: state buttons, request, answer and snapshot values. */
public final class AutonomyUiSelfTest {
    private static final List<String> ON_VALUES = List.of(
            "on", "on_order_idle", "on_order_hero", "on_order_follow_owner", "on_stopped");

    private AutonomyUiSelfTest() {
    }

    public static void main(String[] args) {
        stateButtons();
        stateButtonTooltips();
        switchView();
        answers();
        lostAnswers();
        requests();
        snapshotValues();
        protocol();
        System.out.println("AutonomyUiSelfTest: all checks passed");
    }

    private static void stateButtons() {
        for (boolean otherwise : new boolean[] {true, false}) {
            for (String value : ON_VALUES) {
                check(!CompanionAutonomyView.stateButtonsActive(value, false, otherwise),
                        "state buttons are off while " + value);
            }
            for (String value : new String[] {"off", "locked", null}) {
                check(CompanionAutonomyView.stateButtonsActive(value, false, otherwise) == otherwise,
                        "state buttons are as without autonomy while " + value);
                check(!CompanionAutonomyView.stateButtonsActive(value, true, otherwise),
                        "state buttons are off while a switch change is pending, " + value);
            }
        }
    }

    private static void stateButtonTooltips() {
        CompanionAutonomyView view = new CompanionAutonomyView();
        check(hint(view, "off") == CompanionAutonomyView.StateButtonHint.ORDINARY, "off: the ordinary tooltip");
        for (String value : ON_VALUES) {
            check(hint(view, value) == CompanionAutonomyView.StateButtonHint.AUTONOMY_ON, "on: " + value);
        }
        view.sent("mine", true);
        check(hint(view, "off") == CompanionAutonomyView.StateButtonHint.AUTONOMY_CHANGING, "pending on: changing");
        view.sent("mine", false);
        check(hint(view, "on") == CompanionAutonomyView.StateButtonHint.AUTONOMY_CHANGING
                && !view.shownOn("mine", "on"), "pending off: changing, though the switch already shows off");
        // Without an answer the server's value decides again, not the position that was pressed.
        runOut(view);
        check(hint(view, "on") == CompanionAutonomyView.StateButtonHint.AUTONOMY_ON && view.shownOn("mine", "on"),
                "after the lock the server's value decides");
    }

    private static CompanionAutonomyView.StateButtonHint hint(CompanionAutonomyView view, String stored) {
        return CompanionAutonomyView.stateButtonHint(stored, view.pending("mine"));
    }

    private static void switchView() {
        Map<String, String> snapshot = new LinkedHashMap<>();
        check(!CompanionAutonomyView.available(snapshot), "an old server's snapshot shows no switch");
        snapshot.put("autonomyAvailable", "true");
        snapshot.put("storedCount", "3");
        snapshot.put("storedCharacterId.0", "dismissed");
        snapshot.put("storedAutonomy.0", "off");
        snapshot.put("storedCharacterId.1", "newer");
        snapshot.put("storedAutonomy.1", "locked");
        snapshot.put("storedCharacterId.2", "no-value");
        check(CompanionAutonomyView.available(snapshot), "a new server's snapshot shows switches");
        check("off".equals(CompanionAutonomyView.storedValue(snapshot, "dismissed")), "value found by character");
        check(CompanionAutonomyView.storedValue(snapshot, "never-summoned") == null
                && CompanionAutonomyView.storedValue(snapshot, "no-value") == null
                && CompanionAutonomyView.storedValue(snapshot, null) == null, "no stored row has no value");

        CompanionAutonomyView view = new CompanionAutonomyView();
        // A dismissed companion is only a stored row: nothing about a live body is asked.
        check(view.switchEnabled("dismissed", "off") && !view.shownOn("dismissed", "off"),
                "the switch of a dismissed companion works");
        check(!view.switchEnabled("newer", "locked"), "a newer file locks the switch");
        check(!view.switchEnabled("never-summoned", null), "not stored yet: disabled");
    }

    /** Answers that come while the switch is still locked. */
    private static void answers() {
        CompanionAutonomyView view = new CompanionAutonomyView();
        long press = view.sent("mine", true);
        check(press > 0 && view.shownOn("mine", "off") && !view.switchEnabled("mine", "off") && view.pending("mine"),
                "the new position shows at once and the switch is locked");
        check(!view.accept(Map.of("actionResult", "ok")) && view.pending("mine"),
                "the answer of another action does not unlock the switch");
        check(!view.accept(Map.of("autonomyAnswer", "mine\n" + press)) && view.pending("mine"),
                "a refresh does not unlock the switch");
        check(view.accept(Map.of("autonomyAnswer", "", "actionResult", "invalid_value")) && view.pending("mine"),
                "the answer to a broken request names no press");
        check(view.accept(serverAnswer("mine", true, press, "ok"))
                && !view.pending("mine") && view.result("mine").isEmpty(), "success unlocks without a message");

        long first = view.sent("mine", true);
        long second = view.sent("mine", false);
        check(second > first, "each press has its own number");
        check(view.accept(serverAnswer("mine", true, first, "save_failed"))
                && view.pending("mine") && view.result("mine").isEmpty(), "an older answer changes nothing");

        check(view.accept(serverAnswer("mine", false, second, "settings_unreadable")),
                "a refusal is this press's answer");
        check(!view.pending("mine") && view.shownOn("mine", "on") && view.switchEnabled("mine", "on")
                && result(view) == CompanionAutonomyView.Result.FAILED,
                "a refusal before the lock ran out brings the old position back with a message");
        for (int tick = 1; tick < CompanionAutonomyView.MESSAGE_TICKS; tick++) {
            check(!view.tick(AutonomyUiSelfTest::noRequest), "the message stays, tick " + tick);
        }
        check(view.tick(AutonomyUiSelfTest::noRequest) && view.result("mine").isEmpty(), "the message ends");
    }

    /** No answer within 100 ticks, and answers that come after that. */
    private static void lostAnswers() {
        CompanionAutonomyView view = new CompanionAutonomyView();
        int[] requests = {0};
        Runnable requestSnapshot = () -> requests[0]++;

        long press = view.sent("mine", true);
        for (int tick = 1; tick < 100; tick++) {
            check(!view.tick(requestSnapshot) && view.pending("mine"), "locked without an answer, tick " + tick);
        }
        check(requests[0] == 0, "nothing is asked while the switch is locked");
        check(view.tick(requestSnapshot) && !view.pending("mine") && !view.shownOn("mine", "off"),
                "the lock ends after 100 ticks and the server's value shows again");
        check(result(view) == CompanionAutonomyView.Result.NO_ANSWER && requests[0] == 1,
                "the player is told and the companions are asked for again");
        for (int tick = 0; tick < 500; tick++) {
            view.tick(requestSnapshot);
        }
        check(requests[0] == 1 && view.result("mine").isEmpty(), "asked exactly once");
        check(view.accept(serverAnswer("mine", true, press, "save_failed"))
                && result(view) == CompanionAutonomyView.Result.FAILED, "a late refusal still shows");

        press = view.sent("mine", true);
        runOut(view);
        check(view.accept(serverAnswer("mine", true, press, "save_failed"))
                && result(view) == CompanionAutonomyView.Result.FAILED && !view.pending("mine"),
                "a refusal after the 100 ticks replaces the message");

        press = view.sent("mine", true);
        runOut(view);
        check(view.accept(serverAnswer("mine", true, press, "ok"))
                && view.result("mine").isEmpty() && !view.pending("mine"), "a late success clears the message");

        long old = view.sent("mine", true);
        runOut(view);
        long newest = view.sent("mine", true);
        check(view.result("mine").isEmpty(), "a new press clears the message");
        for (String outcome : new String[] {"ok", "save_failed"}) {
            check(view.accept(serverAnswer("mine", true, old, outcome))
                    && view.pending("mine") && view.result("mine").isEmpty(),
                    "after a new press the old answer leaves it locked: " + outcome);
        }
        runOut(view);
        check(view.accept(serverAnswer("mine", true, old, "ok"))
                && result(view) == CompanionAutonomyView.Result.NO_ANSWER,
                "an older answer leaves the newest press's message");
        check(view.accept(serverAnswer("mine", true, newest, "ok")) && view.result("mine").isEmpty(),
                "the newest press is still answered");

        // Closing the hub clears the screen's view; the next screen has a new one.
        long beforeClose = view.sent("mine", true);
        view.clear();
        check(!view.pending("mine") && view.result("mine").isEmpty(), "closing clears everything");
        for (CompanionAutonomyView screen : new CompanionAutonomyView[] {view, new CompanionAutonomyView()}) {
            screen.accept(serverAnswer("mine", true, beforeClose, "save_failed"));
            check(screen.result("mine").isEmpty(), "an answer for a closed screen shows nothing");
            long reopened = screen.sent("mine", false);
            check(reopened > beforeClose, "the numbers go on after reopening");
            screen.accept(serverAnswer("mine", true, beforeClose, "save_failed"));
            check(screen.pending("mine") && screen.result("mine").isEmpty(),
                    "an old answer never fits a new press");
        }
    }

    private static CompanionAutonomyView.Result result(CompanionAutonomyView view) {
        return view.result("mine").orElse(null);
    }

    private static void runOut(CompanionAutonomyView view) {
        for (int tick = 0; tick < CompanionAutonomyView.CHANGE_WAIT_TICKS; tick++) {
            view.tick(() -> {
            });
        }
    }

    private static void noRequest() {
        throw new AssertionError("AutonomyUiSelfTest failed: an answered press asks for nothing");
    }

    /** The answer fields the server builds for this request. */
    private static Map<String, String> serverAnswer(String characterId, boolean value, long press, String result) {
        return Map.of(
                "autonomyAnswer",
                CompanionAutonomyGui.answerText(CompanionAutonomyGui.requestText(characterId, value, press)),
                "actionResult", result);
    }

    private static void requests() {
        List<String> writes = new ArrayList<>();
        AutonomyService.UpdateResult[] writeResult = {AutonomyService.UpdateResult.OK};
        CompanionAutonomyGui.Store store = new CompanionAutonomyGui.Store() {
            @Override
            public boolean stored(String characterId) {
                return "mine".equals(characterId);
            }

            @Override
            public AutonomyService.UpdateResult write(String characterId, boolean value) {
                writes.add(characterId + "=" + value);
                return writeResult[0];
            }
        };
        check("autonomy".equals(CompanionAutonomyGui.ACTION), "agreed action name");
        check("mine\ntrue\n7".equals(CompanionAutonomyGui.requestText("mine", true, 7)), "request text");
        check("mine\n7".equals(CompanionAutonomyGui.answerText("mine\ntrue\n7")), "one answer field");
        check("ok".equals(CompanionAutonomyGui.change("mine\ntrue\n1", store))
                && "ok".equals(CompanionAutonomyGui.change("mine\nfalse\n2", store))
                && writes.equals(List.of("mine=true", "mine=false")), "valid requests are written");

        writes.clear();
        for (String broken : new String[] {null, "", "mine", "mine\n", "mine\nyes\n1", "mine\ntrue",
                "mine\ntrue\n", "mine\ntrue\n0", "mine\ntrue\n-1", "mine\ntrue\nx", "mine\ntrue\n1.5",
                "mine\ntrue\n99999999999999999999", "mine\ntrue\n1\nx", "\ntrue\n1", "../x\ntrue\n1"}) {
            check("invalid_value".equals(CompanionAutonomyGui.change(broken, store)), "broken: " + broken);
            check(CompanionAutonomyGui.answerText(broken).isEmpty(), "empty answer text: " + broken);
        }
        check("character_not_found".equals(CompanionAutonomyGui.change("someone-else\ntrue\n3", store)),
                "a companion the sender does not have is rejected");
        check(writes.isEmpty(), "rejected requests write nothing");

        writeResult[0] = AutonomyService.UpdateResult.SETTINGS_UNREADABLE;
        check("settings_unreadable".equals(CompanionAutonomyGui.change("mine\ntrue\n4", store)), "damaged settings");
        writeResult[0] = AutonomyService.UpdateResult.SAVE_FAILED;
        check("save_failed".equals(CompanionAutonomyGui.change("mine\ntrue\n4", store)), "failed write");
    }

    private static void snapshotValues() {
        check("locked".equals(CompanionAutonomyGui.snapshotValue(true, false, false, null)), "newer file");
        check("off".equals(CompanionAutonomyGui.snapshotValue(false, false, true, CompanionDefaultState.HERO)),
                "off has no order or stop");
        check("on".equals(CompanionAutonomyGui.snapshotValue(false, true, false, null)), "on");
        check("on_order_idle".equals(
                CompanionAutonomyGui.snapshotValue(false, true, false, CompanionDefaultState.IDLE)), "stay order");
        check("on_order_hero".equals(
                CompanionAutonomyGui.snapshotValue(false, true, false, CompanionDefaultState.HERO)), "guard order");
        check("on_order_follow_owner".equals(CompanionAutonomyGui.snapshotValue(
                false, true, false, CompanionDefaultState.FOLLOW_OWNER)), "follow order");
        check("on_stopped".equals(
                CompanionAutonomyGui.snapshotValue(false, true, true, CompanionDefaultState.IDLE)), "stopped");
    }

    private static void protocol() {
        check(GuiProtocol.GUI_PROTOCOL_VERSION == 5, "the protocol version stays 5");
        check("storedAutonomy.".equals(CompanionAutonomyGui.SNAPSHOT_FIELD_PREFIX), "agreed field name");
        // At 40 stored and 20 active a companions snapshot has 469 other fields. The marker, 40 rows and a press's
        // two answer fields must still fit.
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put(CompanionAutonomyGui.ANSWER_FIELD, "companion-0\n1");
        fields.put("actionResult", "ok");
        fields.put(CompanionAutonomyGui.AVAILABLE_FIELD, "true");
        for (int row = 0; row < 40; row++) {
            fields.put(CompanionAutonomyGui.SNAPSHOT_FIELD_PREFIX + row, "on_order_follow_owner");
        }
        for (int other = 0; other < 469; other++) {
            fields.put("other." + other, "x");
        }
        Player2NpcGuiSnapshot snapshot = new Player2NpcGuiSnapshot(Player2NpcTab.COMPANIONS, fields);
        check(fields.size() == GuiProtocol.MAX_FIELDS && snapshot.fields().size() == fields.size(),
                "nothing is cut at 512 fields");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("AutonomyUiSelfTest failed: " + message);
        }
    }
}
