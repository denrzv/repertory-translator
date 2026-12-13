package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.domain.planning.CodePointOrder;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** Helpers for report trees: ordered maps whose keys are written in insertion order. */
final class Tree {

    private Tree() {
    }

    static Map<String, Object> object() {
        return new LinkedHashMap<>();
    }

    /** A copy of a count map in code-point order of its keys. */
    static Map<String, Object> sorted(Map<String, Long> counts) {
        Map<String, Object> sorted = new TreeMap<>(CodePointOrder.TEXT);
        sorted.putAll(counts);
        return new LinkedHashMap<>(sorted);
    }
}
