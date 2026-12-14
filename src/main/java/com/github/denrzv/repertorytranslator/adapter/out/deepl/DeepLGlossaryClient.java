package com.github.denrzv.repertorytranslator.adapter.out.deepl;

import com.github.denrzv.repertorytranslator.adapter.out.http.Exchange;
import com.github.denrzv.repertorytranslator.adapter.out.http.HttpTransport;
import com.github.denrzv.repertorytranslator.adapter.out.http.OfficialDestinations;
import com.github.denrzv.repertorytranslator.application.provider.DeepLGlossaries;
import com.github.denrzv.repertorytranslator.application.provider.DestinationPolicy;
import com.github.denrzv.repertorytranslator.application.provider.GlossaryReply;
import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.Destination;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.GlossaryEntrySet;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderUsage;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * DeepL v3 glossary operations ({@code deepl-glossary-v2}, design D4): list, retrieve one dictionary's entries and
 * create a glossary with one TSV dictionary. Responses are parsed strictly; any shape it does not expect is
 * {@code INVALID_OUTPUT}. Glossary content never appears in diagnostics.
 */
public final class DeepLGlossaryClient implements DeepLGlossaries {

    /** The largest glossary operation body: the 10 MiB TSV with JSON escaping and framing. */
    public static final int MAX_BODY_BYTES = 24 * 1024 * 1024;
    private static final Pattern GLOSSARY_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");
    private static final String GLOSSARY_ID_FIELD = "glossary_id";
    private static final String DICTIONARIES = "dictionaries";
    private static final String SOURCE_LANG = "source_lang";
    private static final String TARGET_LANG = "target_lang";
    private static final String ENTRIES = "entries";
    private static final String TSV = "tsv";
    private static final int OK = 200;
    private static final int CREATED = 201;
    private static final byte[] NO_BODY = new byte[0];

    private final String fingerprint;
    private final Destination glossaries;
    private final HttpTransport transport;
    private final Clock clock;
    private final DestinationPolicy policy;
    private final String host;
    private final JsonMapper mapper = JsonMapper.builder().build();

    DeepLGlossaryClient(DeepLSettings settings, String fingerprint, DestinationPolicy policy, HttpTransport transport,
            Clock clock) {
        this.fingerprint = fingerprint;
        this.host = settings.officialHost();
        this.policy = policy;
        this.glossaries = policy.resolve(Destination.https(host, OfficialDestinations.GLOSSARIES_PATH));
        this.transport = transport;
        this.clock = clock;
    }

    @Override
    public String contractVersion() {
        return GlossaryEntrySet.VERSION;
    }

    @Override
    public PreparedRequest prepareLookup(ProviderRequest request) {
        return new PreparedRequest(request, Operation.GLOSSARY_LOOKUP, glossaries, PreparedRequest.GET, NO_BODY,
                fingerprint, MAX_BODY_BYTES);
    }

    @Override
    public PreparedRequest prepareEntries(ProviderRequest request, String glossaryId) {
        if (glossaryId == null || !GLOSSARY_ID.matcher(glossaryId).matches()) {
            throw new IllegalArgumentException("not a DeepL glossary ID");
        }
        GlossaryEntrySet set = set(request);
        Destination entries = policy.resolve(Destination.https(host, OfficialDestinations.GLOSSARIES_PATH + "/"
                + glossaryId + "/" + ENTRIES).withPath(OfficialDestinations.GLOSSARIES_PATH + "/" + glossaryId + "/"
                + ENTRIES, SOURCE_LANG + "=" + set.sourceLanguage() + "&" + TARGET_LANG + "=" + set.targetLanguage()));
        return new PreparedRequest(request, Operation.GLOSSARY_ENTRIES, entries, PreparedRequest.GET, NO_BODY,
                fingerprint, MAX_BODY_BYTES);
    }

    @Override
    public PreparedRequest prepareCreate(ProviderRequest request) {
        GlossaryEntrySet set = set(request);
        ObjectNode root = mapper.createObjectNode();
        root.put("name", set.derivedName());
        ObjectNode dictionary = root.putArray(DICTIONARIES).addObject();
        dictionary.put(SOURCE_LANG, set.sourceLanguage());
        dictionary.put(TARGET_LANG, set.targetLanguage());
        dictionary.put(ENTRIES, set.tsv());
        dictionary.put("entries_format", TSV);
        return new PreparedRequest(request, Operation.GLOSSARY_CREATE, glossaries, PreparedRequest.POST,
                mapper.writeValueAsBytes(root), fingerprint, MAX_BODY_BYTES);
    }

