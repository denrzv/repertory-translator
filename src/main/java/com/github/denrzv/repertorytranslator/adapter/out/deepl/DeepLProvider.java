package com.github.denrzv.repertorytranslator.adapter.out.deepl;

import com.github.denrzv.repertorytranslator.adapter.out.http.Exchange;
import com.github.denrzv.repertorytranslator.adapter.out.http.HttpTransport;
import com.github.denrzv.repertorytranslator.adapter.out.http.OfficialDestinations;
import com.github.denrzv.repertorytranslator.adapter.out.http.TransportLimits;
import com.github.denrzv.repertorytranslator.application.provider.CredentialSource;
import com.github.denrzv.repertorytranslator.application.provider.DestinationPolicy;
import com.github.denrzv.repertorytranslator.application.provider.ProviderCatalog;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.Destination;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.GlossaryEntrySet;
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
import com.github.denrzv.repertorytranslator.domain.text.TopLevelSegments;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * DeepL text translation (design D3). The body carries the texts in key order, the languages, the verbatim
 * ancestor context of tree labels joined by a line feed ({@code deepl-context-v1}), {@code split_sentences "0"},
 * {@code preserve_formatting}, {@code show_billed_characters}, the configured {@code model_type} and, only from a
 * {@link VerifiedGlossary}, {@code glossary_id}. Hints are never sent. The transport is built lazily, so preparing
 * and previewing never open a connection.
 */
public final class DeepLProvider implements TranslationProvider {

    public static final String CONTRACT_VERSION = "deepl-translate-v1";
    public static final String CONTEXT_RULE = "deepl-context-v1";
    public static final String FLAT_CONTEXT_RULE = "deepl-flat-context-v1";
    public static final String FLAT_CONTEXT_NOTE = "Homeopathic repertory of symptoms, chapter \"%s\"."
            + " The entries are rubric headings listing a symptom and its details.";
    public static final LocalDate VERIFIED_ON = LocalDate.of(2026, 12, 13);
    /** The bytes reserved for {@code ,"glossary_id":"<id>"} while a request's glossary is unresolved. */
    public static final int GLOSSARY_ID_ALLOWANCE = 96;
    static final String CONTEXT_SEPARATOR = "\n";
    private static final List<String> BASE_RULES = List.of(CONTRACT_VERSION, CONTEXT_RULE, GlossaryEntrySet.VERSION);
    private static final String TEXT = "text";
    private static final String CONTEXT = "context";
    private static final String AUTH_SCHEME = "DeepL-Auth-Key ";
    private static final Logger LOG = LoggerFactory.getLogger(DeepLProvider.class);

    private final DeepLSettings settings;
    private final ProviderContract contract;
    private final String fingerprint;
    private final Destination translate;
    private final HttpTransport transport;
    private final Clock clock;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final DeepLGlossaryClient glossaries;

    public DeepLProvider(DeepLSettings settings, DispatchSettings dispatch, DestinationPolicy policy,
            CredentialSource credentials, Clock clock) {
        this.settings = settings;
        this.contract = new ProviderContract(settings.provider(), CONTRACT_VERSION, VERIFIED_ON,
                ruleVersions(settings.flatPathContext()), null);
        this.fingerprint = SettingsFingerprint.of(contract, settings, dispatch);
        this.translate = policy.resolve(Destination.https(settings.officialHost(),
                OfficialDestinations.TRANSLATE_PATH));
        this.transport = new HttpTransport(policy, credentials, TransportLimits.ofSeconds(
                settings.connectTimeoutSeconds(), settings.requestTimeoutSeconds(), settings.totalDeadlineSeconds(),
                settings.responseCapBytes()));
        this.clock = clock;
        this.glossaries = new DeepLGlossaryClient(settings, fingerprint, policy, transport, clock);
    }

    /** The glossary operations, sharing this adapter's settings, fingerprint and transport. */
    public DeepLGlossaryClient glossaries() {
        return glossaries;
    }

    static String[] authorization(com.github.denrzv.repertorytranslator.domain.provider.Credential credential) {
        return new String[] {"Authorization", AUTH_SCHEME + credential.value()};
    }

    /** The DeepL rule versions; the flat-path context rule is present only when the setting is enabled. */
    public static List<String> ruleVersions(boolean flatPathContext) {
        if (!flatPathContext) {
            return BASE_RULES;
        }
        return List.of(CONTRACT_VERSION, CONTEXT_RULE, GlossaryEntrySet.VERSION, FLAT_CONTEXT_RULE);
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
        return body(request, null).length + (request.glossarySet() == null ? 0 : GLOSSARY_ID_ALLOWANCE);
    }

    @Override
    public PreparedRequest prepare(ProviderRequest request, VerifiedGlossary glossary) {
        if (glossary != null && !glossary.matches(request.glossarySet())) {
            throw new IllegalArgumentException("the verified glossary does not hold the request's entry set");
        }
        return new PreparedRequest(request, Operation.TRANSLATE, translate, PreparedRequest.POST,
                body(request, glossary), fingerprint, settings.maxRequestBytes());
    }

    @Override
    public ProviderOutcome send(PreparedRequest prepared, ConsumedPermit permit) {
        ProviderOutcome.Meta meta = ProviderOutcome.Meta.of(prepared, CONTRACT_VERSION);
        Exchange exchange = transport.exchange(prepared, permit, fingerprint, DeepLProvider::authorization);
        if (exchange instanceof Exchange.Failure failure) {
            return DeepLStatus.failure(meta, failure);
        }
        Exchange.Received received = (Exchange.Received) exchange;
        if (received.status() != 200) {
            ProviderOutcome.Failed failed = DeepLStatus.failure(meta, received, clock.instant(), false);
            LOG.debug("request {} status {}: {} {}", prepared.requestId(), received.status(), failed.kind(),
                    failed.reason());
            return failed;
        }
        return translations(meta, prepared, received);
    }

