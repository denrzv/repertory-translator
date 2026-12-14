package com.github.denrzv.repertorytranslator.adapter.out.openai;

import com.github.denrzv.repertorytranslator.adapter.out.http.Exchange;
import com.github.denrzv.repertorytranslator.adapter.out.http.HttpTransport;
import com.github.denrzv.repertorytranslator.adapter.out.http.OfficialDestinations;
import com.github.denrzv.repertorytranslator.adapter.out.http.TransportLimits;
import com.github.denrzv.repertorytranslator.application.provider.CredentialSource;
import com.github.denrzv.repertorytranslator.application.provider.DestinationPolicy;
import com.github.denrzv.repertorytranslator.application.provider.ProviderCatalog;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.Credential;
import com.github.denrzv.repertorytranslator.domain.provider.Destination;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderContract;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.domain.provider.SettingsFingerprint;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;
import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * OpenAI Responses translation (design D5). The body names the configured model, {@code store false},
 * {@code service_tier "default"}, no tools, the configured {@code max_output_tokens}, the versioned instructions
 * {@code oa-translate-v1} and one user message holding the items as a JSON document, with a strict JSON schema that
 * requires exactly the request's keys. Optional settings are sent only when configured. The transport is built
 * lazily, so preparing and previewing never open a connection.
 */
public final class OpenAiProvider implements TranslationProvider {

    public static final String CONTRACT_VERSION = "openai-responses-v1";
    public static final String PROMPT_VERSION = "oa-translate-v1";
    public static final String PROMPT_RESOURCE = "/providers/" + PROMPT_VERSION + ".txt";
    public static final LocalDate VERIFIED_ON = LocalDate.of(2026, 12, 13);
    private static final String TYPE = "type";
    private static final String STRING = "string";
    private static final String SOURCE = "source";
    private static final Logger LOG = LoggerFactory.getLogger(OpenAiProvider.class);

    private final OpenAiSettings settings;
    private final ProviderContract contract;
    private final String fingerprint;
    private final String instructions;
    private final Destination responses;
    private final HttpTransport transport;
    private final Clock clock;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final OpenAiResponses validator = new OpenAiResponses();

    public OpenAiProvider(OpenAiSettings settings, DispatchSettings dispatch, DestinationPolicy policy,
            CredentialSource credentials, Clock clock) {
        byte[] prompt = prompt();
        this.settings = settings;
        this.instructions = new String(prompt, StandardCharsets.UTF_8);
        this.contract = new ProviderContract(settings.provider(), CONTRACT_VERSION, VERIFIED_ON,
                List.of(CONTRACT_VERSION, PROMPT_VERSION),
                CanonicalEncoder.hex(CanonicalEncoder.newSha256().digest(prompt)));
        this.fingerprint = SettingsFingerprint.of(contract, settings, dispatch);
        this.responses = policy.resolve(Destination.https(OpenAiSettings.HOST, OfficialDestinations.RESPONSES_PATH));
        this.transport = new HttpTransport(policy, credentials, TransportLimits.ofSeconds(
                settings.connectTimeoutSeconds(), settings.requestTimeoutSeconds(), settings.totalDeadlineSeconds(),
                settings.responseCapBytes()));
        this.clock = clock;
    }

