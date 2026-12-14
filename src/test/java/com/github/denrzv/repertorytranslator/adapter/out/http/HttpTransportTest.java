package com.github.denrzv.repertorytranslator.adapter.out.http;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.provider.Destination;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.support.LoopbackDestinations;
import com.github.denrzv.repertorytranslator.support.RawHttpServer;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestPermits;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Task 7.1: the hardened transport, against loopback stubs only. */
class HttpTransportTest {

    private static final String PATH = "/v2/translate";
    private static final String BODY = "{\"text\":[\"early\"]}";
    private static final HttpTransport.Authorization AUTH = c -> new String[] {"Authorization",
            "DeepL-Auth-Key " + c.value()};
    private static final TransportLimits LIMITS = TransportLimits.ofSeconds(2, 2, 4, 1_048_576);

    private WireMockServer server;
    private final RecordingCredentials credentials = new RecordingCredentials();

    @BeforeEach
    void start() {
        server = new WireMockServer(options().bindAddress(LoopbackDestinations.LOOPBACK).dynamicPort());
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    static PreparedRequest prepared(int port) {
        Destination destination = new LoopbackDestinations(port).resolve(Destination.https("api.deepl.com", PATH));
        return new PreparedRequest(ProviderFixtures.request(ProviderName.DEEPL, "early"), Operation.TRANSLATE,
                destination, PreparedRequest.POST, BODY.getBytes(StandardCharsets.UTF_8),
                ProviderFixtures.FINGERPRINT, 131_072);
    }

    private HttpTransport transport(int port, TransportLimits limits) {
        return new HttpTransport(new LoopbackDestinations(port), credentials, limits, p -> null);
    }

    private Exchange send(int port, TransportLimits limits) {
        PreparedRequest prepared = prepared(port);
        try (HttpTransport transport = transport(port, limits)) {
            return transport.exchange(prepared, TestPermits.consumed(prepared), ProviderFixtures.FINGERPRINT, AUTH);
        }
    }

    private static Exchange.Failure failure(Exchange exchange) {
        assertThat(exchange).isInstanceOf(Exchange.Failure.class);
        return (Exchange.Failure) exchange;
    }

    @Test
    void sendsOnceWithCredentialAndBody() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(ok("{}").withHeader(HttpTransport.TRACE_ID, "trace-1")));

        Exchange exchange = send(server.port(), LIMITS);

