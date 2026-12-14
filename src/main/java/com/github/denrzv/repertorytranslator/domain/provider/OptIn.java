package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * The owner's explicit opt-in for one provider, one plan (ID and digest) and the operations it allows. It comes
 * only from an explicit command-line choice or an explicitly enabled test; no production code in M4 creates one.
 * {@code GLOSSARY_CREATE} is allowed only when named.
 */
public record OptIn(ProviderName provider, long planId, String planDigest, Set<Operation> operations) {

    public OptIn {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(planDigest, "planDigest");
        operations = operations.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(operations));
    }

    /** Whether this opt-in covers an operation of a provider and plan. */
    public boolean covers(ProviderName requested, long requestedPlan, String requestedDigest, Operation operation) {
        return provider == requested && planId == requestedPlan && planDigest.equals(requestedDigest)
                && operations.contains(operation);
    }
}
