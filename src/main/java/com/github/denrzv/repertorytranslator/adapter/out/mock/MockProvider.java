package com.github.denrzv.repertorytranslator.adapter.out.mock;

import com.github.denrzv.repertorytranslator.application.provider.ProviderCatalog;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.Destination;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.MockSettings;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderContract;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderUsage;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.domain.provider.SettingsFingerprint;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The deterministic mock provider ({@code mock-v1}, design D7). Each translation is {@code MOCK[<target>]: }
 * followed by the source text with its code points reversed; usage is computed from the request. It sends
 * nothing, needs no permit and keeps no request cache: every request is computed again.
 */
public final class MockProvider implements TranslationProvider {

    public static final String CONTRACT_VERSION = "mock-v1";
    public static final LocalDate VERIFIED_ON = LocalDate.of(2026, 12, 13);
    private static final String SCHEME = "mock";
    private static final String PATH = "/" + CONTRACT_VERSION + "/translate";
    private static final int BYTES_PER_TOKEN = 4;

    private final MockSettings settings = new MockSettings();
    private final ProviderContract contract = new ProviderContract(settings.provider(), CONTRACT_VERSION,
            VERIFIED_ON, List.of(CONTRACT_VERSION), null);
    private final String fingerprint;
    private final List<MockFault> faults;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final AtomicLong received = new AtomicLong();

    public MockProvider(DispatchSettings dispatch) {
        this(dispatch, List.of());
    }

    /** A mock with injected faults, for tests only; production wiring never calls this constructor. */
    MockProvider(DispatchSettings dispatch, List<MockFault> faults) {
        this.fingerprint = SettingsFingerprint.of(contract, settings, dispatch);
        this.faults = List.copyOf(faults);
    }

    /** The mock output for one source text. */
    public static String translate(String targetLanguage, String source) {
        StringBuilder reversed = new StringBuilder(source.length());
        source.codePoints().boxed().collect(java.util.stream.Collectors.toCollection(ArrayList::new))
                .reversed().forEach(reversed::appendCodePoint);
        return "MOCK[" + targetLanguage + "]: " + reversed;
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
        return body(request).length;
    }

    @Override
    public PreparedRequest prepare(ProviderRequest request, VerifiedGlossary glossary) {
        return new PreparedRequest(request, Operation.TRANSLATE, new Destination(SCHEME, settings.officialHost(),
                Destination.HTTPS_PORT, PATH, null), PreparedRequest.POST, body(request), fingerprint,
                settings.maxRequestBytes());
    }

    /** How many requests the mock has received; it caches none. */
    public long requestsReceived() {
        return received.get();
    }

    @Override
    public ProviderOutcome send(PreparedRequest prepared, ConsumedPermit permit) {
        received.incrementAndGet();
        ProviderOutcome.Meta meta = ProviderOutcome.Meta.of(prepared, CONTRACT_VERSION);
        ProviderRequest request = prepared.request();
        List<Map.Entry<String, String>> pairs = new ArrayList<>();
        for (RequestItem item : request.items()) {
            pairs.add(Map.entry(item.key(), translate(item.targetLanguage(), item.source())));
        }
        for (MockFault fault : faults) {
            ProviderOutcome.Failed failed = apply(fault, meta, pairs);
            if (failed != null) {
                return failed;
            }
        }
        ProviderUsage usage = usage(prepared, pairs);
        if (pairs.size() != request.items().size()) {
            return new ProviderOutcome.Failed(meta, FailureKind.INVALID_OUTPUT, OutcomeReason.CARDINALITY_MISMATCH,
                    null, usage);
        }
        Map<String, String> byKey = new LinkedHashMap<>();
        pairs.forEach(p -> byKey.put(p.getKey(), p.getValue()));
        return ProviderOutcome.keyed(meta, request, byKey, usage, List.of());
    }

    private static ProviderOutcome.Failed apply(MockFault fault, ProviderOutcome.Meta meta,
            List<Map.Entry<String, String>> pairs) {
        switch (fault.type()) {
            case DROP_LAST -> pairs.removeLast();
            case DUPLICATE_FIRST -> pairs.add(pairs.getFirst());
            case REORDER -> Collections.reverse(pairs);
            case EMPTY_FIRST -> pairs.set(0, Map.entry(pairs.getFirst().getKey(), ""));
            case FAILURE -> {
                return new ProviderOutcome.Failed(meta, fault.kind(), fault.reason(), null, ProviderUsage.UNKNOWN);
            }
            case DELAY -> {
                return pause(fault, meta);
            }
        }
        return null;
    }

    private static ProviderOutcome.Failed pause(MockFault fault, ProviderOutcome.Meta meta) {
        try {
            Thread.sleep(fault.delay());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ProviderOutcome.Failed.notSent(meta, OutcomeReason.INTERRUPTED);
        }
    }

    private static ProviderUsage usage(PreparedRequest prepared, List<Map.Entry<String, String>> pairs) {
        long sourceCodePoints = prepared.request().items().stream().mapToLong(RequestItem::sourceCodePoints).sum();
        long outputBytes = pairs.stream().mapToLong(p -> p.getValue().getBytes(StandardCharsets.UTF_8).length).sum();
        return new ProviderUsage(sourceCodePoints, ceilTokens(prepared.bodyBytes()), null, ceilTokens(outputBytes),
                null, null, null, CONTRACT_VERSION, null, List.of());
    }

    private static long ceilTokens(long bytes) {
        return Math.ceilDiv(bytes, BYTES_PER_TOKEN);
    }

    private byte[] body(ProviderRequest request) {
        ObjectNode root = mapper.createObjectNode();
        root.put("model", CONTRACT_VERSION);
        root.put("source_lang", request.sourceLanguage());
        root.put("target_lang", request.targetLanguage());
        ArrayNode items = root.putArray("items");
        for (RequestItem item : request.items()) {
            ObjectNode node = items.addObject();
            node.put("key", item.key());
            node.put("text", item.source());
            ArrayNode context = node.putArray("context");
            item.context().forEach(context::add);
        }
        return Objects.requireNonNull(mapper.writeValueAsBytes(root));
    }

    /** The catalog entry: local only, any items keyed, hints and glossary entries accepted as data. */
    public static ProviderCatalog.Entry catalogEntry() {
        return new ProviderCatalog.Entry(ProviderName.MOCK,
                CONTRACT_VERSION, VERIFIED_ON, List.of(CONTRACT_VERSION), List.of(), null,
                "any items per request, keyed", true, true, MockSettings.MAX_ITEMS, MockSettings.MAX_BYTES);
    }
}