    private static GlossaryEntrySet set(ProviderRequest request) {
        if (request.glossarySet() == null) {
            throw new IllegalArgumentException("the request applies no glossary");
        }
        return request.glossarySet();
    }

    @Override
    public GlossaryReply send(PreparedRequest prepared, ConsumedPermit permit) {
        ProviderOutcome.Meta meta = ProviderOutcome.Meta.of(prepared, GlossaryEntrySet.VERSION);
        Exchange exchange = transport.exchange(prepared, permit, fingerprint, DeepLProvider::authorization);
        if (exchange instanceof Exchange.Failure failure) {
            return new GlossaryReply.Failed(DeepLStatus.failure(meta, failure));
        }
        Exchange.Received received = (Exchange.Received) exchange;
        int expected = prepared.operation() == Operation.GLOSSARY_CREATE ? CREATED : OK;
        if (received.status() != expected) {
            return new GlossaryReply.Failed(DeepLStatus.failure(meta, received, clock.instant(), true));
        }
        Optional<GlossaryReply> parsed = parse(prepared.operation(), received.body());
        return parsed.orElseGet(() -> new GlossaryReply.Failed(new ProviderOutcome.Failed(meta,
                FailureKind.INVALID_OUTPUT, OutcomeReason.MALFORMED_RESPONSE, null,
                ProviderUsage.ids(null, DeepLStatus.trace(received)))));
    }

    private Optional<GlossaryReply> parse(Operation operation, byte[] body) {
        JsonNode root;
        try {
            root = mapper.readTree(body);
        } catch (JacksonException e) {
            return Optional.empty();
        }
        return switch (operation) {
            case GLOSSARY_LOOKUP -> listed(root);
            case GLOSSARY_ENTRIES -> entries(root);
            case GLOSSARY_CREATE -> glossary(root).map(GlossaryReply.Created::new);
            default -> Optional.empty();
        };
    }

    private static Optional<GlossaryReply> listed(JsonNode root) {
        JsonNode list = root.get("glossaries");
        if (list == null || !list.isArray()) {
            return Optional.empty();
        }
        List<GlossaryReply.Glossary> glossaries = new ArrayList<>();
        for (JsonNode node : list) {
            Optional<GlossaryReply.Glossary> glossary = glossary(node);
            if (glossary.isEmpty()) {
                return Optional.empty();
            }
            glossaries.add(glossary.get());
        }
        return Optional.of(new GlossaryReply.Listed(glossaries));
    }

    private static Optional<GlossaryReply.Glossary> glossary(JsonNode node) {
        JsonNode id = node.get(GLOSSARY_ID_FIELD);
        JsonNode name = node.get("name");
        JsonNode dictionaries = node.get(DICTIONARIES);
        if (id == null || !id.isString() || !GLOSSARY_ID.matcher(id.stringValue()).matches() || name == null
                || !name.isString() || dictionaries == null || !dictionaries.isArray()) {
            return Optional.empty();
        }
        List<GlossaryReply.Dictionary> parsed = new ArrayList<>();
        for (JsonNode dictionary : dictionaries) {
            JsonNode source = dictionary.get(SOURCE_LANG);
            JsonNode target = dictionary.get(TARGET_LANG);
            JsonNode count = dictionary.get("entry_count");
            if (source == null || !source.isString() || target == null || !target.isString() || count == null
                    || !count.canConvertToLong()) {
                return Optional.empty();
            }
            parsed.add(new GlossaryReply.Dictionary(source.stringValue(), target.stringValue(), count.asLong()));
        }
        return Optional.of(new GlossaryReply.Glossary(id.stringValue(), name.stringValue(), parsed));
    }

    private static Optional<GlossaryReply> entries(JsonNode root) {
        JsonNode dictionaries = root.get(DICTIONARIES);
        if (dictionaries == null || !dictionaries.isArray() || dictionaries.size() != 1) {
            return Optional.empty();
        }
        JsonNode dictionary = dictionaries.get(0);
        JsonNode entries = dictionary.get(ENTRIES);
        JsonNode format = dictionary.get("entries_format");
        if (entries == null || !entries.isString() || format == null || !TSV.equals(format.stringValue())) {
            return Optional.empty();
        }
        return GlossaryEntrySet.parseTsv(entries.stringValue()).map(GlossaryReply.Entries::new);
    }
}
