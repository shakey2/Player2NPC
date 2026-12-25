package com.goodbird.player2npc.companion.onboarding;

import java.util.List;
import java.util.Locale;

/**
 * The pages of the setup guide, in the order the player sees them. This list is the only place that decides the order
 * and the number of pages: to move a page, move its line. Packets carry the page's number; {@code onboarding.json}
 * also carries its name, so a player who stopped at a page comes back to that page after the order changes.
 */
public enum OnboardingPage {
    CONNECT,
    ROUTING,
    COMPANIONS,
    DATA,
    LIMITS,
    HELP;

    public static final int FIRST = 1;
    public static final int LAST = values().length;

    /** The guide before the spending limits page. Its records have no page name, and its clients finish on page 5. */
    private static final List<OnboardingPage> FIVE_PAGES = List.of(CONNECT, ROUTING, COMPANIONS, DATA, HELP);
    static final int LAST_OF_FIVE = FIVE_PAGES.size();

    /** {@link #FIRST}..{@link #LAST}. */
    public int number() {
        return ordinal() + 1;
    }

    public boolean is(int number) {
        return number == number();
    }

    /** @param number {@link #FIRST}..{@link #LAST} */
    public static OnboardingPage of(int number) {
        return values()[number - 1];
    }

    String recordName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The page with this record name, or null. */
    static OnboardingPage named(String recordName) {
        for (OnboardingPage page : values()) {
            if (page.recordName().equals(recordName)) {
                return page;
            }
        }
        return null;
    }

    /** The page a guide of five pages meant with {@code number}, or null when it had no such page. */
    static OnboardingPage ofFive(int number) {
        return number >= FIRST && number <= LAST_OF_FIVE ? FIVE_PAGES.get(number - 1) : null;
    }
}
