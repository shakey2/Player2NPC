package com.goodbird.player2npc.client.gui.telemetry;

import com.goodbird.player2npc.client.gui.Player2NpcButtonWidget;
import com.goodbird.player2npc.client.gui.Player2NpcUiTheme;
import com.goodbird.player2npc.client.gui.UiLayoutRect;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryUiState.Snapshot;
import com.player2.playerengine.telemetry.TelemetryClientApi.SaveResult;
import com.player2.playerengine.telemetry.consent.TelemetryCategory;
import com.player2.playerengine.telemetry.consent.TelemetryMode;
import java.util.Locale;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * The per-category disclosure (opt-in) screen, modelled on {@code SttConsentScreen}: fixed sections with concrete
 * examples, then "Keep on this computer" / "Keep and send" / Cancel. It is the only place where a category is
 * turned on; nothing is preselected and nothing is saved before a button is pressed. Text C precedes the sections
 * when the account has a recent "All instances" deletion, text D appears when the account file cannot be used.
 */
public final class TelemetryDisclosureScreen extends TelemetryDialogScreen {
    private static final String KEY = "screen.player2npc.ui.telemetry.";

    private final TelemetryCategory category;
    private Snapshot snapshot = Snapshot.UNAVAILABLE;
    private boolean saving;
    private SaveResult lastFailure;

    public TelemetryDisclosureScreen(Screen parent, TelemetryCategory category) {
        super(Component.translatable(KEY + "category." + name(category) + ".title"), parent);
        this.category = category;
    }

    private static String name(TelemetryCategory category) {
        return category.name().toLowerCase(Locale.ROOT);
    }

    @Override
    protected void buildContent(TelemetryLayout l) {
        snapshot = TelemetryUiState.read();
        if (!snapshot.available()) {
            l.paragraph(Component.translatable(KEY + "status.engine_unavailable",
                    TelemetryUiState.REQUIRED_API_VERSION), Player2NpcUiTheme.WARN);
            return;
        }
        // Text C: shown at the top when the engine says an earlier "All instances" deletion is still relevant.
        if (snapshot.accountFile() != null && snapshot.accountFile().showReenableNotice()) {
            l.paragraph(Component.translatable(KEY + "reenable.after_all",
                    TelemetryUiState.bold(snapshot.accountName()),
                    TelemetryUiState.bold(TelemetryUiState.formatDate(snapshot.accountFile().allInstancesAt()))),
                    Player2NpcUiTheme.WARN);
            l.paragraph(Component.translatable(KEY + "reenable.after_all.body"), Player2NpcUiTheme.TEXT);
            l.gap(4);
        }
        // Text D: the account file cannot be read or saved, so usage data cannot be turned on.
        if (snapshot.accountFileFailed()) {
            for (Component line : TelemetryUiState.accountFileErrorLines(snapshot.accountFile())) {
                l.paragraph(line, Player2NpcUiTheme.WARN);
            }
            l.gap(4);
        } else if (lastFailure == SaveResult.ACCOUNT_FILE_READ_FAILED || lastFailure == SaveResult.ACCOUNT_FILE_SAVE_FAILED) {
            for (Component line : TelemetryUiState.accountFileErrorLines(
                    lastFailure == SaveResult.ACCOUNT_FILE_SAVE_FAILED,
                    TelemetryUiState.folderText(snapshot.accountFile()))) {
                l.paragraph(line, Player2NpcUiTheme.WARN);
            }
            l.gap(4);
        } else if (lastFailure != null) {
            l.paragraph(Component.translatable(KEY + "status.consent_write_failed"), Player2NpcUiTheme.WARN);
        }
        if (!TelemetryUiState.isSupportedUiLanguage()) {
            l.paragraph(Component.translatable(KEY + "disclosure.language_notice"), Player2NpcUiTheme.TEXT_MUTED);
        }
        String c = name(category);
        l.paragraph(Component.translatable(KEY + "category." + c + ".summary"), Player2NpcUiTheme.TEXT);
        for (String section : new String[] {"what", "examples", "why", "contains"}) {
            l.paragraph(Component.translatable(KEY + "disclosure." + c + "." + section), Player2NpcUiTheme.TEXT_MUTED);
        }
        l.paragraph(Component.translatable(KEY + "disclosure." + c + ".where"), Player2NpcUiTheme.TEXT_MUTED);
        l.paragraph(Component.translatable(KEY + "disclosure.recipients"), Player2NpcUiTheme.TEXT_MUTED);
        l.paragraph(Component.translatable(KEY + "disclosure." + c + ".retention"), Player2NpcUiTheme.TEXT_MUTED);
        l.paragraph(Component.translatable(KEY + "disclosure.id_note"), Player2NpcUiTheme.TEXT_MUTED);
        l.paragraph(Component.translatable(KEY + "disclosure.nothing_while_playing"), Player2NpcUiTheme.TEXT_MUTED);
        l.paragraph(Component.translatable(KEY + "disclosure." + c + ".controls"), Player2NpcUiTheme.TEXT_MUTED);
        l.paragraph(Component.translatable(KEY + "deletion.exception_note"), Player2NpcUiTheme.TEXT_MUTED);
    }

    @Override
    protected boolean isBusy() {
        return saving;
    }

    @Override
    protected void addFooter(UiLayoutRect footer) {
        boolean canChange = snapshot.canChange() && !saving;
        boolean canSend = canChange && snapshot.sendAvailable();
        TelemetryMode current = snapshot.available() ? snapshot.choice(category) : TelemetryMode.OFF;
        Player2NpcButtonWidget local = footerButton(footer, 0, 3, Component.translatable(KEY + "choice.local"), false,
                () -> save(TelemetryMode.LOCAL)).withSelected(current == TelemetryMode.LOCAL);
        local.active = canChange;
        Player2NpcButtonWidget send = footerButton(footer, 1, 3, Component.translatable(KEY + "choice.send"), false,
                () -> save(TelemetryMode.SEND)).withSelected(current == TelemetryMode.SEND);
        send.active = canSend;
        if (snapshot.available() && !snapshot.sendAvailable()) {
            send.setTooltip(Tooltip.create(Component.translatable(KEY + "choice.send_unavailable")));
        }
        Player2NpcButtonWidget cancel = footerButton(footer, 2, 3, CommonComponents.GUI_CANCEL, false, this::onClose);
        cancel.active = !saving;
        addRenderableWidget(local);
        addRenderableWidget(send);
        addRenderableWidget(cancel);
    }

    /** The account-file check and the write happen in the engine; this screen only shows the outcome. */
    private void save(TelemetryMode mode) {
        if (saving) {
            return;
        }
        saving = true;
        lastFailure = null;
        rebuildWidgets();
        TelemetryUiState.whenDone(TelemetryUiState.setChoice(category, mode), (result, failure) -> {
            saving = false;
            if (!ownsDisplay()) {
                return;
            }
            if (failure == null && TelemetryUiState.isOk(result)) {
                minecraft.setScreen(parent);
                return;
            }
            lastFailure = failure != null || result == null ? SaveResult.WRITE_FAILED : result;
            rebuildWidgets();
        });
    }
}
