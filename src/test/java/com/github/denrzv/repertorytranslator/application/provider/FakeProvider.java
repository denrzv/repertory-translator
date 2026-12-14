package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.Destination;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderContract;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.domain.provider.SettingsFingerprint;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.function.BiFunction;

/**
 * A deterministic test provider: its body is the items' keys and texts joined in a fixed form, its size is the
 * body size plus 96 bytes when a glossary applies, and {@code send} delegates to a test function.
 */
public final class FakeProvider implements TranslationProvider {

    public static final int GLOSSARY_ALLOWANCE = 96;

    private final ProviderSettings settings;
    private final ProviderContract contract;
    private final String fingerprint;
    private final BiFunction<PreparedRequest, ConsumedPermit, ProviderOutcome> sender;
    private int padding;

    public FakeProvider(ProviderSettings settings, BiFunction<PreparedRequest, ConsumedPermit, ProviderOutcome> sender) {
        this.settings = settings;
        this.contract = new ProviderContract(settings.provider(), "fake-v1", LocalDate.of(2026, 12, 13),
                List.of("fake-rule-v1"), null);
        this.fingerprint = SettingsFingerprint.of(contract, settings, DispatchSettings.DEFAULT);
        this.sender = sender;
    }

    public FakeProvider(ProviderSettings settings) {
        this(settings, (p, c) -> {
            throw new AssertionError("the fake provider sends nothing");
        });
    }

    /** Pads every prepared body (not the measured size) by {@code bytes}, to model a final body over the limit. */
    public FakeProvider padded(int bytes) {
        this.padding = bytes;
        return this;
    }

    @Override
    public ProviderContract contract() {
        return contract;
    }

    @Override
    public ProviderSettings settings() {
        return settings;
    }

    @Override
    public String settingsFingerprint() {
        return fingerprint;
    }

    @Override
    public long measure(ProviderRequest request) {
        return body(request, null).length + (request.glossarySet() == null ? 0 : GLOSSARY_ALLOWANCE);
    }

    @Override
    public PreparedRequest prepare(ProviderRequest request, VerifiedGlossary glossary) {
        return new PreparedRequest(request, Operation.TRANSLATE, destination(), PreparedRequest.POST,
                pad(body(request, glossary)), fingerprint, settings.maxRequestBytes());
    }

    public Destination destination() {
        return Destination.https(settings.officialHost(), "/fake");
    }

    @Override
    public ProviderOutcome send(PreparedRequest prepared, ConsumedPermit permit) {
        return sender.apply(prepared, permit);
    }

    private byte[] pad(byte[] body) {
        byte[] padded = java.util.Arrays.copyOf(body, body.length + padding);
        java.util.Arrays.fill(padded, body.length, padded.length, (byte) '~');
        return padded;
    }

    private static byte[] body(ProviderRequest request, VerifiedGlossary glossary) {
        StringBuilder text = new StringBuilder("{");
        for (RequestItem item : request.items()) {
            text.append(item.key()).append('=').append(item.source()).append('|')
                    .append(String.join("/", item.context())).append('|').append(String.join("/", item.hints()))
                    .append(';');
        }
        if (glossary != null) {
            text.append("glossary=").append(glossary.glossaryId());
        }
        return text.append('}').toString().getBytes(StandardCharsets.UTF_8);
    }
}
