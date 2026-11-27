package com.goodbird.player2npc.client.gui.telemetry;

import com.goodbird.player2npc.client.gui.Player2NpcButtonWidget;
import com.goodbird.player2npc.client.gui.Player2NpcUiTheme;
import com.goodbird.player2npc.client.gui.UiLayoutRect;
import com.goodbird.player2npc.client.gui.UiRenderCompat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Shared frame of the three Telemetry screens: a centered window with a heading, a scrolling text column built by
 * {@link TelemetryLayout}, and a footer row of buttons. Scrolling re-runs {@code init()} (widgets are clipped to
 * the column, like the hub's search results), so layout and widgets always agree.
 */
abstract class TelemetryDialogScreen extends Screen {
    private static final int MAX_WIDTH = 440;
    private static final int MAX_HEIGHT = 320;
    private static final int MARGIN = 8;
    private static final int PAD = 12;
    private static final int HEADING_HEIGHT = 24;
    private static final int FOOTER_HEIGHT = 30;
    static final int FOOTER_BUTTON_HEIGHT = 20;

    protected final Screen parent;
    private final TelemetryScroll scroll = new TelemetryScroll();
    private final Runnable changeListener = this::onEngineChanged;
    private boolean removed;
    private TelemetryLayout layout;
    private UiLayoutRect window = new UiLayoutRect(0, 0, 0, 0);
    private UiLayoutRect column = new UiLayoutRect(0, 0, 0, 0);
    private UiLayoutRect footer = new UiLayoutRect(0, 0, 0, 0);

    protected TelemetryDialogScreen(Component title, Screen parent) {
        super(title);
        this.parent = parent;
    }

    /** Fills the scrolling column. */
    protected abstract void buildContent(TelemetryLayout layout);

    /** Adds the footer buttons inside {@code footer}. */
    protected abstract void addFooter(UiLayoutRect footer);

    @Override
    protected void init() {
        super.init();
        int w = Math.min(MAX_WIDTH, Math.max(160, width - MARGIN * 2));
        int h = Math.min(MAX_HEIGHT, Math.max(120, height - MARGIN * 2));
        window = new UiLayoutRect((width - w) / 2, (height - h) / 2, w, h);
        column = new UiLayoutRect(window.x() + PAD, window.y() + HEADING_HEIGHT,
                w - PAD * 2, h - HEADING_HEIGHT - FOOTER_HEIGHT);
        footer = new UiLayoutRect(window.x() + PAD, window.bottom() - FOOTER_HEIGHT + 4,
                w - PAD * 2, FOOTER_BUTTON_HEIGHT);
        layout = new TelemetryLayout(font, column.width() - TelemetryScroll.SCROLLBAR_WIDTH - 6);
        buildContent(layout);
        scroll.update(column, layout.height());
        layout.addWidgets(column, scroll.offset(), this::addRenderableWidget);
        addFooter(footer);
        if (!removed) {
            TelemetryUiState.subscribe(changeListener);
        }
    }

    @Override
    public void added() {
        removed = false;
        super.added();
    }

    @Override
    public void removed() {
        removed = true;
        TelemetryUiState.unsubscribe(changeListener);
        super.removed();
    }

    /**
     * True only while this screen is the one on display. Async callbacks (they run on the client thread, possibly
     * after Esc, a kick or another screen replaced this one) must return before any UI change when this is false.
     */
    protected final boolean ownsDisplay() {
        return TelemetryDisplayOwner.onDisplay(removed, minecraft == null ? null : minecraft.screen, this);
    }

    protected void onEngineChanged() {
        if (ownsDisplay()) {
            rebuildWidgets();
        }
    }

    /** A footer button of {@code count} equal buttons; {@code index} counts from the left. */
    protected Player2NpcButtonWidget footerButton(UiLayoutRect area, int index, int count, Component label,
                                                  boolean primary, Runnable action) {
        int gap = 6;
        int buttonWidth = Math.min(150, Math.max(40, (area.width() - gap * (count - 1)) / count));
        int total = buttonWidth * count + gap * (count - 1);
        int x = area.x() + (area.width() - total) / 2 + index * (buttonWidth + gap);
        return new Player2NpcButtonWidget(x, area.y(), buttonWidth, area.height(), label, primary, action);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        // The window draws its own dimmed backdrop (see render); the blurred vanilla one would hide the hub.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        UiRenderCompat.fillWindow(graphics, width, height, window.x(), window.y(), window.width(), window.height());
        graphics.drawCenteredString(font, getTitle(), window.x() + window.width() / 2, window.y() + 9,
                Player2NpcUiTheme.TEXT);
        if (layout != null) {
            layout.render(graphics, column, scroll.offset(), Player2NpcUiTheme.TEXT_MUTED);
            scroll.drawScrollbar(graphics);
        }
        super.render(graphics, mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (scroll.mouseClicked(mouseX, mouseY, button)) {
            rebuildWidgets();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (scroll.mouseDragged(mouseY, button)) {
            rebuildWidgets();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (scroll.mouseReleased(button)) {
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scroll.wheel(mouseX, mouseY, scrollY)) {
            rebuildWidgets();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    /** True while a write is running; Esc and Cancel are then ignored so the result still lands on this screen. */
    protected boolean isBusy() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return !isBusy();
    }

    @Override
    public void onClose() {
        if (isBusy()) {
            return;
        }
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
