package com.github.denrzv.repertorytranslator.domain.accounting;

import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import java.time.Instant;
import java.util.Objects;

/**
 * One immutable usage record for a dispatched operation (budget-accounting "Usage and accounting events").
 * {@code reportedUsage} is the provider-reported units or {@code UNKNOWN}; {@code reservedEstimate} is the reserved
 * estimate, never a bill. The attempt is identified by {@link AttemptRef}, which distinguishes retries.
 */
public record UsageEvent(AttemptRef attemptRef, long sequence, String requestId, ProviderName provider,
        String contractVersion, String settingsFingerprint, Money reservedEstimate, String reportedUsage,
        BillingCertainty billingCertainty, FailureKind failureKind, String providerRequestId, String traceId,
        Instant recordedAt) {

    /** The currency of the usage event, shared with its reserved estimate. */
    public String currency() {
        return reservedEstimate.currency();
    }

    public UsageEvent {
        Objects.requireNonNull(attemptRef, "attemptRef");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(contractVersion, "contractVersion");
        Objects.requireNonNull(settingsFingerprint, "settingsFingerprint");
        Objects.requireNonNull(reservedEstimate, "reservedEstimate");
        MoneyRules.exact(reservedEstimate);
        Objects.requireNonNull(reportedUsage, "reportedUsage");
        Objects.requireNonNull(billingCertainty, "billingCertainty");
        Objects.requireNonNull(recordedAt, "recordedAt");
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence must be at least 1");
        }
    }
}
