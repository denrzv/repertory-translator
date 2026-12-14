package com.github.denrzv.repertorytranslator.adapter.out.openai;

import com.github.denrzv.repertorytranslator.adapter.out.http.Exchange;
import com.github.denrzv.repertorytranslator.adapter.out.http.HttpTransport;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderUsage;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * OpenAI's status mapping (openai-provider spec). A failure records {@code x-request-id} and the error code,
 * never the error message.
 */
final class OpenAiStatus {

    static final String REQUEST_ID = "x-request-id";
    private static final int TOO_MANY_REQUESTS = 429;
    private static final int SERVER_ERROR = 500;
    private static final int CLIENT_ERROR = 400;
    private static final Pattern CODE = Pattern.compile("[a-z0-9_]{1,64}");
    private static final Set<String> QUOTA = Set.of("insufficient_quota", "credit_balance_exhausted",
            "project_spend_limit_exceeded", "organization_spend_limit_exceeded");

    private OpenAiStatus() {
    }

    /** The outcome of a status other than {@code 200}. */
    static ProviderOutcome.Failed failure(ProviderOutcome.Meta meta, Exchange.Received received, Instant now,
            JsonMapper mapper) {
        int status = received.status();
        Optional<String> code = code(received.body(), mapper);
        String reason = code.orElse(OutcomeReason.status(status));
        ProviderUsage usage = ProviderUsage.ids(null, received.header(REQUEST_ID).orElse(null));
        if (status == TOO_MANY_REQUESTS && code.filter(QUOTA::contains).isPresent()) {
            return new ProviderOutcome.Failed(meta, FailureKind.QUOTA_EXHAUSTED, reason, null, usage);
        }
        if (status == TOO_MANY_REQUESTS) {
            Duration retryAfter = HttpTransport.retryAfter(received.header("Retry-After"), now).orElse(null);
            return new ProviderOutcome.Failed(meta, FailureKind.RATE_LIMITED, reason, retryAfter, usage);
        }
        FailureKind kind = status >= SERVER_ERROR ? FailureKind.AMBIGUOUS
                : status >= CLIENT_ERROR ? FailureKind.REJECTED : FailureKind.INVALID_OUTPUT;
        return new ProviderOutcome.Failed(meta, kind, kind == FailureKind.INVALID_OUTPUT
                ? OutcomeReason.MALFORMED_RESPONSE : reason, null, usage);
    }

    /** The error code of an error body, when it is a plain code; never its message. */
    private static Optional<String> code(byte[] body, JsonMapper mapper) {
        try {
            JsonNode code = mapper.readTree(body).path("error").path("code");
            return code.isString() && CODE.matcher(code.stringValue()).matches()
                    ? Optional.of(code.stringValue()) : Optional.empty();
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }
}
