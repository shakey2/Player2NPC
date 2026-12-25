package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.companion.onboarding.OnboardingFields;
import com.goodbird.player2npc.companion.onboarding.OnboardingPage;
import java.util.Map;

/** Per-join guide state. Only the server can make the guide due or finished. No game objects. */
public final class OnboardingFlow {
    public enum State { IDLE, DUE, SHOWING, CLOSED }
    private State state = State.IDLE;
    private int page = OnboardingPage.FIRST;
    private boolean pageSaved = true;
    private boolean finishing;
    private boolean finishFailed;
    private long finishAt;

    public void accept(Map<String, String> fields) {
        if ("version_mismatch".equals(fields.get("state")) || !fields.containsKey(OnboardingFields.DUE)) return;
        if ("false".equals(fields.get(OnboardingFields.DUE))) {
            state = State.CLOSED;
            finishing = false;
            return;
        }
        if (!"true".equals(fields.get(OnboardingFields.DUE)) || state == State.CLOSED) return;
        if (state == State.IDLE) {
            try { page = Math.max(OnboardingPage.FIRST, Math.min(Integer.parseInt(fields.get(OnboardingFields.PAGE)), OnboardingPage.LAST)); }
            catch (RuntimeException ignored) { page = OnboardingPage.FIRST; }
            state = State.DUE;
        }
        pageSaved = !"false".equals(fields.get(OnboardingFields.PAGE_SAVED));
        if (finishing && "save_failed".equals(fields.get("actionResult"))) failFinish();
    }

    public boolean canOpen(boolean playerAlive, boolean level, boolean overlay, boolean otherScreen) {
        return state == State.DUE && playerAlive && level && !overlay && !otherScreen;
    }
    public void shown() { if (state == State.DUE) state = State.SHOWING; }
    public void replaced() { if (state == State.SHOWING) state = State.DUE; }
    public boolean next(boolean connected, boolean saving) {
        if (!live() || finishing || saving || lastPage() || OnboardingPage.CONNECT.is(page) && !connected) return false;
        page++;
        return true;
    }
    public boolean back(boolean saving) {
        if (!live() || finishing || saving || !hasBack()) return false;
        page--;
        return true;
    }
    /** Never back to the connection page: it is done once the player is past it. */
    public boolean hasBack() { return page > OnboardingPage.CONNECT.number() + 1; }
    public boolean lastPage() { return page == OnboardingPage.LAST; }
    public boolean finish(long tick) {
        if (!live() || !lastPage() || finishing) return false;
        finishing = true;
        finishFailed = false;
        finishAt = tick;
        return true;
    }
    public boolean tick(long tick) {
        if (!finishing || tick - finishAt < 100) return false;
        failFinish();
        return true;
    }
    private void failFinish() { finishing = false; finishFailed = true; }
    public boolean close() {
        if (!live() || finishing) return false;
        state = State.CLOSED;
        return true;
    }
    public void openingFailed() { state = State.CLOSED; finishing = false; }
    public void quit() {
        state = State.IDLE; page = OnboardingPage.FIRST; pageSaved = true; finishing = false; finishFailed = false;
    }
    private boolean live() { return state == State.DUE || state == State.SHOWING; }
    public State state() { return state; }
    public int page() { return page; }
    public boolean pageSaved() { return pageSaved; }
    public boolean finishing() { return finishing; }
    public boolean finishFailed() { return finishFailed; }
}
