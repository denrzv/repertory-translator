package com.github.denrzv.repertorytranslator.domain.estimate;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One estimated cost line: a role's operations in one scenario. Its state is a known amount, {@code ZERO_NO_OPERATIONS}
 * (no operation exists at all), {@code BLOCKED_BY_RIGHTS} (operations exist but every one is blocked by rights) or
 * {@code UNKNOWN} (with every missing input as a reason). Volumes, requests and tokens are null when unknown.
 */
public record CostLine(String scenario, String operation, RoleName role, State state, String currency,
        Money cost, List<String> reasons, Long operations, long excludedBlocked, Map<String, Long> blockedByReason,
        Volume volume) {

    /** The state of a line. */
    public enum State {
        KNOWN,
        ZERO_NO_OPERATIONS,
        BLOCKED_BY_RIGHTS,
        UNKNOWN
    }

    /** Volumes of a line: code points per input component, output code points, requests and tokens. */
    public record Volume(Map<Component, Long> inputCodePoints, Long outputCodePoints, Long requests,
            Long billedCharacters, Long inputTokens, Long outputTokens) {

        public static final Volume NONE = new Volume(Map.of(), null, null, null, null, null);

        public Volume {
            inputCodePoints = Map.copyOf(inputCodePoints);
        }
    }

    public CostLine {
        Objects.requireNonNull(scenario, "scenario");
        Objects.requireNonNull(state, "state");
        reasons = List.copyOf(reasons);
        blockedByReason = Map.copyOf(blockedByReason);
        volume = volume == null ? Volume.NONE : volume;
    }
}
