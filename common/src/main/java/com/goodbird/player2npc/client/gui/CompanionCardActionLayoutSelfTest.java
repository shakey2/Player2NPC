package com.goodbird.player2npc.client.gui;

import java.util.ArrayList;
import java.util.List;

/** Deterministic minimum-width and clipping contract for the companion-card toolbar. */
public final class CompanionCardActionLayoutSelfTest {
    private CompanionCardActionLayoutSelfTest() {
    }

    public static void main(String[] args) {
        widthContract(220);
        widthContract(260);
        widthContract(352);
        widthContract(460);
        extraActionWidthContract(220);
        extraActionWidthContract(260);
        extraActionWidthContract(352);
        extraActionWidthContract(460);
        // Card widths of the supported screens; the narrowest one shows only 140 pixels of its card.
        autonomyRowContract(220, 140, 90);
        autonomyRowContract(220, 220, 166);
        autonomyRowContract(247, 247, 193);
        autonomyRowContract(276, 276, 222);
        autonomyRowContract(436, 436, 382);
        autonomyRowContract(464, 464, 410);
        for (int width : new int[] {247, 276, 436, 464}) {
            widthContract(width);
            extraActionWidthContract(width);
        }
        translatedAndClippedContract();
        minimumWidthContract();
        System.out.println("CompanionCardActionLayoutSelfTest: all checks passed");
    }

    private static void widthContract(int width) {
        CompanionCardActionLayout.Layout layout = CompanionCardActionLayout.compute(11, 17, width);
        check(layout.requiredCardHeight() == CompanionCardActionLayout.CARD_HEIGHT,
                "card height is stable at width " + width);
        check(layout.actionButtonsInVisualOrder().size() == 3,
                "three existing action controls at width " + width);
        check(layout.stateButtonsInVisualOrder().size() == 3,
                "three state controls at width " + width);
        check(layout.extraActionBounds().width() == 0 && layout.extraActionBounds().height() == 0,
                "normal mode keeps the extra action slot inert at width " + width);
        int expectedToolbarX = layout.cardBounds().right() - 6
                - (CompanionCardActionLayout.BUTTON_SIZE * 3 + CompanionCardActionLayout.BUTTON_GAP * 2);
        check(layout.actionButtonsInVisualOrder().get(0).x() == expectedToolbarX
                        && layout.stateButtonsInVisualOrder().get(0).x() == expectedToolbarX,
                "normal toolbar remains anchored at the far right at width " + width);

        List<UiLayoutRect> buttons = new ArrayList<>(layout.actionButtonsInVisualOrder());
        buttons.addAll(layout.stateButtonsInVisualOrder());
        for (UiLayoutRect button : buttons) {
            check(contains(layout.cardBounds(), button), "button stays inside card at width " + width);
            check(!intersects(button, layout.headBounds()), "button avoids head at width " + width);
            check(!intersects(button, layout.textBounds()), "button avoids text at width " + width);
            check(!intersects(button, layout.vitalsBounds()), "button avoids vitals at width " + width);
            check(!intersects(button, layout.resultBounds()), "button avoids result lane at width " + width);
        }
        for (int first = 0; first < buttons.size(); first++) {
            for (int second = first + 1; second < buttons.size(); second++) {
                check(!intersects(buttons.get(first), buttons.get(second)),
                        "buttons do not overlap at width " + width);
            }
        }
        check(!intersects(layout.headBounds(), layout.textBounds()),
                "head and text are disjoint at width " + width);
        check(!intersects(layout.textBounds(), layout.vitalsBounds()),
                "text and vitals are disjoint at width " + width);
        check(!intersects(layout.resultBounds(), layout.vitalsBounds()),
                "result and vitals are disjoint at width " + width);
        check(contains(layout.cardBounds(), layout.resultBounds()),
                "result lane stays inside card at width " + width);

        check(strictlyLeftToRight(layout.actionButtonsInVisualOrder()),
                "action narration order follows visual order at width " + width);
        check(strictlyLeftToRight(layout.stateButtonsInVisualOrder()),
                "IDLE/HERO/FOLLOW_OWNER order is stable at width " + width);
    }

