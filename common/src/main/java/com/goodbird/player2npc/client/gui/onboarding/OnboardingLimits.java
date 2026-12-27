package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.onboarding.OnboardingPage;
import com.player2.playerengine.player2api.BudgetLimitChange;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The spending limits page: two of the numbers the Budget &amp; Joules tab also has, read from that tab's snapshot and
 * saved through that tab's own update. The server changes only the number it is sent, so nothing else a player set can
 * be lost, and nothing is sent unless the player typed another number than the saved one. What the player types is a
 * draft; the saved number is always the server's. A limit that is off shows as an empty field, so that typing "50"
 * can't become "500". No game objects.
 */
public final class OnboardingLimits {
    /**
     * @param id the tab's action, which is also the number's name in its snapshot
     * @param maximum the highest number the tab takes
     * @param softId the soft limit that must act before this one while both are on: a lower number of calls, but a
     *               higher number of Joules, because companions stop when the balance is below it
     */
    public record Limit(String id, int maximum, String softId) { }
    public static final Limit CALLS = new Limit("hardCalls", 999_999, "softCalls");
    public static final Limit JOULES = new Limit("hardJoules", 999_999_999, "softJoules");
    public static final List<Limit> ALL = List.of(CALLS, JOULES);

    public enum Access { LOADING, UNAVAILABLE, READ_ONLY, LOAD_FAILED, EDITABLE }
    /** What is wrong with a typed number, before it is sent. */
    public enum Problem { NONE, NOT_A_NUMBER, TOO_HIGH, NOT_ABOVE_SOFT, NOT_BELOW_SOFT }

    /** Results of this class; the others are the server's reason codes. */
    public static final String OK = "ok";
    public static final String UNCHANGED = "unchanged";
    public static final String UNAVAILABLE = "unavailable";
    private static final int TIMEOUT_TICKS = 100;

    public interface Port {
        /** The Budget tab's update: one number. */
        void save(String action, int value);
        void request();
    }
    private record Sent(Limit limit, int value, long tick) { }

    private final Port port;
    private Map<String, String> fields;
    private final Map<Limit, String> drafts = new HashMap<>();
    /** Answers come in the order of the updates. */
    private final ArrayDeque<Sent> waiting = new ArrayDeque<>();
    /** The newest number sent for each limit. */
    private final Map<Limit, Integer> lastSent = new HashMap<>();
    private final Map<Limit, String> results = new HashMap<>();
    /** {@link #OK} for these comes from a number the server showed, not from the answer to the save. */
    private final Set<Limit> concluded = new HashSet<>();
    private boolean open;
    /** When the page last asked for the numbers because saves were overdue. */
    private long askedAt;
    /** All those questions without an answer yet. Each answer comes after those of the saves before its question only. */
    private final ArrayDeque<Long> asked = new ArrayDeque<>();
    /** The first tick without any numbers from the server; -1 before it. */
    private long loadingSince = -1;
    private boolean loadingTooLong;

    public OnboardingLimits(Port port) { this.port = port; }

    public void reset() {
        fields = null; open = false; loadingSince = -1; loadingTooLong = false;
        drafts.clear(); waiting.clear(); lastSent.clear(); results.clear(); concluded.clear(); askedAt = 0; asked.clear();
    }

    /** The guide shows {@code page}, for the first time or again. */
    public void open(int page) {
        boolean limits = OnboardingPage.LIMITS.is(page);
        if (limits && !open) { drafts.clear(); results.clear(); loadingSince = -1; loadingTooLong = false; }
        open = limits;
        if (limits) port.request();
    }

    /** The player goes on or back: a good number they typed is saved, a wrong one is dropped. */
    public void leave(long tick) {
        if (!open) return;
        results.clear();
        for (Limit limit : ALL) {
            if (access() == Access.EDITABLE && changed(limit) && problem(limit) == Problem.NONE) send(limit, tick);
        }
        drafts.clear();
        open = false;
    }

    /** A number typed on the page could not be saved after the player had left it. */
    public boolean lostAfterLeaving() {
        return !open && ALL.stream().anyMatch(this::failed);
    }

