package com.goodbird.player2npc.client.gui;

import com.player2.playerengine.autonomy.AutonomyService;
import com.player2.playerengine.state.CompanionCharacterId;
import com.player2.playerengine.state.CompanionDefaultState;
import java.util.Optional;

/**
 * The autonomous-mode switch of one companion card: its request, its answer and the value a snapshot shows for a
 * stored companion. Pure apart from the store it is given. The server always works on the sender's own companions.
 */
public final class CompanionAutonomyGui {
    /** Companions-tab action; its text is {@code characterId\ntrue|false\npressNumber}. */
    public static final String ACTION = "autonomy";
    /** Snapshot field of one stored companion row, followed by the row index. */
    public static final String SNAPSHOT_FIELD_PREFIX = "storedAutonomy.";
    /** In every companions snapshot of a server that has autonomous mode, also when nothing is stored. */
    public static final String AVAILABLE_FIELD = "autonomyAvailable";
    /** In the answer to a press only: {@code characterId\npressNumber}, or empty for a broken request. */
    public static final String ANSWER_FIELD = "autonomyAnswer";

    public static final String ON = "on";
    public static final String OFF = "off";
    public static final String ON_ORDER_IDLE = "on_order_idle";
    public static final String ON_ORDER_HERO = "on_order_hero";
    public static final String ON_ORDER_FOLLOW_OWNER = "on_order_follow_owner";
    public static final String ON_STOPPED = "on_stopped";
    /** The companion's file is from a newer mod version: off, and the switch can't change it. */
    public static final String LOCKED = "locked";

    public static final String OK = "ok";
    public static final String INVALID_VALUE = "invalid_value";
    public static final String CHARACTER_NOT_FOUND = "character_not_found";
    public static final String SETTINGS_UNREADABLE = "settings_unreadable";
    public static final String SAVE_FAILED = "save_failed";

    /** A well-formed request. */
    public record Request(String characterId, boolean value, long press) {
    }

    /** The companions of the owner who sent the request. */
    public interface Store {
        /** True if this owner has a stored companion with this id. */
        boolean stored(String characterId);

        AutonomyService.UpdateResult write(String characterId, boolean value);
    }

    private CompanionAutonomyGui() {
    }

    public static String requestText(String characterId, boolean value, long press) {
        return characterId + "\n" + value + "\n" + press;
    }

    public static Optional<Request> parse(String text) {
        String[] parts = text == null ? new String[0] : text.split("\n", -1);
        if (parts.length != 3 || !"true".equals(parts[1]) && !"false".equals(parts[1])) {
            return Optional.empty();
        }
        long press;
        try {
            press = Long.parseLong(parts[2]);
        } catch (NumberFormatException notANumber) {
            return Optional.empty();
        }
        if (press <= 0) {
            return Optional.empty();
        }
        return CompanionCharacterId.tryParse(parts[0])
                .map(id -> new Request(id.value(), Boolean.parseBoolean(parts[1]), press));
    }

    /**
     * What the answer to a request says about which press it answers. One snapshot field, because a full snapshot has
     * room for no second one.
     */
    public static String answerText(String text) {
        return parse(text).map(request -> request.characterId() + "\n" + request.press()).orElse("");
    }

    /**
     * Checks a request and stores it. A refused request changes nothing.
     *
     * @return the result code of the action
     */
    public static String change(String text, Store store) {
        Optional<Request> parsed = parse(text);
        if (parsed.isEmpty()) {
            return INVALID_VALUE;
        }
        Request request = parsed.get();
        if (!store.stored(request.characterId())) {
            return CHARACTER_NOT_FOUND;
        }
        return switch (store.write(request.characterId(), request.value())) {
            case OK -> OK;
            case INVALID_VALUE -> INVALID_VALUE;
            case SETTINGS_UNREADABLE -> SETTINGS_UNREADABLE;
            case SAVE_FAILED -> SAVE_FAILED;
        };
    }

    /**
     * The snapshot value of one stored companion.
     *
     * @param newerFile its file is from a newer mod version
     * @param effective autonomous mode is on for it now
     * @param stopped the player's stop applies
     * @param order the player's order that counts now, or null
     */
    public static String snapshotValue(
            boolean newerFile, boolean effective, boolean stopped, CompanionDefaultState order) {
        if (newerFile) {
            return LOCKED;
        }
        if (!effective) {
            return OFF;
        }
        if (stopped) {
            return ON_STOPPED;
        }
        if (order == null) {
            return ON;
        }
        return switch (order) {
            case IDLE -> ON_ORDER_IDLE;
            case HERO -> ON_ORDER_HERO;
            case FOLLOW_OWNER -> ON_ORDER_FOLLOW_OWNER;
        };
    }
}