        assertThat(exchange).isInstanceOf(Exchange.Received.class);
        Exchange.Received received = (Exchange.Received) exchange;
        assertThat(received.status()).isEqualTo(200);
        assertThat(received.header("x-trace-id")).contains("trace-1");
        server.verify(1, postRequestedFor(urlEqualTo(PATH)).withRequestBody(equalTo(BODY))
                .withHeader("Authorization", equalTo("DeepL-Auth-Key " + RecordingCredentials.VALUE))
                .withHeader("Content-Type", equalTo("application/json")));
        assertThat(credentials.reads()).isEqualTo(1);
    }

    @Test
    void connectionRefused() throws IOException {
        int closed;
        try (ServerSocket socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }

        Exchange.Failure failure = failure(send(closed, LIMITS));

        assertThat(failure.kind()).isEqualTo(FailureKind.NOT_SENT);
        assertThat(failure.reason()).isEqualTo(OutcomeReason.CONNECTION_FAILED);
    }

    @Test
    void timeoutAfterSending() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(ok("{}").withFixedDelay(3_000)));

        Exchange.Failure failure = failure(send(server.port(), TransportLimits.ofSeconds(1, 1, 5, 1024)));

        assertThat(failure.kind()).isEqualTo(FailureKind.AMBIGUOUS);
        assertThat(failure.reason()).isEqualTo(OutcomeReason.TIMEOUT);
        server.verify(1, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void slowBodyAfterHeadersIsCancelledAtTheDeadline() throws Exception {
        try (RawHttpServer raw = new RawHttpServer((n, out, s) -> {
            out.write(RawHttpServer.head(200, 1_000_000, true));
            out.flush();
            for (int i = 0; i < 600; i++) {
                s.write(out, new byte[] {' '});
                Thread.sleep(100);
            }
            return false;
        })) {
            Instant start = Instant.now();
            Exchange.Failure failure = failure(send(raw.port(), TransportLimits.ofSeconds(1, 30, 1, 1_048_576)));
            Instant returned = Instant.now();

            assertThat(failure.kind()).isEqualTo(FailureKind.AMBIGUOUS);
            assertThat(failure.reason()).isEqualTo(OutcomeReason.DEADLINE_EXCEEDED);
            assertThat(Duration.between(start, returned)).isLessThan(Duration.ofSeconds(5));
            assertThat(raw.awaitClientGone(5_000)).as("the exchange is cancelled, so the server's writes fail")
                    .isTrue();
            assertThat(Duration.between(returned, raw.clientGone())).isLessThan(Duration.ofSeconds(5));
            assertThat(raw.requests()).isEqualTo(1);
        }
    }

    @Test
    void connectionResetAfterTheRequestArrived() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        Exchange.Failure failure = failure(send(server.port(), LIMITS));

        assertThat(failure.kind()).isEqualTo(FailureKind.AMBIGUOUS);
        server.verify(1, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void stalePooledConnection() throws Exception {
        byte[] reply = "{}".getBytes(StandardCharsets.UTF_8);
        try (RawHttpServer raw = new RawHttpServer((n, out, s) -> {
            out.write(RawHttpServer.head(200, reply.length, true));
            s.write(out, reply);
            return false;
        })) {
            PreparedRequest prepared = prepared(raw.port());
            try (HttpTransport transport = transport(raw.port(), LIMITS)) {
                Exchange first = transport.exchange(prepared, TestPermits.consumed(prepared),
                        ProviderFixtures.FINGERPRINT, AUTH);
                assertThat(first).isInstanceOf(Exchange.Received.class);
                Thread.sleep(200);

                Exchange second = transport.exchange(prepared, TestPermits.consumed(prepared),
                        ProviderFixtures.FINGERPRINT, AUTH);

                assertThat(raw.requests()).as("at most one copy of the second request").isLessThanOrEqualTo(2);
                if (second instanceof Exchange.Failure f) {
                    assertThat(f.kind()).isIn(FailureKind.AMBIGUOUS, FailureKind.NOT_SENT);
                }
            }
        }
    }

    @Test
    void oversizedBodyStopsEarly() throws Exception {
        long size = 64L * 1024 * 1024;
        int cap = 8 * 1024 * 1024;
        try (RawHttpServer raw = new RawHttpServer((n, out, s) -> {
            out.write(RawHttpServer.head(200, size, false));
            byte[] chunk = new byte[64 * 1024];
            java.util.Arrays.fill(chunk, (byte) 'x');
            for (long sent = 0; sent < size; sent += chunk.length) {
                s.write(out, chunk);
            }
            return false;
        })) {
            Exchange.Failure failure = failure(send(raw.port(), TransportLimits.ofSeconds(2, 10, 20, cap)));

            assertThat(failure.kind()).isEqualTo(FailureKind.INVALID_OUTPUT);
            assertThat(failure.reason()).isEqualTo(OutcomeReason.RESPONSE_TOO_LARGE);
            assertThat(raw.awaitClientGone(5_000)).isTrue();
            assertThat(raw.written()).as("reading stopped near the cap, far below 64 MiB")
                    .isGreaterThan(cap).isLessThan(cap + 16L * 1024 * 1024);
        }
    }

    @Test
    void redirectNotFollowed() {
        WireMockServer second = new WireMockServer(options().bindAddress(LoopbackDestinations.LOOPBACK).dynamicPort());
        second.start();
        try {
            second.stubFor(post(anyUrl()).willReturn(ok("{}")));
            server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(307)
                    .withHeader("Location", "http://127.0.0.1:" + second.port() + PATH)));

            Exchange.Failure failure = failure(send(server.port(), LIMITS));

            assertThat(failure.kind()).isEqualTo(FailureKind.REJECTED);
            assertThat(failure.reason()).isEqualTo(OutcomeReason.UNEXPECTED_REDIRECT);
            server.verify(1, postRequestedFor(urlEqualTo(PATH)));
            second.verify(0, anyRequestedFor(anyUrl()));
        } finally {
            second.stop();
        }
    }

    @Test
    void untrustedDestinationReadsNoCredential() {
        PreparedRequest prepared = new PreparedRequest(ProviderFixtures.request(ProviderName.DEEPL, "early"),
                Operation.TRANSLATE, Destination.https("api.example.test", PATH), PreparedRequest.POST,
                BODY.getBytes(StandardCharsets.UTF_8), ProviderFixtures.FINGERPRINT, 131_072);
        HttpTransport transport = new HttpTransport(new OfficialDestinations(), credentials, LIMITS, p -> null);

        Exchange.Failure failure = failure(transport.exchange(prepared, TestPermits.consumed(prepared),
                ProviderFixtures.FINGERPRINT, AUTH));

        assertThat(failure.kind()).isEqualTo(FailureKind.NOT_SENT);
        assertThat(failure.reason()).isEqualTo(OutcomeReason.UNTRUSTED_DESTINATION);
        assertThat(credentials.reads()).isZero();
        assertThat(transport.clientBuilt()).isFalse();
    }

    @Test
    void bindingIsCheckedBeforeTheCredential() {
        PreparedRequest prepared = prepared(server.port());
        HttpTransport transport = transport(server.port(), LIMITS);

        assertThat(failure(transport.exchange(prepared, null, ProviderFixtures.FINGERPRINT, AUTH)).reason())
                .isEqualTo(OutcomeReason.NO_PERMIT);
        assertThat(failure(transport.exchange(prepared, TestPermits.forOtherPayload(prepared),
                ProviderFixtures.FINGERPRINT, AUTH)).reason()).isEqualTo(OutcomeReason.PERMIT_BINDING_MISMATCH);
        assertThat(failure(transport.exchange(prepared, TestPermits.consumed(prepared), "b".repeat(64), AUTH))
                .reason()).as("permit under other settings").isEqualTo(OutcomeReason.PERMIT_BINDING_MISMATCH);
        assertThat(credentials.reads()).isZero();
        server.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void missingCredentialSendsNothing() {
        PreparedRequest prepared = prepared(server.port());
        HttpTransport transport = new HttpTransport(new LoopbackDestinations(server.port()),
                new RecordingCredentials(false), LIMITS, p -> null);

        assertThat(failure(transport.exchange(prepared, TestPermits.consumed(prepared), ProviderFixtures.FINGERPRINT,
                AUTH)).reason()).isEqualTo(OutcomeReason.NO_CREDENTIAL);
        server.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void unsafeJvmPropertiesRefuseBeforeTheCredential() {
        PreparedRequest prepared = prepared(server.port());
        for (Map<String, String> properties : java.util.List.of(Map.of(HttpTransport.RETRY_PROPERTY, "true"),
                Map.of(HttpTransport.RETRY_PROPERTY, ""), Map.of(HttpTransport.HOSTNAME_PROPERTY, ""))) {
            HttpTransport transport = new HttpTransport(new LoopbackDestinations(server.port()), credentials, LIMITS,
                    properties::get);
            assertThat(failure(transport.exchange(prepared, TestPermits.consumed(prepared),
                    ProviderFixtures.FINGERPRINT, AUTH)).reason()).isEqualTo(OutcomeReason.TRANSPORT_UNSAFE);
        }
        assertThat(HttpTransport.unsafe(Map.of(HttpTransport.RETRY_PROPERTY, "false")::get)).isFalse();
        assertThat(credentials.reads()).isZero();
        server.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void retryAfterInSecondsAndAsAnHttpDate() {
        Instant now = Instant.parse("2026-12-14T10:00:00Z");

        assertThat(HttpTransport.retryAfter(Optional.of("7"), now)).contains(Duration.ofSeconds(7));
        assertThat(HttpTransport.retryAfter(Optional.of("Mon, 14 Dec 2026 10:00:30 GMT"), now))
                .contains(Duration.ofSeconds(30));
        assertThat(HttpTransport.retryAfter(Optional.of("Mon, 14 Dec 2026 09:00:00 GMT"), now))
                .contains(Duration.ZERO);
        assertThat(HttpTransport.retryAfter(Optional.of("soon"), now)).isEmpty();
        assertThat(HttpTransport.retryAfter(Optional.empty(), now)).isEmpty();
    }
}
