package com.github.denrzv.repertorytranslator.domain.provider;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * What an adapter declares about itself: its contract version, the date the contract was last verified against
 * the provider's official documentation, the rule versions it applies and, for prompted providers, the SHA-256 of
 * its instructions resource.
 */
public record ProviderContract(ProviderName provider, String contractVersion, LocalDate verifiedOn,
        List<String> ruleVersions, String promptSha256) {

    public ProviderContract {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(contractVersion, "contractVersion");
        Objects.requireNonNull(verifiedOn, "verifiedOn");
        ruleVersions = List.copyOf(ruleVersions);
    }
}
