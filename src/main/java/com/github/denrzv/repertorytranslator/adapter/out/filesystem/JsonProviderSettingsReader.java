package com.github.denrzv.repertorytranslator.adapter.out.filesystem;

import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.provider.ProviderSettingsReader;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.MockSettings;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads {@code repertory-provider-settings} version 1 (design D8) like the estimate profile: read-only, at most
 * 1 MiB, no byte-order mark, no duplicate or unknown field, exact types and decimals as strings. There is no
 * {@code baseUrl} field, so one is rejected as unknown. A field named like a credential is rejected without its
 * value: credentials come only from the environment. Messages name fields, never values.
 */
public final class JsonProviderSettingsReader implements ProviderSettingsReader {

    public static final int MAX_BYTES = 1024 * 1024;
    /** Defaults of optional fields; the specs leave them to the implementation. */
    public static final int DEFAULT_CONNECT_SECONDS = 10;
    public static final int DEFAULT_DEEPL_REQUEST_SECONDS = 30;
    public static final int DEFAULT_DEEPL_TOTAL_SECONDS = 60;
    public static final int DEFAULT_OPENAI_REQUEST_SECONDS = 120;
    public static final int DEFAULT_OPENAI_TOTAL_SECONDS = 180;
    public static final long DEFAULT_RESPONSE_CAP = 1024L * 1024;
    public static final int DEFAULT_OPENAI_ITEMS = 50;
    public static final int DEFAULT_OPENAI_BYTES = 200_000;
    public static final int DEFAULT_GLOSSARY_CANDIDATES = 3;
    private static final Pattern DECIMAL = Pattern.compile("[0-9]+(\\.[0-9]+)?");
    private static final Set<String> CREDENTIAL_NAMES = Set.of("apikey", "key", "token", "secret", "authorization",
            "authkey", "accesstoken", "password", "bearer", "credential", "credentials");
    private static final String FORMAT = "format";
    private static final String VERSION = "formatVersion";
    private static final String DISPATCH = "dispatch";
    private static final String MOCK = "mock";
    private static final String DEEPL = "deepl";
    private static final String OPENAI = "openai";
    private static final String CONNECT = "connectTimeoutSeconds";
    private static final String REQUEST = "requestTimeoutSeconds";
    private static final String TOTAL = "totalDeadlineSeconds";
    private static final String CAP = "responseCapBytes";
    private static final String MAX_BYTES_FIELD = "maxRequestBytes";
    private static final Set<String> ROOT = Set.of(FORMAT, VERSION, "note", DISPATCH, MOCK, DEEPL, OPENAI);
    private static final String MIN_INTERVAL = "minIntervalMillis";
    private static final Set<String> DISPATCH_FIELDS = Set.of("permitTtlSeconds", MIN_INTERVAL);
    private static final Set<String> DEEPL_FIELDS = Set.of("plan", "modelType", "maxTextsPerRequest",
            MAX_BYTES_FIELD, "glossaries", "maxGlossaryCandidates", CONNECT, REQUEST, TOTAL, CAP,
            DeepLSettings.FLAT_PATH_CONTEXT);
    private static final Set<String> OPENAI_FIELDS = Set.of("model", "maxOutputTokens", "maxItemsPerRequest",
            MAX_BYTES_FIELD, "requestOverheadTokens", "reasoningEffort", "temperature", "serviceTier", CONNECT,
            REQUEST, TOTAL, CAP);

    private final JsonMapper mapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    @Override
    public ProviderSettingsFile read(Path file) {
        String name = String.valueOf(file.getFileName());
        return parse(bytes(file, name), name);
    }

    @Override
    public ProviderSettingsFile parse(String canonicalJson) {
        return parse(canonicalJson.getBytes(java.nio.charset.StandardCharsets.UTF_8), "pinned with the run");
    }

    @Override
    public String canonicalJson(ProviderSettingsFile settings) {
        java.util.Objects.requireNonNull(settings, "settings");
        ObjectNode root = mapper.createObjectNode();
        root.put(FORMAT, ProviderSettingsFile.FORMAT);
        root.put(VERSION, ProviderSettingsFile.FORMAT_VERSION);
        root.set(DISPATCH, dispatch(settings.dispatch()));
        root.set(MOCK, mapper.createObjectNode());
        if (settings.deepl() != null) {
            root.set(DEEPL, deepl(settings.deepl()));
        }
        if (settings.openai() != null) {
            root.set(OPENAI, openai(settings.openai()));
        }
        return mapper.writeValueAsString(root);
    }

    private ObjectNode dispatch(DispatchSettings settings) {
        ObjectNode node = mapper.createObjectNode();
        node.put("permitTtlSeconds", settings.permitTtlSeconds());
        if (settings.minIntervalMillis() > 0) {
            node.put(MIN_INTERVAL, settings.minIntervalMillis());
        }
        return node;
    }

