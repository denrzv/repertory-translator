package com.github.denrzv.repertorytranslator.domain.provider;

import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.util.Map;

/**
 * The canonical SHA-256 fingerprint of a provider's effective settings (rule {@code ps-fp-v1}): the provider name,
 * the adapter contract version, its rule versions, its prompt digest, the resolved official host, every field of
 * the provider section and of the {@code dispatch} section. Credentials are never part of settings.
 */
public final class SettingsFingerprint {

    public static final String VERSION = "ps-fp-v1";

    private SettingsFingerprint() {
    }

    public static String of(ProviderContract contract, ProviderSettings settings, DispatchSettings dispatch) {
        if (contract.provider() != settings.provider()) {
            throw new IllegalArgumentException("the contract and settings name different providers");
        }
        CanonicalEncoder encoder = CanonicalEncoder.sha256().list(8).text(VERSION).text(settings.provider().id())
                .text(contract.contractVersion()).textList(contract.ruleVersions()).text(contract.promptSha256())
                .text(settings.officialHost());
        fields(encoder, settings.canonicalFields());
        fields(encoder, dispatch.canonicalFields());
        return encoder.hexDigest();
    }

    private static void fields(CanonicalEncoder encoder, Map<String, String> fields) {
        encoder.list(fields.size());
        fields.forEach((name, value) -> encoder.list(2).text(name).text(value));
    }
}
