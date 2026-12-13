package com.github.denrzv.repertorytranslator.domain.estimate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An optional budget {@code <CURRENCY>:<amount>}, compared with each scenario's total and never enforced. The
 * result is {@code UNKNOWN} when a line is unknown or priced in another currency; over a {@code PARTIAL} total it is
 * {@code EXCEEDS} only when the partial total already exceeds the budget, otherwise {@code UNKNOWN}.
 */
public record Budget(String currency, BigDecimal amount) {

    public static final String FORM = "<CURRENCY>:<amount>";
    public static final String WITHIN = "WITHIN";
    public static final String EXCEEDS = "EXCEEDS";
    public static final String UNKNOWN = "UNKNOWN";
    public static final String CURRENCY_MISMATCH = "CURRENCY_MISMATCH";
    public static final String UNKNOWN_COST = "UNKNOWN_COST";
    public static final String BLOCKED_WORK_EXCLUDED = "BLOCKED_WORK_EXCLUDED";
    private static final String INVALID = "invalid --budget: ";
    private static final Pattern SYNTAX = Pattern.compile("([A-Z]{3}):([0-9]+(\\.[0-9]+)?)");

    /** One scenario's comparison. */
    public record Result(String scenario, String result, String reason) {
    }

    public Budget {
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(amount, "amount");
    }

    /**
     * Parses {@code <CURRENCY>:<amount>}.
     *
     * @throws IllegalArgumentException naming the expected form
     */
    public static Budget parse(String text) {
        Matcher matcher = SYNTAX.matcher(text == null ? "" : text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(INVALID + "expected the form " + FORM + ", such as EUR:100.00");
        }
        if (!Iso4217.isCode(matcher.group(1))) {
            throw new IllegalArgumentException(INVALID + matcher.group(1)
                    + " is not an ISO 4217 currency code");
        }
        return new Budget(matcher.group(1), new BigDecimal(matcher.group(2)));
    }

    /** The budget as given, such as {@code EUR:100.00}. */
    public String text() {
        return currency + ":" + amount.toPlainString();
    }

    public Result compare(Estimate.ScenarioTotal total, List<CostLine> lines) {
        boolean otherCurrency = lines.stream().filter(l -> l.scenario().equals(total.scenario()))
                .anyMatch(l -> l.currency() != null && !l.currency().equals(currency)
                        && l.state() != CostLine.State.ZERO_NO_OPERATIONS);
        if (otherCurrency) {
            return new Result(total.scenario(), UNKNOWN, CURRENCY_MISMATCH);
        }
        if (total.unknown()) {
            return new Result(total.scenario(), UNKNOWN, UNKNOWN_COST);
        }
        BigDecimal sum = total.currencies().stream().filter(c -> c.currency().equals(currency))
                .map(Estimate.CurrencyTotal::partialSum).findFirst().orElse(BigDecimal.ZERO);
        boolean exceeds = sum.compareTo(amount) > 0;
        if (Estimate.PARTIAL.equals(total.coverage())) {
            return exceeds ? new Result(total.scenario(), EXCEEDS, BLOCKED_WORK_EXCLUDED)
                    : new Result(total.scenario(), UNKNOWN, BLOCKED_WORK_EXCLUDED);
        }
        return new Result(total.scenario(), exceeds ? EXCEEDS : WITHIN, null);
    }
}
