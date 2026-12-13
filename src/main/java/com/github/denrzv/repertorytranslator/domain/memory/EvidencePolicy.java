package com.github.denrzv.repertorytranslator.domain.memory;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A complete evidence policy: one cap per upstream class. The default {@code upstream-default-v1} allows
 * automatic reuse only for {@code PATH} evidence.
 */
public record EvidencePolicy(Map<UpstreamClass, PolicyCap> caps) {

    /** The name of the default policy. */
    public static final String DEFAULT_NAME = "upstream-default-v1";
    /** The default caps. */
    public static final EvidencePolicy DEFAULT = new EvidencePolicy(Map.of(
            UpstreamClass.PATH, PolicyCap.NONE,
            UpstreamClass.PARENT_TEXT, PolicyCap.SUGGESTION,
            UpstreamClass.TEXT, PolicyCap.HINT,
            UpstreamClass.UNRECOGNIZED, PolicyCap.HINT,
            UpstreamClass.MISSING, PolicyCap.HINT));

    public EvidencePolicy {
        Map<UpstreamClass, PolicyCap> copy = new EnumMap<>(UpstreamClass.class);
        copy.putAll(caps);
        if (copy.size() != UpstreamClass.values().length) {
            throw new IllegalArgumentException("a policy needs a cap for every upstream class");
        }
        caps = Collections.unmodifiableMap(copy);
    }

    public PolicyCap cap(UpstreamClass upstreamClass) {
        return caps.get(upstreamClass);
    }

    /** Returns this policy with the given classes overridden; other classes keep their caps. */
    public EvidencePolicy with(Map<UpstreamClass, PolicyCap> overrides) {
        Map<UpstreamClass, PolicyCap> merged = new EnumMap<>(caps);
        merged.putAll(overrides);
        return new EvidencePolicy(merged);
    }

    /** Parses repeated {@code <class>=<cap>} options, such as {@code parent_text=none}. */
    public static Map<UpstreamClass, PolicyCap> parseCaps(List<String> options) {
        Map<UpstreamClass, PolicyCap> caps = new EnumMap<>(UpstreamClass.class);
        for (String option : options) {
            int equals = option.indexOf('=');
            if (equals < 0) {
                throw new IllegalArgumentException("invalid cap option: expected <class>=<cap>");
            }
            UpstreamClass upstreamClass = parseClass(option.substring(0, equals));
            if (caps.put(upstreamClass, PolicyCap.parse(option.substring(equals + 1))) != null) {
                throw new IllegalArgumentException("cap for " + upstreamClass.optionName() + " given twice");
            }
        }
        return caps;
    }

    private static UpstreamClass parseClass(String text) {
        String normalized = text.toLowerCase(Locale.ROOT).replace('+', '_').replace('-', '_');
        for (UpstreamClass upstreamClass : UpstreamClass.values()) {
            if (upstreamClass.optionName().equals(normalized)) {
                return upstreamClass;
            }
        }
        throw new IllegalArgumentException("invalid upstream class " + text
                + ": expected path, parent_text, text, unrecognized or missing");
    }
}
