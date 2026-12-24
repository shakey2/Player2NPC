package com.goodbird.player2npc.client.gui.telemetry;

import com.player2.playerengine.telemetry.TelemetryClientApi.AccountFileState;
import com.player2.playerengine.telemetry.TelemetryClientApi.AccountFileView;
import com.player2.playerengine.telemetry.TelemetryClientApi.AccountView;
import com.player2.playerengine.telemetry.TelemetryClientApi.SaveResult;
import com.player2.playerengine.telemetry.consent.TelemetryCategory;
import com.player2.playerengine.telemetry.consent.TelemetryMode;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

/** A test-only adapter port; page/narration assertions still use the production builders and adapter. */
public final class OnboardingPageTelemetryFixture implements TelemetryGuideChoices.Port {
    public final TelemetryGuideChoices choices = new TelemetryGuideChoices(this);
    public boolean ui = true;
    public boolean sending = true;
    public SaveResult result = SaveResult.OK;
    public AccountFileState file = AccountFileState.OK;
    public boolean available = true;
    public boolean on;
    private final Queue<Runnable> completions = new ArrayDeque<>();
    @Override public boolean uiEnabled() { return ui; }
    @Override public TelemetryUiState.Snapshot read() {
        return available ? new TelemetryUiState.Snapshot(true, new AccountView(true, true, false, "id", "Test"),
                sending, on ? Map.of(TelemetryCategory.DIAGNOSTICS, TelemetryMode.SEND) : Map.of(), Set.of(), null,
                new AccountFileView(file, Path.of("fixture-folder"), null, false), null) : TelemetryUiState.Snapshot.UNAVAILABLE;
    }
    @Override public CompletableFuture<SaveResult> setChoice(TelemetryCategory category, TelemetryMode mode) {
        if (result == SaveResult.OK && category == TelemetryCategory.DIAGNOSTICS) on = mode != TelemetryMode.OFF;
        return CompletableFuture.completedFuture(result);
    }
    @Override public <T> void whenDone(CompletableFuture<T> future, BiConsumer<T, Throwable> done) {
        future.whenComplete((value, failure) -> completions.add(() -> done.accept(value, failure)));
    }
    public void complete() { while (!completions.isEmpty()) completions.remove().run(); }
}
