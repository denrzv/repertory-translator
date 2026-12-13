package com.github.denrzv.repertorytranslator.domain.planning;

/**
 * Rule {@code tp-elig-v1}: per-item eligibility for local apply, remote translation and remote verification. It is
 * a planning-time statement over pinned inputs and never authorizes a dispatch.
 */
public final class DispatchEligibility {

    public static final String VERSION = "tp-elig-v1";
    public static final String ELIGIBLE = "ELIGIBLE";
    public static final String NOT_APPLICABLE = "NOT_APPLICABLE";
    public static final String BLOCKED = "BLOCKED:";
    public static final String EXTERNAL_PROCESSING_NOT_PERMITTED = "EXTERNAL_PROCESSING_NOT_PERMITTED";
    public static final String REMOTE_VERIFICATION_DISABLED = "REMOTE_VERIFICATION_DISABLED";
    public static final String EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED = "EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED";
    public static final String NO_PROVIDER_ITEMS = "NO_PROVIDER_ITEMS";
    /** The notice that eligibility never authorizes a later dispatch. */
    public static final String PLANNING_TIME_ONLY = "PLANNING_TIME_ELIGIBILITY_ONLY";

    /** The three values of one item. */
    public record Values(String localApply, String remoteTranslation, String remoteVerification) {
    }

    /** The plan-level flag: dispatchable, or the reason it is not. */
    public record Plan(boolean dispatchable, String reason) {
    }

    private DispatchEligibility() {
    }

    /**
     * The plan is dispatchable only with at least one {@code PROVIDER} item and every one of them eligible for
     * remote translation.
     */
    public static Plan plan(long providerItems, long providerEligible) {
        if (providerItems == 0) {
            return new Plan(false, NO_PROVIDER_ITEMS);
        }
        return providerEligible == providerItems ? new Plan(true, null)
                : new Plan(false, EXTERNAL_PROCESSING_NOT_PERMITTED);
    }

    /**
     * @param snapshotPermitted whether the target snapshot permits external processing
     * @param reusedFormPermitted for a {@code MEMORY} item, whether every supporting evidence entry of the reused
     *     form permits external processing
     */
    public static Values of(Route route, boolean memoryOnly, boolean snapshotPermitted, boolean reusedFormPermitted) {
        String local = route == Route.MEMORY ? ELIGIBLE : NOT_APPLICABLE;
        String translation = route == Route.PROVIDER
                ? (snapshotPermitted ? ELIGIBLE : blocked(EXTERNAL_PROCESSING_NOT_PERMITTED)) : NOT_APPLICABLE;
        return new Values(local, translation, verification(route, memoryOnly, snapshotPermitted, reusedFormPermitted));
    }

    private static String verification(Route route, boolean memoryOnly, boolean snapshotPermitted,
            boolean reusedFormPermitted) {
        if (route == Route.UNMATCHED) {
            return NOT_APPLICABLE;
        }
        if (memoryOnly) {
            return blocked(REMOTE_VERIFICATION_DISABLED);
        }
        if (!snapshotPermitted) {
            return blocked(EXTERNAL_PROCESSING_NOT_PERMITTED);
        }
        if (route == Route.MEMORY && !reusedFormPermitted) {
            return blocked(EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED);
        }
        return ELIGIBLE;
    }

    public static String blocked(String reason) {
        return BLOCKED + reason;
    }

    /** The reason of a blocked value, or null. */
    public static String reason(String value) {
        return value.startsWith(BLOCKED) ? value.substring(BLOCKED.length()) : null;
    }
}
