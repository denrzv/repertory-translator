package com.github.denrzv.repertorytranslator.domain.provider;

/** What happened to a failed request, independent of billing. */
public enum FailureKind {
    /** Refused before transmission, or no connection carried a byte. */
    NOT_SENT,
    /** The provider refused the request; do not retry it unchanged. */
    REJECTED,
    /** A temporary refusal, with any retry delay. */
    RATE_LIMITED,
    /** A usage, spending or glossary limit is reached. */
    QUOTA_EXHAUSTED,
    /** The response failed validation. */
    INVALID_OUTPUT,
    /** The request may have reached the provider; the outcome is unknown. */
    AMBIGUOUS
}
