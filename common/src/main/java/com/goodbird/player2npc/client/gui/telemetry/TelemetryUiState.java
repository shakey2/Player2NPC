package com.goodbird.player2npc.client.gui.telemetry;

import com.player2.playerengine.telemetry.TelemetryClientApi;
import com.player2.playerengine.telemetry.TelemetryClientApi.AccountFileView;
import com.player2.playerengine.telemetry.TelemetryClientApi.AccountView;
import com.player2.playerengine.telemetry.TelemetryClientApi.DataItemView;
import com.player2.playerengine.telemetry.TelemetryClientApi.DeletionScope;
import com.player2.playerengine.telemetry.TelemetryClientApi.DeletionView;
import com.player2.playerengine.telemetry.TelemetryClientApi.ExportResult;
import com.player2.playerengine.telemetry.TelemetryClientApi.SaveResult;
import com.player2.playerengine.telemetry.TelemetryClientApi.StatusView;
import com.player2.playerengine.telemetry.consent.TelemetryCategory;
import com.player2.playerengine.telemetry.consent.TelemetryMode;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * Client-side glue between the Telemetry screens and PlayerEngine's {@link TelemetryClientApi}: one place that
 * reads the API (so a missing or older PlayerEngine degrades to "unavailable" instead of crashing a screen), the
 * fan-out of the API's change callback, and the shared text builders for the owner's deletion and file-error texts.
 * Nothing here is sent to the server and nothing returns an ID, a token, a log line or a file's contents.
 */
public final class TelemetryUiState {
    /** Lowest {@code TelemetryClientApi.API_VERSION} this UI is written for (plan 19 WS1, 24). */
    public static final int REQUIRED_API_VERSION = 3;

    /** Fixed manual-deletion contact (owner text F); passed to the translation as arguments, never translated. */
    static final String MANUAL_DELETION_EMAIL = "zardovdev@gmail.com";
    static final String MANUAL_DELETION_SUBJECT = "Account Deletion Request";

    /** The categories shown to the player, in display order. Jev routing stays hidden (plan 3). */
    static final List<TelemetryCategory> VISIBLE_CATEGORIES = List.of(
            TelemetryCategory.DIAGNOSTICS,
            TelemetryCategory.AI_USAGE,
            TelemetryCategory.LANGUAGE,
            TelemetryCategory.FEATURE_OUTCOMES);

