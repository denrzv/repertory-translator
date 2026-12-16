package com.github.denrzv.repertorytranslator.domain.provider;

import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.contract;
import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.deepl;
import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.openai;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** Task 1.2: provider settings validation and the settings fingerprint. */
class SettingsTest {

    private static final DispatchSettings DISPATCH = DispatchSettings.DEFAULT;

    @Test
    void changedModelChangesTheFingerprint() {
        assertThat(fingerprint(openai("example-model-a"))).isNotEqualTo(fingerprint(openai("example-model-b")));
    }

    @Test
    void changedTimeoutChangesTheFingerprint() {
        DeepLSettings a = deepl();
        DeepLSettings b = new DeepLSettings(a.plan(), a.modelType(), a.maxTextsPerRequest(), a.maxRequestBytes(),
                a.glossaries(), a.maxGlossaryCandidates(), a.connectTimeoutSeconds(), a.requestTimeoutSeconds() + 1,
                a.totalDeadlineSeconds(), a.responseCapBytes());
        assertThat(fingerprint(a)).isNotEqualTo(fingerprint(b));
    }

    @Test
    void credentialDoesNotChangeTheFingerprint() {
        // Settings hold no credential, so the same settings used with two keys give one fingerprint.
        new Credential("first-key");
        String first = fingerprint(deepl());
        new Credential("second-key");
        assertThat(fingerprint(deepl())).isEqualTo(first);
    }

    @Test
    void everyFingerprintedFieldMatters() {
        DeepLSettings a = deepl();
        String base = fingerprint(a);
        assertThat(fingerprint(new DeepLSettings(DeepLSettings.Plan.FREE, a.modelType(), 50, 131_072, true, 3, 10,
                60, 90, a.responseCapBytes()))).isNotEqualTo(base);
        assertThat(fingerprint(new DeepLSettings(a.plan(), a.modelType(), 50, 131_072, true, 3, 10, 60, 91,
                a.responseCapBytes()))).isNotEqualTo(base);
        assertThat(fingerprint(new DeepLSettings(a.plan(), a.modelType(), 50, 131_072, true, 3, 10, 60, 90,
                1024))).isNotEqualTo(base);
        assertThat(fingerprint(new DeepLSettings(a.plan(), a.modelType(), 50, 131_072, true, 4, 10, 60, 90,
                a.responseCapBytes()))).isNotEqualTo(base);
        assertThat(SettingsFingerprint.of(contract(ProviderName.DEEPL), a, new DispatchSettings(61)))
                .isNotEqualTo(base);
    }

    @Test
    void goldenFingerprints() {
        assertThat(fingerprint(new MockSettings()))
                .isEqualTo("32cc1196da9c423f9d5c92d6b7a3da69c0f5ebf8bf6632c5354b6cf63cc1e1c4");
        assertThat(fingerprint(deepl()))
                .isEqualTo("1d8dd431d230beef9222ae3853201c81bde615a095feb2ae7fd2b99d8532ef4d");
        assertThat(fingerprint(openai("example-model")))
                .isEqualTo("53f8fc601020bf60c080993c5ea85d6d901768025c68e4178f0a43f4822bf202");
    }

    @Test
    void defaultMinIntervalIsOmittedAndKeepsTheExistingDefaultFingerprint() {
        assertThat(DispatchSettings.DEFAULT.minIntervalMillis()).isZero();
        assertThat(DispatchSettings.DEFAULT.canonicalFields()).containsOnlyKeys("permitTtlSeconds");
        assertThat(SettingsFingerprint.of(contract(ProviderName.DEEPL), deepl(),
                new DispatchSettings(60, 0)))
                .isEqualTo("1d8dd431d230beef9222ae3853201c81bde615a095feb2ae7fd2b99d8532ef4d");
        assertThat(DispatchSettings.DEFAULT.canonicalFields()).doesNotContainKey("minIntervalMillis");
        assertThat(new DispatchSettings(60, 1000).canonicalFields()).containsEntry("minIntervalMillis", "1000");
        assertThat(SettingsFingerprint.of(contract(ProviderName.DEEPL), deepl(), new DispatchSettings(60, 1000)))
                .isNotEqualTo("1d8dd431d230beef9222ae3853201c81bde615a095feb2ae7fd2b99d8532ef4d");
    }

