package com.goodbird.player2npc.client.gui.telemetry;

import com.goodbird.player2npc.client.gui.Player2NpcButtonWidget;
import com.goodbird.player2npc.client.gui.UiLayoutRect;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * Vertical flow layout in content space (origin = top-left of the scrolled content). It is rebuilt from scratch
 * whenever the host rebuilds its widgets, so text and buttons never go out of step with the scroll offset.
 */
final class TelemetryLayout {
    static final int LINE_HEIGHT = 10;
    static final int PARAGRAPH_GAP = 5;
    static final int BUTTON_HEIGHT = 18;
    private static final int BUTTON_GAP = 4;
    private static final int BULLET_INDENT = 8;

    /** One button of a row; {@code width <= 0} shares the row's remaining width equally. */
    record ButtonSpec(Component label, int width, boolean selected, boolean active, Component tooltip,
                      Runnable action) {
        static ButtonSpec of(Component label, Runnable action) {
            return new ButtonSpec(label, 0, false, true, null, action);
        }
    }

    private record TextBlock(List<FormattedCharSequence> lines, int color, int x, int y, boolean bullet) {
        int height() {
            return lines.size() * LINE_HEIGHT;
        }
    }

    private record ButtonBlock(ButtonSpec spec, int x, int y, int width, int height) {
    }

    private final Font font;
    private final int width;
    private final List<TextBlock> texts = new ArrayList<>();
    private final List<ButtonBlock> buttons = new ArrayList<>();
    private final Map<String, int[]> anchors = new HashMap<>();
    private int cursor;

    /** @param width usable width of the column, scrollbar already excluded */
    TelemetryLayout(Font font /* null = headless, for the self-test */, int width) {
        this.font = font;
        this.width = Math.max(40, width);
    }

    int width() {
        return width;
    }

    int height() {
        return Math.max(0, cursor);
    }

    /** Marks the current position as the target of a search entry; its extent ends at the next anchor or end. */
    void anchor(String id) {
        anchors.put(id, new int[] {cursor, 0});
    }

    /** Closes the extent of an anchor at the current position. */
    void endAnchor(String id) {
        int[] span = anchors.get(id);
        if (span != null) {
            span[1] = Math.max(0, cursor - span[0]);
        }
    }

    /** Every anchor id this layout defined. */
    java.util.Set<String> anchorIds() {
        return java.util.Set.copyOf(anchors.keySet());
    }

    int anchorTop(String id) {
        int[] span = anchors.get(id);
        return span == null ? -1 : span[0];
    }

    int anchorHeight(String id) {
        int[] span = anchors.get(id);
        return span == null ? 0 : span[1];
    }

    void gap(int pixels) {
        cursor += pixels;
    }

    void paragraph(Component text, int color) {
        addText(text, color, 0, false);
    }

    void bullet(Component text, int color) {
        addText(text, color, BULLET_INDENT, true);
    }

    private void addText(Component text, int color, int indent, boolean bullet) {
        if (font == null) {
            // Headless (self-test): no measuring, one line per paragraph; anchors and their order stay real.
            cursor += LINE_HEIGHT + PARAGRAPH_GAP;
            return;
        }
        List<FormattedCharSequence> lines = font.split(text, Math.max(20, width - indent));
        if (lines.isEmpty()) {
            return;
        }
        TextBlock block = new TextBlock(lines, color, indent, cursor, bullet);
        texts.add(block);
        cursor += block.height() + PARAGRAPH_GAP;
    }

    /** One table row: single-line cells at the given x offsets, each cut to its column width. */
    void row(int[] xs, int[] widths, Component[] cells, int color) {
        if (font == null) {
            cursor += LINE_HEIGHT + 3;
            return;
        }
        for (int i = 0; i < cells.length; i++) {
            FormattedCharSequence line = Language.getInstance()
                    .getVisualOrder(font.substrByWidth(cells[i], Math.max(8, widths[i])));
            texts.add(new TextBlock(List.of(line), color, xs[i], cursor, false));
        }
        cursor += LINE_HEIGHT + 3;
    }

    /** A row of buttons side by side; widths come from the specs. */
    void buttons(int height, ButtonSpec... specs) {
        int fixed = 0;
        int shared = 0;
        for (ButtonSpec spec : specs) {
            if (spec.width() > 0) {
                fixed += spec.width();
            } else {
                shared++;
            }
        }
        int available = width - fixed - BUTTON_GAP * Math.max(0, specs.length - 1);
        int sharedWidth = shared == 0 ? 0 : Math.max(24, available / shared);
        int x = 0;
        for (ButtonSpec spec : specs) {
            int w = spec.width() > 0 ? spec.width() : sharedWidth;
            buttons.add(new ButtonBlock(spec, x, cursor, w, height));
            x += w + BUTTON_GAP;
        }
        cursor += height + BUTTON_GAP;
    }

    void render(GuiGraphics graphics, UiLayoutRect viewport, int scroll, int defaultBulletColor) {
        graphics.enableScissor(viewport.x(), viewport.y(), viewport.right(), viewport.bottom());
        for (TextBlock block : texts) {
            int top = viewport.y() + block.y() - scroll;
            if (top + block.height() <= viewport.y() || top >= viewport.bottom()) {
                continue;
            }
            for (int i = 0; i < block.lines().size(); i++) {
                int lineY = top + i * LINE_HEIGHT;
                if (block.bullet() && i == 0) {
                    graphics.drawString(font, "•", viewport.x() + block.x() - BULLET_INDENT + 1, lineY,
                            defaultBulletColor, false);
                }
                graphics.drawString(font, block.lines().get(i), viewport.x() + block.x(), lineY, block.color(), false);
            }
        }
        graphics.disableScissor();
    }

    void addWidgets(UiLayoutRect viewport, int scroll, Consumer<AbstractWidget> sink) {
        for (ButtonBlock block : buttons) {
            int top = viewport.y() + block.y() - scroll;
            if (top + block.height() <= viewport.y() || top >= viewport.bottom()) {
                continue;
            }
            ButtonSpec spec = block.spec();
            Player2NpcButtonWidget widget = new Player2NpcButtonWidget(
                    viewport.x() + block.x(), top, block.width(), block.height(),
                    spec.label(), false, spec.action())
                    .withSelected(spec.selected())
                    .withClip(viewport);
            widget.active = spec.active();
            if (spec.tooltip() != null) {
                widget.setTooltip(Tooltip.create(spec.tooltip()));
            }
            sink.accept(widget);
        }
    }
}
