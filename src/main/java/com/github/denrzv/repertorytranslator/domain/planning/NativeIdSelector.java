package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves {@code --id} and {@code --subtree-id} values: a value matches the rows whose native ID, rendered as text,
 * equals it, so an integer {@code 7} and a text {@code "7"} both match {@code 7}.
 */
public final class NativeIdSelector {

    private final Map<String, List<Integer>> rows = new HashMap<>();

    /** @param nativeIds the native ID of every row, by row index */
    public NativeIdSelector(List<TypedValue> nativeIds) {
        for (int i = 0; i < nativeIds.size(); i++) {
            rows.computeIfAbsent(CodePointOrder.render(nativeIds.get(i)), k -> new ArrayList<>()).add(i);
        }
    }

    /** The row indices whose native ID renders as {@code value}, in row order. */
    public List<Integer> matching(String value) {
        return List.copyOf(rows.getOrDefault(value, List.of()));
    }
}
