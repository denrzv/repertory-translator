package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.Map;

/** The settings of one provider section of {@code repertory-provider-settings}. */
public sealed interface ProviderSettings permits MockSettings, DeepLSettings, OpenAiSettings {

    /** The largest response body any provider reads: 8 MiB. */
    long MAX_RESPONSE_CAP = 8L * 1024 * 1024;

    ProviderName provider();

    /** The official host requests go to, or {@code none} for the mock. */
    String officialHost();

    /** The most items one request may hold under these settings and the provider's hard cap. */
    int maxItemsPerRequest();

    /** The largest serialized body one request may have under these settings and the provider's hard cap. */
    int maxRequestBytes();

    /** Every setting by field name, in a fixed order, as fingerprinted. Unset optional values map to null. */
    Map<String, String> canonicalFields();

    /** Range check shared by the settings records. */
    static long range(long value, long min, long max, String field) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(field + " must be between " + min + " and " + max);
        }
        return value;
    }
}
