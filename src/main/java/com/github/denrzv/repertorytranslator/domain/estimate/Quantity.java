package com.github.denrzv.repertorytranslator.domain.estimate;

import java.util.ArrayList;
import java.util.List;

/** A count that is known, or unknown with the names of the missing inputs. */
record Quantity(Long value, List<String> reasons) {

    Quantity {
        reasons = List.copyOf(reasons);
    }

    static Quantity of(long value) {
        return new Quantity(value, List.of());
    }

    static Quantity unknown(String... reasons) {
        return new Quantity(null, List.of(reasons));
    }

    boolean known() {
        return value != null;
    }

    Quantity plus(Quantity other) {
        if (known() && other.known()) {
            return of(Math.addExact(value, other.value));
        }
        List<String> merged = new ArrayList<>(reasons);
        other.reasons.stream().filter(r -> !merged.contains(r)).forEach(merged::add);
        return new Quantity(null, merged);
    }

    /** {@code ceil(this × count / population)}; exact when count equals population. */
    Quantity scaled(long count, long population) {
        if (!known() || population == 0) {
            return known() ? of(0) : this;
        }
        if (count == population) {
            return this;
        }
        return of(Math.ceilDiv(Math.multiplyExact(value, count), population));
    }
}
