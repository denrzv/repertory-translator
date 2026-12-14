package com.github.denrzv.repertorytranslator.adapter.out.deepl;

import com.github.denrzv.repertorytranslator.adapter.out.http.Exchange;
import com.github.denrzv.repertorytranslator.adapter.out.http.HttpTransport;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderUsage;
import java.time.Duration;
import java.time.Instant;

/** DeepL's status mapping (deepl-provider spec): every failure records {@code X-Trace-ID}; billing is unknown. */
final class DeepLStatus {

    private static final int TOO_MANY_REQUESTS = 429;
    private static final int QUOTA = 456;
    private static final int OVERLOADED = 529;
    private static final int SERVER_ERROR = 500;
    private static final int CLIENT_ERROR = 400;

    private DeepLStatus() {
    }

    static String trace(Exchange.Received received) {
        return received.header(HttpTransport.TRACE_ID).orElse(null);
    }

    /** The outcome of a status other than the expected success. */
    static ProviderOutcome.Failed failure(ProviderOutcome.Meta meta, Exchange.Received received, Instant now,
            boolean glossary) {
        int status = received.status();
        ProviderUsage usage = ProviderUsage.ids(null, trace(received));
        if (status == TOO_MANY_REQUESTS || status == OVERLOADED) {
            Duration retryAfter = HttpTransport.retryAfter(received.header("Retry-After"), now).orElse(null);
            return new ProviderOutcome.Failed(meta, FailureKind.RATE_LIMITED, OutcomeReason.status(status),
                    retryAfter, usage);
        }
        if (status == QUOTA) {
            return new ProviderOutcome.Failed(meta, FailureKind.QUOTA_EXHAUSTED, glossary
                    ? OutcomeReason.GLOSSARY_LIMIT : OutcomeReason.status(status), null, usage);
        }
        if (status >= SERVER_ERROR) {
            return new ProviderOutcome.Failed(meta, FailureKind.AMBIGUOUS, OutcomeReason.status(status), null, usage);
        }
        if (status >= CLIENT_ERROR) {
            return new ProviderOutcome.Failed(meta, FailureKind.REJECTED, OutcomeReason.status(status), null, usage);
        }
        return new ProviderOutcome.Failed(meta, FailureKind.INVALID_OUTPUT, OutcomeReason.MALFORMED_RESPONSE, null,
                usage);
    }

    /** The outcome of a transport failure. */
    static ProviderOutcome.Failed failure(ProviderOutcome.Meta meta, Exchange.Failure failure) {
        return new ProviderOutcome.Failed(meta, failure.kind(), failure.reason(), null,
                failure.traceId() == null ? ProviderUsage.UNKNOWN : ProviderUsage.ids(null, failure.traceId()));
    }
}
