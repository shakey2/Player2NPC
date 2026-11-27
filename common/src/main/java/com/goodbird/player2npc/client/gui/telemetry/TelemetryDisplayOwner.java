package com.goodbird.player2npc.client.gui.telemetry;

import java.util.function.BooleanSupplier;

/**
 * Decides whether an async telemetry callback may still touch the UI or open a folder. A callback runs on the
 * client thread, possibly after Esc, a kick, a forced replacement or a return to a parent screen; only the display
 * that started the operation may react to it. The operation result itself is always kept by the caller.
 */
final class TelemetryDisplayOwner {
    private TelemetryDisplayOwner() {
    }

    /** True only while {@code self} is the screen on display and has not been removed. */
    static boolean onDisplay(boolean removed, Object current, Object self) {
        return !removed && current != null && current == self;
    }

    /**
     * One display lifetime of a long-lived owner (the hub tab panel outlives its screen's init/removed cycles). A
     * token taken at the start of an operation is valid only until the next {@link #closed()} (or the {@link #opened()}
     * that follows it), so a callback from an earlier display never acts after the hub was closed, replaced or
     * reopened. A repeated {@link #opened()} without a close (a resize) keeps the lifetime.
     */
    static final class Lifetime {
        private final BooleanSupplier hostOnDisplay;
        private long generation;
        private boolean open;

        Lifetime(BooleanSupplier hostOnDisplay) {
            this.hostOnDisplay = hostOnDisplay;
        }

        /** Starts a lifetime on genuine entry; a repeat init (resize) while open keeps the current one. */
        void opened() {
            if (open) {
                return;
            }
            generation++;
            open = true;
        }

        void closed() {
            generation++;
            open = false;
        }

        long token() {
            return generation;
        }

        /** True while the display that issued {@code token} is still the one on display. */
        boolean owns(long token) {
            return open && token == generation && hostOnDisplay.getAsBoolean();
        }
    }
}
