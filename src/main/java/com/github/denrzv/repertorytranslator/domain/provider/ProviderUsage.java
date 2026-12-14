package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.List;

/**
 * Usage as the provider reported it. Every count is null when the provider did not report it ({@code UNKNOWN});
 * nothing is estimated. Reasoning tokens are part of the output tokens. Reported usage is not a bill.
 */
public record ProviderUsage(Long billedCharacters, Long inputTokens, Long cachedTokens, Long outputTokens,
        Long reasoningTokens, String providerRequestId, String traceId, String model, String serviceTier,
        List<String> discrepancies) {

    /** Nothing reported. */
    public static final ProviderUsage UNKNOWN = new ProviderUsage(null, null, null, null, null, null, null, null,
            null, List.of());

    public ProviderUsage {
        discrepancies = List.copyOf(discrepancies);
    }

    /** Whether the provider reported any count. */
    public boolean reported() {
        return billedCharacters != null || inputTokens != null || outputTokens != null;
    }

    /** Only the identifiers of a response without usage. */
    public static ProviderUsage ids(String providerRequestId, String traceId) {
        return new ProviderUsage(null, null, null, null, null, providerRequestId, traceId, null, null, List.of());
    }
}
