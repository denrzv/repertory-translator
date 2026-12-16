package com.github.denrzv.repertorytranslator.adapter.out.report;

import com.github.denrzv.repertorytranslator.application.execution.ExecutionContextCodec;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent.PlanItem;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent.Unbuilt;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import com.github.denrzv.repertorytranslator.domain.provider.GlossaryEntrySet;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderContract;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Canonical strict JSON codec for {@link ExecutionContextContent}. Encoding writes fields in a fixed order so
 * equal contexts produce byte-identical JSON; decoding rejects unknown, missing or mistyped fields and never echoes
 * stored text in an error.
 */
public final class JsonExecutionContextCodec implements ExecutionContextCodec {

    private static final String CONTEXT = "execution context";
    private static final Set<String> ROOT = Set.of("format", "planId", "planDigest", "snapshotRef", "memoryOnly",
            "memoryRevision", "glossaryVersion", "provider", "contract", "settings", "pricing", "effectiveInputs",
            "planItems", "requests", "unbuilt");
    private static final Set<String> CONTRACT = Set.of("provider", "contractVersion", "verifiedOn", "ruleVersions",
            "promptSha256");
    private static final Set<String> SETTINGS = Set.of("fingerprint", "contentDigest");
    private static final Set<String> PRICING = Set.of("profileFileDigest", "profileContentDigest");
    private static final Set<String> INPUT = Set.of("effectiveInputId", "unitId", "glossary", "hints");
    private static final Set<String> TERM = Set.of("entryId", "sourceTerm", "targetTerm");
    private static final String FLAT_PARENT_ROW_KEY = "flatParentRowKey";
    private static final Set<String> PLAN_ITEM = Set.of("position", "rowKey", "route", "unit", "effectiveInputId",
            "localApply", "remoteTranslation", "remoteVerification", "reuseText", "reuseEvidenceIds");
    private static final Set<String> PLAN_ITEM_ALLOWED = Set.of("position", "rowKey", "route", "unit",
            "effectiveInputId", "localApply", "remoteTranslation", "remoteVerification", "reuseText",
            "reuseEvidenceIds", FLAT_PARENT_ROW_KEY);
    private static final Set<String> UNIT = Set.of("unitId", "sourceLanguage", "targetLanguage", "strategy",
            "context", "sourceText");
    private static final Set<String> REQUEST = Set.of("requestId", "provider", "ordinal", "sourceLanguage",
            "targetLanguage", "items", "glossarySet");
    private static final Set<String> REQUEST_ITEM = Set.of("key", "effectiveInputId", "sourceLanguage",
            "targetLanguage", "strategy", "source", "context", "glossary", "hints", "omittedHints",
            "glossaryNotApplied", "planPositions");
    private static final Set<String> NOT_APPLIED = Set.of("entryId", "cause");
    private static final Set<String> GLOSSARY_SET = Set.of("sourceLanguage", "targetLanguage", "pairs", "entryIds",
            "tsv", "contentDigest", "derivedName", "problem");
    private static final Set<String> PAIR = Set.of("source", "target");
    private static final Set<String> UNBUILT = Set.of("positions", "effectiveInputId", "reason", "size", "limit");

    private final JsonMapper mapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    @Override
    public String encode(ExecutionContextContent content) {
        return mapper.writeValueAsString(node(content));
    }

