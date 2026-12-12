package com.github.denrzv.repertorytranslator.domain.memory;

import java.util.List;
import java.util.Map;

/**
 * One competing target form: its normalized text, a verbatim representative (from the smallest evidence ID), its
 * support (distinct support units), support per upstream class and its evidence IDs in ascending order.
 */
public record MatchForm(String normalized, String text, int support, Map<UpstreamClass, Integer> supportByClass,
        List<String> evidenceIds) {

    public MatchForm {
        supportByClass = Map.copyOf(supportByClass);
        evidenceIds = List.copyOf(evidenceIds);
    }
}
