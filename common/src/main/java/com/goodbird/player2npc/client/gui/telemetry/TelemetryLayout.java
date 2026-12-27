package com.goodbird.player2npc.client.gui.telemetry;

import com.goodbird.player2npc.client.gui.Player2NpcButtonWidget;
import com.goodbird.player2npc.client.gui.UiLayoutRect;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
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
    /** Gap after a line that is part of a structured value (see {@link TelemetryText}); the last line gets a paragraph gap. */
    static final int ITEM_GAP = 2;
    static final int BUTTON_HEIGHT = 18;
    private static final int BUTTON_GAP = 4;
    /** Space around a label: the button widget keeps 4 px free at each edge. */
    private static final int LABEL_PADDING = 12;
    static final int BULLET_INDENT = 8;

    /** One button of a row; {@code width <= 0} shares the row's remaining width equally. */
    record ButtonSpec(Component label, int width, boolean selected, boolean active, Component tooltip,
                      Runnable action) {
        static ButtonSpec of(Component label, Runnable action) {
            return new ButtonSpec(label, 0, false, true, null, action);
        }
    }

    /** {@code scale} is 1 except for a larger heading, which is one line drawn through the pose stack. */
    private record TextBlock(List<FormattedCharSequence> lines, int color, int x, int y, boolean bullet,
                             float scale, int height) {
        TextBlock(List<FormattedCharSequence> lines, int color, int x, int y, boolean bullet) {
            this(lines, color, x, y, bullet, 1.0F, lines.size() * LINE_HEIGHT);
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

    /** True without a font (the self-test layout): nothing is measured or drawn. */
    boolean headless() {
        return font == null;
    }

    void paragraph(Component text, int color) {
        paragraph(text, color, PARAGRAPH_GAP);
    }

    void paragraph(Component text, int color, int gapAfter) {
        addText(text, color, 0, false, gapAfter);
    }

    void bullet(Component text, int color) {
        bullet(text, color, PARAGRAPH_GAP);
    }

    void bullet(Component text, int color, int gapAfter) {
        addText(text, color, BULLET_INDENT, true, gapAfter);
    }

    /** A bold line at the normal size (category row titles; headings inside the tab's narrow column). */
    void boldHeading(Component text, int color) {
        boldHeading(text, color, PARAGRAPH_GAP);
    }

    void boldHeading(Component text, int color, int gapAfter) {
        addText(text.copy().withStyle(ChatFormatting.BOLD), color, 0, false, gapAfter);
    }

    /** A bold heading at the larger size (owner choice O2); the normal size when it does not fit on one line. */
    void heading(Component text, int color) {
        heading(text, color, PARAGRAPH_GAP);
    }

    void heading(Component text, int color, int gapAfter) {
        Component bold = text.copy().withStyle(ChatFormatting.BOLD);
        if (font != null) {
            float scale = headingScale();
            List<FormattedCharSequence> lines = font.split(bold, Math.max(20, Math.round(width / scale)));
            if (scale > 1.0F && lines.size() == 1) {
                TextBlock block = new TextBlock(lines, color, 0, cursor, false, scale,
                        (int) Math.ceil(LINE_HEIGHT * scale));
                texts.add(block);
                cursor += block.height() + gapAfter;
                return;
            }
        }
        addText(bold, color, 0, false, gapAfter);
    }

    /**
     * The factor for larger headings, {@code (g + 1) / g} for the current GUI scale {@code g}: 1.5 at scale 2,
     * 1.33 at 3, 1.25 at 4. The font is made of pixels, so these factors land on whole screen pixels.
     */
    static float headingScale() {
        double guiScale = Minecraft.getInstance().getWindow().getGuiScale();
        return guiScale < 1.0 ? 1.0F : (float) ((guiScale + 1.0) / guiScale);
    }

    private void addText(Component text, int color, int indent, boolean bullet, int gapAfter) {
        if (font == null) {
            // Headless (self-test): no measuring, one line per paragraph; anchors and their order stay real.
            cursor += LINE_HEIGHT + gapAfter;
            return;
        }
        List<FormattedCharSequence> lines = font.split(text, Math.max(20, width - indent));
        if (lines.isEmpty()) {
            return;
        }
        TextBlock block = new TextBlock(lines, color, indent, cursor, bullet);
        texts.add(block);
        cursor += block.height() + gapAfter;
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

    /** The width a label needs, at least {@code min}, at most what is left of the row beside {@code besides} pixels. */
    int buttonWidth(Component label, int min, int besides) {
        int wanted = font == null ? min : Math.max(min, font.width(label) + LABEL_PADDING);
        return Math.max(24, Math.min(wanted, width - besides - BUTTON_GAP));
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

    /** For callers that still pass a bullet colour: each bullet is drawn in its own block's colour. */
    void render(GuiGraphics graphics, UiLayoutRect viewport, int scroll, int defaultBulletColor) {
        render(graphics, viewport, scroll);
    }

    void render(GuiGraphics graphics, UiLayoutRect viewport, int scroll) {
        graphics.enableScissor(viewport.x(), viewport.y(), viewport.right(), viewport.bottom());
        for (TextBlock block : texts) {
            int top = viewport.y() + block.y() - scroll;
            if (top + block.height() <= viewport.y() || top >= viewport.bottom()) {
                continue;
            }
            if (block.scale() != 1.0F) {
                graphics.pose().pushPose();
                graphics.pose().translate((float) (viewport.x() + block.x()), (float) top, 0.0F);
                graphics.pose().scale(block.scale(), block.scale(), 1.0F);
                graphics.drawString(font, block.lines().get(0), 0, 0, block.color(), false);
                graphics.pose().popPose();
                continue;
            }
            for (int i = 0; i < block.lines().size(); i++) {
                int lineY = top + i * LINE_HEIGHT;
                if (block.bullet() && i == 0) {
                    graphics.drawString(font, "•", viewport.x() + block.x() - BULLET_INDENT + 1, lineY,
                            block.color(), false);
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
