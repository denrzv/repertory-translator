package com.github.denrzv.repertorytranslator.adapter.out.filesystem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Task 8.1: strict reading of repertory-provider-settings v1. */
class JsonProviderSettingsReaderTest {

    private static final String HEAD = "{\"format\":\"repertory-provider-settings\",\"formatVersion\":1,";
    private static final String DEEPL = "\"deepl\":{\"plan\":\"FREE\",\"modelType\":\"quality_optimized\"}";
    private static final String OPENAI = "\"openai\":{\"model\":\"example-model\",\"maxOutputTokens\":2000}";
    private static final String VALUE = "synthetic-value-never-echoed";

    @TempDir
    Path directory;

    private final JsonProviderSettingsReader reader = new JsonProviderSettingsReader();

    private Path write(String json) throws IOException {
        return Files.writeString(directory.resolve("settings.json"), json);
    }

    private ProviderSettingsFile read(String json) throws IOException {
        return reader.read(write(json));
    }

    private void rejected(String json, String message) throws IOException {
        Path file = write(json);
        assertThatThrownBy(() -> reader.read(file)).isInstanceOf(InputRejected.class).hasMessageContaining(message)
                .message().doesNotContain(VALUE);
    }

    @Test
    void validFileWithDefaults() throws IOException {
        ProviderSettingsFile settings = read(HEAD + "\"dispatch\":{\"permitTtlSeconds\":30},\"mock\":{}," + DEEPL + ","
                + OPENAI + "}");

        assertThat(settings.dispatch().permitTtlSeconds()).isEqualTo(30);
        assertThat(settings.deepl().plan()).isEqualTo(DeepLSettings.Plan.FREE);
        assertThat(settings.deepl().officialHost()).isEqualTo(DeepLSettings.FREE_HOST);
        assertThat(settings.deepl().maxTextsPerRequest()).isEqualTo(50);
        assertThat(settings.deepl().glossaries()).isFalse();
        assertThat(settings.deepl().flatPathContext()).isFalse();
        assertThat(settings.openai().model()).isEqualTo("example-model");
        assertThat(settings.openai().serviceTier()).isEqualTo("default");
        assertThat(settings.openai().temperature()).isNull();
    }

    @Test
    void credentialInASettingsFile() throws IOException {
        rejected(HEAD + "\"openai\":{\"model\":\"m\",\"maxOutputTokens\":20,\"apiKey\":\"" + VALUE + "\"}}",
                "credentials are read only from the environment variables");
        rejected(HEAD + "\"deepl\":{\"plan\":\"PRO\",\"Authorization\":\"" + VALUE + "\"}}", "credential field");
        rejected(HEAD + "\"token\":\"" + VALUE + "\"}", "credential field");
        assertThat(JsonProviderSettingsReader.credentialNamed("maxOutputTokens")).isFalse();
        assertThat(JsonProviderSettingsReader.credentialNamed("openai_api_key")).isTrue();
    }

    @Test
    void baseUrlInSettings() throws IOException {
        rejected(HEAD + "\"openai\":{\"model\":\"m\",\"maxOutputTokens\":20,\"baseUrl\":\"https://" + VALUE
                + ".example\"}}", "unknown field baseUrl");
    }

    @Test
    void unknownFieldsDuplicatesAndTypes() throws IOException {
        rejected(HEAD + "\"extra\":1}", "unknown field extra");
        rejected(HEAD + "\"mock\":{\"x\":1}}", "unknown field x");
        rejected(HEAD + "\"dispatch\":{\"permitTtlSeconds\":1,\"permitTtlSeconds\":2}}", "duplicate field");
        rejected(HEAD + "\"dispatch\":{\"permitTtlSeconds\":\"60\"}}", "permitTtlSeconds must be an integer");
        rejected(HEAD + "\"deepl\":{\"plan\":\"PRO\",\"modelType\":\"quality_optimized\",\"glossaries\":\"yes\"}}",
                "glossaries must be true or false");
        rejected(HEAD + "\"openai\":{\"model\":\"m\",\"maxOutputTokens\":20,\"temperature\":0.2}}",
                "temperature must be a decimal string");
        rejected("{\"format\":\"other\",\"formatVersion\":1}", "format must be repertory-provider-settings");
        rejected(HEAD.replace("1,", "2,") + "\"mock\":{}}", "formatVersion must be 1");
    }

    @Test
    void missingRequiredFieldsAndOtherTier() throws IOException {
        rejected(HEAD + "\"openai\":{\"maxOutputTokens\":2000}}", "openai.model is missing");
        rejected(HEAD + "\"openai\":{\"model\":\"m\"}}", "openai.maxOutputTokens is missing");
        rejected(HEAD + "\"openai\":{\"model\":\"m\",\"maxOutputTokens\":20,\"serviceTier\":\"priority\"}}",
                "M4 supports only the default service tier");
        rejected(HEAD + "\"deepl\":{\"modelType\":\"quality_optimized\"}}", "deepl.plan is missing");
        rejected(HEAD + "\"deepl\":{\"plan\":\"PRO\",\"modelType\":\"quality_optimized\",\"maxTextsPerRequest\":51}}",
                "deepl.maxTextsPerRequest must be between 1 and 50");
    }

