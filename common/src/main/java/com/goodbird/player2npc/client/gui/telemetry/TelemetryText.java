package com.goodbird.player2npc.client.gui.telemetry;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

/**
 * The structured-text grammar of the usage-data screens (plan Appendix T): a lang value is split at {@code \n} and
 * each line is a heading ({@code "# "}), a bullet ({@code "- "}), a plain line, or an empty line (a gap). One
 * {@code §l…§r} bold span per line is left in the text for the font. A value that is exactly {@code ~} is a dropped
 * section. A value with no markers and no line break is drawn as one plain paragraph, exactly as before.
 */
final class TelemetryText {
    /** The value of a lang key whose section a writer dropped. */
    static final String DROPPED = "~";

    enum Role {
        HEADING, BULLET, PLAIN, GAP
    }

    record Line(Role role, String text) {
    }

    private TelemetryText() {
    }

    /** Pure and total: any marker that is not exactly {@code "# "} or {@code "- "} at the line start is plain text. */
    static List<Line> parse(String value) {
        List<Line> lines = new ArrayList<>();
        if (value == null) {
            return lines;
        }
        for (String raw : value.split("\n", -1)) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            if (line.isEmpty()) {
                lines.add(new Line(Role.GAP, ""));
            } else if (line.startsWith("# ")) {
                lines.add(new Line(Role.HEADING, line.substring(2)));
            } else if (line.startsWith("- ")) {
                lines.add(new Line(Role.BULLET, line.substring(2)));
            } else {
                lines.add(new Line(Role.PLAIN, line));
            }
        }
        return lines;
    }

    /** True when the whole value is a single plain line: nothing for the structured path to do. */
    private static boolean isPlainValue(List<Line> lines) {
        return lines.size() == 1 && lines.get(0).role() == Role.PLAIN;
    }

    /** Explanation screens: {@code # } headings are bold and larger (owner choice O2). */
    static void add(TelemetryLayout l, String key, int textColor, int mutedColor) {
        add(l, key, textColor, mutedColor, true);
    }

    /** The tab's narrow column (the {@code intro}): {@code # } headings are bold at the normal size. */
    static void addCompact(TelemetryLayout l, String key, int textColor, int mutedColor) {
        add(l, key, textColor, mutedColor, false);
    }

    private static void add(TelemetryLayout l, String key, int textColor, int mutedColor, boolean largeHeadings) {
        if (l.headless()) {
            // Headless self-tests never touch the language table and keep one block per key.
            l.paragraph(Component.translatable(key), mutedColor);
            return;
        }
        // The raw value, no String.format: a literal % (for example "100 %") renders as written.
        String value = Language.getInstance().getOrDefault(key);
        if (DROPPED.equals(value)) {
            return;
        }
        List<Line> lines = parse(value);
        if (isPlainValue(lines)) {
            l.paragraph(Component.translatable(key), mutedColor);
            return;
        }
        int last = lines.size() - 1;
        for (int i = 0; i <= last; i++) {
            Line line = lines.get(i);
            int gapAfter = i == last ? TelemetryLayout.PARAGRAPH_GAP : TelemetryLayout.ITEM_GAP;
            switch (line.role()) {
                case HEADING -> {
                    Component text = Component.literal(line.text());
                    if (largeHeadings) {
                        l.heading(text, textColor, gapAfter);
                    } else {
                        l.boldHeading(text, textColor, gapAfter);
                    }
                }
                case BULLET -> l.bullet(Component.literal(line.text()), mutedColor, gapAfter);
                case PLAIN -> l.paragraph(Component.literal(line.text()), mutedColor, gapAfter);
                case GAP -> l.gap(TelemetryLayout.PARAGRAPH_GAP - TelemetryLayout.ITEM_GAP);
            }
        }
    }
}