    /** The 20 UI languages that have (or will have) reviewed telemetry-consent translations (plan 14.4). */
    private static final Set<String> SUPPORTED_UI_LOCALES = Set.of(
            "ar_sa", "de_de", "en_us", "es_cl", "es_es", "es_mx", "fr_fr", "hi_in", "id_id", "it_it",
            "ja_jp", "ko_kr", "pt_br", "pt_pt", "ru_ru", "ta_in", "tr_tr", "zh_cn", "zh_hk", "zh_tw");

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM);
    private static final DateTimeFormatter DATE_TIME_FORMAT =
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT);

    private static final CopyOnWriteArrayList<Runnable> SUBSCRIBERS = new CopyOnWriteArrayList<>();
    private static final Runnable API_LISTENER = TelemetryUiState::notifySubscribers;
    private static boolean apiListenerRegistered;

    private TelemetryUiState() {
    }

    /** Everything the Telemetry screens read, taken once per rebuild. {@code available == false}: all else is null. */
    public record Snapshot(
            boolean available,
            AccountView account,
            boolean sendAvailable,
            Map<TelemetryCategory, TelemetryMode> choices,
            Set<TelemetryCategory> newChoice,
            StatusView status,
            AccountFileView accountFile,
            DeletionView deletion) {
        static final Snapshot UNAVAILABLE = new Snapshot(false, null, false, Map.of(), Set.of(), null, null, null);

        public TelemetryMode choice(TelemetryCategory category) {
            TelemetryMode mode = choices.get(category);
            return mode == null ? TelemetryMode.OFF : mode;
        }

        /** True when the player can change choices: eligible account and a readable, writable account file. */
        public boolean canChange() {
            return available && account != null && account.eligible() && !accountFileFailed();
        }

        public boolean accountFileFailed() {
            return accountFile != null
                    && (accountFile.state() == TelemetryClientApi.AccountFileState.READ_FAILED
                    || accountFile.state() == TelemetryClientApi.AccountFileState.SAVE_FAILED);
        }

        public String accountName() {
            return account == null || account.accountName() == null ? "" : account.accountName();
        }
    }

    /**
     * Reads the API. A missing class, a missing method (older PlayerEngine) or an unexpected failure all mean "no
     * usable telemetry engine": the tab then shows only {@code status.engine_unavailable}. The handshake is the
     * method name {@code isAvailableV3}: an older engine does not have it and fails with a linkage error here, and a
     * newer engine no longer has the {@code isAvailable} an older UI would call. {@code API_VERSION} is a
     * compile-time constant (inlined) that is never compared; {@link #REQUIRED_API_VERSION} is only shown in
     * {@code status.engine_unavailable}. Every {@code TelemetryMode} / {@code ItemState} constant must be reached
     * only after this returned an available snapshot, so a missing constant can never escape this catch.
     */
    public static Snapshot read() {
        try {
            if (!TelemetryClientApi.isAvailableV3()) {
                return Snapshot.UNAVAILABLE;
            }
            Map<TelemetryCategory, TelemetryMode> choices = new EnumMap<>(TelemetryCategory.class);
            Map<TelemetryCategory, TelemetryMode> current = TelemetryClientApi.choices();
            if (current != null) {
                choices.putAll(current);
            }
            Set<TelemetryCategory> needing = TelemetryClientApi.categoriesNeedingNewChoice();
            return new Snapshot(
                    true,
                    TelemetryClientApi.account(),
                    TelemetryClientApi.sendAvailable(),
                    Map.copyOf(choices),
                    needing == null ? Set.of() : Set.copyOf(needing),
                    TelemetryClientApi.status(),
                    TelemetryClientApi.accountFile(),
                    TelemetryClientApi.deletionState());
        } catch (LinkageError | RuntimeException unusableEngine) {
            return Snapshot.UNAVAILABLE;
        }
    }

    /** Subscribes to "something changed" (called on the client thread). Safe to call repeatedly with one runnable. */
    public static synchronized void subscribe(Runnable subscriber) {
        if (!SUBSCRIBERS.contains(subscriber)) {
            SUBSCRIBERS.add(subscriber);
        }
        if (!apiListenerRegistered) {
            try {
                TelemetryClientApi.addChangeListener(API_LISTENER);
                apiListenerRegistered = true;
            } catch (LinkageError | RuntimeException unusableEngine) {
                // No engine: nothing will ever change, the screens show the unavailable line.
            }
        }
    }

    public static synchronized void unsubscribe(Runnable subscriber) {
        SUBSCRIBERS.remove(subscriber);
        if (SUBSCRIBERS.isEmpty() && apiListenerRegistered) {
            try {
                TelemetryClientApi.removeChangeListener(API_LISTENER);
            } catch (LinkageError | RuntimeException unusableEngine) {
                // Already gone with the engine.
            }
            apiListenerRegistered = false;
        }
    }

    private static void notifySubscribers() {
        Minecraft.getInstance().execute(() -> {
            for (Runnable subscriber : SUBSCRIBERS) {
                subscriber.run();
            }
        });
    }

    /** Runs {@code onClientThread(result, failure)} on the client thread once {@code future} completes. */
    static <T> void whenDone(CompletableFuture<T> future, BiConsumer<T, Throwable> onClientThread) {
        future.whenComplete((result, failure) ->
                Minecraft.getInstance().execute(() -> onClientThread.accept(result, failure)));
    }

    // ------------------------------------------------------------------ API writes (never block; results hop to the client thread)

    /** Saves a choice with the current disclosure version; failures of the call itself complete exceptionally. */
    static CompletableFuture<SaveResult> setChoice(TelemetryCategory category, TelemetryMode mode) {
        try {
            return TelemetryClientApi.setChoice(category, mode, TelemetryClientApi.disclosureVersion());
        } catch (LinkageError | RuntimeException unusableEngine) {
            return CompletableFuture.failedFuture(unusableEngine);
        }
    }

    static boolean isOk(SaveResult result) {
        return result == SaveResult.OK;
    }

    static CompletableFuture<ExportResult> exportReadableCopy() {
        try {
            return TelemetryClientApi.exportReadableCopy();
        } catch (LinkageError | RuntimeException unusableEngine) {
            return CompletableFuture.failedFuture(unusableEngine);
        }
    }

    /** The collected-data list: outbox, sent, local items and a pending deletion request; empty without an engine. */
    static List<DataItemView> listCollectedData() {
        try {
            List<DataItemView> items = TelemetryClientApi.listCollectedData();
            return items == null ? List.of() : List.copyOf(items);
        } catch (LinkageError | RuntimeException unusableEngine) {
            return List.of();
        }
    }

    static Path dataFolder() {
        try {
            return TelemetryClientApi.dataFolder();
        } catch (LinkageError | RuntimeException unusableEngine) {
            return null;
        }
    }

    static CompletableFuture<DeletionView> requestDeletion(DeletionScope scope) {
        try {
            return TelemetryClientApi.requestDeletion(scope);
        } catch (LinkageError | RuntimeException unusableEngine) {
            return CompletableFuture.failedFuture(unusableEngine);
        }
    }

    /** The line shown after an export: saved (plus a note when it was cut short) or failed. */
    static Component exportMessage(ExportResult result, boolean callFailed) {
        if (callFailed || result == null || !result.ok()) {
            return Component.translatable("screen.player2npc.ui.telemetry.data.export_failed");
        }
        Component saved = Component.translatable("screen.player2npc.ui.telemetry.data.exported",
                result.folder() == null ? "" : result.folder().toString());
        if (!result.truncated()) {
            return saved;
        }
        return Component.empty().append(saved).append(CommonComponents.SPACE)
                .append(Component.translatable("screen.player2npc.ui.telemetry.data.export_truncated"));
    }


    static boolean isSupportedUiLanguage() {
        String selected = Minecraft.getInstance().getLanguageManager().getSelected();
        return selected != null && SUPPORTED_UI_LOCALES.contains(selected.toLowerCase(java.util.Locale.ROOT));
    }

    static String formatDate(Instant instant) {
        return instant == null ? "" : DATE_FORMAT.format(instant.atZone(ZoneId.systemDefault()));
    }

    static String formatDateTime(Instant instant) {
        return instant == null ? "" : DATE_TIME_FORMAT.format(instant.atZone(ZoneId.systemDefault()));
    }

    static String folderText(AccountFileView view) {
        return view == null || view.folder() == null ? "" : view.folder().toString();
    }

    static Component bold(String text) {
        return Component.literal(text == null ? "" : text).withStyle(ChatFormatting.BOLD);
    }

    /** Text D: the account file could not be read or saved. The folder path follows the read/save line as its own paragraph. */
    static List<Component> accountFileErrorLines(AccountFileView view) {
        boolean save = view != null && view.state() == TelemetryClientApi.AccountFileState.SAVE_FAILED;
        return accountFileErrorLines(save, folderText(view));
    }

    static List<Component> accountFileErrorLines(boolean saveFailed, String folder) {
        List<Component> lines = new ArrayList<>(5);
        lines.add(Component.translatable("screen.player2npc.ui.telemetry.account_file.off"));
        lines.add(Component.translatable(saveFailed
                ? "screen.player2npc.ui.telemetry.account_file.save_failed"
                : "screen.player2npc.ui.telemetry.account_file.read_failed"));
        lines.add(Component.literal(folder == null ? "" : folder));
        lines.add(Component.translatable("screen.player2npc.ui.telemetry.account_file.explained"));
        lines.add(Component.translatable("screen.player2npc.ui.telemetry.account_file.action"));
        return lines;
    }

    /**
     * The text for a deletion state: B1 / B2 once the receiving program confirmed the request, B3 while it has not
     * reached it yet, {@code deletion.note_failed} when the note could not be saved (plan 27 Q16). "Received" is shown
     * only for {@code DeletionState.RECEIVED}, the API's confirmed state; nothing here ever says data was removed.
     * When the account file could not be saved for an "All instances" request, text D (save) follows.
     */
    static List<Component> deletionResultLines(DeletionView view, String accountName, Path accountFileFolder) {
        List<Component> lines = new ArrayList<>(6);
        if (view == null || view.state() == null) {
            return lines;
        }
        Component name = bold(accountName);
        switch (view.state()) {
            case RECEIVED -> {
                if (view.scope() == TelemetryClientApi.DeletionScope.ALL_INSTANCES) {
                    lines.add(Component.translatable("screen.player2npc.ui.telemetry.deletion.received.all", name));
                    lines.add(Component.translatable("screen.player2npc.ui.telemetry.deletion.received.all.here"));
                    lines.add(Component.translatable("screen.player2npc.ui.telemetry.deletion.received.all.again"));
                } else {
                    lines.add(Component.translatable("screen.player2npc.ui.telemetry.deletion.received.instance", name));
                    lines.add(Component.translatable("screen.player2npc.ui.telemetry.deletion.received.instance.after"));
                }
            }
            case PENDING -> {
                lines.add(Component.translatable("screen.player2npc.ui.telemetry.deletion.pending"));
                lines.add(Component.translatable("screen.player2npc.ui.telemetry.deletion.pending.note"));
            }
            case NOTE_FAILED ->
                    lines.add(Component.translatable("screen.player2npc.ui.telemetry.deletion.note_failed"));
            case NONE -> {
            }
        }
        if (view.accountFileSaveFailed() && view.state() != TelemetryClientApi.DeletionState.NONE
                && view.state() != TelemetryClientApi.DeletionState.NOTE_FAILED) {
            lines.addAll(accountFileErrorLines(true, accountFileFolder == null ? "" : accountFileFolder.toString()));
        }
        return lines;
    }
}
