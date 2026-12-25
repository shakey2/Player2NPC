package com.goodbird.player2npc.client.gui.onboarding;

/** Integer geometry shared by the rendered window and the offline small-window checks. */
public record OnboardingLayout(int x, int y, int width, int height, int rejectHeight, int footerReasonHeight,
                               int headerHeight) {
    public OnboardingLayout(int x, int y, int width, int height, int rejectHeight, int footerReasonHeight) {
        this(x, y, width, height, rejectHeight, footerReasonHeight, 24);
    }
    public static OnboardingLayout at(int width, int height, int rejectHeight) {
        return at(width, height, rejectHeight, 0);
    }
    public static OnboardingLayout at(int width, int height, int rejectHeight, int footerReasonHeight) {
        return at(width, height, rejectHeight, footerReasonHeight, 24);
    }
    public static OnboardingLayout at(int width, int height, int rejectHeight, int footerReasonHeight, int headerHeight) {
        int w = Math.min(440, Math.max(160, width - 16));
        int h = Math.min(320, Math.max(120, height - 16));
        return new OnboardingLayout((width - w) / 2, (height - h) / 2, w, h, rejectHeight, footerReasonHeight,
                Math.max(24, headerHeight));
    }
    public int columnX() { return x + 12; }
    public int columnY() { return y + headerHeight; }
    public int columnWidth() { return width - 24; }
    public int textWidth(int indent) { return Math.max(1, columnWidth() - 6 - Math.max(0, indent)); }
    public int columnHeight() { return Math.max(0, height - headerHeight - 30 - rejectHeight - footerReasonHeight); }
    public int footerY() { return y + height - 26 - footerReasonHeight; }
    public int rejectY() { return y + height - 30 - rejectHeight - footerReasonHeight + 2; }
    /** Between a number field and its Save button. */
    public static final int ROW_GAP = 4;
    /** Save shows its whole word where it can; the field always keeps room for seven digits. */
    public static int saveWidth(int available, int titleWidth) {
        return Math.min(available - 54 - ROW_GAP, Math.max(50, titleWidth + 12));
    }
    public static int fieldWidth(int available, int saveWidth) {
        return Math.min(110, available - saveWidth - ROW_GAP);
    }
    public static int clampScroll(int desired, int contentHeight, int viewportHeight) {
        return Math.clamp(desired, 0, Math.max(0, contentHeight - viewportHeight));
    }
    public static int reveal(int scroll, int top, int height, int viewportHeight) {
        if (top < scroll) return top;
        if (top + height > scroll + viewportHeight) return top + height - viewportHeight;
        return scroll;
    }
    /** Header height when a long title or page counter must use its own line below the title. */
    public static int stackedHeaderHeight(int titleLines, int pageLines) {
        return Math.max(24, 8 + 10 * (Math.max(1, titleLines) + Math.max(1, pageLines)));
    }
}
