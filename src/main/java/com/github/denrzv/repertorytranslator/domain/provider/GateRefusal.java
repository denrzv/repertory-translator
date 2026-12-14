package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Every failing condition of a refused permit request, in the fixed order of {@link RefusalReason}. */
public record GateRefusal(List<Refusal> refusals) {

    /** One failing condition; {@code detail} names the mismatching field or value class, never a secret. */
    public record Refusal(RefusalReason reason, String detail) {

        public Refusal {
            Objects.requireNonNull(reason, "reason");
        }

        public static Refusal of(RefusalReason reason) {
            return new Refusal(reason, null);
        }

        @Override
        public String toString() {
            return detail == null ? reason.name() : reason.name() + " (" + detail + ")";
        }
    }

    public GateRefusal {
        if (refusals.isEmpty()) {
            throw new IllegalArgumentException("a refusal names at least one failing condition");
        }
        refusals = refusals.stream().distinct()
                .sorted(Comparator.comparing(Refusal::reason).thenComparing(r -> String.valueOf(r.detail())))
                .toList();
    }

    /** The failing reasons in order, each once. */
    public List<RefusalReason> reasons() {
        return refusals.stream().map(Refusal::reason).distinct().toList();
    }

    @Override
    public String toString() {
        return "GateRefusal" + refusals;
    }
}
