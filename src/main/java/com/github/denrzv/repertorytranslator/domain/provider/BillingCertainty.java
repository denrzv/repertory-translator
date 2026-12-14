package com.github.denrzv.repertorytranslator.domain.provider;

/** What can be proven about billing, separately from the outcome classification. */
public enum BillingCertainty {
    /** No request byte can have left the machine. */
    NOT_TRANSMITTED,
    /** The provider reported usage; reported usage is not a bill. */
    USAGE_REPORTED,
    /** Every other case. */
    UNKNOWN
}
