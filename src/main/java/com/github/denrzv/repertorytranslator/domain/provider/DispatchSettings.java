package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** The {@code dispatch} section: the permit time-to-live, 1 to 300 seconds (default 60). */
public record DispatchSettings(int permitTtlSeconds) {

    public static final int DEFAULT_TTL = 60;
    public static final int MAX_TTL = 300;
    public static final DispatchSettings DEFAULT = new DispatchSettings(DEFAULT_TTL);

    public DispatchSettings {
        ProviderSettings.range(permitTtlSeconds, 1, MAX_TTL, "dispatch.permitTtlSeconds");
    }

    Map<String, String> canonicalFields() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("permitTtlSeconds", Integer.toString(permitTtlSeconds));
        return Collections.unmodifiableMap(fields);
    }
}
