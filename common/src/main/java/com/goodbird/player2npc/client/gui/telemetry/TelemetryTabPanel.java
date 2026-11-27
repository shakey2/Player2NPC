package com.goodbird.player2npc.client.gui.telemetry;

import com.goodbird.player2npc.client.gui.Player2NpcUiTheme;
import com.goodbird.player2npc.client.gui.UiLayoutRect;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryLayout.ButtonSpec;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryUiState.Snapshot;
import com.player2.playerengine.telemetry.TelemetryClientApi.AccountView;
import com.player2.playerengine.telemetry.TelemetryClientApi.StatusView;
import com.player2.playerengine.telemetry.consent.TelemetryCategory;
import com.player2.playerengine.telemetry.consent.TelemetryMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The Telemetry hub tab: overview, one row per category (Off / Keep on this computer / Keep and send), status,
 * data view and export, and the deletion section with the manual-deletion text. Client-only and hand-wired in the
 * hub (it has no server-applied settings); every control is reachable from Search through the {@code TARGET_*}
 * anchors. Text is rebuilt from a fresh {@link Snapshot} on every widget rebuild; "received" is shown only from
 * the API's confirmed deletion state.
 */
public final class TelemetryTabPanel {
    /** Search targets of the ten overview entries (plan 14.5); also the layout anchor names. */
    public static final String TARGET_OVERVIEW = "telemetry.overview";
    public static final String TARGET_CATEGORY_PREFIX = "telemetry.category.";
    public static final String TARGET_STATUS = "telemetry.status";
    public static final String TARGET_VIEW_DATA = "telemetry.view_data";
    public static final String TARGET_EXPORT = "telemetry.export";
    public static final String TARGET_DELETE = "telemetry.delete";
    public static final String TARGET_MANUAL_DELETION = "telemetry.manual_deletion";

    /** Every target a Telemetry search entry may name (category targets follow the visible rows). */
    public static java.util.Set<String> anchorTargets() {
        java.util.Set<String> targets = new java.util.LinkedHashSet<>(java.util.List.of(
                TARGET_OVERVIEW, TARGET_STATUS, TARGET_VIEW_DATA, TARGET_EXPORT, TARGET_DELETE,
                TARGET_MANUAL_DELETION));
        for (TelemetryCategory category : TelemetryUiState.VISIBLE_CATEGORIES) {
            targets.add(TARGET_CATEGORY_PREFIX + category.name().toLowerCase(Locale.ROOT));
        }
        return targets;
    }

    private static final String KEY = "screen.player2npc.ui.telemetry.";
    private static final int COPY_BUTTON_WIDTH = 70;
    private static final int OFF_BUTTON_WIDTH = 50;
    private static final int DETAILS_BUTTON_WIDTH = 130;
    private static final int DELETE_BUTTON_WIDTH = 150;
    private static final int DATA_BUTTON_WIDTH = 170;

    private final Font font;
    private final Screen host;
    private final Runnable requestWidgetRebuild;
    private final TelemetryScroll scroll = new TelemetryScroll();
    private final Runnable changeListener = () -> dirty = true;
    private UiLayoutRect bounds = new UiLayoutRect(0, 0, 0, 0);
    private TelemetryLayout layout;
    private Snapshot snapshot = Snapshot.UNAVAILABLE;
    private volatile boolean dirty;
    private boolean choiceSaveFailed;
    private Component exportMessage;
    private final TelemetryDisplayOwner.Lifetime lifetime;

    public TelemetryTabPanel(Font font, Screen host, Runnable requestWidgetRebuild) {
        this.font = font;
        this.host = host;
        this.requestWidgetRebuild = requestWidgetRebuild;
        this.lifetime = new TelemetryDisplayOwner.Lifetime(
                () -> TelemetryDisplayOwner.onDisplay(false, Minecraft.getInstance().screen, host));
    }

    /** Starts listening for engine changes; call from the host's init (idempotent). */
    public void onOpened() {
        lifetime.opened();
        TelemetryUiState.subscribe(changeListener);
    }

    public void onClosed() {
        lifetime.closed();
        TelemetryUiState.unsubscribe(changeListener);
    }

    /** True once after the engine reported a change; the host then rebuilds its widgets. */
    public boolean consumeDirty() {
        boolean was = dirty;
        dirty = false;
        return was;
    }

    public void updateContext(UiLayoutRect bounds) {
        this.bounds = bounds == null ? new UiLayoutRect(0, 0, 0, 0) : bounds;
    }

