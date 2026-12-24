package com.goodbird.player2npc.client.gui.telemetry;

import com.goodbird.player2npc.client.gui.telemetry.TelemetryUiState.Snapshot;
import com.player2.playerengine.telemetry.TelemetryClientApi.AccountView;
import com.player2.playerengine.telemetry.TelemetryClientApi.SaveResult;
import com.player2.playerengine.telemetry.consent.TelemetryCategory;
import com.player2.playerengine.telemetry.consent.TelemetryMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The data choices as page 4 of the setup guide shows and changes them. It reads and writes through the same calls
 * as the Usage data tab and the details page: turning a category on saves "Send" exactly as the details page does.
 * Call it on the client thread; every {@code done} runs there too. Nothing here is sent to the server.
 */
public final class TelemetryGuideChoices {
    private static final String KEY = "screen.player2npc.ui.telemetry.";
    private static final String GUIDE_PREFIX = "screen.player2npc.ui.onboarding.data.";

    /** What the class needs from the client, so tests run without the engine. */
    interface Port {
        boolean uiEnabled();

        Snapshot read();

        CompletableFuture<SaveResult> setChoice(TelemetryCategory category, TelemetryMode mode);

        <T> void whenDone(CompletableFuture<T> future, BiConsumer<T, Throwable> onClientThread);
    }

    private static final Port CLIENT = new Port() {
        @Override
        public boolean uiEnabled() {
            return TelemetryFeature.uiEnabled();
        }

        @Override
        public Snapshot read() {
            return TelemetryUiState.read();
        }

        @Override
        public CompletableFuture<SaveResult> setChoice(TelemetryCategory category, TelemetryMode mode) {
            return TelemetryUiState.setChoice(category, mode);
        }

        @Override
        public <T> void whenDone(CompletableFuture<T> future, BiConsumer<T, Throwable> onClientThread) {
            TelemetryUiState.whenDone(future, onClientThread);
        }
    };

    /**
     * One category. {@code reason} is the line under a disabled switch when it has one of its own (the reasons that
     * lock every switch are {@link #lockReason()}); {@code note} asks for a new choice. Both may be null.
     */
    public record Row(TelemetryCategory category, Component title, Component text, Component warning,
                      Component assurance, boolean on, boolean active, Component reason,
                      boolean detailsActive, Component note) {
    }

    private final Port port;
    private boolean saving;
    private SaveResult switchFailure;
    private boolean rejectFailed;

    public TelemetryGuideChoices() {
        this(CLIENT);
    }

    TelemetryGuideChoices(Port port) {
        this.port = port;
    }

    /** False in a build without the Usage data tab: then there are no rows, but {@link #turnAllOff} still works. */
    public boolean uiEnabled() {
        return port.uiEnabled();
    }

    /** True while a save runs. Switches, the reject button, Back and Next wait for it. */
    public boolean saving() {
        return saving;
    }

    public List<Row> rows() {
        if (!port.uiEnabled()) {
            return List.of();
        }
        Snapshot snapshot = port.read();
        boolean canChange = snapshot.canChange();
        List<Row> rows = new ArrayList<>(TelemetryUiState.VISIBLE_CATEGORIES.size());
        for (TelemetryCategory category : TelemetryUiState.VISIBLE_CATEGORIES) {
            String name = category.name().toLowerCase(Locale.ROOT);
            boolean on = snapshot.choice(category) != TelemetryMode.OFF;
            boolean sendable = on || snapshot.sendAvailable();
            Component warning = category == TelemetryCategory.DIAGNOSTICS
                    ? Component.translatable(GUIDE_PREFIX + "diagnostics_warning") : null;
            Component assurance = switch (category) {
                case AI_USAGE, LANGUAGE, FEATURE_OUTCOMES -> Component.translatable(GUIDE_PREFIX + name + "_assurance");
                default -> null;
            };
            rows.add(new Row(category,
                    Component.translatable(KEY + "category." + name + ".title"),
                    Component.translatable(GUIDE_PREFIX + name + "_summary"),
                    warning,
                    assurance,
                    on,
                    !saving && canChange && sendable,
                    canChange && !sendable ? Component.translatable(KEY + "choice.send_unavailable") : null,
                    snapshot.available(),
                    snapshot.newChoice().contains(category)
                            ? Component.translatable(KEY + "status.new_choice") : null));
        }
        return rows;
    }

    /** {@code done} gets whether the change was saved. Ignored while another save runs. */
    public void set(TelemetryCategory category, boolean on, Consumer<Boolean> done) {
        if (saving) {
            return;
        }
        begin();
        port.whenDone(port.setChoice(category, on ? TelemetryMode.SEND : TelemetryMode.OFF), (result, failure) -> {
            saving = false;
            boolean saved = failure == null && result == SaveResult.OK;
            if (!saved) {
                switchFailure = failure != null || result == null ? SaveResult.WRITE_FAILED : result;
            }
            done.accept(saved);
        });
    }

