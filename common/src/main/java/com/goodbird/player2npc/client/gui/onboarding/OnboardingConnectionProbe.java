package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.client.gui.ExternalLinks;
import com.goodbird.player2npc.companion.onboarding.OnboardingFields;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Per-screen polling and press/link fences; all state changes run on the supplied client executor. */
public final class OnboardingConnectionProbe {
    public record Connection(boolean connected, boolean app) { }
    public interface Port {
        Connection check();
        void serverCheck();
        void authorize(boolean server, Consumer<String> link, Consumer<Boolean> done);
        void openLink(String link, boolean server);
        void warning(Throwable failure);
    }
    private final Port port;
    private final LongSupplier clock;
    private final Executor worker;
    private final Executor client;
    private final Runnable changed;
    private String checkedBy = "";
    private boolean visible;
    private boolean running;
    private boolean connected;
    private boolean awaitingLink;
    private boolean warned;
    private int generation;
    private int press;
    private long next;
    private long serverSent;
    private boolean serverPending;
    private String status = "connect.checking";

    public OnboardingConnectionProbe(Port port, LongSupplier clock, Executor worker, Executor client, Runnable changed) {
        this.port = port; this.clock = clock; this.worker = worker; this.client = client; this.changed = changed;
    }
    public void show(String by) {
        boolean modeChanged = !checkedBy.equals(by);
        if (visible && !modeChanged) return;
        visible = true; generation++;
        if (modeChanged) { connected = false; status = "connect.checking"; }
        checkedBy = by; next = clock.getAsLong(); serverPending = false;
        tick();
    }
    public void stop() { visible = false; generation++; press++; awaitingLink = false; }
    public void reset() { stop(); connected = false; checkedBy = ""; warned = false; status = "connect.checking"; }
    public boolean connected() { return connected; }
    public boolean server() { return OnboardingFields.CHECKED_BY_SERVER.equals(checkedBy); }
    public String status() { return status; }
    public void tick() {
        if (!visible || connected) return;
        long now = clock.getAsLong();
        if (server() && serverPending && now - serverSent >= 100 && !"connect.failed".equals(status)) {
            setStatus("connect.server_unknown");
        }
        if (now < next || !server() && running) return;
        if (server()) {
            next = now + 100;
            serverSent = now; serverPending = true;
            port.serverCheck();
        } else if (OnboardingFields.CHECKED_BY_CLIENT.equals(checkedBy)) {
            running = true;
            int request = generation;
            try {
                worker.execute(() -> {
                    Connection answer = null;
                    Throwable error = null;
                    try { answer = port.check(); }
                    catch (RuntimeException failure) { error = failure; }
                    Connection value = answer; Throwable failure = error;
                    client.execute(() -> {
                        running = false;
                        if (request != generation || !visible) return;
                        next = clock.getAsLong() + 100;
                        if (failure != null && !warned) { warned = true; port.warning(failure); }
                        if (value != null && value.connected()) success(value.app() ? "connect.app_connected" : "connect.web_connected");
                        else if (!connected && !"connect.authorizing".equals(status) && !"connect.failed".equals(status)) setStatus("connect.not_connected");
                    });
                });
            } catch (RuntimeException refused) {
                running = false; next = now + 100;
                if (!warned) { warned = true; port.warning(refused); }
                setStatus("connect.not_connected");
            }
        }
    }
    public void accept(Map<String, String> fields) {
        if (!visible || !server()) return;
        if (fields.containsKey(OnboardingFields.DUE) && !"true".equals(fields.get(OnboardingFields.DUE))) return;
        serverPending = false;
        String state = fields.get(OnboardingFields.CONNECTION_STATE);
        if (OnboardingFields.CONNECTION_CONNECTED.equals(state)) success("connect.server_connected");
        else if (!connected) setStatus(switch (state == null ? "" : state) {
            case "checking" -> "connect.checking";
            case "not_connected" -> "connect.not_connected";
            case "signing_in" -> "connect.authorizing";
            case "sign_in_failed" -> "connect.failed";
            default -> "connect.server_unknown";
        });
        if (fields.containsKey(OnboardingFields.SIGN_IN_LINK)) link(fields.get(OnboardingFields.SIGN_IN_LINK), press, generation);
    }
    public void authorize() {
        if (!visible || connected || !(server() || OnboardingFields.CHECKED_BY_CLIENT.equals(checkedBy))) return;
        awaitingLink = true;
        int attempt = ++press; int session = generation;
        setStatus("connect.authorizing");
        try {
            port.authorize(server(), url -> client.execute(() -> link(url, attempt, session)), ok -> client.execute(() -> {
                if (!visible || session != generation || attempt != press || connected) return;
                if (ok) success("connect.web_connected");
                else { awaitingLink = false; setStatus("connect.failed"); }
            }));
        } catch (RuntimeException failure) { awaitingLink = false; setStatus("connect.failed"); }
    }
    private void link(String url, int attempt, int session) {
        if (!visible || !awaitingLink || attempt != press || session != generation) return;
        awaitingLink = false;
        if (server() && ExternalLinks.checkedServerLink(url).isEmpty()) { setStatus("connect.failed"); return; }
        port.openLink(url, server());
    }
    private void success(String value) { connected = true; setStatus(value); }
    private void setStatus(String value) {
        if (!status.equals(value)) { status = value; changed.run(); }
    }
}
