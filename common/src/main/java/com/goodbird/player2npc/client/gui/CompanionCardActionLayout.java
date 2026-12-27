package com.goodbird.player2npc.client.gui;

import java.util.List;

/** Pure geometry contract for companion-card text, vitals, the two action rows and the autonomy row below them. */
public final class CompanionCardActionLayout {
    public static final int MIN_CARD_WIDTH = 220;
    public static final int CARD_HEIGHT = 100;
    /** Everything above the autonomy row is placed from the card's top within this height. */
    public static final int BODY_HEIGHT = 78;
    public static final int SWITCH_WIDTH = 38;
    public static final int BUTTON_SIZE = 18;
    public static final int BUTTON_GAP = 4;

    private static final int OUTER_PADDING = 6;
    private static final int HEAD_SIZE = 28;
    private static final int TEXT_LEFT = 40;
    private static final int ROW_GAP = 4;
    private static final int VITALS_WIDTH = 82;
    private static final int VITALS_HEIGHT = 21;
    private static final int AUTONOMY_LABEL_TOP = 83;
    private static final int AUTONOMY_LABEL_HEIGHT = 9;

    private CompanionCardActionLayout() {
    }

    public static Layout compute(int x, int y, int cardWidth) {
        return compute(x, y, cardWidth, false);
    }

    public static Layout compute(int x, int y, int cardWidth, boolean extraActionEnabled) {
        return compute(x, y, cardWidth, cardWidth, extraActionEnabled);
    }

    /**
     * @param visibleWidth how much of the card, from its left edge, the list shows; a narrow screen cuts the card
     *     off at the side, and the autonomy row stays inside that part
     */
    public static Layout compute(int x, int y, int cardWidth, int visibleWidth, boolean extraActionEnabled) {
        if (cardWidth < MIN_CARD_WIDTH) {
            throw new IllegalArgumentException("Companion card width must be at least " + MIN_CARD_WIDTH);
        }

        UiLayoutRect card = new UiLayoutRect(x, y, cardWidth, CARD_HEIGHT);
        int toolbarWidth = BUTTON_SIZE * 3 + BUTTON_GAP * 2;
        int toolbarX = card.right() - OUTER_PADDING - toolbarWidth;
        int actionY = y + OUTER_PADDING;
        int stateY = actionY + BUTTON_SIZE + ROW_GAP;

        // Keep the ordinary three-button toolbar anchored at the far right.
        List<UiLayoutRect> actions = buttonRow(toolbarX, actionY, 3);
        // Persistent states always read left-to-right as IDLE, HERO, FOLLOW_OWNER.
        List<UiLayoutRect> states = buttonRow(toolbarX, stateY, 3);

        UiLayoutRect extraButton = new UiLayoutRect(0, 0, 0, 0);
        if (extraActionEnabled) {
            int preferredExtraX = x + 152;
            int leftOfToolbar = toolbarX - BUTTON_GAP - BUTTON_SIZE;
            int extraX = Math.max(x + OUTER_PADDING,
                    Math.min(preferredExtraX, leftOfToolbar));
            extraButton = new UiLayoutRect(extraX, actionY, BUTTON_SIZE, BUTTON_SIZE);
        }

        UiLayoutRect head = new UiLayoutRect(x + OUTER_PADDING, y + OUTER_PADDING, HEAD_SIZE, HEAD_SIZE);
        int textX = x + TEXT_LEFT;
        int textRight = toolbarX - OUTER_PADDING;
        if (extraActionEnabled) {
            textRight = Math.min(textRight, extraButton.x() - BUTTON_GAP);
        }
        UiLayoutRect text = new UiLayoutRect(
                textX,
                y + 5,
                Math.max(0, textRight - textX),
                45);
        UiLayoutRect vitals = new UiLayoutRect(
                card.right() - OUTER_PADDING - VITALS_WIDTH,
                y + BODY_HEIGHT - 2 - VITALS_HEIGHT,
                VITALS_WIDTH,
                VITALS_HEIGHT);
        UiLayoutRect result = new UiLayoutRect(
                textX,
                y + BODY_HEIGHT - 23,
                Math.max(0, vitals.x() - OUTER_PADDING - textX),
                10);

        int switchX = Math.max(x + OUTER_PADDING,
                x + Math.min(cardWidth - SWITCH_WIDTH - OUTER_PADDING, visibleWidth - SWITCH_WIDTH - 2));
        UiLayoutRect autonomySwitch = new UiLayoutRect(switchX, y + BODY_HEIGHT, SWITCH_WIDTH, BUTTON_SIZE);
        UiLayoutRect autonomyLabel = new UiLayoutRect(
                x + OUTER_PADDING,
                y + AUTONOMY_LABEL_TOP,
                Math.max(0, switchX - BUTTON_GAP - (x + OUTER_PADDING)),
                AUTONOMY_LABEL_HEIGHT);

        return new Layout(card, head, text, vitals, result, extraButton, actions, states,
                autonomyLabel, autonomySwitch);
    }

    private static List<UiLayoutRect> buttonRow(int x, int y, int count) {
        List<UiLayoutRect> row = new java.util.ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            row.add(new UiLayoutRect(x + (BUTTON_SIZE + BUTTON_GAP) * index, y, BUTTON_SIZE, BUTTON_SIZE));
        }
        return List.copyOf(row);
    }

    public record Layout(
            UiLayoutRect cardBounds,
            UiLayoutRect headBounds,
            UiLayoutRect textBounds,
            UiLayoutRect vitalsBounds,
            UiLayoutRect resultBounds,
            UiLayoutRect extraActionBounds,
            List<UiLayoutRect> actionButtonsInVisualOrder,
            List<UiLayoutRect> stateButtonsInVisualOrder,
            UiLayoutRect autonomyLabelBounds,
            UiLayoutRect autonomySwitchBounds) {
        public Layout {
            actionButtonsInVisualOrder = List.copyOf(actionButtonsInVisualOrder);
            stateButtonsInVisualOrder = List.copyOf(stateButtonsInVisualOrder);
        }

        public int requiredCardHeight() {
            return cardBounds.height();
        }
    }
}
