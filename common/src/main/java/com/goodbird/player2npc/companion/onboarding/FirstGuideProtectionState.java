package com.goodbird.player2npc.companion.onboarding;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Who is protected during their first guide, and the rules, without any Minecraft class. Being in the map is the whole
 * protection: removing the entry ends all of it. It changes only on the server thread; the hooks may read it from any.
 */
public final class FirstGuideProtectionState {
    /** How far a protected player may get from the start spot, sideways or up. */
    private static final double MAX_DISTANCE = 4.0;
    private static final int TICKS_BETWEEN_PUT_BACKS = 20;

    /** Why protection ended. */
    public enum End { CLOSED, FINISH, DISCONNECT, SERVER_STOP, DEATH, DIMENSION, ACTION, LEFT_OVER }

    /** One protected player: the exact player object, and the spot where protection began. */
    static final class Entry {
        final UUID player;
        final Object identity;
        final String dimension;
        final double x;
        final double y;
        final double z;
        private int putBackWait;

        private Entry(UUID player, Object identity, String dimension, double x, double y, double z) {
            this.player = player;
            this.identity = identity;
            this.dimension = dimension;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    private final Map<UUID, Entry> entries = new ConcurrentHashMap<>();
    private final BiConsumer<UUID, End> onEnd;

    /** @param onEnd told once for each entry, after it was removed */
    FirstGuideProtectionState(BiConsumer<UUID, End> onEnd) {
        this.onEnd = onEnd;
    }

    void start(UUID player, Object identity, String dimension, double x, double y, double z) {
        entries.put(player, new Entry(player, identity, dimension, x, y, z));
    }

    boolean isEmpty() {
        return entries.isEmpty();
    }

    Collection<Entry> entries() {
        return entries.values();
    }

    /** Only the same player object counts, so an entry never carries over to a later join or a respawn. */
    boolean isProtected(UUID player, Object identity) {
        Entry entry = entries.get(player);
        return entry != null && entry.identity == identity;
    }

    void end(UUID player, End reason) {
        if (entries.remove(player) != null) {
            onEnd.accept(player, reason);
        }
    }

    void removeLeftover(UUID player) {
        end(player, End.LEFT_OVER);
    }

    void clearAll() {
        for (UUID player : entries.keySet()) {
            end(player, End.SERVER_STOP);
        }
    }

    /** A fall straight down is no reason to put the player back. */
    static boolean movedTooFar(Entry entry, double x, double y, double z) {
        double dx = x - entry.x;
        double dz = z - entry.z;
        return dx * dx + dz * dz > MAX_DISTANCE * MAX_DISTANCE || y - entry.y > MAX_DISTANCE;
    }

    /** Call it once per server tick. True when the player has to go back to the start spot now. */
    static boolean putBackNow(Entry entry, double x, double y, double z) {
        if (entry.putBackWait > 0) {
            entry.putBackWait--;
        }
        if (entry.putBackWait > 0 || !movedTooFar(entry, x, y, z)) {
            return false;
        }
        entry.putBackWait = TICKS_BETWEEN_PUT_BACKS;
        return true;
    }

    /** @param bypasses the damage also reaches creative players: the void and {@code /kill} */
    static boolean blocksDamage(boolean targetProtected, boolean attackerProtected, boolean bypasses) {
        return (targetProtected || attackerProtected) && !bypasses;
    }
}
