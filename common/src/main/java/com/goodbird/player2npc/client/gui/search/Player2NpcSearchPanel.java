package com.goodbird.player2npc.client.gui.search;

import com.goodbird.player2npc.client.gui.Player2NpcButtonWidget;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.Player2NpcUiTheme;
import com.goodbird.player2npc.client.gui.UiLayoutRect;
import com.goodbird.player2npc.client.gui.UiRenderCompat;
import com.goodbird.player2npc.client.gui.settings.Player2NpcTextInputWidget;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

/** Localized, virtualized configuration search hosted by the Player2NPC Hub. */
public final class Player2NpcSearchPanel {
    private static final int SEARCH_MAX_LENGTH = 128;
    private static final int INPUT_HEIGHT = 18;
    private static final int RESULT_HEIGHT = 22;
    private static final int RESULT_GAP = 3;
    private static final int SCROLLBAR_WIDTH = 4;
    private static final int WHEEL_STEP = 36;
    private static final int TEXT_LINE_HEIGHT = 10;

    private final Font font;
    private final Consumer<GuiSearchEntry> openResult;
    private final Runnable requestWidgetRebuild;
    private UiLayoutRect bounds = new UiLayoutRect(0, 0, 0, 0);
    private Player2NpcTextInputWidget queryInput;
    private String query = "";
    private List<GuiSearchEntry> filteredEntries = List.of();
    private String filteredLanguage = "";
    private boolean filterDirty = true;
    private int queryCursor;
    private int scroll;
    private boolean restoreQueryFocus;
    private boolean widgetReferencesPrepared;
    private boolean draggingScrollbar;
    private int scrollbarGrabOffset;
    private boolean rebuildQueued;

    public Player2NpcSearchPanel(
            Font font,
            Consumer<GuiSearchEntry> openResult,
            Runnable requestWidgetRebuild) {
        this.font = Objects.requireNonNull(font, "font");
        this.openResult = Objects.requireNonNull(openResult, "openResult");
        this.requestWidgetRebuild = Objects.requireNonNull(requestWidgetRebuild, "requestWidgetRebuild");
    }

    public void updateContext(UiLayoutRect bounds) {
        this.bounds = bounds == null ? new UiLayoutRect(0, 0, 0, 0) : bounds;
        clampScroll();
    }

    /** Captures search focus before the host clears its widget collection. */
    public void clearWidgetReferences() {
        if (queryInput != null) {
            restoreQueryFocus = queryInput.isFocused();
            queryCursor = queryInput.getCursorPosition();
        }
        queryInput = null;
        filterDirty = true;
        widgetReferencesPrepared = true;
    }

    /** Registers the persistent search input and only result rows intersecting the viewport. */
    public void buildWidgets(
            Consumer<AbstractWidget> addWidget,
            Consumer<AbstractWidget> focusWidget) {
        Objects.requireNonNull(addWidget, "addWidget");
        Objects.requireNonNull(focusWidget, "focusWidget");
        if (!widgetReferencesPrepared) {
            clearWidgetReferences();
        }
        widgetReferencesPrepared = false;
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }

        UiLayoutRect input = inputRect();
        queryInput = new Player2NpcTextInputWidget(
                font,
                input.x(),
                input.y(),
                input.width(),
                input.height(),
                SEARCH_MAX_LENGTH,
                Component.translatable("screen.player2npc.ui.search.placeholder"),
                this::updateQuery)
                .withClip(bounds);
        queryInput.setHint(Component.translatable("screen.player2npc.ui.search.placeholder"));
        queryInput.setDraftValue(query);
        queryCursor = clamp(queryCursor, 0, query.length());
        queryInput.setCursorPosition(queryCursor);
        queryInput.setHighlightPos(queryCursor);
        addWidget.accept(queryInput);
        if (restoreQueryFocus) {
            focusWidget.accept(queryInput);
            restoreQueryFocus = false;
        }