    public void buildWidgets(Consumer<AbstractWidget> addWidget) {
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }
        snapshot = TelemetryUiState.read();
        layout = layout(snapshot);
        scroll.update(bounds, layout.height());
        layout.addWidgets(bounds, scroll.offset(), addWidget);
    }

    public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        if (layout == null || bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }
        layout.render(graphics, bounds, scroll.offset(), Player2NpcUiTheme.TEXT_MUTED);
        scroll.drawScrollbar(graphics);
    }

    /**
     * Search navigation: lays the tab out again, then scrolls the anchor of {@code targetId} to the top of the
     * viewport. Returns false for an unknown target.
     */
    public boolean reveal(String targetId) {
        if (bounds.width() <= 0 || bounds.height() <= 0 || targetId == null) {
            return false;
        }
        return revealIn(TelemetryUiState.read(), targetId);
    }

    /**
     * {@link #reveal} against a given snapshot. A known Telemetry target whose control the current layout does not
     * have (the engine is unavailable, so only the overview with its unavailable line exists) falls back to the top
     * of the tab, which shows exactly that line, and counts as revealed so the hub does not keep a stale target.
     */
    boolean revealIn(Snapshot s, String targetId) {
        snapshot = s;
        layout = layout(snapshot);
        scroll.update(bounds, layout.height());
        int top = layout.anchorTop(targetId);
        if (top < 0) {
            if (!anchorTargets().contains(targetId)) {
                return false;
            }
            scroll.scrollTo(0);
            return true;
        }
        scroll.scrollTo(TARGET_OVERVIEW.equals(targetId) ? 0 : top);
        return true;
    }

    /** Self-test hook: the anchors the real layout produces for {@code s}, built without a font. */
    public static java.util.Set<String> layoutAnchors(Snapshot s) {
        return headless(s).layout(s).anchorIds();
    }

    /** Self-test hook: the real reveal (including the unavailable fallback) for {@code s}, without a font. */
    public static boolean revealTarget(Snapshot s, String targetId) {
        return headless(s).revealIn(s, targetId);
    }

    private static TelemetryTabPanel headless(Snapshot s) {
        TelemetryTabPanel panel = new TelemetryTabPanel(null, null, () -> { });
        panel.updateContext(new UiLayoutRect(0, 0, 300, 200));
        return panel;
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!scroll.mouseClicked(mouseX, mouseY, button)) {
            return false;
        }
        requestWidgetRebuild.run();
        return true;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (!scroll.mouseDragged(mouseY, button)) {
            return false;
        }
        requestWidgetRebuild.run();
        return true;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        return scroll.mouseReleased(button);
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!scroll.wheel(mouseX, mouseY, delta)) {
            return false;
        }
        requestWidgetRebuild.run();
        return true;
    }

    // ------------------------------------------------------------------ layout

    private TelemetryLayout layout(Snapshot s) {
        TelemetryLayout l = new TelemetryLayout(font, bounds.width() - TelemetryScroll.SCROLLBAR_WIDTH - 6);
        l.anchor(TARGET_OVERVIEW);
        l.paragraph(Component.translatable("screen.player2npc.ui.tab.telemetry"), Player2NpcUiTheme.TEXT);
        l.paragraph(Component.translatable(KEY + "intro"), Player2NpcUiTheme.TEXT_MUTED);
        l.paragraph(Component.translatable(KEY + "default_off"), Player2NpcUiTheme.TEXT_MUTED);
        if (!s.available()) {
            l.paragraph(Component.translatable(KEY + "status.engine_unavailable",
                    TelemetryUiState.REQUIRED_API_VERSION), Player2NpcUiTheme.WARN);
            l.endAnchor(TARGET_OVERVIEW);
            return l;
        }
        l.paragraph(Component.translatable(KEY + "privacy.account_file",
                TelemetryUiState.folderText(s.accountFile())), Player2NpcUiTheme.TEXT_MUTED);
        accountLines(l, s);
        l.endAnchor(TARGET_OVERVIEW);
        l.gap(4);

        if (s.accountFileFailed()) {
            for (Component line : TelemetryUiState.accountFileErrorLines(s.accountFile())) {
                l.paragraph(line, Player2NpcUiTheme.WARN);
            }
        }
        for (TelemetryCategory category : TelemetryUiState.VISIBLE_CATEGORIES) {
            categoryRow(l, s, category);
        }

        l.anchor(TARGET_STATUS);
        for (StatusLine line : statusLines(s)) {
            l.paragraph(line.text(), line.color());
        }
        l.endAnchor(TARGET_STATUS);
        l.gap(4);

        l.anchor(TARGET_VIEW_DATA);
        l.buttons(TelemetryLayout.BUTTON_HEIGHT, new ButtonSpec(
                Component.translatable(KEY + "data.title"), DATA_BUTTON_WIDTH, false, true, null,
                () -> Minecraft.getInstance().setScreen(new TelemetryDataScreen(host))));
        l.endAnchor(TARGET_VIEW_DATA);
        l.anchor(TARGET_EXPORT);
        l.buttons(TelemetryLayout.BUTTON_HEIGHT, new ButtonSpec(
                Component.translatable(KEY + "data.export"), DATA_BUTTON_WIDTH, false, true, null,
                this::exportCopy));
        if (exportMessage != null) {
            l.paragraph(exportMessage, Player2NpcUiTheme.TEXT_MUTED);
        }
        l.endAnchor(TARGET_EXPORT);
        l.gap(6);

        deletionSection(l, s);
        return l;
    }

    private void accountLines(TelemetryLayout l, Snapshot s) {
        AccountView account = s.account();
        if (account == null) {
            return;
        }
        if (!account.signedIn()) {
            l.paragraph(Component.translatable(KEY + "account.not_signed_in"), Player2NpcUiTheme.WARN);
        } else if (account.offlineAccount()) {
            l.paragraph(Component.translatable(KEY + "account.offline_account"), Player2NpcUiTheme.WARN);
        } else if (account.signedIn()) {
            l.paragraph(Component.translatable(KEY + "account.signed_in",
                    TelemetryUiState.bold(account.accountName())), Player2NpcUiTheme.TEXT);
        }
        String uuid = account.accountUuid();
        if (account.signedIn() && uuid != null && !uuid.isEmpty()) {
            l.paragraph(Component.translatable(KEY + "account_id", uuid), Player2NpcUiTheme.TEXT);
            l.buttons(TelemetryLayout.BUTTON_HEIGHT, new ButtonSpec(
                    Component.translatable(KEY + "privacy.copy"), COPY_BUTTON_WIDTH, false, true, null,
                    () -> Minecraft.getInstance().keyboardHandler.setClipboard(uuid)));
        }
    }

    private void categoryRow(TelemetryLayout l, Snapshot s, TelemetryCategory category) {
        String name = category.name().toLowerCase(Locale.ROOT);
        String anchor = TARGET_CATEGORY_PREFIX + name;
        TelemetryMode current = s.choice(category);
        boolean canChange = s.canChange();
        l.anchor(anchor);
        l.paragraph(Component.translatable(KEY + "category." + name + ".title"), Player2NpcUiTheme.TEXT);
        l.paragraph(Component.translatable(KEY + "category." + name + ".summary"), Player2NpcUiTheme.TEXT_MUTED);
        boolean sendAllowed = canChange && s.sendAvailable();
        l.buttons(TelemetryLayout.BUTTON_HEIGHT,
                new ButtonSpec(Component.translatable(KEY + "choice.off"), OFF_BUTTON_WIDTH,
                        current == TelemetryMode.OFF, canChange, null, () -> setOff(category)),
                new ButtonSpec(Component.translatable(KEY + "choice.local"), 0,
                        current == TelemetryMode.LOCAL, canChange, null,
                        () -> openDisclosure(category, current, TelemetryMode.LOCAL)),
                new ButtonSpec(Component.translatable(KEY + "choice.send"), 0,
                        current == TelemetryMode.SEND, sendAllowed,
                        s.sendAvailable() ? null : Component.translatable(KEY + "choice.send_unavailable"),
                        () -> openDisclosure(category, current, TelemetryMode.SEND)));
        l.buttons(TelemetryLayout.BUTTON_HEIGHT, new ButtonSpec(
                Component.translatable(KEY + "choice.details"), DETAILS_BUTTON_WIDTH, false, true, null,
                () -> Minecraft.getInstance().setScreen(new TelemetryDisclosureScreen(host, category))));
        if (s.newChoice().contains(category)) {
            l.paragraph(Component.translatable(KEY + "status.new_choice"), Player2NpcUiTheme.WARN);
        }
        l.endAnchor(anchor);
        l.gap(4);
    }

    private void deletionSection(TelemetryLayout l, Snapshot s) {
        AccountView account = s.account();
        boolean canRequest = account != null && account.signedIn() && !account.offlineAccount();
        l.anchor(TARGET_DELETE);
        l.buttons(TelemetryLayout.BUTTON_HEIGHT, new ButtonSpec(
                Component.translatable(KEY + "deletion.button"), DELETE_BUTTON_WIDTH, false, canRequest, null,
                () -> Minecraft.getInstance().setScreen(new TelemetryDeletionScreen(host))));
        for (Component line : TelemetryUiState.deletionResultLines(
                s.deletion(), s.accountName(), s.accountFile() == null ? null : s.accountFile().folder())) {
            l.paragraph(line, Player2NpcUiTheme.TEXT);
        }
        l.endAnchor(TARGET_DELETE);
        l.gap(4);

        l.anchor(TARGET_MANUAL_DELETION);
        l.paragraph(Component.translatable(KEY + "manual.title"), Player2NpcUiTheme.TEXT);
        l.paragraph(Component.translatable(KEY + "manual.body", TelemetryUiState.MANUAL_DELETION_EMAIL,
                TelemetryUiState.bold(TelemetryUiState.MANUAL_DELETION_SUBJECT)), Player2NpcUiTheme.TEXT_MUTED);
        l.bullet(Component.translatable(KEY + "manual.item_name"), Player2NpcUiTheme.TEXT_MUTED);
        l.bullet(Component.translatable(KEY + "manual.item_uuid"), Player2NpcUiTheme.TEXT_MUTED);
        l.paragraph(Component.translatable(KEY + "manual.reply"), Player2NpcUiTheme.TEXT_MUTED);
        l.endAnchor(TARGET_MANUAL_DELETION);
    }

    private record StatusLine(Component text, int color) {
    }

    /** The status lines under the category rows; only conditions that apply are listed, idle when none does. */
    private List<StatusLine> statusLines(Snapshot s) {
        List<StatusLine> lines = new ArrayList<>(6);
        StatusView status = s.status();
        if (status != null) {
            if (status.receiverInvalid()) {
                lines.add(new StatusLine(Component.translatable(KEY + "status.receiver_invalid"), Player2NpcUiTheme.WARN));
            }
            if (status.modTooOld()) {
                lines.add(new StatusLine(Component.translatable(KEY + "status.mod_too_old"), Player2NpcUiTheme.WARN));
            }
            if (status.rejected() > 0) {
                lines.add(new StatusLine(Component.translatable(KEY + "status.rejected", status.rejected(),
                        status.lastRejectCode() == null ? "" : status.lastRejectCode()), Player2NpcUiTheme.WARN));
            }
            if (status.consentWriteFailed() || choiceSaveFailed) {
                lines.add(new StatusLine(Component.translatable(KEY + "status.consent_write_failed"),
                        Player2NpcUiTheme.WARN));
            }
            if (status.logCaptureUnavailable()) {
                lines.add(new StatusLine(Component.translatable(KEY + "status.log_capture_unavailable"),
                        Player2NpcUiTheme.WARN));
            }
            if (status.dropped() > 0) {
                lines.add(new StatusLine(Component.translatable(KEY + "status.dropped", status.dropped()),
                        Player2NpcUiTheme.WARN));
            }
            if (status.waiting() > 0) {
                lines.add(new StatusLine(Component.translatable(KEY + "status.waiting", status.waiting()),
                        Player2NpcUiTheme.TEXT_MUTED));
            }
            if (status.lastSent() != null) {
                lines.add(new StatusLine(Component.translatable(KEY + "status.sent",
                        TelemetryUiState.formatDateTime(status.lastSent())), Player2NpcUiTheme.TEXT_MUTED));
            }
        } else if (choiceSaveFailed) {
            lines.add(new StatusLine(Component.translatable(KEY + "status.consent_write_failed"),
                    Player2NpcUiTheme.WARN));
        }
        if (lines.isEmpty()) {
            lines.add(new StatusLine(Component.translatable(KEY + "status.idle"), Player2NpcUiTheme.TEXT_MUTED));
        }
        return lines;
    }

    // ------------------------------------------------------------------ actions

    /** Off needs no disclosure: it only ever reduces what is recorded. */
    private void setOff(TelemetryCategory category) {
        long token = lifetime.token();
        TelemetryUiState.whenDone(TelemetryUiState.setChoice(category, TelemetryMode.OFF), (result, failure) -> {
            choiceSaveFailed = failure != null || !TelemetryUiState.isOk(result);
            if (lifetime.owns(token)) {
                requestWidgetRebuild.run();
            }
        });
    }

    /** Any change to Local or Send is made from the disclosure screen only. */
    private void openDisclosure(TelemetryCategory category, TelemetryMode current, TelemetryMode wanted) {
        if (current == wanted) {
            return;
        }
        choiceSaveFailed = false;
        Minecraft.getInstance().setScreen(new TelemetryDisclosureScreen(host, category));
    }

    private void exportCopy() {
        long token = lifetime.token();
        TelemetryUiState.whenDone(TelemetryUiState.exportReadableCopy(), (result, failure) -> {
            exportMessage = TelemetryUiState.exportMessage(result, failure != null);
            if (lifetime.owns(token)) {
                TelemetryDataScreen.openExportFolder(result);
                requestWidgetRebuild.run();
            }
        });
    }

}
