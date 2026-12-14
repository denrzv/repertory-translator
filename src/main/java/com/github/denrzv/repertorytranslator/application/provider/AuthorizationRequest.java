package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;
import java.util.Objects;

/**
 * A request for one permit (design D9). The provider and its settings are those the gate is bound to.
 *
 * @param optIn the explicit opt-in, or null
 * @param reservationId the budget reservation for a billable request, or null
 * @param callerPrepared a request the caller prepared, which must equal the gate's own, or null
 * @param glossary the verified DeepL glossary for a translation that applies one, or null
 * @param glossaryId the candidate glossary of a {@code GLOSSARY_ENTRIES} operation, or null
 */
public record AuthorizationRequest(long planId, String expectedPlanDigest, Operation operation, String requestId,
        OptIn optIn, String reservationId, PreparedRequest callerPrepared, VerifiedGlossary glossary,
        String glossaryId) {

    public AuthorizationRequest {
        Objects.requireNonNull(expectedPlanDigest, "expectedPlanDigest");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(requestId, "requestId");
    }

    /** A translation request without a caller-prepared payload or glossary. */
    public static AuthorizationRequest translate(long planId, String planDigest, String requestId, OptIn optIn,
            String reservationId) {
        return new AuthorizationRequest(planId, planDigest, Operation.TRANSLATE, requestId, optIn, reservationId,
                null, null, null);
    }
}
