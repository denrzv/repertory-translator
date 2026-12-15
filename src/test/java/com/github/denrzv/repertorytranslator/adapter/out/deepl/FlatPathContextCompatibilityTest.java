package com.github.denrzv.repertorytranslator.adapter.out.deepl;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.adapter.out.http.OfficialDestinations;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Golden compatibility values computed before opt-in flat-path context existed. */
class FlatPathContextCompatibilityTest {

    private static final Path EXAMPLE_SETTINGS = Path.of("examples/provider-settings.example.json");
    private static final String CANONICAL_EXAMPLE = "{\"format\":\"repertory-provider-settings\",\"formatVersion\":1,"
            + "\"dispatch\":{\"permitTtlSeconds\":60},\"mock\":{},\"deepl\":{\"plan\":\"FREE\","
            + "\"modelType\":\"quality_optimized\",\"maxTextsPerRequest\":50,\"maxRequestBytes\":131072,"
            + "\"glossaries\":true,\"maxGlossaryCandidates\":3,\"connectTimeoutSeconds\":10,"
            + "\"requestTimeoutSeconds\":30,\"totalDeadlineSeconds\":60,\"responseCapBytes\":1048576},"
            + "\"openai\":{\"model\":\"placeholder-model-name\",\"maxOutputTokens\":4000,"
            + "\"maxItemsPerRequest\":50,\"maxRequestBytes\":200000,\"requestOverheadTokens\":50,"
            + "\"serviceTier\":\"default\",\"connectTimeoutSeconds\":10,\"requestTimeoutSeconds\":120,"
            + "\"totalDeadlineSeconds\":180,\"responseCapBytes\":1048576}}";
    private static final String EXAMPLE_FINGERPRINT =
            "115f2b98774a8eb56740b4a77e68c1b200e4bb544bf0e422e4627c3a2cc026c4";
    private static final String FLAT_BODY = "{\"text\":[\"Sleep, deep\",\"Vertigo, morning\"],\"source_lang\":\"EN\","
            + "\"target_lang\":\"RU\",\"split_sentences\":\"0\",\"preserve_formatting\":true,"
            + "\"show_billed_characters\":true,\"model_type\":\"quality_optimized\"}";
    private static final String FLAT_PAYLOAD_DIGEST =
            "f1ee75c241c2065578a26cd6297c5aa8bc80328c32646509412f0e03722a6378";
    private static final String FLAT_SETTINGS_FINGERPRINT =
            "17ca8e5f22c270f5be8e57266f37b627d0f8e3041dc54705dadd3e50bdc16a77";
    private static final List<String> EXISTING_RULES = List.of("deepl-translate-v1", "deepl-context-v1",
            "deepl-glossary-v2");

    @Test
    void existingSettingsKeepCanonicalContentAndFingerprint() throws IOException {
        JsonProviderSettingsReader reader = new JsonProviderSettingsReader();
        ProviderSettingsFile settings = reader.read(EXAMPLE_SETTINGS);

        assertThat(reader.canonicalJson(settings)).isEqualTo(CANONICAL_EXAMPLE);
        DeepLProvider provider = new DeepLProvider(settings.deepl(), settings.dispatch(),
                new OfficialDestinations(), new RecordingCredentials(),
                Clock.fixed(Instant.parse("2026-12-15T00:00:00Z"), ZoneOffset.UTC));
        assertThat(provider.settingsFingerprint()).isEqualTo(EXAMPLE_FINGERPRINT);
        assertThat(provider.contract().ruleVersions()).containsExactlyElementsOf(EXISTING_RULES);
        assertThat(provider.settings().canonicalFields()).doesNotContainKey("flatPathContext");
    }

    @Test
    void flatPathRequestBodyAndPayloadDigestStayUnchangedByDefault() {
        DeepLStubs stubs = new DeepLStubs();
        try {
            var prepared = stubs.provider.prepare(
                    DeepLStubs.request(List.of(), "Sleep, deep", "Vertigo, morning"), null);

            assertThat(new String(prepared.body(), StandardCharsets.UTF_8)).isEqualTo(FLAT_BODY);
            assertThat(prepared.payloadDigest()).isEqualTo(FLAT_PAYLOAD_DIGEST);
            assertThat(stubs.provider.settingsFingerprint()).isEqualTo(FLAT_SETTINGS_FINGERPRINT);
        } finally {
            stubs.close();
        }
    }
}
