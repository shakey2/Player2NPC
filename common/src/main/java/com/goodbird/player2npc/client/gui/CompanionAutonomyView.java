package com.goodbird.player2npc.client.gui;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;

/**
 * What the companion cards show of autonomous mode: the server's value for each companion, on top of it the switch
 * presses that are not answered yet, and what the result lane says about a press. No Minecraft types.
 */
public final class CompanionAutonomyView {
    /** A switch stays locked at most this long without an answer. */
    public static final int CHANGE_WAIT_TICKS = 100;
    /** How long a message stays in the card's result lane. */
    public static final int MESSAGE_TICKS = 100;

    /** What the result lane says about the newest press of a companion. */
    public enum Result {
        FAILED,
        NO_ANSWER
    }

    /** Which tooltip a default-state button of a card gets. */
    public enum StateButtonHint {
        /** Autonomous mode says nothing about the button. */
        ORDINARY,
        AUTONOMY_ON,
        AUTONOMY_CHANGING
    }

    private static final class Press {
        private final long number;
        private final boolean on;
        private int ticks;

        private Press(long number, boolean on) {
            this.number = number;
            this.on = on;
        }
    }

    private static final class Message {
        private final Result result;
        private int ticksLeft = MESSAGE_TICKS;

        private Message(Result result) {
            this.result = result;
        }
    }

    /**
     * The number of the last press. Shared by all hub screens, so an answer meant for a screen that was closed never
     * fits a press of a new one. Client thread only.
     */
    private static long lastPress;

    private final Map<String, Press> pending = new HashMap<>();
    /** Character id to the number of its newest press, when that press's lock ran out without an answer. */
    private final Map<String, Long> unanswered = new HashMap<>();
    private final Map<String, Message> messages = new HashMap<>();

    /** False for an old server: its cards have no switch. */
    public static boolean available(Map<String, String> snapshot) {
        return Boolean.parseBoolean(snapshot.get(CompanionAutonomyGui.AVAILABLE_FIELD));
    }

    /** The snapshot value of this companion; null while it has no stored row. */
    public static String storedValue(Map<String, String> snapshot, String characterId) {
        if (characterId == null || characterId.isBlank()) {
            return null;
        }
        int count;
        try {
            count = Integer.parseInt(snapshot.getOrDefault("storedCount", "0"));
        } catch (NumberFormatException notANumber) {
            return null;
        }
        for (int index = 0; index < count; index++) {
            if (characterId.equals(snapshot.get("storedCharacterId." + index))) {
                return snapshot.get(CompanionAutonomyGui.SNAPSHOT_FIELD_PREFIX + index);
            }
        }
        return null;
    }

    /**
     * The one rule for the default-state buttons of a card.
     *
     * @param activeWithoutAutonomy whether they could be used if there were no autonomous mode
     */
    public static boolean stateButtonsActive(
            String storedAutonomy, boolean switchPending, boolean activeWithoutAutonomy) {
        return stateButtonHint(storedAutonomy, switchPending) == StateButtonHint.ORDINARY && activeWithoutAutonomy;
    }

    /**
     * Why autonomous mode holds a card's default-state buttons, if it does. While a press is pending the answer is not
     * known, whichever way the switch was pressed; after that the server's value decides.
     */
    public static StateButtonHint stateButtonHint(String storedAutonomy, boolean switchPending) {
        if (switchPending) {
            return StateButtonHint.AUTONOMY_CHANGING;
        }
        return storedAutonomy != null && storedAutonomy.startsWith(CompanionAutonomyGui.ON)
                ? StateButtonHint.AUTONOMY_ON : StateButtonHint.ORDINARY;
    }

    public boolean pending(String characterId) {
        return pending.containsKey(characterId);
    }

    /** The position of the switch: what the player just set while the press is pending, else the server's value. */
    public boolean shownOn(String characterId, String storedValue) {
        Press press = pending.get(characterId);
        if (press != null) {
            return press.on;
        }
        return storedValue != null && storedValue.startsWith(CompanionAutonomyGui.ON);
    }

    public boolean switchEnabled(String characterId, String storedValue) {
        return storedValue != null && !CompanionAutonomyGui.LOCKED.equals(storedValue) && !pending(characterId);
    }

    public Optional<Result> result(String characterId) {
        Message message = messages.get(characterId);
        return message == null ? Optional.empty() : Optional.of(message.result);
    }

    /**
     * Locks the switch of this companion at its new position.
     *
     * @return the number of this press, which goes with the request and comes back in its answer
     */
    public long sent(String characterId, boolean on) {
        long number = ++lastPress;
        pending.put(characterId, new Press(number, on));
        unanswered.remove(characterId);
        messages.remove(characterId);
        return number;
    }

    /**
     * Takes a companions snapshot. Only the answer to a press matters here: the values themselves are read from the
     * snapshot when a card is built. An answer counts only for the newest press of its companion, also when it comes
     * after that press's lock ran out.
     *
     * @return true when this snapshot answers a press, so its {@code actionResult} belongs to nobody else
     */
    public boolean accept(Map<String, String> fields) {
        String answer = fields.get(CompanionAutonomyGui.ANSWER_FIELD);
        String result = fields.get("actionResult");
        if (answer == null || result == null) {
            return false;
        }
        // A broken request is answered with an empty text, which names no press.
        int split = answer.indexOf('\n');
        if (split < 0) {
            return true;
        }
        String characterId = answer.substring(0, split);
        long number;
        try {
            number = Long.parseLong(answer.substring(split + 1));
        } catch (NumberFormatException notANumber) {
            return true;
        }
        Press press = pending.get(characterId);
        if (press != null && press.number == number) {
            pending.remove(characterId);
        } else if (!unanswered.remove(characterId, number)) {
            return true;
        }
        if (CompanionAutonomyGui.OK.equals(result)) {
            messages.remove(characterId);
        } else {
            messages.put(characterId, new Message(Result.FAILED));
        }
        return true;
    }

    /**
     * @param requestSnapshot asks the server for the companions again; run once when a press's lock runs out
     * @return true when a card changed: a lock ran out or a message ended
     */
    public boolean tick(Runnable requestSnapshot) {
        boolean changed = messages.values().removeIf(message -> --message.ticksLeft <= 0);
        boolean ranOut = false;
        for (Iterator<Map.Entry<String, Press>> entries = pending.entrySet().iterator(); entries.hasNext();) {
            Map.Entry<String, Press> entry = entries.next();
            if (++entry.getValue().ticks < CHANGE_WAIT_TICKS) {
                continue;
            }
            unanswered.put(entry.getKey(), entry.getValue().number);
            messages.put(entry.getKey(), new Message(Result.NO_ANSWER));
            entries.remove();
            ranOut = true;
        }
        if (ranOut) {
            requestSnapshot.run();
        }
        return changed || ranOut;
    }

    public void clear() {
        pending.clear();
        unanswered.clear();
        messages.clear();
    }
}
