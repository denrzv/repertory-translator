package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.estimate.PriceUnit;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The conservative reservation estimate of one billable request (design D9, conditions 6 and 7). It is a
 * reservation amount, never a billing bound, and it states its assumptions. The OpenAI service tier needs no check
 * here: {@code OpenAiSettings} accepts only the {@code default} tier. Arithmetic is checked: quantities are
 * added with overflow checks and the amount must fit in a signed 64-bit count of millionths.
 */
public record ReservationEstimate(Money amount, List<String> assumptions) {

    public static final String LABEL = "reservation estimate, not a billing bound";
    public static final String DEEPL_CHARACTERS = "billed characters are the code points of the transmitted texts";
    public static final String BYTES_PER_TOKEN = "at most one input token per body byte (byte-level BPE)";
    public static final String OVERHEAD = "the configured request overhead covers message framing";
    public static final String OUTPUT_CAP = "maxOutputTokens bounds visible and reasoning output together";
    public static final String STANDARD_TIER = "the standard (default) service tier at the uncached input price";
    private static final String UNIT = "unit";
    private static final String PROVIDER = "provider";
    private static final String MODEL = "model";

    public ReservationEstimate {
        Objects.requireNonNull(amount, "amount");
        assumptions = List.copyOf(assumptions);
    }

    /** An estimate or the refusals that prevent one. */
    public record Result(ReservationEstimate estimate, List<Refusal> refusals) {

        public Result {
            refusals = List.copyOf(refusals);
        }

        static Result refused(Refusal... refusals) {
            return new Result(null, List.of(refusals));
        }
    }

    /** Checks the price role against the settings (condition 6) and computes the estimate (condition 7). */
    public static Result of(EstimateProfile.Role role, ProviderSettings settings, PreparedRequest prepared) {
        if (role == null || role.price() == null) {
            return Result.refused(new Refusal(RefusalReason.COST_UNKNOWN, "no translation price is pinned"));
        }
        List<Refusal> mismatches = mismatches(role, settings);
        if (!mismatches.isEmpty()) {
            return new Result(null, mismatches);
        }
        try {
            return switch (settings) {
                case DeepLSettings ignored -> deepl(role.price(), prepared);
                case OpenAiSettings openai -> openai(role.price(), openai, prepared);
                default -> Result.refused(new Refusal(RefusalReason.COST_UNKNOWN, settings.provider().id()
                        + " is not billable"));
            };
        } catch (ArithmeticException e) {
            return Result.refused(Refusal.of(RefusalReason.COST_OVERFLOW));
        }
    }

    private static List<Refusal> mismatches(EstimateProfile.Role role, ProviderSettings settings) {
        List<Refusal> mismatches = new ArrayList<>();
        if (!settings.provider().id().equals(role.provider())) {
            mismatches.add(mismatch(PROVIDER, role.provider(), settings.provider().id()));
        }
        String model = switch (settings) {
            case DeepLSettings d -> d.modelType();
            case OpenAiSettings o -> o.model();
            default -> null;
        };
        if (!Objects.equals(model, role.model())) {
            mismatches.add(mismatch(MODEL, role.model(), model));
        }
        PriceUnit unit = settings instanceof OpenAiSettings ? PriceUnit.TOKEN : PriceUnit.CHARACTER;
        if (role.price().unit() != unit) {
            mismatches.add(mismatch(UNIT, String.valueOf(role.price().unit()), unit.name()));
        }
        return mismatches;
    }

    private static Refusal mismatch(String field, String pinned, String used) {
        return new Refusal(RefusalReason.PRICE_PROFILE_MISMATCH, field + ": pinned " + pinned + ", used " + used);
    }

    private static Result deepl(EstimateProfile.Price price, PreparedRequest prepared) {
        if (price.perMillion() == null) {
            return Result.refused(new Refusal(RefusalReason.COST_UNKNOWN, "no price per million characters"));
        }
        BigDecimal priced = Money.priced(prepared.textCodePoints(), price.perMillion());
        return estimate(priced, price.currency(), List.of(LABEL, DEEPL_CHARACTERS));
    }

    private static Result openai(EstimateProfile.Price price, OpenAiSettings settings, PreparedRequest prepared) {
        List<Refusal> unknown = new ArrayList<>();
        if (price.inputPerMillion() == null || price.outputPerMillion() == null) {
            unknown.add(new Refusal(RefusalReason.COST_UNKNOWN, "no input or output price per million tokens"));
        }
        if (settings.requestOverheadTokens() == null) {
            unknown.add(new Refusal(RefusalReason.COST_UNKNOWN, "openai.requestOverheadTokens is not set"));
        }
        if (!unknown.isEmpty()) {
            return new Result(null, unknown);
        }
        long inputTokens = Math.addExact(prepared.bodyBytes(), settings.requestOverheadTokens());
        BigDecimal priced = Money.priced(inputTokens, price.inputPerMillion())
                .add(Money.priced(settings.maxOutputTokens(), price.outputPerMillion()));
        return estimate(priced, price.currency(), List.of(LABEL, BYTES_PER_TOKEN, OVERHEAD, OUTPUT_CAP,
                STANDARD_TIER));
    }

    private static Result estimate(BigDecimal priced, String currency, List<String> assumptions) {
        Money amount = Money.perMillion(priced, currency);
        amount.amount().movePointRight(Money.SCALE).toBigIntegerExact().longValueExact();
        return new Result(new ReservationEstimate(amount, assumptions), List.of());
    }
}
