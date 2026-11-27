package com.goodbird.player2npc.client.gui.telemetry;

import com.goodbird.player2npc.client.gui.Player2NpcButtonWidget;
import com.goodbird.player2npc.client.gui.Player2NpcUiTheme;
import com.goodbird.player2npc.client.gui.UiLayoutRect;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryLayout.ButtonSpec;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryUiState.Snapshot;
import com.player2.playerengine.telemetry.TelemetryClientApi.DeletionScope;
import com.player2.playerengine.telemetry.TelemetryClientApi.DeletionState;
import com.player2.playerengine.telemetry.TelemetryClientApi.DeletionView;
import java.time.Instant;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * Dialog A ("Delete my usage data") and its results. Two selectable rows, nothing preselected; "Request deletion"
 * stays disabled until one is chosen. While {@code TelemetryClientApi.requestDeletion} runs (the first attempt, up to
 * 20 s) every button is disabled; then the screen shows B1/B2 (the receiver confirmed), B3 (saved, not yet received)
 * or {@code deletion.note_failed}, with one Done button. The tab keeps showing the same text afterwards.
 */
public final class TelemetryDeletionScreen extends TelemetryDialogScreen {
    private static final String KEY = "screen.player2npc.ui.telemetry.";

    private Snapshot snapshot = Snapshot.UNAVAILABLE;
    private DeletionScope selected;
    private boolean sending;
    private boolean showingResult;
    private DeletionView result;

    public TelemetryDeletionScreen(Screen parent) {
        super(Component.translatable(KEY + "deletion.dialog.title"), parent);
    }

    @Override
    protected void buildContent(TelemetryLayout l) {
        snapshot = TelemetryUiState.read();
        if (!snapshot.available()) {
            l.paragraph(Component.translatable(KEY + "status.engine_unavailable",
                    TelemetryUiState.REQUIRED_API_VERSION), Player2NpcUiTheme.WARN);
            return;
        }
        String name = snapshot.accountName();
        if (showingResult) {
            for (Component line : TelemetryUiState.deletionResultLines(
                    result, name, snapshot.accountFile() == null ? null : snapshot.accountFile().folder())) {
                l.paragraph(line, Player2NpcUiTheme.TEXT);
            }
            return;
        }
        l.paragraph(Component.translatable(KEY + "deletion.dialog.body", TelemetryUiState.bold(name)),
                Player2NpcUiTheme.TEXT);
        l.paragraph(Component.translatable(KEY + "deletion.dialog.instance_explained"), Player2NpcUiTheme.TEXT_MUTED);
        l.gap(2);
        l.buttons(TelemetryLayout.BUTTON_HEIGHT, new ButtonSpec(
                Component.translatable(KEY + "deletion.scope.instance.title"), 0,
                selected == DeletionScope.THIS_INSTANCE, !sending, null, () -> select(DeletionScope.THIS_INSTANCE)));
        l.paragraph(Component.translatable(KEY + "deletion.scope.instance.body", TelemetryUiState.bold(name)),
                Player2NpcUiTheme.TEXT_MUTED);
        l.gap(2);
        l.buttons(TelemetryLayout.BUTTON_HEIGHT, new ButtonSpec(
                Component.translatable(KEY + "deletion.scope.all.title"), 0,
                selected == DeletionScope.ALL_INSTANCES, !sending, null, () -> select(DeletionScope.ALL_INSTANCES)));
        l.paragraph(Component.translatable(KEY + "deletion.scope.all.body", TelemetryUiState.bold(name)),
                Player2NpcUiTheme.TEXT_MUTED);
        l.paragraph(Component.translatable(KEY + "deletion.scope.all.body_here"), Player2NpcUiTheme.TEXT_MUTED);
        l.gap(2);
        l.paragraph(Component.translatable(KEY + "deletion.dialog.window"), Player2NpcUiTheme.TEXT_MUTED);
        l.paragraph(Component.translatable(KEY + "deletion.dialog.other_account"), Player2NpcUiTheme.TEXT_MUTED);
    }

    @Override
    protected boolean isBusy() {
        return sending;
    }

    @Override
    protected void addFooter(UiLayoutRect footer) {
        if (showingResult || !snapshot.available()) {
            addRenderableWidget(footerButton(footer, 0, 1, CommonComponents.GUI_DONE, true, this::onClose));
            return;
        }
        Player2NpcButtonWidget request = footerButton(footer, 0, 2,
                Component.translatable(KEY + "deletion.dialog.request"), true, this::request);
        request.active = selected != null && !sending;
        Player2NpcButtonWidget cancel = footerButton(footer, 1, 2, CommonComponents.GUI_CANCEL, false, this::onClose);
        cancel.active = !sending;
        addRenderableWidget(request);
        addRenderableWidget(cancel);
    }

    private void select(DeletionScope scope) {
        if (sending) {
            return;
        }
        selected = scope;
        rebuildWidgets();
    }

    private void request() {
        if (selected == null || sending) {
            return;
        }
        DeletionScope scope = selected;
        String account = TelemetryUiState.read().accountName();
        Instant clickedAt = Instant.now();
        sending = true;
        rebuildWidgets();
        TelemetryUiState.whenDone(TelemetryUiState.requestDeletion(scope), (view, failure) -> {
            sending = false;
            if (!ownsDisplay()) {
                return;
            }
            showingResult = true;
            result = failure == null && view != null ? view : fallbackAfterFailure(scope, account, clickedAt);
            rebuildWidgets();
        });
    }

    /**
     * The call itself failed (not a normal "not received yet"): only a PENDING request that belongs to this click
     * (same account, same scope, requested at or after the click) can stand in; an older request of either scope, or
     * an old RECEIVED state, belongs to a different click and must not be shown as this one's result. Otherwise the
     * request was not saved, which is exactly {@code NOTE_FAILED}.
     */
    private static DeletionView fallbackAfterFailure(DeletionScope scope, String account, Instant clickedAt) {
        return fallbackAfterFailure(scope, account, clickedAt, TelemetryUiState.read());
    }

    static DeletionView fallbackAfterFailure(DeletionScope scope, String account, Instant clickedAt,
                                             TelemetryUiState.Snapshot now) {
        DeletionView current = now.deletion();
        if (current != null && current.state() == DeletionState.PENDING
                && current.scope() == scope
                && account.equals(now.accountName())
                && current.requestedAt() != null && !current.requestedAt().isBefore(clickedAt)) {
            return current;
        }
        return new DeletionView(DeletionState.NOTE_FAILED, scope, null, null, false);
    }
}
