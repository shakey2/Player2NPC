package com.goodbird.player2npc.client.gui;

import com.player2.playerengine.chunkloading.ChunkLoadingPolicy;
import java.util.Objects;

/**
 * What the hub knows about the chunk loading settings of the one companion on screen. It keeps the server's last
 * answer only for that companion and holds the controls still while the player is changing them. Pure.
 */
public final class CompanionChunkView {
    /** An unanswered change holds the controls for 5 seconds at most. */
    public static final int CHANGE_WAIT_TICKS = 100;

    /** The server's answer; {@code ownEnabled} and {@code ownRange} are null while unset. */
    public record Answer(
            ChunkLoadingPolicy.Lock lock,
            Boolean ownEnabled,
            Integer ownRange,
            boolean enabled,
            int range,
            int maxRange) {
        public boolean hasOwnSettings() {
            return ownEnabled != null || ownRange != null;
        }
    }

    /** The line of explanation under the controls. */
    public enum Explanation {
        NONE,
        FOLLOWS_GLOBAL,
        OWN,
        LOCKED_GLOBAL,
        LOCKED_SERVER,
        ABOVE_LIMIT
    }

    private String characterId = "";
    private Answer answer;
    private int unansweredChanges;
    private int ticksWaited;
    private boolean dragging;

    /** Follows the hub's selection. Another companion, or none, empties the view. */
    public void select(String selectedCharacterId) {
        String next = selectedCharacterId == null ? "" : selectedCharacterId;
        if (!next.equals(characterId)) {
            clear();
            characterId = next;
        }
    }

    public void clear() {
        characterId = "";
        answer = null;
        unansweredChanges = 0;
        ticksWaited = 0;
        dragging = false;
    }

    public String characterId() {
        return characterId;
    }

    /** Null until the server has answered for the selected companion. */
    public Answer answer() {
        return answer;
    }

    /**
     * Takes the snapshot field of an incoming snapshot.
     *
     * @param field the field's value; null when the snapshot has none, which changes nothing
     * @param answersChange true for the answer to a chunk loading change, false for a refresh
     * @return true when what the controls show changed
     */
    public boolean accept(String field, boolean answersChange) {
        if (field == null || characterId.isEmpty()) {
            return false;
        }
        int split = field.indexOf('\n');
        if (split < 0 || !characterId.equals(field.substring(0, split))) {
            return false;
        }
        Answer parsed = parse(field.substring(split + 1));
        if (parsed == null) {
            return false;
        }
        if (answersChange && unansweredChanges > 0) {
            unansweredChanges--;
        }
        // Before the first answer there is nothing to hold still.
        if (answer != null && (unansweredChanges > 0 || dragging)) {
            return false;
        }
        boolean changed = !Objects.equals(answer, parsed);
        answer = parsed;
        return changed;
    }

    public void tick() {
        if (unansweredChanges > 0 && ++ticksWaited >= CHANGE_WAIT_TICKS) {
            unansweredChanges = 0;
            ticksWaited = 0;
        }
    }

    public void setDragging(boolean sliderDragged) {
        dragging = sliderDragged;
    }

    /** True while the player's controls must not be used: no answer yet, or the settings are locked. */
    public boolean locked() {
        return answer == null || answer.lock() != ChunkLoadingPolicy.Lock.NONE;
    }

    /** Shows the switch the player just set until the server answers. */
    public void sentEnabled(boolean enabled) {
        if (answer != null) {
            answer = new Answer(answer.lock(), enabled, answer.ownRange(), enabled, answer.range(), answer.maxRange());
        }
        sent();
    }

    /** Shows the range the player just set until the server answers. */
    public void sentRange(int range) {
        if (answer != null) {
            answer = new Answer(answer.lock(), answer.ownEnabled(), range, answer.enabled(), range, answer.maxRange());
        }
        sent();
    }

    /** What the global values give isn't known here, so the controls wait for the answer. */
    public void sentReset() {
        sent();
    }

    private void sent() {
        unansweredChanges++;
        ticksWaited = 0;
        dragging = false;
    }

    public Explanation explanation() {
        if (answer == null) {
            return Explanation.NONE;
        }
        if (answer.lock() == ChunkLoadingPolicy.Lock.GLOBAL_OVERRIDE) {
            return Explanation.LOCKED_GLOBAL;
        }
        if (answer.lock() == ChunkLoadingPolicy.Lock.SERVER_OFF) {
            return Explanation.LOCKED_SERVER;
        }
        if (answer.ownRange() != null && answer.ownRange() > answer.maxRange()) {
            return Explanation.ABOVE_LIMIT;
        }
        return answer.hasOwnSettings() ? Explanation.OWN : Explanation.FOLLOWS_GLOBAL;
    }

    private static Answer parse(String text) {
        String[] parts = text.split("\\|", -1);
        if (parts.length != 6) {
            return null;
        }
        try {
            return new Answer(
                    ChunkLoadingPolicy.Lock.valueOf(parts[0]),
                    parts[1].isEmpty() ? null : Boolean.valueOf(parts[1]),
                    parts[2].isEmpty() ? null : Integer.valueOf(parts[2]),
                    Boolean.parseBoolean(parts[3]),
                    Integer.parseInt(parts[4]),
                    Integer.parseInt(parts[5]));
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }
}
