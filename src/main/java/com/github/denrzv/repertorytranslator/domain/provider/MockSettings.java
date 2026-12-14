package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.LinkedHashMap;
import java.util.Map;

/** The mock provider has no settings; its limits are built in. */
public record MockSettings() implements ProviderSettings {

    public static final int MAX_ITEMS = 50;
    public static final int MAX_BYTES = 1024 * 1024;

    @Override
    public ProviderName provider() {
        return ProviderName.MOCK;
    }

    @Override
    public String officialHost() {
        return "none";
    }

    @Override
    public int maxItemsPerRequest() {
        return MAX_ITEMS;
    }

    @Override
    public int maxRequestBytes() {
        return MAX_BYTES;
    }

    @Override
    public Map<String, String> canonicalFields() {
        return new LinkedHashMap<>();
    }
}