    @Test
    void invalidSettingsAreRejected() {
        DeepLSettings d = deepl();
        rejects(() -> new DeepLSettings(null, "quality_optimized", 50, 1, true, 3, 10, 60, 90, 1), "deepl.plan");
        rejects(() -> new DeepLSettings(d.plan(), null, 50, 1, true, 3, 10, 60, 90, 1), "deepl.modelType");
        rejects(() -> new DeepLSettings(d.plan(), "latency_optimized", 50, 1, true, 3, 10, 60, 90, 1),
                "deepl.modelType");
        rejects(() -> new DeepLSettings(d.plan(), d.modelType(), 51, 1, true, 3, 10, 60, 90, 1),
                "deepl.maxTextsPerRequest");
        rejects(() -> new DeepLSettings(d.plan(), d.modelType(), 50, 131_073, true, 3, 10, 60, 90, 1),
                "deepl.maxRequestBytes");
        rejects(() -> new DeepLSettings(d.plan(), d.modelType(), 50, 1, true, 11, 10, 60, 90, 1),
                "deepl.maxGlossaryCandidates");
        rejects(() -> new DeepLSettings(d.plan(), d.modelType(), 50, 1, true, 3, 0, 60, 90, 1),
                "deepl.connectTimeoutSeconds");
        rejects(() -> new DeepLSettings(d.plan(), d.modelType(), 50, 1, true, 3, 10, 60, 59, 1),
                "deepl.totalDeadlineSeconds");
        rejects(() -> new DeepLSettings(d.plan(), d.modelType(), 50, 1, true, 3, 10, 60, 90,
                ProviderSettings.MAX_RESPONSE_CAP + 1), "deepl.responseCapBytes");
        rejects(() -> openai(null), "openai.model");
        rejects(() -> new OpenAiSettings("m", 15, 50, 1, null, null, null, null, 10, 60, 90, 1),
                "openai.maxOutputTokens");
        rejects(() -> new OpenAiSettings("m", 2000, 501, 1, null, null, null, null, 10, 60, 90, 1),
                "openai.maxItemsPerRequest");
        rejects(() -> new OpenAiSettings("m", 2000, 50, 1, -1L, null, null, null, 10, 60, 90, 1),
                "openai.requestOverheadTokens");
        rejects(() -> new OpenAiSettings("m", 2000, 50, 1, null, null, new BigDecimal("2.1"), null, 10, 60, 90, 1),
                "openai.temperature");
        rejects(() -> new DispatchSettings(0), "dispatch.permitTtlSeconds");
        rejects(() -> new DispatchSettings(301), "dispatch.permitTtlSeconds");
        rejects(() -> new DispatchSettings(60, -1), "dispatch.minIntervalMillis");
        rejects(() -> new DispatchSettings(60, 60_001), "dispatch.minIntervalMillis");
    }

    @Test
    void otherServiceTierConfigured() {
        rejects(() -> new OpenAiSettings("m", 2000, 50, 1, null, null, null, "priority", 10, 60, 90, 1),
                "M4 supports only the default service tier");
        assertThat(openai("m").serviceTier()).isEqualTo("default");
    }

    @Test
    void deeplPlanSelectsTheOfficialHost() {
        assertThat(deepl().officialHost()).isEqualTo("api.deepl.com");
        DeepLSettings d = deepl();
        assertThat(new DeepLSettings(DeepLSettings.Plan.FREE, d.modelType(), 50, 1, true, 3, 10, 60, 90, 1)
                .officialHost()).isEqualTo("api-free.deepl.com");
        assertThat(openai("m").officialHost()).isEqualTo("api.openai.com");
    }

    private static void rejects(Executable settings, String fragment) {
        assertThatThrownBy(settings::execute).isInstanceOf(RuntimeException.class).hasMessageContaining(fragment);
    }

    private static String fingerprint(ProviderSettings settings) {
        return SettingsFingerprint.of(contract(settings.provider()), settings, DISPATCH);
    }
}
