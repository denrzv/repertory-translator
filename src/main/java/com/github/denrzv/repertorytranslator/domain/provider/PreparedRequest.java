package com.github.denrzv.repertorytranslator.domain.provider;

import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.util.Arrays;
import java.util.Objects;

/**
 * A request as it would be transmitted: the operation, destination, HTTP method and exact body bytes, the settings
 * fingerprint it was prepared under and the configured body limit. The body is copied on construction and every
 * accessor returns a copy, so no caller can change the bytes a permit covers. The prepared-payload digest
 * ({@code pp-digest-v1}) is SHA-256 over the provider, operation, destination path and query and the body bytes.
 */
public final class PreparedRequest {

    public static final String DIGEST_VERSION = "pp-digest-v1";
    public static final String GET = "GET";
    public static final String POST = "POST";

    private final ProviderRequest request;
    private final Operation operation;
    private final Destination destination;
    private final String method;
    private final byte[] body;
    private final String settingsFingerprint;
    private final long maxBodyBytes;
    private final String payloadDigest;

    public PreparedRequest(ProviderRequest request, Operation operation, Destination destination, String method,
            byte[] body, String settingsFingerprint, long maxBodyBytes) {
        this.request = Objects.requireNonNull(request, "request");
        this.operation = Objects.requireNonNull(operation, "operation");
        this.destination = Objects.requireNonNull(destination, "destination");
        this.method = Objects.requireNonNull(method, "method");
        this.body = Objects.requireNonNull(body, "body").clone();
        this.settingsFingerprint = Objects.requireNonNull(settingsFingerprint, "settingsFingerprint");
        this.maxBodyBytes = maxBodyBytes;
        this.payloadDigest = digest(request.provider(), operation, destination, this.body);
    }

    /** The {@code pp-digest-v1} digest of a body. */
    public static String digest(ProviderName provider, Operation operation, Destination destination, byte[] body) {
        return CanonicalEncoder.sha256().list(5).text(DIGEST_VERSION).text(provider.id()).text(operation.name())
                .text(destination.pathAndQuery()).blob(body).hexDigest();
    }

    /** Recomputes the digest from the current bytes. */
    public String recomputeDigest() {
        return digest(request.provider(), operation, destination, body);
    }

    public ProviderRequest request() {
        return request;
    }

    public ProviderName provider() {
        return request.provider();
    }

    public String requestId() {
        return request.requestId();
    }

    public Operation operation() {
        return operation;
    }

    public Destination destination() {
        return destination;
    }

    public String method() {
        return method;
    }

    /** A copy of the body bytes. */
    public byte[] body() {
        return body.clone();
    }

    public int bodyBytes() {
        return body.length;
    }

    public String settingsFingerprint() {
        return settingsFingerprint;
    }

    public long maxBodyBytes() {
        return maxBodyBytes;
    }

    /** Whether the final body exceeds the configured limit; such a request is never sent. */
    public boolean exceedsLimit() {
        return body.length > maxBodyBytes;
    }

    public String payloadDigest() {
        return payloadDigest;
    }

    /** The code points of the texts to translate; 0 for glossary operations. */
    public long textCodePoints() {
        return operation == Operation.TRANSLATE ? request.textCodePoints() : 0;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PreparedRequest that && payloadDigest.equals(that.payloadDigest)
                && destination.equals(that.destination) && method.equals(that.method)
                && settingsFingerprint.equals(that.settingsFingerprint) && request.equals(that.request)
                && Arrays.equals(body, that.body);
    }

    @Override
    public int hashCode() {
        return payloadDigest.hashCode();
    }

    @Override
    public String toString() {
        return "PreparedRequest[requestId=" + request.requestId() + ", operation=" + operation + ", destination="
                + destination + ", bodyBytes=" + body.length + ", payloadDigest=" + payloadDigest + "]";
    }
}
