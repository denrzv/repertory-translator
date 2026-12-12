package com.github.denrzv.repertorytranslator.domain.memory;

import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import java.util.Optional;

/**
 * Where evidence may be reused: {@code ANY_DATASET}, or {@code DATASET:<id>} when {@code dataset} is set. A scope
 * can only be narrowed, never broadened.
 */
public record ReuseScope(DatasetId dataset) {

    /** Reuse for any dataset. */
    public static final ReuseScope ANY_DATASET = new ReuseScope(null);
    private static final String ANY = "ANY_DATASET";
    private static final String PREFIX = "DATASET:";

    /** The scope derived from a snapshot's cross-dataset reuse right at build time. */
    public static ReuseScope fromRights(DatasetId source, RightsDecision crossDatasetReuse) {
        return crossDatasetReuse.permitted() ? ANY_DATASET : new ReuseScope(source);
    }

    /** Returns a scope restricted to one dataset. */
    public static ReuseScope only(DatasetId dataset) {
        return new ReuseScope(java.util.Objects.requireNonNull(dataset, "dataset"));
    }

    /** Parses {@code ANY_DATASET} or {@code DATASET:<id>}. */
    public static ReuseScope parse(String text) {
        if (ANY.equals(text)) {
            return ANY_DATASET;
        }
        if (text != null && text.startsWith(PREFIX)) {
            return only(new DatasetId(text.substring(PREFIX.length())));
        }
        throw new IllegalArgumentException("invalid reuse scope: expected ANY_DATASET or DATASET:<id>");
    }

    /** Returns true when evidence with this scope may serve rows of {@code target}. */
    public boolean permits(DatasetId target) {
        return dataset == null || dataset.equals(target);
    }

    /** Returns the scope narrowed to {@code target}, or empty when this scope does not permit it. */
    public Optional<ReuseScope> narrowTo(DatasetId target) {
        return permits(target) ? Optional.of(only(target)) : Optional.empty();
    }

    /**
     * Returns true when a record of dataset {@code source} with this scope is consistent with its rights: unless
     * cross-dataset reuse is permitted, the scope must be exactly the source dataset.
     */
    public boolean allowedBy(DatasetId source, RightsDecision crossDatasetReuse) {
        return crossDatasetReuse.permitted() || source.equals(dataset);
    }

    /** Returns true when this scope permits no dataset that {@code other} does not. */
    public boolean notBroaderThan(ReuseScope other) {
        return other.dataset == null || other.dataset.equals(dataset);
    }

    @Override
    public String toString() {
        return dataset == null ? ANY : PREFIX + dataset.value();
    }
}
