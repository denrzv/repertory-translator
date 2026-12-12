package com.github.denrzv.repertorytranslator.domain.source.graph;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/** The quarantine reasons of a row or link, sorted by name and without duplicates. None means eligible. */
public record Quarantine(List<QuarantineReason> reasons) {

    /** No reasons: eligible. */
    public static final Quarantine NONE = new Quarantine(List.of());

    public Quarantine {
        reasons = reasons.stream().distinct().sorted(Comparator.comparing(Enum::name)).toList();
    }

    /** Returns the quarantine for {@code reasons}, or {@link #NONE} when there are none. */
    public static Quarantine of(Collection<QuarantineReason> reasons) {
        return reasons.isEmpty() ? NONE : new Quarantine(List.copyOf(reasons));
    }

    public Eligibility eligibility() {
        return reasons.isEmpty() ? Eligibility.ELIGIBLE : Eligibility.QUARANTINED;
    }

    /** Returns the reason names in order. */
    public List<String> names() {
        return reasons.stream().map(Enum::name).toList();
    }
}
