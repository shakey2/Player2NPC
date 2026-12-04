package com.goodbird.player2npc.client.gui.telemetry;

import com.player2.playerengine.telemetry.TelemetryClientApi.AccountView;
import com.player2.playerengine.telemetry.TelemetryClientApi.DeletionScope;
import com.player2.playerengine.telemetry.TelemetryClientApi.DeletionState;
import com.player2.playerengine.telemetry.TelemetryClientApi.DeletionView;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Deterministic checks for the telemetry screens' async-callback ownership (S6) and the deletion fallback match
 * (R12). Delayed futures complete through a manual queue that stands in for the client-thread executor, using the
 * same guard calls as the dialogs and the tab panel.
 */
public final class TelemetryGuiSelfTest {
    private static final Instant CLICK = Instant.parse("2026-11-23T10:00:00Z");
    private static final String ACCOUNT = "Test";

    private TelemetryGuiSelfTest() {
    }

    public static void main(String[] args) {
        runAll();
        System.out.println("TelemetryGuiSelfTest: all checks passed");
    }

    public static void runAll() {
        dialogOwnership();
        tabOwnership();
        deletionFallback();
        structuredText();
    }

    // ------------------------------------------------------------------ S6

    private static void dialogOwnership() {
        Object dialog = new Object();
        Object parent = new Object();
        Object replacement = new Object();
        check(TelemetryDisplayOwner.onDisplay(false, dialog, dialog), "dialog on display owns its callback");
        check(!TelemetryDisplayOwner.onDisplay(true, dialog, dialog), "removed dialog does not own");
        check(!TelemetryDisplayOwner.onDisplay(false, parent, dialog), "parent on display: dialog does not own");
        check(!TelemetryDisplayOwner.onDisplay(false, replacement, dialog), "replacement: dialog does not own");
        check(!TelemetryDisplayOwner.onDisplay(false, null, dialog), "no screen (kick): dialog does not own");

        for (String scenario : List.of("close", "replace", "parent", "kick")) {
            Queue<Runnable> clientThread = new ArrayDeque<>();
            CompletableFuture<String> future = new CompletableFuture<>();
            Object[] current = {dialog};
            boolean[] removed = {false};
            boolean[] resultKept = {false};
            List<String> uiActions = new ArrayList<>();
            future.whenComplete((r, f) -> clientThread.add(() -> {
                resultKept[0] = true;
                if (!TelemetryDisplayOwner.onDisplay(removed[0], current[0], dialog)) {
                    return;
                }
                uiActions.add("rebuild");
            }));
            switch (scenario) {
                case "close" -> removed[0] = true;
                case "replace" -> current[0] = replacement;
                case "parent" -> {
                    removed[0] = true;
                    current[0] = parent;
                }
                default -> current[0] = null;
            }
            future.complete("done");
            clientThread.forEach(Runnable::run);
            check(resultKept[0], "dialog result kept after " + scenario);
            check(uiActions.isEmpty(), "dialog UI untouched after " + scenario + ": " + uiActions);
        }
    }

    private static void tabOwnership() {
        for (String scenario : List.of("ordinary-close", "forced-replacement", "return-to-parent", "still-open", "resize")) {
            Object[] screen = {"hub"};
            TelemetryDisplayOwner.Lifetime lifetime =
                    new TelemetryDisplayOwner.Lifetime(() -> "hub".equals(screen[0]));
            lifetime.opened();
            long token = lifetime.token();
            Queue<Runnable> clientThread = new ArrayDeque<>();
            CompletableFuture<String> export = new CompletableFuture<>();
            CompletableFuture<String> off = new CompletableFuture<>();
            List<String> actions = new ArrayList<>();
            String[] kept = new String[2];
            export.whenComplete((r, f) -> clientThread.add(() -> {
                kept[0] = r;
                if (lifetime.owns(token)) {
                    actions.add("openFolder");
                    actions.add("rebuild");
                }
            }));
            off.whenComplete((r, f) -> clientThread.add(() -> {
                kept[1] = r;
                if (lifetime.owns(token)) {
                    actions.add("rebuild");
                }
            }));
            switch (scenario) {
                case "ordinary-close" -> {
                    lifetime.closed();
                    screen[0] = null;
                }
                case "forced-replacement" -> screen[0] = "other";
                case "return-to-parent" -> {
                    // the hub opened a dialog (removed), then the dialog returned to it (init again)
                    lifetime.closed();
                    screen[0] = "dialog";
                    screen[0] = "hub";
                    lifetime.opened();
                }
                case "resize" -> {
                    // repeated init without removed(): the lifetime is kept
                    lifetime.opened();
                    lifetime.opened();
                }
                default -> {
                }
            }
            export.complete("export");
            off.complete("off");
            clientThread.forEach(Runnable::run);
            check("export".equals(kept[0]) && "off".equals(kept[1]), "tab results kept after " + scenario);
            if (scenario.equals("still-open") || scenario.equals("resize")) {
                check(actions.equals(List.of("openFolder", "rebuild", "rebuild")),
                        "open hub still acts on its own callbacks: " + actions);
            } else {
                check(actions.isEmpty(), "tab opens no folder and rebuilds nothing after " + scenario + ": " + actions);
            }
        }
    }