    /**
     * "Don't collect my data": turns every category that is on to Off, one after the other, the hidden one included.
     * No flag is stored. {@code done} gets true to go on to the next page: everything is off, or nothing can be
     * collected (no engine, no signed-in account, offline account). It gets false when a save failed. Ignored while
     * another save runs.
     */
    public void turnAllOff(Consumer<Boolean> done) {
        if (saving) {
            return;
        }
        begin();
        Snapshot snapshot = port.read();
        AccountView account = snapshot.account();
        if (!snapshot.available() || account == null || !account.signedIn() || account.offlineAccount()
                || !account.eligible()) {
            saving = false;
            done.accept(true);
            return;
        }
        // An unreadable account file does not stop this: saving Off doesn't need it.
        List<TelemetryCategory> on = new ArrayList<>();
        for (TelemetryCategory category : TelemetryCategory.values()) {
            if (snapshot.choice(category) != TelemetryMode.OFF) {
                on.add(category);
            }
        }
        turnOff(on, 0, done);
    }

    private void turnOff(List<TelemetryCategory> categories, int index, Consumer<Boolean> done) {
        if (index == categories.size()) {
            saving = false;
            done.accept(!rejectFailed);
            return;
        }
        port.whenDone(port.setChoice(categories.get(index), TelemetryMode.OFF), (result, failure) -> {
            if (failure != null || result != SaveResult.OK) {
                rejectFailed = true;
            }
            turnOff(categories, index + 1, done);
        });
    }

    private void begin() {
        saving = true;
        switchFailure = null;
        rejectFailed = false;
    }

    /**
     * The lines under the intro that say why no switch can be changed, as on the Usage data tab. Empty when choices
     * can be changed, and in a build without the tab.
     */
    public List<Component> lockReason() {
        if (!port.uiEnabled()) {
            return List.of();
        }
        Snapshot snapshot = port.read();
        if (!snapshot.available()) {
            return List.of(Component.translatable(KEY + "status.engine_unavailable",
                    TelemetryUiState.REQUIRED_API_VERSION));
        }
        List<Component> lines = new ArrayList<>();
        AccountView account = snapshot.account();
        if (account != null && !account.signedIn()) {
            lines.add(Component.translatable(KEY + "account.not_signed_in"));
        } else if (account != null && account.offlineAccount()) {
            lines.add(Component.translatable(KEY + "account.offline_account"));
        }
        if (snapshot.accountFileFailed()) {
            lines.addAll(TelemetryUiState.accountFileErrorLines(snapshot.accountFile()));
        }
        return lines;
    }

    /**
     * The lines above the rows: the re-enable notice of the details page, and what went wrong with the last save.
     * The account file lines are in {@link #lockReason()} and are not repeated here.
     */
    public List<Component> notices() {
        if (!port.uiEnabled()) {
            return rejectFailed ? List.of(Component.translatable(GUIDE_PREFIX + "partial")) : List.of();
        }
        Snapshot snapshot = port.read();
        if (!snapshot.available()) {
            return List.of();
        }
        List<Component> lines = new ArrayList<>();
        if (snapshot.accountFile() != null && snapshot.accountFile().showReenableNotice()) {
            lines.add(Component.translatable(KEY + "reenable.after_all",
                    TelemetryUiState.bold(snapshot.accountName()),
                    TelemetryUiState.bold(TelemetryUiState.formatDate(snapshot.accountFile().allInstancesAt()))));
            lines.add(Component.translatable(KEY + "reenable.after_all.body"));
        }
        if (rejectFailed) {
            lines.add(Component.translatable(GUIDE_PREFIX + "partial"));
        }
        if (switchFailure != null && !snapshot.accountFileFailed()) {
            if (switchFailure == SaveResult.ACCOUNT_FILE_READ_FAILED
                    || switchFailure == SaveResult.ACCOUNT_FILE_SAVE_FAILED) {
                lines.addAll(TelemetryUiState.accountFileErrorLines(
                        switchFailure == SaveResult.ACCOUNT_FILE_SAVE_FAILED,
                        TelemetryUiState.folderText(snapshot.accountFile())));
            } else {
                lines.add(Component.translatable(KEY + "status.consent_write_failed"));
            }
        }
        return lines;
    }

    /** Opens the details page of one category; it returns to {@code parent}. */
    public void openDetails(Screen parent, TelemetryCategory category) {
        Minecraft.getInstance().setScreen(new TelemetryDisclosureScreen(parent, category));
    }

    /** {@code subscriber} runs on the client thread after any change in the engine. */
    public void subscribe(Runnable subscriber) {
        TelemetryUiState.subscribe(subscriber);
    }

    public void unsubscribe(Runnable subscriber) {
        TelemetryUiState.unsubscribe(subscriber);
    }
}
