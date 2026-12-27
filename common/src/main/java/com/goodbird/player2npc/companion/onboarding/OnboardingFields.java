package com.goodbird.player2npc.companion.onboarding;

/**
 * Field and action names of the setup guide ({@code onboarding.*}), carried as plain strings in the
 * {@code GETTING_STARTED} snapshot and update packets. The names and values are fixed by
 * {@code masterplan/world-onboarding-plan.md}, "Fields and actions".
 */
public final class OnboardingFields {
    /** To client: {@code true} / {@code false}. */
    public static final String DUE = "onboarding.due";
    /** To client and to server: a page's number, {@code 1}..{@code 6}. See {@link OnboardingPage}. */
    public static final String PAGE = "onboarding.page";
    /** To client: {@code true} / {@code false}; {@code false} while the player's page is only in memory. */
    public static final String PAGE_SAVED = "onboarding.pageSaved";
    /** To client: {@link #CHECKED_BY_CLIENT} / {@link #CHECKED_BY_SERVER}. */
    public static final String CHECKED_BY = "onboarding.checkedBy";
    /** To client, only with {@code checkedBy=server}: one of the {@code CONNECTION_*} values. */
    public static final String CONNECTION_STATE = "onboarding.connectionState";
    /** To client, only as the result of a press: the sign-in address. */
    public static final String SIGN_IN_LINK = "onboarding.signInLink";
    /** To server: current page. The session's first one may start protection. */
    public static final String OPENED = "onboarding.opened";
    /** To server: current page. Ends protection. */
    public static final String CLOSED = "onboarding.closed";
    /** To server: empty. Starts or joins a connection check. */
    public static final String CHECK = "onboarding.check";
    /** To server: empty. Starts or joins the player's sign-in. */
    public static final String AUTHORIZE = "onboarding.authorize";
    /** To server: the number of the last page, {@code 6}; a client with five pages sends {@code 5}. Finishes the guide. */
    public static final String FINISH = "onboarding.finish";

    /** {@link #CHECKED_BY} value: the player's requests are made from the player's computer. */
    public static final String CHECKED_BY_CLIENT = "client";
    /** {@link #CHECKED_BY} value: the player's requests are made from the server. */
    public static final String CHECKED_BY_SERVER = "server";

    /** {@link #CONNECTION_STATE} value: a connection check is running. */
    public static final String CONNECTION_CHECKING = "checking";
    /** {@link #CONNECTION_STATE} value: connected to Player2. */
    public static final String CONNECTION_CONNECTED = "connected";
    /** {@link #CONNECTION_STATE} value: not connected to Player2. */
    public static final String CONNECTION_NOT_CONNECTED = "not_connected";
    /** {@link #CONNECTION_STATE} value: a sign-in is running. */
    public static final String CONNECTION_SIGNING_IN = "signing_in";
    /** {@link #CONNECTION_STATE} value: the last sign-in failed. */
    public static final String CONNECTION_SIGN_IN_FAILED = "sign_in_failed";
    /** {@link #CONNECTION_STATE} value: the last connection check failed. */
    public static final String CONNECTION_CHECK_FAILED = "check_failed";

    private OnboardingFields() {
    }
}
