package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.client.gui.Player2NpcButtonWidget;
import com.goodbird.player2npc.client.gui.Player2NpcToggleWidget;
import com.goodbird.player2npc.client.gui.Player2NpcUiTheme;
import com.goodbird.player2npc.client.gui.UiLayoutRect;
import com.goodbird.player2npc.client.gui.UiRenderCompat;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryGuideChoices;
import com.goodbird.player2npc.companion.onboarding.OnboardingFields;
import com.goodbird.player2npc.companion.onboarding.OnboardingPage;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.CommonInputs;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** One object for all pages, including Details/link-prompt returns and resizes. */
public final class OnboardingScreen extends Screen implements OnboardingPages.Context {
    private record TextLine(int y, FormattedCharSequence text, int color, int indent, boolean bullet) { }
    private record Header(List<FormattedCharSequence> titleLines, List<FormattedCharSequence> pageLines,
                          int pageWidth, boolean enlarged, boolean stackedPage, float scale, int height) { }
    private record FixedLine(int x, int y, FormattedCharSequence text) { }
    private record Control(String id, AbstractWidget widget, int left, int top, int height, boolean inColumn) { }
    private final OnboardingClient owner;
    private final TelemetryGuideChoices data = new TelemetryGuideChoices();
    private final Runnable dataChanged = this::refresh;
    private final List<TextLine> lines = new ArrayList<>();
    private final List<Control> controls = new ArrayList<>();
    private final List<FixedLine> fixedLines = new ArrayList<>();
    /** The fields of the page on screen, by their control's id. */
    private final Map<String, OnboardingNumberField> numberFields = new HashMap<>();
    private final OnboardingNavigation navigation = new OnboardingNavigation();
    private final OnboardingNarration.Changes narrationChanges = new OnboardingNarration.Changes();
    private OnboardingNarration narration;
    private OnboardingNavigation.Focus rebuildingFocus;
    private int builtPage;
    private OnboardingLayout layout;
    private Header header;
    private int contentHeight;
    private boolean building;
    private boolean subscribed;
    private boolean refreshNeeded;

    OnboardingScreen(OnboardingClient owner) {
        super(OnboardingPages.text("title"));
        this.owner = owner;
    }
    @Override public OnboardingFlow flow() { return owner.flow; }
    @Override public OnboardingControls controls() { return owner.controls; }
    @Override public OnboardingLimits limits() { return owner.limits; }
    @Override public boolean hostsWorld() { return Minecraft.getInstance().hasSingleplayerServer(); }
    @Override public OnboardingConnectionProbe probe() { return owner.probe; }
    @Override public TelemetryGuideChoices data() { return data; }
    @Override public long tickNow() { return owner.ticks; }
    @Override public void openDetails(TelemetryGuideChoices.Row row) { data.openDetails(this, row.category()); }
    boolean ownsDisplay() { return minecraft != null && minecraft.screen == this && minecraft.getOverlay() == null; }

