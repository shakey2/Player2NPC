package com.goodbird.player2npc.client.gui.search;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** Immutable navigation metadata for one searchable configuration control. */
public record GuiSearchEntry(
        String id,
        String tabWireName,
        String titleKey,
        String descriptionKey,
        String sectionKey,
        View view,
        String targetId,
        List<String> keywords) {
    private static final int MAX_KEYWORDS = 12;
    private static final int MAX_KEYWORD_LENGTH = 64;

    public enum View {
        SETTINGS,
        OVERVIEW
    }

    public GuiSearchEntry {
        id = requireNonblank(id, "id");
        tabWireName = requireNonblank(tabWireName, "tabWireName");
        titleKey = requireNonblank(titleKey, "titleKey");
        descriptionKey = optionalKey(descriptionKey);
        sectionKey = optionalKey(sectionKey);
        view = Objects.requireNonNull(view, "view");
        targetId = requireNonblank(targetId, "targetId");
        keywords = immutableKeywords(keywords);
    }

    private static String requireNonblank(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String optionalKey(String value) {
        return value == null ? "" : value;
    }

    private static List<String> immutableKeywords(List<String> values) {
        Objects.requireNonNull(values, "keywords");
        if (values.size() > MAX_KEYWORDS) {
            throw new IllegalArgumentException("keywords must contain at most " + MAX_KEYWORDS + " entries");
        }

        ArrayList<String> copy = new ArrayList<>(values.size());
        Set<String> normalized = new HashSet<>();
        for (String value : values) {
            String keyword = requireNonblank(value, "keyword").trim();
            if (keyword.length() > MAX_KEYWORD_LENGTH) {
                throw new IllegalArgumentException(
                        "keyword must contain at most " + MAX_KEYWORD_LENGTH + " characters: " + keyword);
            }
            if (!normalized.add(keyword.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("duplicate keyword: " + keyword);
            }
            copy.add(keyword);
        }
        return List.copyOf(copy);
    }
}