    private ObjectNode deepl(DeepLSettings settings) {
        ObjectNode node = mapper.createObjectNode();
        node.put("plan", settings.plan().name());
        node.put("modelType", settings.modelType());
        node.put("maxTextsPerRequest", settings.maxTextsPerRequest());
        node.put(MAX_BYTES_FIELD, settings.maxRequestBytes());
        node.put("glossaries", settings.glossaries());
        node.put("maxGlossaryCandidates", settings.maxGlossaryCandidates());
        node.put(CONNECT, settings.connectTimeoutSeconds());
        node.put(REQUEST, settings.requestTimeoutSeconds());
        node.put(TOTAL, settings.totalDeadlineSeconds());
        node.put(CAP, settings.responseCapBytes());
        if (settings.flatPathContext()) {
            node.put(DeepLSettings.FLAT_PATH_CONTEXT, settings.flatPathContext());
        }
        return node;
    }

    private ObjectNode openai(OpenAiSettings settings) {
        ObjectNode node = mapper.createObjectNode();
        node.put("model", settings.model());
        node.put("maxOutputTokens", settings.maxOutputTokens());
        node.put("maxItemsPerRequest", settings.maxItemsPerRequest());
        node.put(MAX_BYTES_FIELD, settings.maxRequestBytes());
        if (settings.requestOverheadTokens() != null) {
            node.put("requestOverheadTokens", settings.requestOverheadTokens());
        }
        if (settings.reasoningEffort() != null) {
            node.put("reasoningEffort", settings.reasoningEffort());
        }
        if (settings.temperature() != null) {
            node.put("temperature", settings.temperature().toPlainString());
        }
        node.put("serviceTier", settings.serviceTier());
        node.put(CONNECT, settings.connectTimeoutSeconds());
        node.put(REQUEST, settings.requestTimeoutSeconds());
        node.put(TOTAL, settings.totalDeadlineSeconds());
        node.put(CAP, settings.responseCapBytes());
        return node;
    }

