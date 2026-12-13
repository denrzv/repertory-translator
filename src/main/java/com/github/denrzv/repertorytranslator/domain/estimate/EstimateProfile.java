package com.github.denrzv.repertorytranslator.domain.estimate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A parsed estimate profile ({@code repertory-estimate-profile}, format version 1). Every section and field is
 * optional; a missing value makes the lines that need it unknown. {@link #validate()} rejects present but invalid
 * values. The application contains no built-in prices.
 */
public record EstimateProfile(String note, Batching batching, Assumptions assumptions, Map<RoleName, Role> roles) {

    public static final String FORMAT = "repertory-estimate-profile";
    public static final int FORMAT_VERSION = 1;
    public static final int MAX_REPAIR_ATTEMPTS = 2;
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    /** Request limits. */
    public record Batching(Long maxItemsPerRequest, Long maxCodePointsPerRequest) {
    }

    /** Provider-independent assumptions. */
    public record Assumptions(BigDecimal outputCodePointRatio, BigDecimal highRiskShare, BigDecimal repairShare,
            Integer maxRepairAttempts) {
    }

    /** A dated price in one currency. */
    public record Price(PriceUnit unit, String currency, LocalDate effectiveDate, BigDecimal perMillion,
            BigDecimal inputPerMillion, BigDecimal outputPerMillion) {
    }

    /** Token assumptions of a {@code TOKEN} role. */
    public record Tokens(BigDecimal codePointsPerToken, Long requestOverheadTokens, Long itemOverheadTokens,
            Long outputTokensPerItem) {
    }

    /** One priced role. */
    public record Role(String provider, String model, Price price, Set<Component> billedComponents, Tokens tokens) {

        public Role {
            billedComponents = billedComponents == null ? null : Set.copyOf(billedComponents);
        }
    }

    public EstimateProfile {
        batching = batching == null ? new Batching(null, null) : batching;
        assumptions = assumptions == null ? new Assumptions(null, null, null, null) : assumptions;
        Map<RoleName, Role> copy = new EnumMap<>(RoleName.class);
        if (roles != null) {
            copy.putAll(roles);
        }
        roles = Map.copyOf(copy);
    }

    /**
     * Rejects present but invalid values.
     *
     * @throws IllegalArgumentException naming the invalid field
     */
    public EstimateProfile validate() {
        positive(batching.maxItemsPerRequest(), "batching.maxItemsPerRequest");
        positive(batching.maxCodePointsPerRequest(), "batching.maxCodePointsPerRequest");
        positive(assumptions.outputCodePointRatio(), "assumptions.outputCodePointRatio");
        share(assumptions.highRiskShare(), "assumptions.highRiskShare");
        share(assumptions.repairShare(), "assumptions.repairShare");
        Integer attempts = assumptions.maxRepairAttempts();
        if (attempts != null && (attempts < 0 || attempts > MAX_REPAIR_ATTEMPTS)) {
            throw new IllegalArgumentException("assumptions.maxRepairAttempts: at most 2 repair attempts are allowed");
        }
        roles.forEach(EstimateProfile::validateRole);
        return this;
    }

    private static void validateRole(RoleName name, Role role) {
        String prefix = "roles." + name.fieldName();
        Price price = role.price();
        if (price != null) {
            validatePrice(price, prefix + ".price");
            if (price.unit() == PriceUnit.CHARACTER && role.tokens() != null) {
                throw new IllegalArgumentException(prefix + ".tokens is allowed only on TOKEN roles");
            }
            if (price.unit() == PriceUnit.TOKEN && role.billedComponents() != null) {
                throw new IllegalArgumentException(prefix + ".billedComponents is allowed only on CHARACTER roles");
            }
        }
        if (role.billedComponents() != null) {
            Set<Component> inputs = Component.inputsOf(name);
            role.billedComponents().stream().filter(c -> !inputs.contains(c)).findFirst().ifPresent(c -> {
                throw new IllegalArgumentException(prefix + ".billedComponents: " + c + " is not an input of the "
                        + name.fieldName() + " role");
            });
        }
        if (role.tokens() != null) {
            positive(role.tokens().codePointsPerToken(), prefix + ".tokens.codePointsPerToken");
            nonNegative(role.tokens().requestOverheadTokens(), prefix + ".tokens.requestOverheadTokens");
            nonNegative(role.tokens().itemOverheadTokens(), prefix + ".tokens.itemOverheadTokens");
            nonNegative(role.tokens().outputTokensPerItem(), prefix + ".tokens.outputTokensPerItem");
        }
    }

    private static void validatePrice(Price price, String field) {
        if (price.unit() == null) {
            throw new IllegalArgumentException(field + ".unit is missing: expected CHARACTER or TOKEN");
        }
        if (price.currency() == null) {
            throw new IllegalArgumentException(field + ".currency is missing");
        }
        if (!CURRENCY.matcher(price.currency()).matches()) {
            throw new IllegalArgumentException(field + ".currency must be an ISO 4217 code");
        }
        if (price.effectiveDate() == null) {
            throw new IllegalArgumentException(field + ".effectiveDate is missing");
        }
        if (price.unit() == PriceUnit.CHARACTER) {
            required(price.perMillion(), field + ".perMillion");
            forbidden(price.inputPerMillion(), field + ".inputPerMillion");
            forbidden(price.outputPerMillion(), field + ".outputPerMillion");
        } else {
            required(price.inputPerMillion(), field + ".inputPerMillion");
            required(price.outputPerMillion(), field + ".outputPerMillion");
            forbidden(price.perMillion(), field + ".perMillion");
        }
    }

    private static void required(BigDecimal value, String field) {
        if (value == null) {
            throw new IllegalArgumentException(field + " is missing");
        }
        if (value.signum() < 0) {
            throw new IllegalArgumentException(field + " must not be negative");
        }
    }

    private static void forbidden(BigDecimal value, String field) {
        if (value != null) {
            throw new IllegalArgumentException(field + " does not belong to this price unit");
        }
    }

    private static void positive(Number value, String field) {
        if (value != null && new BigDecimal(value.toString()).signum() <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }

    private static void nonNegative(Long value, String field) {
        if (value != null && value < 0) {
            throw new IllegalArgumentException(field + " must not be negative");
        }
    }

    private static void share(BigDecimal value, String field) {
        if (value != null && (value.signum() < 0 || value.compareTo(BigDecimal.ONE) > 0)) {
            throw new IllegalArgumentException(field + " must be between 0 and 1");
        }
    }

    public Role role(RoleName name) {
        return roles.get(name);
    }
}
