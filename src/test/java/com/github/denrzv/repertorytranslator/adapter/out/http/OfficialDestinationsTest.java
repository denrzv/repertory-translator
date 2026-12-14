package com.github.denrzv.repertorytranslator.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.provider.Destination;
import org.junit.jupiter.api.Test;

/** Task 7.1: the production destination policy allows only the pinned official endpoints. */
class OfficialDestinationsTest {

    private final OfficialDestinations policy = new OfficialDestinations();

    @Test
    void officialEndpointsAreAllowed() {
        assertThat(policy.allows(Destination.https("api.deepl.com", "/v2/translate"))).isTrue();
        assertThat(policy.allows(Destination.https("api-free.deepl.com", "/v2/translate"))).isTrue();
        assertThat(policy.allows(Destination.https("api.deepl.com", "/v3/glossaries"))).isTrue();
        assertThat(policy.allows(Destination.https("api.deepl.com", "/v3/glossaries/abc-123/entries")
                .withPath("/v3/glossaries/abc-123/entries", "source_lang=EN&target_lang=RU"))).isTrue();
        assertThat(policy.allows(Destination.https("api.openai.com", "/v1/responses"))).isTrue();
        Destination official = Destination.https("api.openai.com", "/v1/responses");
        assertThat(policy.resolve(official)).isSameAs(official);
    }

    @Test
    void everythingElseIsRefused() {
        assertThat(policy.allows(Destination.https("api.example.test", "/v2/translate"))).isFalse();
        assertThat(policy.allows(new Destination("http", "api.deepl.com", 443, "/v2/translate", null))).isFalse();
        assertThat(policy.allows(new Destination("https", "api.deepl.com", 8443, "/v2/translate", null))).isFalse();
        assertThat(policy.allows(Destination.https("api.deepl.com", "/v1/responses"))).isFalse();
        assertThat(policy.allows(Destination.https("api.openai.com", "/v2/translate"))).isFalse();
        assertThat(policy.allows(Destination.https("api.deepl.com", "/v3/glossaries/abc/entries"))).isFalse();
        assertThat(policy.allows(Destination.https("api.deepl.com", "/v2/translate").withPath("/v2/translate",
                "x=1"))).isFalse();
        assertThat(policy.allows(new Destination("http", "127.0.0.1", 8080, "/v2/translate", null))).isFalse();
        assertThat(policy.allows(Destination.https("api.deepl.com", "/v3/glossaries/../x/entries")
                .withPath("/v3/glossaries/../x/entries", "source_lang=EN&target_lang=RU"))).isFalse();
    }
}