    @Override
    public ExecutionContextContent decode(String json) {
        JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (JacksonException e) {
            throw invalid("is not valid JSON or has a duplicate field");
        }
        Obj obj = new Obj(root, ROOT, CONTEXT);
        if (!ExecutionContextContent.FORMAT.equals(obj.string("format"))) {
            throw invalid("has an unsupported format");
        }
        ProviderContract contract = decodeContract(obj.object("contract", CONTRACT));
        Obj settings = obj.object("settings", SETTINGS);
        Obj pricing = obj.object("pricing", PRICING);
        List<EffectiveInput> inputs = obj.objects("effectiveInputs", INPUT).stream().map(this::decodeInput).toList();
        List<PlanItem> planItems = obj.objects("planItems", PLAN_ITEM, PLAN_ITEM_ALLOWED).stream()
                .map(this::decodePlanItem).toList();
        List<ProviderRequest> requests = obj.objects("requests", REQUEST).stream().map(this::decodeRequest).toList();
        List<Unbuilt> unbuilt = obj.objects("unbuilt", UNBUILT).stream().map(this::decodeUnbuilt).toList();
        return new ExecutionContextContent(obj.longValue("planId"), obj.string("planDigest"),
                obj.string("snapshotRef"), obj.booleanValue("memoryOnly"), obj.longValue("memoryRevision"),
                obj.intValue("glossaryVersion"), provider(obj.string("provider")), contract,
                settings.string("fingerprint"), settings.string("contentDigest"),
                pricing.nullableString("profileFileDigest"), pricing.nullableString("profileContentDigest"),
                planItems, inputs, requests, unbuilt);
    }

    private ObjectNode node(ExecutionContextContent c) {
        ObjectNode root = mapper.createObjectNode();
        root.put("format", c.format());
        root.put("planId", c.planId());
        root.put("planDigest", c.planDigest());
        root.put("snapshotRef", c.snapshotRef());
        root.put("memoryOnly", c.memoryOnly());
        root.put("memoryRevision", c.memoryRevision());
        root.put("glossaryVersion", c.glossaryVersion());
        root.put("provider", c.provider().id());
        root.set("contract", contractNode(c.contract()));
        ObjectNode settings = root.putObject("settings");
        settings.put("fingerprint", c.settingsFingerprint());
        settings.put("contentDigest", c.settingsContentDigest());
        ObjectNode pricing = root.putObject("pricing");
        pricing.put("profileFileDigest", c.profileFileDigest());
        pricing.put("profileContentDigest", c.profileContentDigest());
        ArrayNode inputs = root.putArray("effectiveInputs");
        c.effectiveInputs().forEach(input -> inputs.add(inputNode(input)));
        ArrayNode planItems = root.putArray("planItems");
        c.planItems().forEach(item -> planItems.add(planItemNode(item)));
        ArrayNode requests = root.putArray("requests");
        c.requests().forEach(request -> requests.add(requestNode(request)));
        ArrayNode unbuilt = root.putArray("unbuilt");
        c.unbuilt().forEach(entry -> unbuilt.add(unbuiltNode(entry)));
        return root;
    }

    private ObjectNode contractNode(ProviderContract contract) {
        ObjectNode node = mapper.createObjectNode();
        node.put("provider", contract.provider().id());
        node.put("contractVersion", contract.contractVersion());
        node.put("verifiedOn", contract.verifiedOn().toString());
        ArrayNode rules = node.putArray("ruleVersions");
        contract.ruleVersions().forEach(rules::add);
        node.put("promptSha256", contract.promptSha256());
        return node;
    }

    private ObjectNode inputNode(EffectiveInput input) {
        ObjectNode node = mapper.createObjectNode();
        node.put("effectiveInputId", input.effectiveInputId());
        node.put("unitId", input.unitId());
        ArrayNode glossary = node.putArray("glossary");
        input.glossary().forEach(term -> glossary.add(termNode(term)));
        ArrayNode hints = node.putArray("hints");
        input.hints().forEach(hints::add);
        return node;
    }

    private ObjectNode termNode(EffectiveInput.Term term) {
        ObjectNode node = mapper.createObjectNode();
        node.put("entryId", term.entryId());
        node.put("sourceTerm", term.sourceTerm());
        node.put("targetTerm", term.targetTerm());
        return node;
    }

