package com.goodbird.player2npc.client.gui.settings;

import java.util.HashMap;
import java.util.Map;

/**
 * Keeps "saved" and "not saved" on a tab for the change they are about. A new change takes the earlier result away,
 * and only the answer to the newest one brings a result back: until then nobody knows whether it is saved. The server
 * answers every change, in their order. No game objects.
 */
public final class NewestAnswer {
    private static final String RESULT = "actionResult";
    private int onTheirWay;

    /** A change was sent; returns {@code shown}, what the tab shows now, without the result of an earlier one. */
    public Map<String, String> sent(Map<String, String> shown) {
        onTheirWay++;
        return withoutResult(shown);
    }

    /** What the tab shows for this snapshot from the server. */
    public Map<String, String> accept(Map<String, String> snapshot) {
        if (snapshot.containsKey(RESULT) && onTheirWay > 0) onTheirWay--;
        return onTheirWay > 0 ? withoutResult(snapshot) : snapshot;
    }

    private static Map<String, String> withoutResult(Map<String, String> fields) {
        if (!fields.containsKey(RESULT)) return fields;
        Map<String, String> rest = new HashMap<>(fields);
        rest.remove(RESULT);
        return Map.copyOf(rest);
    }
}
