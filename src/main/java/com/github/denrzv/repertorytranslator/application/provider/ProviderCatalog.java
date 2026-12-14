package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What {@code provider list} shows (design D10): per provider its contract version, verification date, rule
 * versions, official destinations, retention statement, grouping and limit capabilities and, with a settings
 * file, the settings fingerprint. Listing reads no credential and opens no connection.
 */
public final class ProviderCatalog {

    /** OpenAI's retention: application state off; abuse-monitoring logs kept; Zero Data Retention not assumed. */
    public static final Retention OPENAI_RETENTION = new Retention("DISABLED", 30, "NOT_ASSUMED",
            "store false disables only the Responses API application-state storage. OpenAI keeps abuse-monitoring"
                    + " logs for up to 30 days by default, and Zero Data Retention needs OpenAI's prior approval, so"
                    + " it is not assumed. Nothing here claims that OpenAI keeps no copy of a request.");

    /** A retention statement. */
    public record Retention(String applicationState, int abuseMonitoringDays, String zeroDataRetention,
            String statement) {
    }

    /** A provider's static description. */
    public record Entry(ProviderName provider, String contractVersion, LocalDate verifiedOn,
            List<String> ruleVersions, List<String> destinations, Retention retention, String grouping,
            boolean hints, boolean glossaries, int maxItemsPerRequest, int maxRequestBytes) {

        public Entry {
            Objects.requireNonNull(provider, "provider");
            ruleVersions = List.copyOf(ruleVersions);
            destinations = List.copyOf(destinations);
        }
    }

    /** An entry with the fingerprint of its settings, when settings were given. */
    public record Listed(Entry entry, String settingsFingerprint) {
    }

    private final List<Entry> entries;
    private final ProviderFactory factory;

    public ProviderCatalog(List<Entry> entries, ProviderFactory factory) {
        this.entries = List.copyOf(entries);
        this.factory = factory;
    }

    public List<Entry> entries() {
        return entries;
    }

    public Optional<Entry> entry(ProviderName provider) {
        return entries.stream().filter(e -> e.provider() == provider).findFirst();
    }

    /** Every entry; with settings, each provider that has a section gets its fingerprint. */
    public List<Listed> list(ProviderSettingsFile settings) {
        List<Listed> listed = new ArrayList<>();
        for (Entry entry : entries) {
            String fingerprint = settings != null && settings.section(entry.provider()).isPresent()
                    ? factory.create(entry.provider(), settings).settingsFingerprint() : null;
            listed.add(new Listed(entry, fingerprint));
        }
        return listed;
    }
}
