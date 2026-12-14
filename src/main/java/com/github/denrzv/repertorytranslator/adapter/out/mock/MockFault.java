package com.github.denrzv.repertorytranslator.adapter.out.mock;

import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import java.time.Duration;
import java.util.Objects;

/**
 * A fault the mock injects, for tests only (design D7). Production wiring constructs the mock without faults.
 *
 * @param kind and {@code reason}: the typed failure of a {@link Type#FAILURE}
 * @param delay the pause of a {@link Type#DELAY}
 */
public record MockFault(Type type, FailureKind kind, String reason, Duration delay) {

    /** What the fault does to the mock's response. */
    public enum Type {
        /** Drop the last translation. */
        DROP_LAST,
        /** Return the first translation twice. */
        DUPLICATE_FIRST,
        /** Return the translations in reverse order, still keyed. */
        REORDER,
        /** Return an empty first translation. */
        EMPTY_FIRST,
        /** Return a typed failure instead of translations. */
        FAILURE,
        /** Pause before answering. */
        DELAY
    }

    public MockFault {
        Objects.requireNonNull(type, "type");
    }

    public static MockFault of(Type type) {
        return new MockFault(type, null, null, null);
    }

    public static MockFault failure(FailureKind kind, String reason) {
        return new MockFault(Type.FAILURE, Objects.requireNonNull(kind), Objects.requireNonNull(reason), null);
    }

    public static MockFault delay(Duration delay) {
        return new MockFault(Type.DELAY, null, null, Objects.requireNonNull(delay));
    }
}