    private static void extraActionWidthContract(int width) {
        CompanionCardActionLayout.Layout layout = CompanionCardActionLayout.compute(11, 17, width, true);
        UiLayoutRect extraButton = layout.extraActionBounds();
        check(extraButton.width() == CompanionCardActionLayout.BUTTON_SIZE
                        && extraButton.height() == CompanionCardActionLayout.BUTTON_SIZE,
                "extra-action mode exposes one 18x18 action at width " + width);
        check(extraButton.y() == layout.cardBounds().y() + 6,
                "extra action uses the top toolbar row at width " + width);
        check(extraButton.x() >= layout.cardBounds().x()
                        && extraButton.right() <= layout.cardBounds().right(),
                "extra action stays inside the card at width " + width);
        check(extraButton.right() + CompanionCardActionLayout.BUTTON_GAP
                        <= layout.actionButtonsInVisualOrder().get(0).x(),
                "extra action stays left of the unchanged toolbar at width " + width);
        if (width == 460) {
            check(extraButton.x() == layout.cardBounds().x() + 152,
                    "wide extra action uses the projected x+152 slot");
        }
        check(layout.actionButtonsInVisualOrder().size() == 3,
                "extra-action mode keeps the ordinary three-button toolbar at width " + width);
        CompanionCardActionLayout.Layout normal = CompanionCardActionLayout.compute(
                layout.cardBounds().x(), layout.cardBounds().y(), width, false);
        check(layout.actionButtonsInVisualOrder().equals(normal.actionButtonsInVisualOrder())
                        && layout.stateButtonsInVisualOrder().equals(normal.stateButtonsInVisualOrder()),
                "extra-action mode does not shift the ordinary toolbar at width " + width);
        List<UiLayoutRect> buttons = new ArrayList<>(layout.actionButtonsInVisualOrder());
        buttons.addAll(layout.stateButtonsInVisualOrder());
        buttons.add(extraButton);
        for (UiLayoutRect button : buttons) {
            check(contains(layout.cardBounds(), button), "extra action button stays inside card at width " + width);
            check(!intersects(button, layout.headBounds()), "extra action button avoids head at width " + width);
            check(!intersects(button, layout.textBounds()), "extra action button avoids text at width " + width);
            check(!intersects(button, layout.vitalsBounds()), "extra action button avoids vitals at width " + width);
            check(!intersects(button, layout.resultBounds()), "extra action button avoids result at width " + width);
        }
        for (int first = 0; first < buttons.size(); first++) {
            for (int second = first + 1; second < buttons.size(); second++) {
                check(!intersects(buttons.get(first), buttons.get(second)),
                        "extra and ordinary buttons do not overlap at width " + width);
            }
        }
        check(!intersects(extraButton, layout.textBounds()),
                "extra action avoids text at width " + width);
        check(!intersects(extraButton, layout.vitalsBounds()),
                "extra action avoids vitals at width " + width);
        check(!intersects(extraButton, layout.resultBounds()),
                "extra action avoids result at width " + width);
        check(strictlyLeftToRight(layout.actionButtonsInVisualOrder()),
                "extra action narration order follows visual order at width " + width);
        List<UiLayoutRect> narrationOrder = new ArrayList<>();
        narrationOrder.add(extraButton);
        narrationOrder.addAll(layout.actionButtonsInVisualOrder());
        check(strictlyLeftToRight(narrationOrder),
                "bug action is narrated before the right toolbar at width " + width);
    }

