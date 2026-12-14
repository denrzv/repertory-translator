package com.github.denrzv.repertorytranslator.adapter.out.http;

import com.github.denrzv.repertorytranslator.application.provider.CredentialSource;
import com.github.denrzv.repertorytranslator.application.provider.DestinationPolicy;
import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.Credential;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscribers;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The hardened transport shared by the DeepL and OpenAI adapters (design D6). One {@link #exchange} transmits one
 * prepared request at most once, after checking, in this order: the permit binding, the consumed permit's single
 * transmission claim (so a consumed permit replayed directly against the adapter, sequentially or concurrently,
 * never yields a second exchange), the destination, the JVM transport properties; only then is the credential
 * read. The client is HTTP/1.1 only, never follows redirects,
 * uses no proxy, no authenticator and the default TLS context, and is built lazily at the first transmission. The
 * response is read through the JDK's limiting subscriber and the total deadline covers headers and body; at the
 * deadline the still-pending exchange is cancelled. Diagnostics name the request ID, status and reason only.
 */
public final class HttpTransport implements AutoCloseable {

    public static final String RETRY_PROPERTY = "jdk.httpclient.enableAllMethodRetry";
    public static final String HOSTNAME_PROPERTY = "jdk.internal.httpclient.disableHostnameVerification";
    public static final String TRACE_ID = "X-Trace-ID";
    private static final String CONTENT_TYPE = "Content-Type";
    private static final String JSON = "application/json";
    private static final int REDIRECTION = 3;
    private static final Logger LOG = LoggerFactory.getLogger(HttpTransport.class);

    /** The request headers of a provider, including its credential header. */
    @FunctionalInterface
    public interface Authorization {

        /** Header names and values for a credential, as {@code {name1, value1, name2, value2, …}}. */
        String[] headers(Credential credential);
    }

    private final DestinationPolicy policy;
    private final CredentialSource credentials;
    private final TransportLimits limits;
    private final UnaryOperator<String> properties;
    private HttpClient client;

    public HttpTransport(DestinationPolicy policy, CredentialSource credentials, TransportLimits limits) {
        this(policy, credentials, limits, System::getProperty);
    }

    HttpTransport(DestinationPolicy policy, CredentialSource credentials, TransportLimits limits,
            UnaryOperator<String> properties) {
        this.policy = policy;
        this.credentials = credentials;
        this.limits = limits;
        this.properties = properties;
    }

    /** Whether the JVM is configured so that the JDK could replay a request or skip hostname verification. */
    public static boolean unsafe(UnaryOperator<String> properties) {
        String retry = properties.apply(RETRY_PROPERTY);
        return retry != null && !"false".equals(retry) || properties.apply(HOSTNAME_PROPERTY) != null;
    }

    /**
     * Transmits {@code prepared} once under {@code permit}, or refuses before any byte leaves the machine.
     *
     * @param fingerprint the sending adapter's settings fingerprint, which the permit must bind
     */
    public Exchange exchange(PreparedRequest prepared, ConsumedPermit permit, String fingerprint,
            Authorization authorization) {
        Optional<String> refusal = refusal(prepared, permit, fingerprint);
        if (refusal.isPresent()) {
            return notSent(prepared, refusal.get());
        }
        Optional<Credential> credential = credentials.read(prepared.provider());
        if (credential.isEmpty()) {
            return notSent(prepared, OutcomeReason.NO_CREDENTIAL);
        }
        return transmit(prepared, request(prepared, authorization.headers(credential.get())));
    }

    private Optional<String> refusal(PreparedRequest prepared, ConsumedPermit permit, String fingerprint) {
        if (permit == null) {
            return Optional.of(OutcomeReason.NO_PERMIT);
        }
        if (!permit.permit().covers(prepared, fingerprint)) {
            return Optional.of(OutcomeReason.PERMIT_BINDING_MISMATCH);
        }
        if (!permit.claimTransmission()) {
            return Optional.of(OutcomeReason.PERMIT_ALREADY_USED);
        }
        if (!policy.allows(prepared.destination())) {
            return Optional.of(OutcomeReason.UNTRUSTED_DESTINATION);
        }
        if (unsafe(properties)) {
            return Optional.of(OutcomeReason.TRANSPORT_UNSAFE);
        }
        if (prepared.exceedsLimit()) {
            return Optional.of(OutcomeReason.REQUEST_TOO_LARGE);
        }
        return Optional.empty();
    }

    private HttpRequest request(PreparedRequest prepared, String[] headers) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(prepared.destination().text()))
                .timeout(limits.requestTimeout());
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        if (PreparedRequest.POST.equals(prepared.method())) {
            builder.header(CONTENT_TYPE, JSON).POST(HttpRequest.BodyPublishers.ofByteArray(prepared.body()));
        } else {
            builder.GET();
        }
        return builder.build();
    }

    private Exchange transmit(PreparedRequest prepared, HttpRequest request) {
        AtomicReference<CountingSubscriber> counter = new AtomicReference<>();
        HttpResponse.BodyHandler<byte[]> handler = info -> {
            CountingSubscriber subscriber = new CountingSubscriber(BodySubscribers.limiting(
                    BodySubscribers.ofByteArray(), limits.responseCapBytes()), limits.responseCapBytes());
            counter.set(subscriber);
            return subscriber;
        };
        CompletableFuture<HttpResponse<byte[]>> exchange = client().sendAsync(request, handler);
        try {
            HttpResponse<byte[]> response = exchange.copy()
                    .orTimeout(limits.totalDeadline().toMillis(), TimeUnit.MILLISECONDS).get();
            return received(prepared, response);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            return failure(prepared, FailureKind.AMBIGUOUS, OutcomeReason.INTERRUPTED);
        } catch (ExecutionException | CancellationException e) {
            Throwable cause = unwrap(e);
            if (cause instanceof TimeoutException) {
                exchange.cancel(true);
                return failure(prepared, FailureKind.AMBIGUOUS, OutcomeReason.DEADLINE_EXCEEDED);
            }
            return classify(prepared, cause, counter.get());
        }
    }

    private static Throwable unwrap(Throwable thrown) {
        Throwable cause = thrown;
        while ((cause instanceof ExecutionException || cause instanceof CompletionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static Exchange classify(PreparedRequest prepared, Throwable cause, CountingSubscriber counter) {
        if (cause instanceof HttpConnectTimeoutException || cause instanceof ConnectException) {
            return failure(prepared, FailureKind.NOT_SENT, OutcomeReason.CONNECTION_FAILED);
        }
        if (counter != null && counter.overflowed()) {
            return failure(prepared, FailureKind.INVALID_OUTPUT, OutcomeReason.RESPONSE_TOO_LARGE);
        }
        if (cause instanceof HttpTimeoutException) {
            return failure(prepared, FailureKind.AMBIGUOUS, OutcomeReason.TIMEOUT);
        }
        return failure(prepared, FailureKind.AMBIGUOUS, OutcomeReason.IO_FAILURE);
    }

    private static Exchange received(PreparedRequest prepared, HttpResponse<byte[]> response) {
        String trace = response.headers().firstValue(TRACE_ID).orElse(null);
        if (response.statusCode() / 100 == REDIRECTION) {
            LOG.debug("request {} answered {}: {}", prepared.requestId(), response.statusCode(),
                    OutcomeReason.UNEXPECTED_REDIRECT);
            return new Exchange.Failure(FailureKind.REJECTED, OutcomeReason.UNEXPECTED_REDIRECT, trace);
        }
        LOG.debug("request {} answered {} with {} bytes", prepared.requestId(), response.statusCode(),
                response.body().length);
        return new Exchange.Received(response.statusCode(), response.headers().map(), response.body());
    }

    private static Exchange notSent(PreparedRequest prepared, String reason) {
        return failure(prepared, FailureKind.NOT_SENT, reason);
    }

    private static Exchange failure(PreparedRequest prepared, FailureKind kind, String reason) {
        LOG.debug("request {} {}: {}", prepared.requestId(), kind, reason);
        return new Exchange.Failure(kind, reason, null);
    }

    private synchronized HttpClient client() {
        if (client == null) {
            client = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .proxy(HttpClient.Builder.NO_PROXY)
                    .connectTimeout(limits.connectTimeout())
                    .build();
        }
        return client;
    }

    /** Whether a client was built, which happens only at the first transmission. */
    synchronized boolean clientBuilt() {
        return client != null;
    }

    /**
     * The delay of a {@code Retry-After} value in delta-seconds or HTTP-date form, relative to {@code now}; empty
     * when absent or malformed.
     */
    public static Optional<Duration> retryAfter(Optional<String> value, Instant now) {
        if (value.isEmpty()) {
            return Optional.empty();
        }
        String text = value.get().strip();
        if (text.matches("\\d{1,9}")) {
            return Optional.of(Duration.ofSeconds(Long.parseLong(text)));
        }
        try {
            Instant at = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration delay = Duration.between(now, at);
            return Optional.of(delay.isNegative() ? Duration.ZERO : delay);
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    @Override
    public synchronized void close() {
        if (client != null) {
            client.shutdownNow();
        }
    }
}
