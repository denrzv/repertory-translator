package com.github.denrzv.repertorytranslator.domain.estimate;

/**
 * The profile values and plan volumes give a count of tokens, requests or code points that does not fit a signed
 * 64-bit integer. The estimate is rejected rather than reported with wrapped or negative values.
 */
public final class UnrepresentableEstimate extends RuntimeException {

    private static final long serialVersionUID = 1L;

    UnrepresentableEstimate(ArithmeticException cause) {
        super("the estimate is not representable: a token, request or code point count exceeds "
                + Long.MAX_VALUE + "; check the token, batching and ratio assumptions of the profile", cause);
    }
}
