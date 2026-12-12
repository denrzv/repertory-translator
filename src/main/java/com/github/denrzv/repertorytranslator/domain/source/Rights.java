package com.github.denrzv.repertorytranslator.domain.source;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** The three independent rights decisions recorded with a snapshot. Each defaults to {@code UNKNOWN}. */
public record Rights(RightsDecision externalProcessing, RightsDecision crossDatasetReuse,
        RightsDecision redistribution) {

    /** The decision names accepted by {@code --rights <name>=<value>}. */
    public enum Kind {
        EXTERNAL_PROCESSING,
        CROSS_DATASET_REUSE,
        REDISTRIBUTION;

        /** Returns the option spelling, such as {@code external-processing}. */
        public String optionName() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    /** All decisions unknown. */
    public static final Rights DEFAULT = new Rights(RightsDecision.UNKNOWN, RightsDecision.UNKNOWN,
            RightsDecision.UNKNOWN);

    public Rights {
        Objects.requireNonNull(externalProcessing, "externalProcessing");
        Objects.requireNonNull(crossDatasetReuse, "crossDatasetReuse");
        Objects.requireNonNull(redistribution, "redistribution");
    }

    /** Parses repeated {@code <decision>=<value>} options; unspecified decisions stay {@code UNKNOWN}. */
    public static Rights parse(List<String> options) {
        Map<Kind, RightsDecision> decisions = new EnumMap<>(Kind.class);
        for (String option : options) {
            int equals = option.indexOf('=');
            if (equals < 0) {
                throw new IllegalArgumentException("invalid rights option: expected <decision>=<value>");
            }
            Kind kind = kind(option.substring(0, equals));
            RightsDecision decision = RightsDecision.parse(option.substring(equals + 1));
            if (decisions.put(kind, decision) != null) {
                throw new IllegalArgumentException("rights decision " + kind.optionName() + " given twice");
            }
        }
        return new Rights(
                decisions.getOrDefault(Kind.EXTERNAL_PROCESSING, RightsDecision.UNKNOWN),
                decisions.getOrDefault(Kind.CROSS_DATASET_REUSE, RightsDecision.UNKNOWN),
                decisions.getOrDefault(Kind.REDISTRIBUTION, RightsDecision.UNKNOWN));
    }

    /** Returns the decision of the given kind. */
    public RightsDecision decision(Kind kind) {
        return switch (kind) {
            case EXTERNAL_PROCESSING -> externalProcessing;
            case CROSS_DATASET_REUSE -> crossDatasetReuse;
            case REDISTRIBUTION -> redistribution;
        };
    }

    private static Kind kind(String name) {
        for (Kind kind : Kind.values()) {
            if (kind.optionName().equals(name)) {
                return kind;
            }
        }
        throw new IllegalArgumentException(
                "invalid rights decision: expected external-processing, cross-dataset-reuse or redistribution");
    }
}