    public void accept(Player2NpcTab tab, Map<String, String> answer) {
        boolean mismatch = tab == Player2NpcTab.UNKNOWN && "version_mismatch".equals(answer.get("state"));
        if (!mismatch && tab != Player2NpcTab.BUDGET) return;
        String source = fields == null ? null : fields.get("source");
        fields = Map.copyOf(answer);
        // Numbers typed for a player's own limits must not land in the server's, or the other way round.
        if (source != null && fields.containsKey("source") && !source.equals(fields.get("source"))) drafts.clear();
        if (mismatch) {
            waiting.forEach(sent -> results.put(sent.limit(), UNAVAILABLE));
            waiting.clear(); asked.clear();
        } else if (answer.containsKey("actionResult")) {
            if (!waiting.isEmpty()) answered(waiting.poll(), answer.get("actionResult"));
        } else if (!asked.isEmpty()) {
            long question = asked.poll();
            waiting.removeIf(sent -> sent.tick() < question);
        }
        for (Limit limit : ALL) {
            Integer saved = saved(limit);
            if (saved == null || unconfirmed(limit)) continue;
            // The number the server shows counts, whatever became of the answer.
            if (failed(limit) && saved.equals(lastSent.get(limit)) && !changed(limit)) {
                results.put(limit, OK);
                concluded.add(limit);
                drafts.remove(limit);
            } else if (OK.equals(results.get(limit)) && !saved.equals(lastSent.get(limit))) {
                // Another number is in force now. A concluded "ok" was wrong: that number was there before the save.
                results.remove(limit);
                if (!concluded.remove(limit)) continue;
                if (open) drafts.put(limit, String.valueOf(lastSent.get(limit)));
                else results.put(limit, UNAVAILABLE);
            } else if (open && UNAVAILABLE.equals(results.get(limit))) results.remove(limit);
        }
    }

    private void answered(Sent sent, String result) {
        Limit limit = sent.limit();
        Integer typed = drafts.containsKey(limit) ? value(limit) : null;
        boolean typedSinceThen = drafts.containsKey(limit) && !Integer.valueOf(sent.value()).equals(typed);
        // "ok" with another number in the snapshot: an older server could not write the player's file.
        String outcome = OK.equals(result) && !Integer.valueOf(sent.value()).equals(saved(limit)) ? "save_failed" : result;
        // A newer number of the same limit is still on its way: its answer counts.
        if (typedSinceThen || unconfirmed(limit)) return;
        if (OK.equals(outcome)) drafts.remove(limit);
        concluded.remove(limit);
        results.put(limit, outcome);
    }

    /** @return whether an answer is overdue, so the page has to be drawn again */
    public boolean tick(long tick) {
        if (open && fields == null && !loadingTooLong) {
            if (loadingSince < 0) loadingSince = tick;
            loadingTooLong = tick - loadingSince >= TIMEOUT_TICKS;
            if (loadingTooLong) port.request();
            return loadingTooLong;
        }
        if (waiting.stream().noneMatch(sent -> !overdue(sent) && tick - sent.tick() >= TIMEOUT_TICKS)) return false;
        // They stay in the queue, so a late answer still finds its own save.
        waiting.forEach(sent -> results.put(sent.limit(), UNAVAILABLE));
        askedAt = tick;
        asked.add(tick);
        port.request();
        return true;
    }

    public Access access() {
        if (fields == null) return loadingTooLong ? Access.UNAVAILABLE : Access.LOADING;
        if (ALL.stream().anyMatch(limit -> saved(limit) == null)) return Access.UNAVAILABLE;
        if ("true".equals(fields.get("canManage"))) return Access.EDITABLE;
        return "true".equals(fields.get("canManageGlobal")) ? Access.LOAD_FAILED : Access.READ_ONLY;
    }
    /** The limits of the server's own file count for everyone; a player's file only for that player. */
    public boolean shared() { return !"player-budget.json".equals(fields == null ? null : fields.get("source")); }
    public int windowMinutes() {
        Integer minutes = number("windowMinutes");
        return minutes == null || minutes < 1 ? 60 : minutes;
    }
    /** The number on the server; null while there is none. */
    public Integer saved(Limit limit) { return number(limit.id()); }
    public int soft(Limit limit) {
        Integer soft = number(limit.softId());
        return soft == null ? 0 : soft;
    }
    private Integer number(String field) {
        try { return fields == null || !fields.containsKey(field) ? null : Math.max(0, Integer.parseInt(fields.get(field))); }
        catch (NumberFormatException broken) { return null; }
    }

