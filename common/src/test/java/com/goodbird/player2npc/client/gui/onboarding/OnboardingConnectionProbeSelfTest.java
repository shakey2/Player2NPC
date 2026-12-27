package com.goodbird.player2npc.client.gui.onboarding;

import static com.goodbird.player2npc.client.gui.onboarding.OnboardingFlowSelfTest.check;
import com.goodbird.player2npc.companion.onboarding.OnboardingFields;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public final class OnboardingConnectionProbeSelfTest {
    private static class Port implements OnboardingConnectionProbe.Port {
        int checks, serverChecks, authorizations, warnings;
        boolean connected, app;
        Consumer<String> link;
        Consumer<Boolean> done;
        final List<String> opened = new ArrayList<>();
        @Override public OnboardingConnectionProbe.Connection check() { checks++; return new OnboardingConnectionProbe.Connection(connected, app); }
        @Override public void serverCheck() { serverChecks++; }
        @Override public void authorize(boolean server, Consumer<String> link, Consumer<Boolean> done) { authorizations++; this.link = link; this.done = done; }
        @Override public void openLink(String url, boolean server) { opened.add(url); }
        @Override public void warning(Throwable failure) { warnings++; }
    }
    private static final class Harness {
        long tick;
        int changes;
        final Port port = new Port();
        final Queue<Runnable> work = new ArrayDeque<>();
        final OnboardingConnectionProbe probe = new OnboardingConnectionProbe(port, () -> tick, work::add, Runnable::run, () -> changes++);
    }
    public static void main(String[] args) throws Exception {
        answeredRounds();
        Harness h = new Harness();
        h.probe.show("client");
        check(h.work.size() == 1 && h.port.authorizations == 0, "first quiet check queued immediately");
        h.tick = 200; h.probe.tick(); check(h.work.size() == 1, "no parallel check");
        h.work.remove().run();
        h.tick = 299; h.probe.tick(); check(h.work.isEmpty(), "100 ticks measured after completion");
        h.tick = 300; h.probe.tick(); check(h.work.size() == 1, "retry at 100");
        h.port.connected = true; h.port.app = true; h.work.remove().run();
        check(h.probe.connected() && h.probe.status().equals("connect.app_connected"), "app success");
        h.tick = 900; h.probe.tick(); check(h.work.isEmpty(), "stop after success");
        h.probe.authorize(); check(h.port.authorizations == 0, "Authorize disabled when connected");

        h = new Harness(); h.probe.show("client"); h.probe.stop(); h.port.connected = true; h.work.remove().run();
        check(!h.probe.connected(), "removed/page-changed late answer dropped");
        h.probe.reset(); h.probe.show("client");
        h.probe.authorize(); var oldLink = h.port.link;
        h.probe.authorize(); oldLink.accept("https://old.example");
        check(h.port.opened.isEmpty(), "old press callback fenced");
        h.port.link.accept("https://new.example"); h.port.link.accept("https://duplicate.example");
        check(h.port.opened.equals(List.of("https://new.example")) && h.port.authorizations == 2, "one link per press, repeated press asks again");
        h.probe.authorize(); h.probe.stop(); h.port.link.accept("https://behind.example");
        check(h.port.opened.size() == 1, "no link behind a replacement screen");
        h.probe.reset(); h.probe.show("server");
        check(h.port.serverChecks == 1 && h.port.checks == 1, "server mode never checks this computer");
        for (String state : new String[]{"checking", "not_connected", "signing_in", "sign_in_failed", "check_failed", ""}) {
            h.probe.accept(Map.of(OnboardingFields.CONNECTION_STATE, state));
            check(!h.probe.connected(), "server state " + state + " keeps Next locked");
            int before = h.port.authorizations;
            h.probe.authorize(); check(h.port.authorizations == before + 1, "Authorize always available until connected");
        }
        h.probe.stop(); h.probe.show("server");
        h.probe.accept(Map.of(OnboardingFields.SIGN_IN_LINK, "https://unsolicited.example"));
        check(h.port.opened.size() == 1, "unsolicited server link ignored");
        for (String bad : new String[]{"http://example.org", "file:///tmp/none", "https:///missing", "broken text", "https://"}) {
            h.probe.authorize();
            h.probe.accept(Map.of(OnboardingFields.SIGN_IN_LINK, bad));
            check(h.probe.status().equals("connect.failed") && h.port.opened.size() == 1, "invalid URL " + bad);
        }
        h.probe.authorize();
        h.probe.accept(Map.of(OnboardingFields.SIGN_IN_LINK, "https://example.org/authorize"));
        h.probe.accept(Map.of(OnboardingFields.SIGN_IN_LINK, "https://example.org/duplicate"));
        check(h.port.opened.size() == 2, "one safe server link per press");
        h.probe.stop(); h.probe.show("server");
        h.tick += 100; int sends = h.port.serverChecks; h.probe.tick();
        check(h.port.serverChecks == sends + 1 && h.probe.status().equals("connect.server_unknown"), "silence retries and stays locked");
        h.probe.accept(Map.of(OnboardingFields.CONNECTION_STATE, "connected"));
        h.probe.accept(Map.of(OnboardingFields.CONNECTION_STATE, "sign_in_failed"));
        check(h.probe.connected() && h.probe.status().equals("connect.server_connected"), "first success wins");
        h.tick += 100; sends = h.port.serverChecks; h.probe.tick(); check(h.port.serverChecks == sends, "server stops after success");
        offThread();
        System.out.println("onboardingConnectionProbeSelfTest: passed");
    }
    private static void answeredRounds() {
        for (int later : new int[]{0, 1, 2}) {
            var h = new Harness(); h.probe.show("server");
            // Replies drift by 0/1/2 ticks each round, but all arrive within 100 ticks of sending.
            // r2 incorrectly times out at the *previous answer* + 100, before the next reply.
            for (int tick = 0; tick < 800; tick++) {
                h.tick = tick; h.probe.tick();
                int round = tick / 100;
                if (tick == round * 100 + 2 + round * later) {
                    h.probe.accept(Map.of(OnboardingFields.CONNECTION_STATE, "not_connected"));
                    if (round == 0) h.changes = 0;
                }
                if (tick >= 2) {
                    check(h.probe.status().equals("connect.not_connected"), "answered server rounds never flicker, drift=" + later + " tick=" + tick);
                    check(h.changes == 0, "answered rounds never rebuild/re-narrate the page");
                }
            }
            check(h.port.serverChecks == 8, "server checks retain their 100-tick rhythm");
            // Stop answering: the request at 800, not the last answer, owns the deadline at 900.
            for (int tick = 800; tick < 900; tick++) {
                h.tick = tick; h.probe.tick();
                check(h.probe.status().equals("connect.not_connected") && h.changes == 0, "unanswered request gets the full 100 ticks");
            }
            h.tick = 900; h.probe.tick();
            check(h.probe.status().equals("connect.server_unknown") && h.changes == 1, "real silence announces once at the send deadline");
            for (int tick = 901; tick <= 1200; tick++) { h.tick = tick; h.probe.tick(); }
            check(h.probe.status().equals("connect.server_unknown") && h.changes == 1 && h.port.serverChecks == 13,
                    "unknown stays through retries until an answer");
            h.probe.accept(Map.of(OnboardingFields.CONNECTION_STATE, "not_connected"));
            check(h.probe.status().equals("connect.not_connected") && h.changes == 2, "answer clears silence once");
            h.probe.accept(Map.of());
            check(h.probe.status().equals("connect.server_unknown"), "missing state is immediately unknown");
            h.probe.accept(Map.of(OnboardingFields.CONNECTION_STATE, "not_connected"));
            h.probe.accept(Map.of(OnboardingFields.CONNECTION_STATE, "check_failed"));
            check(h.probe.status().equals("connect.server_unknown"), "check_failed is immediately unknown");
        }
    }
    private static void offThread() throws Exception {
        Thread calling = Thread.currentThread();
        AtomicReference<Thread> checked = new AtomicReference<>();
        var executor = Executors.newSingleThreadExecutor();
        try {
            var port = new Port() {
                @Override public OnboardingConnectionProbe.Connection check() { checked.set(Thread.currentThread()); return super.check(); }
            };
            var probe = new OnboardingConnectionProbe(port, () -> 0L, executor, Runnable::run, () -> { });
            probe.show("client");
            executor.shutdown(); check(executor.awaitTermination(10, TimeUnit.SECONDS), "check finished");
            check(checked.get() != null && checked.get() != calling && port.authorizations == 0, "check uses worker, never authenticate");
        } finally { executor.shutdownNow(); }
    }
}
