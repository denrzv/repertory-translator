package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The {@code dispatch} section: the permit time-to-live, 1 to 300 seconds (default 60), and the optional minimum
 * interval between external transmissions in one process, 0 to 60000 milliseconds (default 0).
 */
public record DispatchSettings(int permitTtlSeconds, int minIntervalMillis) {

    public static final int DEFAULT_TTL = 60;
    public static final int MAX_TTL = 300;
    public static final int DEFAULT_MIN_INTERVAL = 0;
    public static final int MAX_MIN_INTERVAL = 60_000;
    public static final DispatchSettings DEFAULT = new DispatchSettings(DEFAULT_TTL, DEFAULT_MIN_INTERVAL);

    /** Dispatch settings without pacing. */
    public DispatchSettings(int permitTtlSeconds) {
        this(permitTtlSeconds, DEFAULT_MIN_INTERVAL);
    }

    public DispatchSettings {
        ProviderSettings.range(permitTtlSeconds, 1, MAX_TTL, "dispatch.permitTtlSeconds");
        ProviderSettings.range(minIntervalMillis, 0, MAX_MIN_INTERVAL, "dispatch.minIntervalMillis");
    }

    Map<String, String> canonicalFields() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("permitTtlSeconds", Integer.toString(permitTtlSeconds));
        if (minIntervalMillis > 0) {
            fields.put("minIntervalMillis", Integer.toString(minIntervalMillis));
        }
        return Collections.unmodifiableMap(fields);
    }
}
