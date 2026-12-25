package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.companion.onboarding.OnboardingPage;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;

/** Focus belongs to a page and a control identity, never just to a list position. */
final class OnboardingNavigation {
    record Focus(int page, int index, String id) { }
    private final Set<Integer> held = new HashSet<>();
    private final int[] scrolls = new int[OnboardingPage.LAST + 1];

    int scroll(int page) { return scrolls[page]; }
    void scroll(int page, int value) { scrolls[page] = value; }

    static int restore(Focus old, int page, List<String> ids, List<Boolean> active) {
        if (old == null || old.page() != page || old.index() < 0 || old.index() >= ids.size()) return -1;
        return old.id().equals(ids.get(old.index())) && active.get(old.index()) ? old.index() : -1;
    }
    boolean press(int key) { return held.add(key); }
    void release(int key) { held.remove(key); }
    void shown(IntPredicate down) {
        held.clear();
        for (int key : new int[]{257, 335, 32}) if (down.test(key)) held.add(key);
    }
}
