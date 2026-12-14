package com.github.denrzv.repertorytranslator.adapter.out.http;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures;
import com.github.denrzv.repertorytranslator.support.LoopbackDestinations;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestPermits;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.Test;

/**
 * "Hostname verification disabled": runs only in its own forked Surefire execution, whose JVM sets
 * {@code HOSTNAME_PROPERTY}; the default execution excludes it.
 */
class HostnameVerificationDisabledJvmTest {

    @Test
    void transportRefusesBeforeAnyRequestOrCredentialRead() {
        assertThat(System.getProperty(HttpTransport.HOSTNAME_PROPERTY)).as("the forked JVM sets the property").isNotNull();
        WireMockServer server = new WireMockServer(options().bindAddress(LoopbackDestinations.LOOPBACK).dynamicPort());
        server.start();
        try {
            server.stubFor(post(anyUrl()).willReturn(ok("{}")));
            RecordingCredentials credentials = new RecordingCredentials();
            PreparedRequest prepared = HttpTransportTest.prepared(server.port());
            HttpTransport transport = new HttpTransport(new LoopbackDestinations(server.port()), credentials,
                    TransportLimits.ofSeconds(2, 2, 4, 1024));

            Exchange exchange = transport.exchange(prepared, TestPermits.consumed(prepared),
                    ProviderFixtures.FINGERPRINT, c -> new String[] {"Authorization", c.value()});

            assertThat(exchange).isEqualTo(new Exchange.Failure(FailureKind.NOT_SENT, OutcomeReason.TRANSPORT_UNSAFE,
                    null));
            assertThat(credentials.reads()).isZero();
            server.verify(0, anyRequestedFor(anyUrl()));
        } finally {
            server.stop();
        }
    }
}