        List<GuiSearchEntry> entries = filteredEntries();
        UiLayoutRect viewport = resultsViewport();
        clampScroll(entries.size(), viewport);
        if (viewport.width() <= 0 || viewport.height() <= 0) {
            return;
        }
        int buttonWidth = Math.max(1, viewport.width() - SCROLLBAR_WIDTH - 6);
        for (int index = 0; index < entries.size(); index++) {
            GuiSearchEntry entry = entries.get(index);
            UiLayoutRect row = resultRect(viewport, index);
            if (!intersects(row, viewport)) {
                continue;
            }
            Player2NpcTab destination = Player2NpcTab.fromWireName(entry.tabWireName());
            Component label = Component.translatable(
                    "screen.player2npc.ui.search.result",
                    Component.translatable(entry.titleKey()),
                    Component.translatable(destination.translationKey()));
            addWidget.accept(new Player2NpcButtonWidget(
                    row.x(),
                    row.y(),
                    buttonWidth,
                    row.height(),
                    label,
                    false,
                    () -> openResult.accept(entry))
                    .withClip(viewport));
        }
    }

    public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }

        int textWidth = Math.max(1, bounds.width() - SCROLLBAR_WIDTH - 4);
        graphics.drawString(
                font,
                Component.translatable("screen.player2npc.ui.search.title"),
                bounds.x(),
                bounds.y(),
                Player2NpcUiTheme.TEXT,
                false);
        int bodyY = bounds.y() + TEXT_LINE_HEIGHT + 3;
        for (var line : bodyLines(textWidth)) {
            graphics.drawString(font, line, bounds.x(), bodyY, Player2NpcUiTheme.TEXT_MUTED, false);
            bodyY += TEXT_LINE_HEIGHT;
        }

        List<GuiSearchEntry> entries = filteredEntries();
        UiLayoutRect viewport = resultsViewport();
        clampScroll(entries.size(), viewport);
        graphics.drawString(
                font,
                Component.translatable("screen.player2npc.ui.search.result_count", entries.size()),
                bounds.x(),
                countY(),
                Player2NpcUiTheme.TEXT_MUTED,
                false);
        if (entries.isEmpty() && viewport.height() > 0) {
            graphics.drawCenteredString(
                    font,
                    Component.translatable("screen.player2npc.ui.search.no_results"),
                    viewport.x() + viewport.width() / 2,
                    viewport.y() + Math.max(0, (viewport.height() - TEXT_LINE_HEIGHT) / 2),
                    Player2NpcUiTheme.TEXT_DIM);
        }
        UiRenderCompat.drawScrollbar(
                graphics,
                viewport.right() - SCROLLBAR_WIDTH,
                viewport.y(),
                viewport.height(),
                contentHeight(entries.size()),
                viewport.height(),
                scroll);
    }

    public boolean isInputFocused() {
        return queryInput != null && queryInput.isFocused();
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        UiLayoutRect viewport = resultsViewport();
        int maxScroll = maxScroll(filteredEntries().size(), viewport);
        if (maxScroll <= 0) {
            return false;
        }
        UiLayoutRect track = scrollbarTrack(viewport);
        if (!isInside(track, mouseX, mouseY)) {
            return false;
        }
        UiLayoutRect thumb = scrollbarThumb(viewport);
        draggingScrollbar = true;
        scrollbarGrabOffset = isInside(thumb, mouseX, mouseY)
                ? (int) Math.round(mouseY - thumb.y())
                : thumb.height() / 2;
        updateScrollFromThumb(mouseY);
        return true;
    }

    public boolean mouseDragged(
            double mouseX,
            double mouseY,
            int button,
            double dragX,
            double dragY) {
        if (button != 0 || !draggingScrollbar) {
            return false;
        }
        updateScrollFromThumb(mouseY);
        return true;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button != 0 || !draggingScrollbar) {
            return false;
        }
        draggingScrollbar = false;
        return true;
    }

    /** Minecraft 1.21.x scrolling signature. */
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return scroll(mouseX, mouseY, scrollY);
    }

    /** Minecraft 1.20.x scrolling signature. */
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        return scroll(mouseX, mouseY, delta);
    }

    private void updateQuery(String value) {
        String next = value == null ? "" : value;
        if (next.equals(query)) {
            return;
        }
        query = next;
        filterDirty = true;
        scroll = 0;
        draggingScrollbar = false;
        scheduleWidgetRebuild();
    }

    private boolean scroll(double mouseX, double mouseY, double delta) {
        if (delta == 0.0D) {
            return false;
        }
        UiLayoutRect viewport = resultsViewport();
        if (!isInside(viewport, mouseX, mouseY)) {
            return false;
        }
        int maximum = maxScroll(filteredEntries().size(), viewport);
        if (maximum <= 0) {
            return false;
        }
        int amount = (int) Math.round(delta * WHEEL_STEP);
        if (amount == 0) {
            amount = delta > 0.0D ? 1 : -1;
        }
        int next = clamp(scroll - amount, 0, maximum);
        if (next != scroll) {
            scroll = next;
            requestWidgetRebuild.run();
        }
        return true;
    }

    private List<GuiSearchEntry> filteredEntries() {
        String language = Minecraft.getInstance().getLanguageManager().getSelected();
        if (filterDirty || !language.equals(filteredLanguage)) {
            filteredEntries = GuiSearchCatalog.filter(
                    query,
                    key -> Component.translatable(key).getString());
            filteredLanguage = language;
            filterDirty = false;
        }
        return filteredEntries;
    }

    private List<net.minecraft.util.FormattedCharSequence> bodyLines(int width) {
        return font.split(Component.translatable("screen.player2npc.ui.search.body"), width);
    }

    private UiLayoutRect inputRect() {
        int textWidth = Math.max(1, bounds.width() - SCROLLBAR_WIDTH - 4);
        int bodyHeight = bodyLines(textWidth).size() * TEXT_LINE_HEIGHT;
        int y = bounds.y() + TEXT_LINE_HEIGHT + 3 + bodyHeight + 6;
        return new UiLayoutRect(
                bounds.x(),
                y,
                Math.max(1, bounds.width() - SCROLLBAR_WIDTH - 4),
                INPUT_HEIGHT);
    }

    private int countY() {
        return inputRect().bottom() + 5;
    }

    private UiLayoutRect resultsViewport() {
        int y = countY() + TEXT_LINE_HEIGHT + 4;
        return new UiLayoutRect(
                bounds.x(),
                y,
                Math.max(0, bounds.width()),
                Math.max(0, bounds.bottom() - y));
    }

    private UiLayoutRect resultRect(UiLayoutRect viewport, int index) {
        return new UiLayoutRect(
                viewport.x() + 2,
                viewport.y() + index * (RESULT_HEIGHT + RESULT_GAP) - scroll,
                Math.max(1, viewport.width() - SCROLLBAR_WIDTH - 6),
                RESULT_HEIGHT);
    }

    private int contentHeight(int resultCount) {
        return Math.max(0, resultCount * (RESULT_HEIGHT + RESULT_GAP) - RESULT_GAP);
    }

    private int maxScroll(int resultCount, UiLayoutRect viewport) {
        return Math.max(0, contentHeight(resultCount) - viewport.height());
    }

    private void clampScroll() {
        UiLayoutRect viewport = resultsViewport();
        clampScroll(filteredEntries().size(), viewport);
    }

    private void clampScroll(int resultCount, UiLayoutRect viewport) {
        scroll = clamp(scroll, 0, maxScroll(resultCount, viewport));
    }

    private UiLayoutRect scrollbarTrack(UiLayoutRect viewport) {
        return new UiLayoutRect(
                viewport.right() - SCROLLBAR_WIDTH,
                viewport.y(),
                SCROLLBAR_WIDTH,
                viewport.height());
    }

    private UiLayoutRect scrollbarThumb(UiLayoutRect viewport) {
        UiLayoutRect track = scrollbarTrack(viewport);
        int contentHeight = contentHeight(filteredEntries().size());
        if (contentHeight <= viewport.height() || viewport.height() <= 0) {
            return new UiLayoutRect(track.x(), track.y(), track.width(), 0);
        }
        int thumbHeight = Math.max(12, track.height() * viewport.height() / contentHeight);
        int maximum = Math.max(1, contentHeight - viewport.height());
        int thumbTravel = Math.max(1, track.height() - thumbHeight);
        int thumbY = track.y() + (int) ((long) thumbTravel * scroll / maximum);
        return new UiLayoutRect(track.x(), thumbY, track.width(), thumbHeight);
    }

    private void updateScrollFromThumb(double mouseY) {
        UiLayoutRect viewport = resultsViewport();
        UiLayoutRect track = scrollbarTrack(viewport);
        int maximum = maxScroll(filteredEntries().size(), viewport);
        if (maximum <= 0) {
            scroll = 0;
            return;
        }
        int thumbHeight = scrollbarThumb(viewport).height();
        int thumbTravel = Math.max(1, track.height() - thumbHeight);
        int thumbTop = clamp(
                (int) Math.round(mouseY) - scrollbarGrabOffset,
                track.y(),
                track.y() + thumbTravel);
        int next = clamp(
                (int) Math.round((double) (thumbTop - track.y()) * maximum / thumbTravel),
                0,
                maximum);
        if (next != scroll) {
            scroll = next;
            requestWidgetRebuild.run();
        }
    }

    private void scheduleWidgetRebuild() {
        if (rebuildQueued) {
            return;
        }
        rebuildQueued = true;
        Minecraft.getInstance().execute(() -> {
            rebuildQueued = false;
            requestWidgetRebuild.run();
        });
    }

    private static boolean intersects(UiLayoutRect first, UiLayoutRect second) {
        return first.right() > second.x()
                && first.x() < second.right()
                && first.bottom() > second.y()
                && first.y() < second.bottom();
    }

    private static boolean isInside(UiLayoutRect rect, double x, double y) {
        return rect.width() > 0 && rect.height() > 0
                && x >= rect.x() && x < rect.right()
                && y >= rect.y() && y < rect.bottom();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }
}