    /** What the field shows: the player's draft, or else the number on the server. */
    public String text(Limit limit) { return drafts.getOrDefault(limit, untouched(limit)); }
    /** The field without a draft: the number that is being saved, or the saved one; nothing when that is 0. */
    private String untouched(Limit limit) {
        Integer number = expected(limit);
        return Integer.valueOf(0).equals(number) ? "" : String.valueOf(number);
    }
    /** What the server has, or will have once the newest number sent has arrived. */
    private Integer expected(Limit limit) { return waiting(limit) ? lastSent.get(limit) : saved(limit); }
    /** An empty field stands for a limit that is off. */
    private boolean emptyIsOff(Limit limit) {
        return Integer.valueOf(0).equals(expected(limit)) && drafts.get(limit).isBlank();
    }
    /** The field holds {@code text} now. The same text as before is a click or a cursor key, not a change. */
    public void type(Limit limit, String text) {
        if (text.equals(text(limit))) return;
        results.remove(limit);
        if (text.equals(untouched(limit)) && !unconfirmed(limit)) drafts.remove(limit);
        else drafts.put(limit, text);
    }
    /**
     * Whether the field holds something else than the {@link #expected} number. If the newest number sent never got an
     * answer, any number counts as new. Clearing a field that was set is a change.
     */
    public boolean changed(Limit limit) {
        if (!drafts.containsKey(limit) || emptyIsOff(limit)) return false;
        return problem(limit) != Problem.NONE || unconfirmed(limit) && !waiting(limit)
                || !value(limit).equals(expected(limit));
    }
    public Problem problem(Limit limit) {
        if (!drafts.containsKey(limit) || emptyIsOff(limit)) return Problem.NONE;
        String text = drafts.get(limit).strip();
        if (text.isEmpty() || !text.chars().allMatch(c -> c >= '0' && c <= '9')) return Problem.NOT_A_NUMBER;
        Integer value = value(limit);
        if (value == null) return Problem.TOO_HIGH;
        // Like the server: a pair saved in the wrong order doesn't block another number.
        if (inOrder(limit, value) || !inOrder(limit, expected(limit))) return Problem.NONE;
        return limit == JOULES ? Problem.NOT_BELOW_SOFT : Problem.NOT_ABOVE_SOFT;
    }
    private boolean inOrder(Limit limit, Integer hard) {
        if (hard == null) return true;
        return limit == JOULES ? BudgetLimitChange.joulesInOrder(soft(limit), hard)
                : BudgetLimitChange.callsInOrder(soft(limit), hard);
    }
    /** The typed number, or null when it is none or above the maximum. */
    private Integer value(Limit limit) {
        try {
            long value = Long.parseLong(drafts.get(limit).strip());
            return value >= 0 && value <= limit.maximum() ? (int) value : null;
        } catch (NumberFormatException notANumber) { return null; }
    }

    /** Save or Enter. Without a new number nothing is sent; the page then only asks for the current ones. */
    public void save(Limit limit, long tick) {
        if (access() != Access.EDITABLE) return;
        if (!changed(limit)) {
            if (waiting(limit)) return;
            drafts.remove(limit);
            results.put(limit, UNCHANGED);
            port.request();
        } else if (problem(limit) == Problem.NONE) send(limit, tick);
    }
    private void send(Limit limit, long tick) {
        int value = value(limit);
        results.remove(limit);
        try { port.save(limit.id(), value); }
        catch (RuntimeException failure) { results.put(limit, UNAVAILABLE); return; }
        lastSent.put(limit, value);
        waiting.add(new Sent(limit, value, tick));
    }
    private boolean overdue(Sent sent) { return sent.tick() < askedAt; }
    /** A number of this limit has no answer yet, overdue or not: the server may or may not have it. */
    private boolean unconfirmed(Limit limit) { return waiting.stream().anyMatch(sent -> sent.limit() == limit); }
    /** The newest number of this limit is on its way and not overdue. */
    public boolean waiting(Limit limit) { return waiting.stream().anyMatch(sent -> sent.limit() == limit && !overdue(sent)); }
    /** {@link #OK}, {@link #UNCHANGED}, {@link #UNAVAILABLE}, the server's reason code, or null. */
    public String result(Limit limit) { return results.get(limit); }
    private boolean failed(Limit limit) {
        String result = results.get(limit);
        return result != null && !OK.equals(result) && !UNCHANGED.equals(result);
    }
}
