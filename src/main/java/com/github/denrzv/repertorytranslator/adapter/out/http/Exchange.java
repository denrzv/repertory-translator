package com.github.denrzv.repertorytranslator.adapter.out.http;

import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** What one transmission produced: a response with a non-redirect status, or a classified failure. */
public sealed interface Exchange {

    /**
     * A received response. Its body is provider data: adapters parse it but never log it. Its text form shows the
     * status and size only.
     */
    record Received(int status, Map<String, List<String>> headers, byte[] body) implements Exchange {

        public Received {
            headers = Map.copyOf(headers);
            body = body.clone();
        }

        @Override
        public byte[] body() {
            return body.clone();
        }

        /** The first value of a header, matched case-insensitively. */
        public Optional<String> header(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .flatMap(e -> e.getValue().stream()).findFirst();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Received r && status == r.status && headers.equals(r.headers)
                    && java.util.Arrays.equals(body, r.body);
        }

        @Override
        public int hashCode() {
            return Objects.hash(status, headers, java.util.Arrays.hashCode(body));
        }

        @Override
        public String toString() {
            return "Received[status=" + status + ", bodyBytes=" + body.length + "]";
        }
    }

    /** A failure the transport classified itself; {@code traceId} is the provider's, when a response had one. */
    record Failure(FailureKind kind, String reason, String traceId) implements Exchange {

        public Failure {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(reason, "reason");
        }
    }
}
