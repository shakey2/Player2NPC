package com.goodbird.player2npc.client.gui.telemetry;

import com.goodbird.player2npc.client.gui.UiLayoutRect;
import com.goodbird.player2npc.client.gui.UiRenderCompat;
import net.minecraft.client.gui.GuiGraphics;

/** Vertical scroll state with wheel and scrollbar-drag handling shared by the Telemetry panel and screens. */
final class TelemetryScroll {
    static final int SCROLLBAR_WIDTH = 4;
    private static final int WHEEL_STEP = 24;

    private UiLayoutRect viewport = new UiLayoutRect(0, 0, 0, 0);
    private int contentHeight;
    private int scroll;
    private boolean dragging;
    private int grabOffset;

    UiLayoutRect viewport() {
        return viewport;
    }

    int offset() {
        return scroll;
    }

    int maxScroll() {
        return Math.max(0, contentHeight - viewport.height());
    }

    void update(UiLayoutRect viewport, int contentHeight) {
        this.viewport = viewport == null ? new UiLayoutRect(0, 0, 0, 0) : viewport;
        this.contentHeight = Math.max(0, contentHeight);
        scroll = clamp(scroll, 0, maxScroll());
    }

    /** Scrolls so the span [top, top + height) of content space is visible; returns true when it moved. */
    boolean reveal(int top, int height) {
        int next = scroll;
        if (top < next) {
            next = top;
        } else if (top + height > next + viewport.height()) {
            next = top + height - viewport.height();
        }
        next = clamp(next, 0, maxScroll());
        boolean changed = next != scroll;
        scroll = next;
        return changed;
    }

    /** Puts the content-space offset at the top of the viewport (search results pre-position the scrollbar). */
    void scrollTo(int top) {
        scroll = clamp(top, 0, maxScroll());
    }

    boolean wheel(double mouseX, double mouseY, double delta) {
        if (delta == 0.0D || !inside(viewport, mouseX, mouseY) || maxScroll() <= 0) {
            return false;
        }
        int amount = (int) Math.round(delta * WHEEL_STEP);
        if (amount == 0) {
            amount = delta > 0.0D ? 1 : -1;
        }
        scroll = clamp(scroll - amount, 0, maxScroll());
        return true;
    }

    boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0 || maxScroll() <= 0) {
            return false;
        }
        UiLayoutRect track = track();
        if (!inside(track, mouseX, mouseY)) {
            return false;
        }
        UiLayoutRect thumb = thumb();
        dragging = true;
        grabOffset = inside(thumb, mouseX, mouseY) ? (int) Math.round(mouseY - thumb.y()) : thumb.height() / 2;
        updateFromThumb(mouseY);
        return true;
    }

    boolean mouseDragged(double mouseY, int button) {
        if (button != 0 || !dragging) {
            return false;
        }
        updateFromThumb(mouseY);
        return true;
    }

    boolean mouseReleased(int button) {
        if (button != 0 || !dragging) {
            return false;
        }
        dragging = false;
        return true;
    }

    void drawScrollbar(GuiGraphics graphics) {
        UiRenderCompat.drawScrollbar(graphics, viewport.right() - SCROLLBAR_WIDTH, viewport.y(),
                viewport.height(), contentHeight, viewport.height(), scroll);
    }

    private UiLayoutRect track() {
        return new UiLayoutRect(viewport.right() - SCROLLBAR_WIDTH, viewport.y(), SCROLLBAR_WIDTH, viewport.height());
    }

    private UiLayoutRect thumb() {
        UiLayoutRect track = track();
        if (contentHeight <= viewport.height() || viewport.height() <= 0) {
            return new UiLayoutRect(track.x(), track.y(), track.width(), 0);
        }
        int thumbHeight = Math.max(12, track.height() * viewport.height() / contentHeight);
        int travel = Math.max(1, track.height() - thumbHeight);
        int thumbY = track.y() + (int) ((long) travel * scroll / Math.max(1, maxScroll()));
        return new UiLayoutRect(track.x(), thumbY, track.width(), thumbHeight);
    }

    private void updateFromThumb(double mouseY) {
        int max = maxScroll();
        if (max <= 0) {
            scroll = 0;
            return;
        }
        UiLayoutRect track = track();
        int travel = Math.max(1, track.height() - thumb().height());
        int top = clamp((int) Math.round(mouseY) - grabOffset, track.y(), track.y() + travel);
        scroll = clamp((int) Math.round((double) (top - track.y()) * max / travel), 0, max);
    }

    static boolean inside(UiLayoutRect rect, double x, double y) {
        return rect.width() > 0 && rect.height() > 0
                && x >= rect.x() && x < rect.right() && y >= rect.y() && y < rect.bottom();
    }

    static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }
}
