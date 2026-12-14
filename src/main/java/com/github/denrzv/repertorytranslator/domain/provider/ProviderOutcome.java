package com.github.denrzv.repertorytranslator.domain.provider;

import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The single outcome of one request: validated translations mapped back to effective input IDs, or a typed failure
 * with no translation. Both carry the request's identity, the usage the provider reported and the billing
 * certainty. Text forms show sizes only.
 */
public sealed interface ProviderOutcome {

    /** The identity every outcome carries. */
    record Meta(String requestId, ProviderName provider, String contractVersion, String settingsFingerprint,
            String payloadDigest) {

        public Meta {
            Objects.requireNonNull(requestId, "requestId");
            Objects.requireNonNull(provider, "provider");
            Objects.requireNonNull(contractVersion, "contractVersion");
            Objects.requireNonNull(settingsFingerprint, "settingsFingerprint");
            Objects.requireNonNull(payloadDigest, "payloadDigest");
        }

        /** The identity of a prepared request under an adapter contract. */
        public static Meta of(PreparedRequest prepared, String contractVersion) {
            return new Meta(prepared.requestId(), prepared.provider(), contractVersion,
                    prepared.settingsFingerprint(), prepared.payloadDigest());
        }
    }

    Meta meta();

    ProviderUsage usage();

    BillingCertainty billingCertainty();

    /**
     * Every request item translated: {@code translations} maps each effective input ID of the request, in key
     * order, to its translation. {@code warnings} are per-item notes such as a different detected language.
     */
    record Translated(Meta meta, Map<String, String> translations, ProviderUsage usage, List<String> warnings)
            implements ProviderOutcome {

        public Translated {
            Objects.requireNonNull(meta, "meta");
            translations = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(translations));
            usage = usage == null ? ProviderUsage.UNKNOWN : usage;
            warnings = List.copyOf(warnings);
        }

        @Override
        public BillingCertainty billingCertainty() {
            return usage.reported() ? BillingCertainty.USAGE_REPORTED : BillingCertainty.UNKNOWN;
        }

        @Override
        public String toString() {
            return "Translated[requestId=" + meta.requestId() + ", translations=" + translations.size()
                    + ", warnings=" + warnings.size() + ", billing=" + billingCertainty() + "]";
        }
    }

    /** A typed failure with no translation; {@code retryAfter} is null when the provider gave none. */
    record Failed(Meta meta, FailureKind kind, String reason, Duration retryAfter, ProviderUsage usage)
            implements ProviderOutcome {

        public Failed {
            Objects.requireNonNull(meta, "meta");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(reason, "reason");
            usage = usage == null ? ProviderUsage.UNKNOWN : usage;
            if (kind == FailureKind.NOT_SENT && usage.reported()) {
                throw new IllegalArgumentException("a request not sent has no reported usage");
            }
        }

        /** A request refused before any byte was transmitted. */
        public static Failed notSent(Meta meta, String reason) {
            return new Failed(meta, FailureKind.NOT_SENT, reason, null, ProviderUsage.UNKNOWN);
        }

        @Override
        public BillingCertainty billingCertainty() {
            if (kind == FailureKind.NOT_SENT) {
                return BillingCertainty.NOT_TRANSMITTED;
            }
            return usage.reported() ? BillingCertainty.USAGE_REPORTED : BillingCertainty.UNKNOWN;
        }
    }

    /**
     * Maps positional translations to the request items in key order. A different count gives
     * {@code CARDINALITY_MISMATCH}; an empty translation gives {@code EMPTY_TRANSLATION}. Usage is kept either way.
     */
    static ProviderOutcome positional(Meta meta, ProviderRequest request, List<String> texts, ProviderUsage usage,
            List<String> warnings) {
        if (texts.size() != request.items().size()) {
            return invalid(meta, OutcomeReason.CARDINALITY_MISMATCH, usage);
        }
        Map<String, String> byKey = new LinkedHashMap<>();
        for (int i = 0; i < texts.size(); i++) {
            byKey.put(request.items().get(i).key(), texts.get(i));
        }
        return keyed(meta, request, byKey, usage, warnings);
    }

    /**
     * Maps translations by key. The keys must equal the request keys ({@code KEY_SET_MISMATCH}) and every value
     * must be non-empty after trimming ({@code EMPTY_TRANSLATION}). Usage is kept either way.
     */
    static ProviderOutcome keyed(Meta meta, ProviderRequest request, Map<String, String> byKey, ProviderUsage usage,
            List<String> warnings) {
        Set<String> expected = new HashSet<>(request.keys());
        if (!expected.equals(byKey.keySet())) {
            return invalid(meta, OutcomeReason.KEY_SET_MISMATCH, usage);
        }
        Map<String, String> translations = new LinkedHashMap<>();
        for (RequestItem item : request.items()) {
            String text = byKey.get(item.key());
            if (text == null || text.strip().isEmpty()) {
                return invalid(meta, OutcomeReason.EMPTY_TRANSLATION, usage);
            }
            translations.put(item.effectiveInputId(), text);
        }
        return new Translated(meta, translations, usage, warnings);
    }

    /** {@code INVALID_OUTPUT} with the given reason, keeping usage. */
    static Failed invalid(Meta meta, String reason, ProviderUsage usage) {
        return new Failed(meta, FailureKind.INVALID_OUTPUT, reason, null, usage);
    }
}