    /** The bytes of the versioned instructions resource. */
    public static byte[] prompt() {
        try (InputStream in = OpenAiProvider.class.getResourceAsStream(PROMPT_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing instructions resource " + PROMPT_RESOURCE);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
        return new PreparedRequest(request, Operation.TRANSLATE, responses, PreparedRequest.POST, body(request),
                fingerprint, settings.maxRequestBytes());
    }

    @Override
    public ProviderOutcome send(PreparedRequest prepared, ConsumedPermit permit) {
        ProviderOutcome.Meta meta = ProviderOutcome.Meta.of(prepared, CONTRACT_VERSION);
        Exchange exchange = transport.exchange(prepared, permit, fingerprint,
                credential -> headers(credential, prepared.requestId()));
        if (exchange instanceof Exchange.Failure failure) {
            return new ProviderOutcome.Failed(meta, failure.kind(), failure.reason(), null, null);
        }
        Exchange.Received received = (Exchange.Received) exchange;
        String requestId = received.header(OpenAiStatus.REQUEST_ID).orElse(null);
        ProviderOutcome outcome = received.status() == 200
                ? validator.validate(meta, prepared.request(), received.body(), requestId)
                : OpenAiStatus.failure(meta, received, clock.instant(), mapper);
        if (outcome instanceof ProviderOutcome.Failed failed) {
            LOG.debug("request {} status {}: {} {}", prepared.requestId(), received.status(), failed.kind(),
                    failed.reason());
        }
        return outcome;
    }

    private static String[] headers(Credential credential, String requestId) {
        return new String[] {"Authorization", "Bearer " + credential.value(), "X-Client-Request-Id", requestId};
    }

    private byte[] body(ProviderRequest request) {
        ObjectNode root = mapper.createObjectNode();
        root.put("model", settings.model());
        root.put("instructions", instructions);
        ObjectNode message = root.putArray("input").addObject();
        message.put("role", "user");
        message.put("content", mapper.writeValueAsString(items(request)));
        root.set("text", format(request));
        root.put("max_output_tokens", settings.maxOutputTokens());
        root.put("store", false);
        root.put("service_tier", OpenAiSettings.DEFAULT_TIER);
        if (settings.reasoningEffort() != null) {
            root.putObject("reasoning").put("effort", settings.reasoningEffort());
        }
        if (settings.temperature() != null) {
            root.put("temperature", settings.temperature());
        }
        return mapper.writeValueAsBytes(root);
    }

    private ObjectNode items(ProviderRequest request) {
        ObjectNode document = mapper.createObjectNode();
        document.put("sourceLanguage", request.sourceLanguage());
        document.put("targetLanguage", request.targetLanguage());
        ArrayNode items = document.putArray("items");
        for (RequestItem item : request.items()) {
            ObjectNode node = items.addObject();
            node.put("key", item.key());
            node.put(SOURCE, item.source());
            ArrayNode context = node.putArray("context");
            item.context().forEach(context::add);
            ArrayNode glossary = node.putArray("glossary");
            for (EffectiveInput.Term term : item.glossary()) {
                glossary.addObject().put(SOURCE, term.sourceTerm()).put("target", term.targetTerm());
            }
            ArrayNode hints = node.putArray("hints");
            item.hints().forEach(hints::add);
        }
        return document;
    }

    private ObjectNode format(ProviderRequest request) {
        ObjectNode text = mapper.createObjectNode();
        ObjectNode format = text.putObject("format");
        format.put(TYPE, "json_schema");
        format.put("name", "translations");
        format.put("strict", true);
        ObjectNode schema = format.putObject("schema");
        schema.put(TYPE, "object");
        ObjectNode properties = schema.putObject("properties");
        ArrayNode required = schema.putArray("required");
        for (String key : request.keys()) {
            properties.putObject(key).put(TYPE, STRING);
            required.add(key);
        }
        schema.put("additionalProperties", false);
        return text;
    }

    /** The catalog entry: the Responses endpoint, any items keyed by a strict schema, with OpenAI's retention. */
    public static ProviderCatalog.Entry catalogEntry() {
        return new ProviderCatalog.Entry(ProviderName.OPENAI,
                CONTRACT_VERSION, VERIFIED_ON, List.of(CONTRACT_VERSION, PROMPT_VERSION),
                List.of("https://" + OpenAiSettings.HOST + OfficialDestinations.RESPONSES_PATH),
                ProviderCatalog.OPENAI_RETENTION, "any items per request, keyed by a strict JSON schema", true,
                true, OpenAiSettings.MAX_ITEMS, OpenAiSettings.MAX_BYTES);
    }
}