    private ObjectNode planItemNode(PlanItem item) {
        ObjectNode node = mapper.createObjectNode();
        node.put("position", item.position());
        node.put("rowKey", item.rowKey());
        node.put("route", item.route().name());
        node.set("unit", unitNode(item.unit()));
        node.put("effectiveInputId", item.effectiveInputId());
        node.put("localApply", item.localApply());
        node.put("remoteTranslation", item.remoteTranslation());
        node.put("remoteVerification", item.remoteVerification());
        node.put("reuseText", item.reuseText());
        if (item.reuseEvidenceIds() == null) {
            node.putNull("reuseEvidenceIds");
        } else {
            ArrayNode ids = node.putArray("reuseEvidenceIds");
            item.reuseEvidenceIds().forEach(ids::add);
        }
        if (item.segmentStrategy()) {
            if (item.flatParentRowKey() == null) {
                node.putNull(FLAT_PARENT_ROW_KEY);
            } else {
                node.put(FLAT_PARENT_ROW_KEY, item.flatParentRowKey());
            }
        }
        return node;
    }

    private ObjectNode unitNode(TranslationUnit unit) {
        ObjectNode node = mapper.createObjectNode();
        node.put("unitId", unit.unitId());
        node.put("sourceLanguage", unit.sourceLanguage());
        node.put("targetLanguage", unit.targetLanguage());
        node.put("strategy", unit.strategy().name());
        ArrayNode context = node.putArray("context");
        unit.context().forEach(context::add);
        node.put("sourceText", unit.sourceText());
        return node;
    }

    private ObjectNode requestNode(ProviderRequest request) {
        ObjectNode node = mapper.createObjectNode();
        node.put("requestId", request.requestId());
        node.put("provider", request.provider().id());
        node.put("ordinal", request.ordinal());
        node.put("sourceLanguage", request.sourceLanguage());
        node.put("targetLanguage", request.targetLanguage());
        ArrayNode items = node.putArray("items");
        request.items().forEach(item -> items.add(requestItemNode(item)));
        if (request.glossarySet() == null) {
            node.putNull("glossarySet");
        } else {
            node.set("glossarySet", glossarySetNode(request.glossarySet()));
        }
        return node;
    }

    private ObjectNode requestItemNode(RequestItem item) {
        ObjectNode node = mapper.createObjectNode();
        node.put("key", item.key());
        node.put("effectiveInputId", item.effectiveInputId());
        node.put("sourceLanguage", item.sourceLanguage());
        node.put("targetLanguage", item.targetLanguage());
        node.put("strategy", item.strategy().name());
        node.put("source", item.source());
        ArrayNode context = node.putArray("context");
        item.context().forEach(context::add);
        ArrayNode glossary = node.putArray("glossary");
        item.glossary().forEach(term -> glossary.add(termNode(term)));
        ArrayNode hints = node.putArray("hints");
        item.hints().forEach(hints::add);
        node.put("omittedHints", item.omittedHints());
        ArrayNode notApplied = node.putArray("glossaryNotApplied");
        item.glossaryNotApplied().forEach(gap -> {
            ObjectNode g = notApplied.addObject();
            g.put("entryId", gap.entryId());
            g.put("cause", gap.cause());
        });
        ArrayNode positions = node.putArray("planPositions");
        item.planPositions().forEach(positions::add);
        return node;
    }

    private ObjectNode glossarySetNode(GlossaryEntrySet set) {
        ObjectNode node = mapper.createObjectNode();
        node.put("sourceLanguage", set.sourceLanguage());
        node.put("targetLanguage", set.targetLanguage());
        ArrayNode pairs = node.putArray("pairs");
        set.pairs().forEach(pair -> {
            ObjectNode p = pairs.addObject();
            p.put("source", pair.source());
            p.put("target", pair.target());
        });
        ArrayNode ids = node.putArray("entryIds");
        set.entryIds().forEach(ids::add);
        node.put("tsv", set.tsv());
        node.put("contentDigest", set.contentDigest());
        node.put("derivedName", set.derivedName());
        node.put("problem", set.problem());
        return node;
    }

    private ObjectNode unbuiltNode(Unbuilt entry) {
        ObjectNode node = mapper.createObjectNode();
        ArrayNode positions = node.putArray("positions");
        entry.positions().forEach(positions::add);
        node.put("effectiveInputId", entry.effectiveInputId());
        node.put("reason", entry.reason());
        node.put("size", entry.size());
        node.put("limit", entry.limit());
        return node;
    }