    // ------------------------------------------------------------------ structured text (Appendix T)

    private static void structuredText() {
        List<TelemetryText.Line> all = TelemetryText.parse(
                "# Heading\n- Bullet one\n- §lKey:§r detail\n\nPlain closing line");
        check(all.equals(List.of(
                        new TelemetryText.Line(TelemetryText.Role.HEADING, "Heading"),
                        new TelemetryText.Line(TelemetryText.Role.BULLET, "Bullet one"),
                        new TelemetryText.Line(TelemetryText.Role.BULLET, "§lKey:§r detail"),
                        new TelemetryText.Line(TelemetryText.Role.GAP, ""),
                        new TelemetryText.Line(TelemetryText.Role.PLAIN, "Plain closing line"))),
                "each role, GAP and the bold span kept inside the text: " + all);
        List<TelemetryText.Line> plain = TelemetryText.parse("Just one sentence, no markers.");
        check(plain.equals(List.of(new TelemetryText.Line(TelemetryText.Role.PLAIN, "Just one sentence, no markers."))),
                "a value without markers is one PLAIN line: " + plain);
        List<TelemetryText.Line> crlf = TelemetryText.parse("# Heading\r\n- Bullet\r\n\r\nPlain\r");
        check(crlf.equals(List.of(
                        new TelemetryText.Line(TelemetryText.Role.HEADING, "Heading"),
                        new TelemetryText.Line(TelemetryText.Role.BULLET, "Bullet"),
                        new TelemetryText.Line(TelemetryText.Role.GAP, ""),
                        new TelemetryText.Line(TelemetryText.Role.PLAIN, "Plain"))),
                "CRLF line ends are tolerated: " + crlf);
        for (String notAtStart : List.of(" # Heading", " - Bullet", "text # not a heading", "x- y")) {
            List<TelemetryText.Line> lines = TelemetryText.parse(notAtStart);
            check(lines.equals(List.of(new TelemetryText.Line(TelemetryText.Role.PLAIN, notAtStart))),
                    "a marker not at the line start is PLAIN: " + lines);
        }
        for (String unknown : List.of("#Heading", "## Heading", "-Bullet", "* Bullet", "#")) {
            check(TelemetryText.parse(unknown).get(0).role() == TelemetryText.Role.PLAIN,
                    "an unknown or extra marker is PLAIN: " + unknown);
        }
        List<TelemetryText.Line> percent = TelemetryText.parse("- Kept for 100 % of the time\nand 5% more");
        check(percent.equals(List.of(
                        new TelemetryText.Line(TelemetryText.Role.BULLET, "Kept for 100 % of the time"),
                        new TelemetryText.Line(TelemetryText.Role.PLAIN, "and 5% more"))),
                "a literal % is kept as written: " + percent);
        check(TelemetryText.parse(null).isEmpty(), "a null value parses to nothing");
        check(TelemetryText.DROPPED.equals("~"), "the dropped-section value is exactly ~");
    }

    // ------------------------------------------------------------------ R12

    private static void deletionFallback() {
        for (DeletionScope scope : DeletionScope.values()) {
            DeletionScope other = scope == DeletionScope.THIS_INSTANCE
                    ? DeletionScope.ALL_INSTANCES : DeletionScope.THIS_INSTANCE;
            check(isNoteFailed(pending(scope, CLICK.minusSeconds(60)), scope, ACCOUNT),
                    "old pending " + scope + " request does not match");
            check(isNoteFailed(pending(other, CLICK.plusSeconds(1)), scope, ACCOUNT),
                    "current pending request of the other scope does not match " + scope);
            check(isNoteFailed(pending(scope, null), scope, ACCOUNT), "pending without request time does not match");
            check(isNoteFailed(new DeletionView(DeletionState.RECEIVED, scope, CLICK.plusSeconds(1),
                    CLICK.plusSeconds(2), false), scope, ACCOUNT), "received state does not stand in for " + scope);
            check(isNoteFailed(pending(scope, CLICK.plusSeconds(1)), scope, "Someone"),
                    "other account's pending request does not match " + scope);
            DeletionView current = pending(scope, CLICK.plusSeconds(1));
            check(match(current, scope, ACCOUNT) == current, "matching current pending " + scope + " request matches");
            DeletionView atClick = pending(scope, CLICK);
            check(match(atClick, scope, ACCOUNT) == atClick, "pending requested exactly at the click matches");
        }
    }

    private static DeletionView pending(DeletionScope scope, Instant at) {
        return new DeletionView(DeletionState.PENDING, scope, at, null, false);
    }

    private static DeletionView match(DeletionView view, DeletionScope scope, String account) {
        TelemetryUiState.Snapshot now = new TelemetryUiState.Snapshot(
                true, new AccountView(true, true, false, "00000000-0000-0000-0000-000000000000", account),
                true, Map.of(), Set.of(), null, null, view);
        return TelemetryDeletionScreen.fallbackAfterFailure(scope, ACCOUNT, CLICK, now);
    }

    private static boolean isNoteFailed(DeletionView view, DeletionScope scope, String account) {
        DeletionView shown = match(view, scope, account);
        return shown != view && shown.state() == DeletionState.NOTE_FAILED && shown.scope() == scope;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Telemetry GUI self-test failed: " + message);
        }
    }
}
