package com.goodbird.player2npc.companion.gui;

public final class GuiProtocol {
    public static final int GUI_PROTOCOL_VERSION = 5;
    public static final int MAX_FIELDS = 512;
    public static final int MAX_ITEM_FIELDS = 1024;
    public static final int MAX_KEY_LENGTH = 64;
    public static final int MAX_VALUE_LENGTH = 4096;
    public static final int MAX_ADDITIONAL_PROMPT_LENGTH = 300;
    /** UTF-16 ceiling for the shared contract's 128-code-point identity. */
    public static final int MAX_CHARACTER_ID_LENGTH = 256;
    public static final int MAX_ENUM_TOKEN_LENGTH = 48;
    public static final int MAX_REQUEST_CORRELATION_LENGTH = 36;
    public static final int RECENT_STATE_ACTION_LIMIT = 64;
    public static final String SET_DEFAULT_STATE = "SET_DEFAULT_STATE";

    private GuiProtocol() {
    }

    public static String clampValue(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= MAX_VALUE_LENGTH ? value : value.substring(0, MAX_VALUE_LENGTH);
    }

    public static String clampCharacterId(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= MAX_CHARACTER_ID_LENGTH
                ? value : value.substring(0, MAX_CHARACTER_ID_LENGTH);
    }

    public static String clampRequestCorrelation(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= MAX_REQUEST_CORRELATION_LENGTH
                ? value : value.substring(0, MAX_REQUEST_CORRELATION_LENGTH);
    }

    /** Keeps packet status/reason fields as bounded enum tokens, never raw diagnostics. */
    public static String enumToken(String value, String fallback) {
        if (value == null || value.isBlank() || value.length() > MAX_ENUM_TOKEN_LENGTH) {
            return fallback;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!(c == '_' || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'))) {
                return fallback;
            }
        }
        return value;
    }
}