    private ProviderContract decodeContract(Obj obj) {
        try {
            return new ProviderContract(provider(obj.string("provider")), obj.string("contractVersion"),
                    LocalDate.parse(obj.string("verifiedOn")), obj.strings("ruleVersions"),
                    obj.nullableString("promptSha256"));
        } catch (DateTimeParseException e) {
            throw invalid("has an invalid contract verifiedOn date");
        }
    }

    private EffectiveInput decodeInput(Obj obj) {
        List<EffectiveInput.Term> glossary = obj.objects("glossary", TERM).stream()
                .map(term -> new EffectiveInput.Term(term.string("entryId"), term.string("sourceTerm"),
                        term.string("targetTerm")))
                .toList();
        return new EffectiveInput(obj.string("effectiveInputId"), obj.string("unitId"), glossary,
                obj.strings("hints"));
    }

    private PlanItem decodePlanItem(Obj obj) {
        boolean segment = obj.has(FLAT_PARENT_ROW_KEY);
        String flatParentRowKey = segment ? obj.nullableString(FLAT_PARENT_ROW_KEY) : null;
        return new PlanItem(obj.intValue("position"), obj.string("rowKey"), route(obj.string("route")),
                decodeUnit(obj.object("unit", UNIT)), obj.string("effectiveInputId"), obj.string("localApply"),
                obj.string("remoteTranslation"), obj.string("remoteVerification"),
                obj.nullableString("reuseText"), nullableStrings(obj, "reuseEvidenceIds"), flatParentRowKey,
                segment);
    }

    private TranslationUnit decodeUnit(Obj obj) {
        return new TranslationUnit(obj.string("unitId"), obj.string("sourceLanguage"), obj.string("targetLanguage"),
                strategy(obj.string("strategy")), obj.strings("context"), obj.string("sourceText"));
    }

    private ProviderRequest decodeRequest(Obj obj) {
        List<RequestItem> items = obj.objects("items", REQUEST_ITEM).stream().map(this::decodeRequestItem).toList();
        GlossaryEntrySet set = obj.isNull("glossarySet") ? null : decodeGlossarySet(obj.object("glossarySet",
                GLOSSARY_SET));
        return new ProviderRequest(obj.string("requestId"), provider(obj.string("provider")),
                obj.intValue("ordinal"), obj.string("sourceLanguage"), obj.string("targetLanguage"), items, set);
    }

    private RequestItem decodeRequestItem(Obj obj) {
        List<EffectiveInput.Term> glossary = obj.objects("glossary", TERM).stream()
                .map(term -> new EffectiveInput.Term(term.string("entryId"), term.string("sourceTerm"),
                        term.string("targetTerm")))
                .toList();
        List<RequestItem.NotApplied> notApplied = obj.objects("glossaryNotApplied", NOT_APPLIED).stream()
                .map(gap -> new RequestItem.NotApplied(gap.string("entryId"), gap.string("cause")))
                .toList();
        return new RequestItem(obj.string("key"), obj.string("effectiveInputId"), obj.string("sourceLanguage"),
                obj.string("targetLanguage"), strategy(obj.string("strategy")), obj.string("source"),
                obj.strings("context"), glossary, obj.strings("hints"), obj.intValue("omittedHints"), notApplied,
                obj.ints("planPositions"));
    }

    private GlossaryEntrySet decodeGlossarySet(Obj obj) {
        List<GlossaryEntrySet.Pair> pairs = obj.objects("pairs", PAIR).stream()
                .map(pair -> new GlossaryEntrySet.Pair(pair.string("source"), pair.string("target"))).toList();
        return new GlossaryEntrySet(obj.string("sourceLanguage"), obj.string("targetLanguage"), pairs,
                obj.strings("entryIds"), obj.string("tsv"), obj.string("contentDigest"),
                obj.string("derivedName"), obj.nullableString("problem"));
    }