    private static void autonomyRowContract(int width, int visibleWidth, int labelRoom) {
        String where = " at width " + width + ", visible " + visibleWidth;
        CompanionCardActionLayout.Layout layout =
                CompanionCardActionLayout.compute(11, 17, width, visibleWidth, false);
        UiLayoutRect label = layout.autonomyLabelBounds();
        UiLayoutRect toggle = layout.autonomySwitchBounds();
        UiLayoutRect visible = new UiLayoutRect(11, 17, visibleWidth, CompanionCardActionLayout.CARD_HEIGHT);
        check(layout.cardBounds().height() == 100, "the card has room for the autonomy row" + where);
        check(contains(layout.cardBounds(), label) && contains(layout.cardBounds(), toggle),
                "label and switch stay inside the card" + where);
        check(contains(visible, label) && contains(visible, toggle), "label and switch are visible" + where);
        check(toggle.width() == 38 && toggle.height() == 18 && toggle.y() == 17 + 78,
                "the switch is 38 by 18 below the card body" + where);
        check(toggle.x() == 11 + Math.min(width - 44, visibleWidth - 40), "switch position" + where);
        check(label.x() == 11 + 6 && label.y() == 17 + 83 && label.height() == 9, "label position" + where);
        check(label.right() + 4 == toggle.x() && label.width() == labelRoom,
                "the label ends before the switch and has its room" + where);

        List<UiLayoutRect> others = new ArrayList<>(layout.actionButtonsInVisualOrder());
        others.addAll(layout.stateButtonsInVisualOrder());
        others.add(layout.headBounds());
        others.add(layout.textBounds());
        others.add(layout.vitalsBounds());
        others.add(layout.resultBounds());
        for (UiLayoutRect other : others) {
            check(!intersects(label, other) && !intersects(toggle, other), "the autonomy row overlaps nothing" + where);
        }
        // The rest of the card is where it was when the card was 78 high.
        check(layout.vitalsBounds().bottom() == 17 + 76 && layout.resultBounds().y() == 17 + 78 - 23,
                "vitals and result lane have not moved" + where);
        check(layout.actionButtonsInVisualOrder().get(0).y() == 17 + 6
                        && layout.stateButtonsInVisualOrder().get(0).y() == 17 + 28
                        && layout.headBounds().y() == 17 + 6 && layout.textBounds().y() == 17 + 5,
                "head, text and buttons have not moved" + where);
    }

    private static void translatedAndClippedContract() {
        CompanionCardActionLayout.Layout layout = CompanionCardActionLayout.compute(347, -19, 260);
        UiLayoutRect viewport = new UiLayoutRect(320, 0, 300, 80);
        check(layout.cardBounds().y() < viewport.y(), "fixture is partially clipped above viewport");
        for (UiLayoutRect button : layout.actionButtonsInVisualOrder()) {
            check(contains(layout.cardBounds(), button), "scrolled action stays card-relative");
        }
        for (UiLayoutRect button : layout.stateButtonsInVisualOrder()) {
            check(contains(layout.cardBounds(), button), "scrolled state stays card-relative");
        }
    }

    private static void minimumWidthContract() {
        boolean rejected = false;
        try {
            CompanionCardActionLayout.compute(0, 0, CompanionCardActionLayout.MIN_CARD_WIDTH - 1);
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        check(rejected, "unsupported sub-minimum cards are rejected");
    }

    private static boolean strictlyLeftToRight(List<UiLayoutRect> row) {
        for (int index = 1; index < row.size(); index++) {
            if (row.get(index - 1).right() >= row.get(index).x()) {
                return false;
            }
        }
        return true;
    }

    private static boolean contains(UiLayoutRect outer, UiLayoutRect inner) {
        return inner.x() >= outer.x()
                && inner.y() >= outer.y()
                && inner.right() <= outer.right()
                && inner.bottom() <= outer.bottom();
    }

    private static boolean intersects(UiLayoutRect first, UiLayoutRect second) {
        return first.x() < second.right()
                && first.right() > second.x()
                && first.y() < second.bottom()
                && first.bottom() > second.y();
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Companion card layout self-test failed: " + message);
        }
    }
}
