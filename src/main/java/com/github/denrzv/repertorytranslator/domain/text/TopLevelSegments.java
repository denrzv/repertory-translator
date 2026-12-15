package com.github.denrzv.repertorytranslator.domain.text;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits flat-path text into top-level comma-separated segments, ignoring commas inside parentheses. Segments
 * are trimmed; an unbalanced closing parenthesis never makes the nesting depth negative.
 */
public final class TopLevelSegments {

    private TopLevelSegments() {
    }

    /** Returns the segments of {@code text}, preserving empty segments and their order. */
    public static List<String> split(String text) {
        List<String> segments = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth = Math.max(0, depth - 1);
            } else if (c == ',' && depth == 0) {
                segments.add(text.substring(start, i).strip());
                start = i + 1;
            }
        }
        segments.add(text.substring(start).strip());
        return List.copyOf(segments);
    }
}
