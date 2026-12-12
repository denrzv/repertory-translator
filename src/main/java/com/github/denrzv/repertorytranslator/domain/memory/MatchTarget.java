package com.github.denrzv.repertorytranslator.domain.memory;

import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import java.util.Objects;

/** A row to look up: its dataset, its own location, language pair, quarantine state and context keys. */
public record MatchTarget(DatasetId dataset, MatchEvidence.Source source, boolean quarantined, ContextKeys keys) {

    public MatchTarget {
        Objects.requireNonNull(dataset, "dataset");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(keys, "keys");
    }
}
