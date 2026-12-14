package com.github.denrzv.repertorytranslator.adapter.out.filesystem;

import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.planning.ProfileReader;
import com.github.denrzv.repertorytranslator.domain.estimate.Component;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.PriceUnit;
import com.github.denrzv.repertorytranslator.domain.estimate.RoleName;
import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads an estimate profile (design D1, D6): opened read-only, at most {@value #MAX_BYTES} bytes, hashed with
 * SHA-256 over the bytes read, then parsed strictly: no byte-order mark, no duplicate or unknown field, exact
 * types, and decimals as strings. Messages name the field, never the file content.
 */
public final class JsonProfileReader implements ProfileReader {

    public static final int MAX_BYTES = 1024 * 1024;
    private static final Pattern DECIMAL = Pattern.compile("-?[0-9]+(\\.[0-9]+)?");
    private static final String F_FORMAT = "format";
    private static final String F_VERSION = "formatVersion";
    private static final String F_NOTE = "note";
    private static final String F_BATCHING = "batching";
    private static final String F_ASSUMPTIONS = "assumptions";
    private static final String F_ROLES = "roles";
    private static final String F_PROVIDER = "provider";
    private static final String F_MODEL = "model";
    private static final String F_UNIT = "unit";
    private static final String F_CURRENCY = "currency";
    private static final String F_DATE = "effectiveDate";
    private static final String PRICE = "price";
    private static final String TOKENS = "tokens";
    private static final String BILLED = "billedComponents";
    private static final Set<String> ROOT = Set.of(F_FORMAT, F_VERSION, F_NOTE, F_BATCHING, F_ASSUMPTIONS,
            F_ROLES);
    private static final Set<String> BATCHING_FIELDS = Set.of("maxItemsPerRequest", "maxCodePointsPerRequest");
    private static final Set<String> ASSUMPTIONS_FIELDS = Set.of("outputCodePointRatio", "highRiskShare", "repairShare",
            "maxRepairAttempts");
    private static final Set<String> ROLE = Set.of(F_PROVIDER, F_MODEL, PRICE, BILLED, TOKENS);
    private static final Set<String> PRICE_FIELDS = Set.of(F_UNIT, F_CURRENCY, F_DATE, "perMillion",
            "inputPerMillion", "outputPerMillion");
    private static final Set<String> TOKEN_FIELDS = Set.of("codePointsPerToken", "requestOverheadTokens",
            "itemOverheadTokens", "outputTokensPerItem");

    private final JsonMapper mapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    @Override
    public LoadedProfile read(Path file) {
        return parse(bytes(file), String.valueOf(file.getFileName()));
    }

    @Override
    public LoadedProfile parse(String canonicalJson) {
        return parse(canonicalJson.getBytes(java.nio.charset.StandardCharsets.UTF_8), "pinned with the plan");
    }

    private LoadedProfile parse(byte[] bytes, String name) {
        String sha256 = CanonicalEncoder.hex(CanonicalEncoder.newSha256().digest(bytes));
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
            EstimateProfile profile = profile(root).validate();
            return new LoadedProfile(profile, sha256, mapper.writeValueAsString(root));
        } catch (IllegalArgumentException e) {
            throw invalid(name, e.getMessage());
        }
    }

    private static byte[] bytes(Path file) {
        try (InputStream in = Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw invalid(String.valueOf(file.getFileName()), "is larger than 1 MiB");
            }
            return bytes;
        } catch (NoSuchFileException e) {
            throw new InvalidRequest("estimate profile " + file + " does not exist", e);
        } catch (IOException e) {
            throw new InvalidRequest("cannot read estimate profile " + file, e);
        }
    }

    private static InputRejected invalid(String name, String problem) {
        return new InputRejected("invalid estimate profile " + name + ": " + problem);
    }

    private static EstimateProfile profile(JsonNode root) {
        object(root, ROOT, "profile");
        if (!root.has(F_FORMAT) || !EstimateProfile.FORMAT.equals(text(root, F_FORMAT, F_FORMAT))) {
            throw new IllegalArgumentException("format must be " + EstimateProfile.FORMAT);
        }
        if (!root.has(F_VERSION) || integer(root, F_VERSION, F_VERSION) != EstimateProfile.FORMAT_VERSION) {
            throw new IllegalArgumentException("formatVersion must be 1");
        }
        String note = root.has(F_NOTE) ? text(root, F_NOTE, F_NOTE) : null;
        return new EstimateProfile(note, batching(root.get(F_BATCHING)), assumptions(root.get(F_ASSUMPTIONS)),
                roles(root.get(F_ROLES)));
    }

    private static EstimateProfile.Batching batching(JsonNode node) {
        if (node == null) {
            return null;
        }
        object(node, BATCHING_FIELDS, F_BATCHING);
        return new EstimateProfile.Batching(optionalInteger(node, "maxItemsPerRequest", F_BATCHING),
                optionalInteger(node, "maxCodePointsPerRequest", F_BATCHING));
    }

    private static EstimateProfile.Assumptions assumptions(JsonNode node) {
        if (node == null) {
            return null;
        }
        String path = F_ASSUMPTIONS;
        object(node, ASSUMPTIONS_FIELDS, path);
        Long attempts = optionalInteger(node, "maxRepairAttempts", path);
        return new EstimateProfile.Assumptions(decimal(node, "outputCodePointRatio", path),
                decimal(node, "highRiskShare", path), decimal(node, "repairShare", path),
                attempts == null ? null : Math.toIntExact(Math.min(attempts, Integer.MAX_VALUE)));
    }

    private static Map<RoleName, EstimateProfile.Role> roles(JsonNode node) {
        Map<RoleName, EstimateProfile.Role> roles = new EnumMap<>(RoleName.class);
        if (node == null) {
            return roles;
        }
        Set<String> names = Set.of(RoleName.TRANSLATION.fieldName(), RoleName.VERIFICATION.fieldName(),
                RoleName.REPAIR.fieldName());
        object(node, names, F_ROLES);
        for (RoleName name : RoleName.values()) {
            JsonNode role = node.get(name.fieldName());
            if (role != null) {
                roles.put(name, role(role, "roles." + name.fieldName()));
            }
        }
        return roles;
    }

    private static EstimateProfile.Role role(JsonNode node, String path) {
        object(node, ROLE, path);
        String provider = node.has(F_PROVIDER) ? text(node, F_PROVIDER, path) : null;
        String model = node.has(F_MODEL) ? text(node, F_MODEL, path) : null;
        return new EstimateProfile.Role(provider, model, price(node.get(PRICE), path + "." + PRICE),
                billed(node.get(BILLED), path + "." + BILLED), tokens(node.get(TOKENS), path + "." + TOKENS));
    }

    private static EstimateProfile.Price price(JsonNode node, String path) {
        if (node == null) {
            return null;
        }
        object(node, PRICE_FIELDS, path);
        PriceUnit unit = null;
        if (node.has(F_UNIT)) {
            String value = text(node, F_UNIT, path);
            try {
                unit = PriceUnit.valueOf(value);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(path + ".unit must be CHARACTER or TOKEN", e);
            }
        }
        String currency = node.has(F_CURRENCY) ? text(node, F_CURRENCY, path) : null;
        LocalDate date = null;
        if (node.has(F_DATE)) {
            try {
                date = LocalDate.parse(text(node, F_DATE, path));
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException(path + ".effectiveDate must be an ISO 8601 date", e);
            }
        }
        return new EstimateProfile.Price(unit, currency, date, decimal(node, "perMillion", path),
                decimal(node, "inputPerMillion", path), decimal(node, "outputPerMillion", path));
    }

    private static Set<Component> billed(JsonNode node, String path) {
        if (node == null) {
            return null;
        }
        if (!node.isArray()) {
            throw new IllegalArgumentException(path + " must be an array of component names");
        }
        Set<Component> components = EnumSet.noneOf(Component.class);
        for (JsonNode value : node) {
            if (!value.isString()) {
                throw new IllegalArgumentException(path + " must be an array of component names");
            }
            Component component;
            try {
                component = Component.valueOf(value.stringValue());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(path + " has an unknown component", e);
            }
            if (!components.add(component)) {
                throw new IllegalArgumentException(path + " lists " + component + " twice");
            }
        }
        return components;
    }

    private static EstimateProfile.Tokens tokens(JsonNode node, String path) {
        if (node == null) {
            return null;
        }
        object(node, TOKEN_FIELDS, path);
        return new EstimateProfile.Tokens(decimal(node, "codePointsPerToken", path),
                optionalInteger(node, "requestOverheadTokens", path), optionalInteger(node, "itemOverheadTokens", path),
                optionalInteger(node, "outputTokensPerItem", path));
    }

    private static void object(JsonNode node, Set<String> fields, String path) {
        if (!node.isObject()) {
            throw new IllegalArgumentException(path + " must be a JSON object");
        }
        for (Map.Entry<String, JsonNode> property : node.properties()) {
            if (!fields.contains(property.getKey())) {
                throw new IllegalArgumentException(path + " has an unknown field " + property.getKey());
            }
        }
    }

    private static String text(JsonNode node, String field, String path) {
        JsonNode value = node.get(field);
        if (!value.isString()) {
            throw new IllegalArgumentException(path + "." + field + " must be a string");
        }
        return value.stringValue();
    }

    private static long integer(JsonNode node, String field, String path) {
        JsonNode value = node.get(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new IllegalArgumentException(path + "." + field + " must be an integer");
        }
        return value.longValue();
    }

    private static Long optionalInteger(JsonNode node, String field, String path) {
        return node.has(field) ? integer(node, field, path) : null;
    }

    private static BigDecimal decimal(JsonNode node, String field, String path) {
        if (!node.has(field)) {
            return null;
        }
        JsonNode value = node.get(field);
        if (!value.isString() || !DECIMAL.matcher(value.stringValue()).matches()) {
            throw new IllegalArgumentException(path + "." + field + " must be a decimal string, such as \"25.0\"");
        }
        return new BigDecimal(value.stringValue());
    }
}