    private Unbuilt decodeUnbuilt(Obj obj) {
        return new Unbuilt(obj.ints("positions"), obj.string("effectiveInputId"), obj.string("reason"),
                obj.longValue("size"), obj.longValue("limit"));
    }

    private static List<String> nullableStrings(Obj obj, String field) {
        return obj.isNull(field) ? null : obj.strings(field);
    }

    private static ProviderName provider(String value) {
        try {
            return ProviderName.parse(value);
        } catch (IllegalArgumentException e) {
            throw invalid("names an unknown provider");
        }
    }

    private static Route route(String value) {
        try {
            return Route.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw invalid("names an unknown plan route");
        }
    }

    private static Strategy strategy(String value) {
        try {
            return Strategy.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw invalid("names an unknown translation strategy");
        }
    }

    private static IllegalArgumentException invalid(String problem) {
        return new IllegalArgumentException("invalid " + CONTEXT + " JSON: " + problem);
    }

    /** One strictly validated JSON object with exact fields. */
    private static final class Obj {

        private final JsonNode node;

        Obj(JsonNode node, Set<String> fields, String path) {
            this(node, fields, fields, path);
        }

        Obj(JsonNode node, Set<String> required, Set<String> allowed, String path) {
            if (node == null || !node.isObject()) {
                throw invalid(path + " must be a JSON object");
            }
            this.node = node;
            for (Map.Entry<String, JsonNode> property : node.properties()) {
                if (!allowed.contains(property.getKey())) {
                    throw invalid(path + " has an unknown field " + property.getKey());
                }
            }
            for (String field : required) {
                if (!node.has(field)) {
                    throw invalid(path + " lacks the field " + field);
                }
            }
        }

        boolean has(String field) {
            return node.has(field);
        }

        boolean isNull(String field) {
            return node.get(field).isNull();
        }

        String string(String field) {
            JsonNode value = node.get(field);
            if (!value.isString()) {
                throw invalid("field " + field + " must be a string");
            }
            return value.stringValue();
        }

        String nullableString(String field) {
            return isNull(field) ? null : string(field);
        }

        long longValue(String field) {
            JsonNode value = node.get(field);
            if (!value.isIntegralNumber() || !value.canConvertToLong()) {
                throw invalid("field " + field + " must be an integer");
            }
            return value.longValue();
        }

        int intValue(String field) {
            long value = longValue(field);
            if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
                throw invalid("field " + field + " is out of range");
            }
            return (int) value;
        }

        boolean booleanValue(String field) {
            JsonNode value = node.get(field);
            if (!value.isBoolean()) {
                throw invalid("field " + field + " must be true or false");
            }
            return value.booleanValue();
        }

        List<String> strings(String field) {
            JsonNode array = node.get(field);
            if (!array.isArray()) {
                throw invalid("field " + field + " must be an array");
            }
            List<String> values = new ArrayList<>();
            for (JsonNode element : array) {
                if (!element.isString()) {
                    throw invalid("field " + field + " must contain only strings");
                }
                values.add(element.stringValue());
            }
            return values;
        }

        List<Integer> ints(String field) {
            JsonNode array = node.get(field);
            if (!array.isArray()) {
                throw invalid("field " + field + " must be an array");
            }
            List<Integer> values = new ArrayList<>();
            for (JsonNode element : array) {
                if (!element.isIntegralNumber() || !element.canConvertToInt()) {
                    throw invalid("field " + field + " must contain only integers");
                }
                values.add(element.intValue());
            }
            return values;
        }

        Obj object(String field, Set<String> fields) {
            return new Obj(node.get(field), fields, CONTEXT);
        }

        List<Obj> objects(String field, Set<String> fields) {
            return objects(field, fields, fields);
        }

        List<Obj> objects(String field, Set<String> required, Set<String> allowed) {
            JsonNode array = node.get(field);
            if (!array.isArray()) {
                throw invalid("field " + field + " must be an array");
            }
            List<Obj> values = new ArrayList<>();
            for (JsonNode element : array) {
                values.add(new Obj(element, required, allowed, CONTEXT));
            }
            return values;
        }
    }
}