    private ProviderSettingsFile parse(byte[] bytes, String name) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            throw invalid(name, "starts with a byte-order mark");
        }
        JsonNode root;
        try {
            root = mapper.readTree(bytes);
        } catch (JacksonException e) {
            throw invalid(name, "is not valid JSON or has a duplicate field");
        }
        try {
            return settings(root);
        } catch (IllegalArgumentException e) {
            throw invalid(name, e.getMessage());
        }
    }

    private static byte[] bytes(Path file, String name) {
        try (InputStream in = Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw invalid(name, "is larger than 1 MiB");
            }
            return bytes;
        } catch (NoSuchFileException e) {
            throw new InvalidRequest("provider settings " + file + " does not exist", e);
        } catch (IOException e) {
            throw new InvalidRequest("cannot read provider settings " + file, e);
        }
    }

    private static InputRejected invalid(String name, String problem) {
        return new InputRejected("invalid provider settings " + name + ": " + problem);
    }

    private static ProviderSettingsFile settings(JsonNode root) {
        object(root, ROOT, "settings");
        if (!root.has(FORMAT) || !ProviderSettingsFile.FORMAT.equals(text(root, FORMAT, FORMAT))) {
            throw new IllegalArgumentException("format must be " + ProviderSettingsFile.FORMAT);
        }
        if (!root.has(VERSION) || integer(root, VERSION, VERSION) != ProviderSettingsFile.FORMAT_VERSION) {
            throw new IllegalArgumentException("formatVersion must be 1");
        }
        if (root.has("note")) {
            text(root, "note", "note");
        }
        JsonNode mock = root.get(MOCK);
        if (mock != null) {
            object(mock, Set.of(), MOCK);
        }
        return new ProviderSettingsFile(dispatch(root.get(DISPATCH)), new MockSettings(), deepl(root.get(DEEPL)),
                openai(root.get(OPENAI)));
    }

    private static DispatchSettings dispatch(JsonNode node) {
        if (node == null) {
            return DispatchSettings.DEFAULT;
        }
        object(node, DISPATCH_FIELDS, DISPATCH);
        return new DispatchSettings(intOr(node, "permitTtlSeconds", DISPATCH, DispatchSettings.DEFAULT_TTL),
                intOr(node, MIN_INTERVAL, DISPATCH, DispatchSettings.DEFAULT_MIN_INTERVAL));
    }

    private static DeepLSettings deepl(JsonNode node) {
        if (node == null) {
            return null;
        }
        object(node, DEEPL_FIELDS, DEEPL);
        if (!node.has("plan")) {
            throw new IllegalArgumentException("deepl.plan is missing: expected PRO or FREE");
        }
        DeepLSettings.Plan plan;
        try {
            plan = DeepLSettings.Plan.valueOf(text(node, "plan", DEEPL));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("deepl.plan must be PRO or FREE", e);
        }
        return new DeepLSettings(plan, node.has("modelType") ? text(node, "modelType", DEEPL) : null,
                intOr(node, "maxTextsPerRequest", DEEPL, DeepLSettings.MAX_TEXTS),
                intOr(node, MAX_BYTES_FIELD, DEEPL, DeepLSettings.MAX_BYTES),
                node.has("glossaries") && bool(node, "glossaries", DEEPL),
                intOr(node, "maxGlossaryCandidates", DEEPL, DEFAULT_GLOSSARY_CANDIDATES),
                intOr(node, CONNECT, DEEPL, DEFAULT_CONNECT_SECONDS),
                intOr(node, REQUEST, DEEPL, DEFAULT_DEEPL_REQUEST_SECONDS),
                intOr(node, TOTAL, DEEPL, DEFAULT_DEEPL_TOTAL_SECONDS),
                longOr(node, CAP, DEEPL, DEFAULT_RESPONSE_CAP),
                node.has(DeepLSettings.FLAT_PATH_CONTEXT)
                        && bool(node, DeepLSettings.FLAT_PATH_CONTEXT, DEEPL));
    }

    private static OpenAiSettings openai(JsonNode node) {
        if (node == null) {
            return null;
        }
        object(node, OPENAI_FIELDS, OPENAI);
        if (!node.has("maxOutputTokens")) {
            throw new IllegalArgumentException("openai.maxOutputTokens is missing");
        }
        return new OpenAiSettings(node.has("model") ? text(node, "model", OPENAI) : null,
                integer(node, "maxOutputTokens", OPENAI),
                intOr(node, "maxItemsPerRequest", OPENAI, DEFAULT_OPENAI_ITEMS),
                intOr(node, MAX_BYTES_FIELD, OPENAI, DEFAULT_OPENAI_BYTES),
                node.has("requestOverheadTokens") ? integer(node, "requestOverheadTokens", OPENAI) : null,
                node.has("reasoningEffort") ? text(node, "reasoningEffort", OPENAI) : null,
                decimal(node, "temperature", OPENAI),
                node.has("serviceTier") ? text(node, "serviceTier", OPENAI) : null,
                intOr(node, CONNECT, OPENAI, DEFAULT_CONNECT_SECONDS),
                intOr(node, REQUEST, OPENAI, DEFAULT_OPENAI_REQUEST_SECONDS),
                intOr(node, TOTAL, OPENAI, DEFAULT_OPENAI_TOTAL_SECONDS),
                longOr(node, CAP, OPENAI, DEFAULT_RESPONSE_CAP));
    }

    /** Rejects a non-object, a credential-named field (without its value) and any unknown field. */
    private static void object(JsonNode node, Set<String> fields, String path) {
        if (!node.isObject()) {
            throw new IllegalArgumentException(path + " must be a JSON object");
        }
        for (Map.Entry<String, JsonNode> property : node.properties()) {
            if (credentialNamed(property.getKey())) {
                throw new IllegalArgumentException(path + " has a credential field; credentials are read only from"
                        + " the environment variables DEEPL_AUTH_KEY and OPENAI_API_KEY");
            }
        }
        for (Map.Entry<String, JsonNode> property : node.properties()) {
            if (!fields.contains(property.getKey())) {
                throw new IllegalArgumentException(path + " has an unknown field " + property.getKey());
            }
        }
    }

    static boolean credentialNamed(String field) {
        String normalized = field.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        return CREDENTIAL_NAMES.contains(normalized) || normalized.endsWith("apikey")
                || normalized.endsWith("secret") || normalized.endsWith("authkey");
    }

    private static String text(JsonNode node, String field, String path) {
        JsonNode value = node.get(field);
        if (!value.isString()) {
            throw new IllegalArgumentException(path + "." + field + " must be a string");
        }
        return value.stringValue();
    }

    private static boolean bool(JsonNode node, String field, String path) {
        JsonNode value = node.get(field);
        if (!value.isBoolean()) {
            throw new IllegalArgumentException(path + "." + field + " must be true or false");
        }
        return value.booleanValue();
    }

    private static long integer(JsonNode node, String field, String path) {
        JsonNode value = node.get(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new IllegalArgumentException(path + "." + field + " must be an integer");
        }
        return value.longValue();
    }

    private static long longOr(JsonNode node, String field, String path, long fallback) {
        return node.has(field) ? integer(node, field, path) : fallback;
    }

    private static int intOr(JsonNode node, String field, String path, int fallback) {
        long value = longOr(node, field, path, fallback);
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(path + "." + field + " is out of range");
        }
        return (int) value;
    }

    private static BigDecimal decimal(JsonNode node, String field, String path) {
        if (!node.has(field)) {
            return null;
        }
        JsonNode value = node.get(field);
        if (!value.isString() || !DECIMAL.matcher(value.stringValue()).matches()) {
            throw new IllegalArgumentException(path + "." + field + " must be a decimal string, such as \"0.2\"");
        }
        return new BigDecimal(value.stringValue());
    }
}