    @Override
    protected void init() {
        building = true;
        try {
            OnboardingNavigation.Focus oldFocus = rebuildingFocus != null ? rebuildingFocus : focusedControl();
            rebuildingFocus = null;
            boolean firstNarration = narration == null;
            lines.clear(); controls.clear(); fixedLines.clear();
            if (builtPage != flow().page()) numberFields.clear();
            boolean dataPage = OnboardingPage.DATA.is(flow().page());
            int columnWidth = OnboardingLayout.at(width, height, 0).columnWidth();
            header = measureHeader(columnWidth, flow().page());
            int buttonWidth = Math.min(110, (columnWidth - 8) / 2);
            boolean saving = dataPage && data.saving();
            Component waiting = Component.translatable(OnboardingPages.UI + "state.loading");
            Component backReason = saving || flow().finishing() ? waiting : null;
            Component nextReason = backReason != null ? backReason
                    : OnboardingPage.CONNECT.is(flow().page()) && !probe().connected() ? OnboardingPages.text("connect.next_locked") : null;
            int rejectButtonHeight = buttonHeight(OnboardingPages.text("data.reject_all"), columnWidth);
            int rejectHeight = dataPage ? rejectButtonHeight + 4 + (saving ? reasonHeight(waiting, columnWidth) : 0) : 0;
            layout = OnboardingLayout.at(width, height, rejectHeight,
                    Math.max(reasonHeight(backReason, buttonWidth), reasonHeight(nextReason, buttonWidth)), header.height());
            contentHeight = 0;
            OnboardingPages.Column column = new OnboardingPages.Column() {
                @Override public void text(Component text) { addText(text); }
                @Override public void heading(Component text) { addText(text.copy().withStyle(ChatFormatting.BOLD), Player2NpcUiTheme.TEXT, 0, false, 5); }
                @Override public void intro(Component text) { addText(text, Player2NpcUiTheme.TEXT, 0, false, 5); }
                @Override public void bullet(Component text) { addText(text, Player2NpcUiTheme.TEXT_MUTED, 8, true, 2); }
                @Override public void warning(Component text) { addText(text, Player2NpcUiTheme.WARN, 0, false, 5); }
                @Override public void assurance(Component text) { addText(text, Player2NpcUiTheme.TEXT, 0, false, 5); }
                @Override public void status(Component text, boolean connected, boolean checking) {
                    addText(text, connected ? Player2NpcUiTheme.GOOD : checking ? Player2NpcUiTheme.TEXT_MUTED
                            : Player2NpcUiTheme.WARN, 0, false, 5);
                }
                @Override public void gap(int pixels) { contentHeight += Math.max(0, pixels); }
                @Override public void button(String id, Component title, boolean active, Runnable action) {
                    int h = buttonHeight(title, layout.columnWidth() - 6);
                    addControl(id, new WrappedButton(0, 0, layout.columnWidth() - 6, h, title, true, action), active, h);
                }
                @Override public void toggle(String id, Component title, boolean on, boolean active, Component unknown, Runnable action) {
                    heading(title);
                    var toggle = new Player2NpcToggleWidget(0, 0, 42, 20, title, on, action);
                    if (unknown != null) toggle.withNarratedState(unknown);
                    addControl(id, toggle, active, 20);
                }
                @Override public void number(String id, Component title, Component saved, String shown, Component empty,
                                             Consumer<String> typed, Runnable save) {
                    int available = layout.columnWidth() - 6;
                    Component saveTitle = Component.translatable(OnboardingPages.UI + "action.save");
                    int saveWidth = OnboardingLayout.saveWidth(available, font.width(saveTitle));
                    int fieldWidth = OnboardingLayout.fieldWidth(available, saveWidth);
                    var field = numberFields.computeIfAbsent(id, ignored -> new OnboardingNumberField(font, fieldWidth, title));
                    field.setWidth(fieldWidth);
                    field.show(title, shown, empty, typed, save);
                    addControl(id, field, true, 0, 20, false);
                    addControl(OnboardingPages.saveId(id), new Player2NpcButtonWidget(0, 0, saveWidth, 20, saveTitle, true, save),
                            true, fieldWidth + OnboardingLayout.ROW_GAP, 20, true);
                }
                @Override public void live(String id, Component text, boolean problem) {
                    addText(text, problem ? Player2NpcUiTheme.WARN : Player2NpcUiTheme.TEXT, 0, false, 5);
                }
            };
            narration = new OnboardingNarration(flow().page(), column);
            OnboardingPages.build(this, narration);
            // At small GUI sizes the hint belongs in the column, never between clipped footer buttons.
            narration.gap(8);
            narration.text(OnboardingPages.text("escape_hint"));
            if (dataPage) {
                var reject = new WrappedButton(layout.columnX(), layout.rejectY(), layout.columnWidth(),
                        rejectButtonHeight, OnboardingPages.text("data.reject_all"), false, () -> {
                    data.turnAllOff(goOn -> { if (goOn) next(); refresh(); });
                    refresh();
                });
                reject.active = !data.saving();
                addRenderableWidget(reject);
                controls.add(new Control("reject", reject, 0, 0, reject.getHeight(), false));
                narration.control("reject", reject.getMessage());
                if (saving) fixedReason("reject", waiting, layout.columnX(), layout.rejectY() + reject.getHeight() + 2, layout.columnWidth());
            }
            if (flow().hasBack()) footer("back", layout.columnX(), buttonWidth, Component.translatable(
                    OnboardingPages.UI + "action.back"), backReason, this::back);
            footer("next", layout.columnX() + layout.columnWidth() - buttonWidth, buttonWidth,
                    OnboardingPages.text(flow().lastPage() ? "finish" : "next"),
                    nextReason, () -> {
                        if (flow().lastPage()) owner.finish(); else next();
                    });
            position();
            int restored = OnboardingNavigation.restore(oldFocus, flow().page(), controls.stream().map(Control::id).toList(),
                    controls.stream().map(c -> c.widget().active).toList());
            setFocused(restored < 0 ? null : controls.get(restored).widget());
            builtPage = flow().page();
            if (firstNarration) narrationChanges.update(getNarrationMessage());
            if (!subscribed) { data.subscribe(dataChanged); subscribed = true; }
        } finally { building = false; }
    }
    // Vanilla chooses the first setting on keyboard input; page changes deliberately have no initial focus.
    @Override protected void setInitialFocus() { }
    @Override protected void rebuildWidgets() {
        rebuildingFocus = focusedControl();
        try { super.rebuildWidgets(); }
        finally { rebuildingFocus = null; }
    }
    private OnboardingNavigation.Focus focusedControl() {
        for (int i = 0; i < controls.size(); i++) {
            if (controls.get(i).widget() == getFocused()) return new OnboardingNavigation.Focus(builtPage, i, controls.get(i).id());
        }
        return null;
    }
    private int reasonHeight(Component reason, int width) {
        return reason == null ? 0 : font.split(reason, Math.max(1, width - 6)).size() * 10 + 4;
    }
    private Header measureHeader(int columnWidth, int pageNumber) {
        Component title = OnboardingPages.text(OnboardingPages.title(pageNumber)).copy().withStyle(ChatFormatting.BOLD);
        Component page = OnboardingPages.text("page", pageNumber, OnboardingPage.LAST);
        int pageWidth = Math.min(columnWidth / 2, font.width(page));
        int titleWidth = Math.max(1, columnWidth - pageWidth - 8);
        double guiScale = Minecraft.getInstance().getWindow().getGuiScale();
        float scale = guiScale < 1.0 ? 1.0F : (float) ((guiScale + 1.0) / guiScale);
        List<FormattedCharSequence> enlarged = font.split(title, Math.max(1, Math.round(titleWidth / scale)));
        List<FormattedCharSequence> pageLines = font.split(page, Math.max(1, pageWidth));
        if (scale > 1.0F && enlarged.size() == 1 && pageLines.size() <= 2) {
            return new Header(enlarged, pageLines, pageWidth, true, false, scale, 24);
        }
        List<FormattedCharSequence> normal = font.split(title, titleWidth);
        if (normal.size() <= 2 && pageLines.size() <= 2) {
            return new Header(normal, pageLines, pageWidth, false, false, 1.0F, 24);
        }
        List<FormattedCharSequence> fullTitle = font.split(title, columnWidth);
        List<FormattedCharSequence> fullPage = font.split(page, columnWidth);
        int height = OnboardingLayout.stackedHeaderHeight(fullTitle.size(), fullPage.size());
        return new Header(fullTitle, fullPage, columnWidth, false, true, 1.0F, height);
    }
    private void fixedReason(String id, Component reason, int x, int y, int width) {
        narration.describe(id, reason);
        for (var line : font.split(reason, Math.max(1, width - 6))) {
            fixedLines.add(new FixedLine(x, y, line)); y += 10;
        }
    }
    private int buttonHeight(Component title, int width) {
        return Math.max(20, font.split(title, Math.max(1, width - 12)).size() * 10 + 8);
    }
    private void footer(String id, int x, int width, Component title, Component reason, Runnable action) {
        var button = new Player2NpcButtonWidget(x, layout.footerY(), width, 20, title, true, action);
        button.active = reason == null;
        addRenderableWidget(button);
        controls.add(new Control(id, button, 0, 0, 20, false));
        narration.control(id, title);
        if (reason != null) fixedReason(id, reason, x, layout.footerY() + 22, width);
    }
    private void addText(Component text) {
        addText(text, Player2NpcUiTheme.TEXT_MUTED, 0, false, 5);
    }
    static boolean bulletMarkerForLine(boolean bullet, int lineIndex) { return bullet && lineIndex == 0; }
    private void addText(Component text, int color, int indent, boolean bullet, int gapAfter) {
        int available = layout.textWidth(indent);
        int lineIndex = 0;
        for (var line : font.split(text, available)) {
            lines.add(new TextLine(contentHeight, line, color, indent, bulletMarkerForLine(bullet, lineIndex++)));
            contentHeight += 10;
        }
        contentHeight += gapAfter;
    }
    private void addControl(String id, AbstractWidget widget, boolean active, int height) {
        addControl(id, widget, active, 0, height, true);
    }
    private void addControl(String id, AbstractWidget widget, boolean active, int left, int height, boolean endsRow) {
        widget.active = active;
        addRenderableWidget(widget);
        controls.add(new Control(id, widget, left, contentHeight, height, true));
        if (endsRow) contentHeight += height + 6;
    }
    private int scroll() { return navigation.scroll(flow().page()); }
    private void position() {
        navigation.scroll(flow().page(), OnboardingLayout.clampScroll(scroll(), contentHeight, layout.columnHeight()));
        var clip = new UiLayoutRect(layout.columnX(), layout.columnY(), layout.columnWidth(), layout.columnHeight());
        for (Control control : controls) {
            if (!control.inColumn()) continue;
            var widget = control.widget();
            widget.setX(layout.columnX() + control.left()); widget.setY(layout.columnY() + control.top() - scroll());
            widget.visible = widget.getY() + control.height() > layout.columnY()
                    && widget.getY() < layout.columnY() + layout.columnHeight();
            if (widget instanceof Player2NpcToggleWidget toggle) toggle.withClip(clip);
            if (widget instanceof Player2NpcButtonWidget button) button.withClip(clip);
            if (widget instanceof OnboardingNumberField field) field.withClip(clip);
        }
    }
    @Override public void refresh() { refreshNeeded = true; }
    @Override public void tick() {
        if (refreshNeeded && !building && ownsDisplay()) {
            refreshNeeded = false;
            rebuildWidgets();
            if (narrationChanges.update(getNarrationMessage())) triggerImmediateNarration(true);
        }
    }
    private void next() {
        if (!owner.current(this)) return;
        if (flow().next(probe().connected(), OnboardingPage.DATA.is(flow().page()) && data.saving())) changedPage();
    }
    private void back() {
        if (!owner.current(this)) return;
        if (flow().back(OnboardingPage.DATA.is(flow().page()) && data.saving())) changedPage();
    }
    private void changedPage() {
        limits().leave(owner.ticks);
        owner.send(OnboardingFields.PAGE, flow().page());
        owner.pageOpened(); refresh();
    }
    private void focus(Control control) {
        if (control.inColumn()) {
            navigation.scroll(flow().page(), OnboardingLayout.reveal(scroll(), control.top(), control.height(), layout.columnHeight()));
            position();
        }
        setFocused(control.widget());
    }
    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (CommonInputs.selected(key) && !navigation.press(key)) return true;
        if (key == 256) return super.keyPressed(key, scanCode, modifiers);
        if (builtPage != flow().page()) return true;
        if (key == 258 || key == 264 || key == 265) {
            var targets = controls.stream().filter(c -> c.widget().active).toList();
            if (targets.isEmpty()) return true;
            int current = -1;
            for (int i = 0; i < targets.size(); i++) if (targets.get(i).widget() == getFocused()) current = i;
            int direction = key == 265 || key == 258 && hasShiftDown() ? -1 : 1;
            int index = current < 0 ? (direction == 1 ? 0 : targets.size() - 1)
                    : Math.floorMod(current + direction, targets.size());
            focus(targets.get(index));
            return true;
        }
        // Home and End move the cursor while the player is in a field.
        boolean typing = getFocused() instanceof OnboardingNumberField;
        if (key == 266 || key == 267 || !typing && (key == 268 || key == 269)) {
            navigation.scroll(flow().page(), key == 268 ? 0 : key == 269 ? contentHeight
                    : scroll() + (key == 266 ? -1 : 1) * Math.max(10, layout.columnHeight() - 20));
            position(); return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }
    /** The old page's field still has the focus until the new page is built. */
    @Override public boolean charTyped(char typed, int modifiers) {
        return builtPage != flow().page() || super.charTyped(typed, modifiers);
    }
    @Override public boolean keyReleased(int key, int scanCode, int modifiers) {
        navigation.release(key);
        return super.keyReleased(key, scanCode, modifiers);
    }
    @Override public boolean mouseClicked(double x, double y, int button) {
        return builtPage != flow().page() || super.mouseClicked(x, y, button);
    }
    @Override public Component getNarrationMessage() {
        return narration == null ? super.getNarrationMessage() : narration.message();
    }
    @Override protected void updateNarratedWidget(NarrationElementOutput output) {
        super.updateNarratedWidget(output);
        var focused = focusedControl();
        if (narration != null && focused != null) narration.narrateExplanation(focused.id(), output);
    }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (builtPage != flow().page()) return true;
        if (x >= layout.columnX() && x < layout.columnX() + layout.columnWidth()
                && y >= layout.columnY() && y < layout.columnY() + layout.columnHeight()) {
            navigation.scroll(flow().page(), scroll() - (int) (dy * 24)); position(); return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }
    @Override public void added() {
        super.added(); owner.added();
        long window = Minecraft.getInstance().getWindow().getWindow();
        navigation.shown(key -> InputConstants.isKeyDown(window, key));
    }
    @Override public void removed() {
        openingFailed();
        super.removed();
    }
    void openingFailed() {
        probe().stop();
        if (subscribed) { data.unsubscribe(dataChanged); subscribed = false; }
    }
    @Override public void onClose() {
        onClose(flow(), owner::send, () -> { if (minecraft != null && minecraft.screen == this) minecraft.setScreen(null); });
    }
    /** The same close owner also handles a constructor failure, when no screen object exists yet. */
    static void onClose(OnboardingFlow flow, BiConsumer<String, Integer> send, Runnable dismiss) {
        onClose(flow, send, dismiss, false);
    }
    static void onClose(OnboardingFlow flow, BiConsumer<String, Integer> send, Runnable dismiss, boolean openingFailure) {
        if (openingFailure) {
            if (flow.state() == OnboardingFlow.State.CLOSED || flow.state() == OnboardingFlow.State.IDLE) return;
            flow.openingFailed();
        } else if (!flow.close()) return;
        try { send.accept(OnboardingFields.CLOSED, flow.page()); }
        finally { dismiss.run(); }
    }
    @Override public boolean shouldCloseOnEsc() { return !flow().finishing(); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        // The guide draws its own dimmed backdrop; vanilla's blurred background hides the dialog.
    }
    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        UiRenderCompat.fillWindow(graphics, width, height, layout.x(), layout.y(), layout.width(), layout.height());
        if (header.enlarged()) {
            graphics.pose().pushPose();
            graphics.pose().translate((float) layout.columnX(), (float) (layout.y() + 3), 0.0F);
            graphics.pose().scale(header.scale(), header.scale(), 1.0F);
            graphics.drawString(font, header.titleLines().get(0), 0, 0, Player2NpcUiTheme.TEXT, false);
            graphics.pose().popPose();
        } else {
            for (int i = 0; i < header.titleLines().size(); i++) {
                graphics.drawString(font, header.titleLines().get(i), layout.columnX(), layout.y() + 3 + i * 10, Player2NpcUiTheme.TEXT);
            }
        }
        int pageY = layout.y() + 3 + (header.stackedPage() ? header.titleLines().size() * 10 : 0);
        for (int i = 0; i < header.pageLines().size(); i++) {
            graphics.drawString(font, header.pageLines().get(i), layout.columnX() + layout.columnWidth() - header.pageWidth(),
                    pageY + i * 10, Player2NpcUiTheme.TEXT_MUTED);
        }
        graphics.enableScissor(layout.columnX(), layout.columnY(), layout.columnX() + layout.columnWidth(), layout.columnY() + layout.columnHeight());
        for (TextLine line : lines) {
            int y = layout.columnY() + line.y() - scroll();
            if (y + 10 > layout.columnY() && y < layout.columnY() + layout.columnHeight()) {
                if (line.bullet()) {
                    graphics.drawString(font, "•", layout.columnX() + line.indent() - 7, y, line.color(), false);
                }
                graphics.drawString(font, line.text(), layout.columnX() + line.indent(), y, line.color());
            }
        }
        graphics.disableScissor();
        for (FixedLine line : fixedLines) graphics.drawString(font, line.text(), line.x(), line.y(), Player2NpcUiTheme.TEXT_MUTED);
        if (contentHeight > layout.columnHeight()) {
            int h = Math.max(8, layout.columnHeight() * layout.columnHeight() / contentHeight);
            int y = layout.columnY() + (layout.columnHeight() - h) * scroll() / (contentHeight - layout.columnHeight());
            graphics.fill(layout.columnX() + layout.columnWidth() - 3, y, layout.columnX() + layout.columnWidth(), y + h, Player2NpcUiTheme.TEXT_MUTED);
        }
        super.render(graphics, mouseX, mouseY, delta);
    }
    /** Full wrapped labels, including the full-width rejection action, remain readable with longer languages. */
    private final class WrappedButton extends Player2NpcButtonWidget {
        private final boolean inColumn;
        WrappedButton(int x, int y, int w, int h, Component title, boolean inColumn, Runnable action) {
            super(x, y, w, h, title, false, action); this.inColumn = inColumn;
        }
        @Override protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
            if (inColumn) graphics.enableScissor(layout.columnX(), layout.columnY(), layout.columnX() + layout.columnWidth(), layout.columnY() + layout.columnHeight());
            UiRenderCompat.drawButton(graphics, getX(), getY(), getWidth(), getHeight(), active, isHoveredOrFocused(), false);
            var text = font.split(getMessage(), getWidth() - 12);
            int y = getY() + (getHeight() - text.size() * 10) / 2;
            for (var line : text) { graphics.drawString(font, line, getX() + (getWidth() - font.width(line)) / 2, y,
                    active ? Player2NpcUiTheme.TEXT : Player2NpcUiTheme.TEXT_DIM); y += 10; }
            if (inColumn) graphics.disableScissor();
        }
    }
}
