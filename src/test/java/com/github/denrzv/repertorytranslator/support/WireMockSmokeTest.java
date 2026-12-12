package com.github.denrzv.repertorytranslator.support;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Proves the offline HTTP test foundation: a WireMock stub bound to the loopback interface on a dynamic port,
 * reached by the JDK HTTP client with any system proxy bypassed (spec {@code build-verification}).
 */
class WireMockSmokeTest {

    private WireMockServer server;

    @BeforeEach
    void startServer() {
        server = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop();
    }

    @Test
    void stubOnLoopbackAnswersProxyBypassingClient() throws Exception {
        server.stubFor(post(urlEqualTo("/v2/translate"))
                .willReturn(okJson("{\"translations\":[{\"text\":\"Сон\"}]}")));
        HttpClient client = HttpClient.newBuilder()
                .proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        URI uri = URI.create("http://127.0.0.1:" + server.port() + "/v2/translate");

        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.ofString("text=Sleep")).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("Сон");
        server.verify(1, postRequestedFor(urlEqualTo("/v2/translate"))
                .withRequestBody(equalTo("text=Sleep")));
        server.verify(0, getRequestedFor(urlEqualTo("/v2/translate")));
        assertThat(server.getAllServeEvents()).hasSize(1);
    }
}