    @Test
    void canonicalContentResolvesDefaultsRoundTripsAndHasNoCredentials() throws IOException {
        ProviderSettingsFile settings = read(HEAD + "\"dispatch\":{\"permitTtlSeconds\":30},\"mock\":{},"
                + DEEPL + "," + OPENAI + "}");
        String canonical = reader.canonicalJson(settings);

        assertThat(canonical).contains("\"permitTtlSeconds\":30", "\"connectTimeoutSeconds\":10",
                "\"maxGlossaryCandidates\":3", "\"maxOutputTokens\":2000", "\"serviceTier\":\"default\"",
                "\"responseCapBytes\":1048576");
        assertThat(canonical).doesNotContain("apiKey", "api_key", "authorization", "token", "secret");
        assertThat(reader.canonicalJson(reader.parse(canonical))).isEqualTo(canonical);
        assertThat(reader.parse(canonical)).isEqualTo(settings);
    }

    @Test
    void flatPathContextParsesStrictlyAndIsOmittedFromCanonicalContentWhenFalse() throws IOException {
        String base = HEAD + "\"deepl\":{\"plan\":\"FREE\",\"modelType\":\"quality_optimized\"";
        ProviderSettingsFile absent = read(base + "}}");
        ProviderSettingsFile explicitFalse = read(base + ",\"flatPathContext\":false}}");
        ProviderSettingsFile enabled = read(base + ",\"flatPathContext\":true}}");

        assertThat(absent.deepl().flatPathContext()).isFalse();
        assertThat(explicitFalse.deepl().flatPathContext()).isFalse();
        assertThat(reader.canonicalJson(explicitFalse)).isEqualTo(reader.canonicalJson(absent))
                .doesNotContain("flatPathContext");
        assertThat(enabled.deepl().flatPathContext()).isTrue();
        String canonical = reader.canonicalJson(enabled);
        assertThat(canonical).contains("\"flatPathContext\":true");
        assertThat(reader.parse(canonical)).isEqualTo(enabled);
        assertThat(reader.canonicalJson(reader.parse(canonical))).isEqualTo(canonical);
        rejected(base + ",\"flatPathContext\":\"yes\"}}", "deepl.flatPathContext must be true or false");
        rejected(base + ",\"flatPathContext\":1}}", "deepl.flatPathContext must be true or false");
        rejected(base + ",\"flatPathContext\":null}}", "deepl.flatPathContext must be true or false");
    }

    @Test
    void minIntervalMillisParsesStrictlyRangeChecksAndCanonicalizesOnlyWhenPositive() throws IOException {
        ProviderSettingsFile absent = read(HEAD + DEEPL + "}");
        ProviderSettingsFile explicitZero = read(HEAD + "\"dispatch\":{\"minIntervalMillis\":0}," + DEEPL + "}");
        ProviderSettingsFile enabled = read(HEAD + "\"dispatch\":{\"permitTtlSeconds\":60,"
                + "\"minIntervalMillis\":60000}," + DEEPL + "}");

        assertThat(absent.dispatch().minIntervalMillis()).isZero();
        assertThat(explicitZero.dispatch().minIntervalMillis()).isZero();
        assertThat(reader.canonicalJson(explicitZero)).isEqualTo(reader.canonicalJson(absent))
                .doesNotContain("minIntervalMillis");
        assertThat(enabled.dispatch().minIntervalMillis()).isEqualTo(60_000);
        String canonical = reader.canonicalJson(enabled);
        assertThat(canonical).contains("\"permitTtlSeconds\":60,\"minIntervalMillis\":60000");
        assertThat(reader.parse(canonical)).isEqualTo(enabled);
        assertThat(reader.canonicalJson(reader.parse(canonical))).isEqualTo(canonical);
        rejected(HEAD + "\"dispatch\":{\"minIntervalMillis\":-1}}", "dispatch.minIntervalMillis must be between 0 and 60000");
        rejected(HEAD + "\"dispatch\":{\"minIntervalMillis\":60001}}",
                "dispatch.minIntervalMillis must be between 0 and 60000");
        rejected(HEAD + "\"dispatch\":{\"minIntervalMillis\":\"1000\"}}",
                "dispatch.minIntervalMillis must be an integer");
    }

    @Test
    void byteOrderMarkAndSizeCapAndMissingFile() throws IOException {
        Path bom = directory.resolve("bom.json");
        byte[] text = (HEAD + "\"mock\":{}}").getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[text.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(text, 0, withBom, 3, text.length);
        Files.write(bom, withBom);
        assertThatThrownBy(() -> reader.read(bom)).isInstanceOf(InputRejected.class)
                .hasMessageContaining("byte-order mark");

        Path large = Files.writeString(directory.resolve("large.json"), HEAD + "\"note\":\""
                + "x".repeat(JsonProviderSettingsReader.MAX_BYTES) + "\"}");
        assertThatThrownBy(() -> reader.read(large)).isInstanceOf(InputRejected.class)
                .hasMessageContaining("larger than 1 MiB");

        assertThatThrownBy(() -> reader.read(directory.resolve("missing.json"))).isInstanceOf(InvalidRequest.class);
    }
}
