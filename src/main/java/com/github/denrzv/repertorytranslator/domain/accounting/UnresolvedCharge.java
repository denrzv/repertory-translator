package com.github.denrzv.repertorytranslator.domain.accounting;

import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import java.util.Objects;

/**
 * A charge held because an outcome is unknown (budget-accounting "No blind retry of ambiguous operations"). It
 * carries the attempt and provider identifiers for owner reconciliation. Trace IDs never imply that a result is
 * retrievable.
 */
public record UnresolvedCharge(AttemptRef attemptRef, String requestId, String providerRequestId, String traceId,
        Money amount) {

    public UnresolvedCharge {
        Objects.requireNonNull(attemptRef, "attemptRef");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(amount, "amount");
        MoneyRules.exact(amount);
        if (amount.amount().signum() < 0) {
            throw new IllegalArgumentException("a held charge must not be negative");
        }
    }
}