    private ProviderOutcome translations(ProviderOutcome.Meta meta, PreparedRequest prepared,
            Exchange.Received received) {
        ProviderUsage ids = ProviderUsage.ids(null, DeepLStatus.trace(received));
        JsonNode translations;
        try {
            translations = mapper.readTree(received.body()).get("translations");
        } catch (JacksonException e) {
            return invalid(meta, prepared, OutcomeReason.MALFORMED_JSON, ids);
        }
        if (translations == null || !translations.isArray()) {
            return invalid(meta, prepared, OutcomeReason.MALFORMED_RESPONSE, ids);
        }
        ProviderRequest request = prepared.request();
        ProviderUsage usage = usage(translations, request, ids);
        if (!translations.valueStream().allMatch(t -> t.isObject() && t.path(TEXT).isString())) {
            return invalid(meta, prepared, OutcomeReason.MALFORMED_RESPONSE, usage);
        }
        List<String> texts = translations.valueStream().map(t -> t.get(TEXT).stringValue()).toList();
        ProviderOutcome outcome = ProviderOutcome.positional(meta, request, texts, usage,
                warnings(translations, request));
        if (outcome instanceof ProviderOutcome.Failed failed) {
            logInvalid(prepared, failed.reason());
        }
        return outcome;
    }

    private static void logInvalid(PreparedRequest prepared, String reason) {
        LOG.debug("request {} status 200: INVALID_OUTPUT {}", prepared.requestId(), reason);
    }

    private static ProviderOutcome invalid(ProviderOutcome.Meta meta, PreparedRequest prepared, String reason,
            ProviderUsage usage) {
        logInvalid(prepared, reason);
        return new ProviderOutcome.Failed(meta, FailureKind.INVALID_OUTPUT, reason, null, usage);
    }

    private static ProviderUsage usage(JsonNode translations, ProviderRequest request, ProviderUsage ids) {
        Long billed = 0L;
        Set<String> models = new LinkedHashSet<>();
        for (JsonNode translation : translations) {
            JsonNode count = translation.get("billed_characters");
            billed = billed == null || count == null || !count.canConvertToLong() ? null : billed + count.asLong();
            JsonNode model = translation.get("model_type_used");
            if (model != null && model.isString()) {
                models.add(model.stringValue());
            }
        }
        List<String> discrepancies = new ArrayList<>();
        if (billed != null && billed != request.textCodePoints()) {
            discrepancies.add("billed_characters " + billed + " differs from " + request.textCodePoints()
                    + " text code points");
        }
        return new ProviderUsage(billed, null, null, null, null, null, ids.traceId(),
                models.isEmpty() ? null : String.join(",", models), null, discrepancies);
    }

    private static List<String> warnings(JsonNode translations, ProviderRequest request) {
        List<String> warnings = new ArrayList<>();
        String requested = GlossaryEntrySet.deeplLanguage(request.sourceLanguage());
        for (int i = 0; i < translations.size() && i < request.items().size(); i++) {
            JsonNode detected = translations.get(i).get("detected_source_language");
            if (detected != null && detected.isString() && !requested.equalsIgnoreCase(detected.stringValue())) {
                warnings.add(request.items().get(i).key() + ": detected source language "
                        + detected.stringValue());
            }
        }
        return warnings;
    }

    private byte[] body(ProviderRequest request, VerifiedGlossary glossary) {
        ObjectNode root = mapper.createObjectNode();
        ArrayNode text = root.putArray(TEXT);
        request.items().forEach(i -> text.add(i.source()));
        root.put("source_lang", GlossaryEntrySet.deeplLanguage(request.sourceLanguage()));
        root.put("target_lang", GlossaryEntrySet.deeplLanguage(request.targetLanguage()));
        RequestItem head = request.items().getFirst();
        if (head.strategy() == Strategy.TREE_LABEL && !head.context().isEmpty()) {
            root.put(CONTEXT, String.join(CONTEXT_SEPARATOR, head.context()));
        } else if (settings.flatPathContext() && head.strategy() == Strategy.FLAT_PATH) {
            String chapter = TopLevelSegments.split(head.source()).getFirst();
            root.put(CONTEXT, FLAT_CONTEXT_NOTE.formatted(chapter));
        }
        root.put("split_sentences", "0");
        root.put("preserve_formatting", true);
        root.put("show_billed_characters", true);
        root.put("model_type", settings.modelType());
        if (glossary != null) {
            root.put("glossary_id", glossary.glossaryId());
        }
        return mapper.writeValueAsBytes(root);
    }

    /** The catalog entry: both plan hosts, items grouped by context and glossary entry set, no hint channel. */
    public static ProviderCatalog.Entry catalogEntry() {
        List<String> destinations = new ArrayList<>();
        for (String host : List.of(DeepLSettings.PRO_HOST, DeepLSettings.FREE_HOST)) {
            destinations.add("https://" + host + OfficialDestinations.TRANSLATE_PATH);
            destinations.add("https://" + host + OfficialDestinations.GLOSSARIES_PATH);
        }
        return new ProviderCatalog.Entry(ProviderName.DEEPL,
                CONTRACT_VERSION, VERIFIED_ON, ruleVersions(false),
                destinations, null, "items sharing one ancestor context and one glossary entry set, positional",
                false, true, DeepLSettings.MAX_TEXTS, DeepLSettings.MAX_BYTES);
    }
}
