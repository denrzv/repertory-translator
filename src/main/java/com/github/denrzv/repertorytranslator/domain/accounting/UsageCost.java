package com.github.denrzv.repertorytranslator.domain.accounting;

import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.estimate.PriceUnit;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderUsage;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * The settled cost of one outcome, computed only from provider usage fields and the pinned profile (design D6).
 * DeepL uses billed characters at the {@code CHARACTER} price; OpenAI prices total input tokens (cached tokens
 * included, never added twice) and total output tokens (reasoning included). The result is a conservative
 * pinned-profile estimate rounded up once, never a bill. Missing or invalid usage fields are {@code UNKNOWN},
 * never zero.
 */
public record UsageCost(boolean known, Money amount, String reason) {

    public static final String UNKNOWN_USAGE = "UNKNOWN";
    public static final String DEEPL_DISPLAY = "deepl";
    public static final String OPENAI_DISPLAY = "openai";
    public static final String MISSING_USAGE = "MISSING_USAGE";
    public static final String INVALID_USAGE = "INVALID_USAGE";
    public static final String MISSING_PRICE = "MISSING_PRICE";
    public static final String INVALID_PRICE = "INVALID_PRICE";
    public static final String COST_OVERFLOW = "COST_OVERFLOW";

    public UsageCost {
        Objects.requireNonNull(reason, "reason");
        if (known) {
            Objects.requireNonNull(amount, "amount");
            MoneyRules.exact(amount);
        } else if (amount != null) {
            throw new IllegalArgumentException("an unknown cost carries no amount");
        }
    }

    private static UsageCost known(Money amount) {
        return new UsageCost(true, amount, "");
    }

    private static UsageCost unknown(String reason) {
        return new UsageCost(false, null, reason);
    }

    /** Computes the cost for the provider's outcome, or marks it unknown. */
    public static UsageCost compute(ProviderName provider, ProviderUsage usage, EstimateProfile.Role role) {
        Objects.requireNonNull(provider, "provider");
        if (usage == null) {
            return unknown(MISSING_USAGE);
        }
        return switch (provider) {
            case DEEPL -> deepl(usage, role);
            case OPENAI -> openai(usage, role);
            case MOCK -> unknown(MISSING_PRICE);
        };
    }

    private static UsageCost deepl(ProviderUsage usage, EstimateProfile.Role role) {
        if (usage.billedCharacters() == null) {
            return unknown(MISSING_USAGE);
        }
        if (usage.billedCharacters() < 0 || usage.inputTokens() != null || usage.outputTokens() != null) {
            return unknown(INVALID_USAGE);
        }
        EstimateProfile.Price price = price(role, DEEPL_DISPLAY);
        if (price == null) {
            return unknown(MISSING_PRICE);
        }
        if (price.unit() != PriceUnit.CHARACTER || price.perMillion() == null || price.perMillion().signum() < 0) {
            return unknown(INVALID_PRICE);
        }
        try {
            return known(MoneyRules.exact(Money.perMillion(usage.billedCharacters(), price.perMillion(),
                    price.currency())));
        } catch (RuntimeException e) {
            return unknown(COST_OVERFLOW);
        }
    }

    private static UsageCost openai(ProviderUsage usage, EstimateProfile.Role role) {
        if (usage.inputTokens() == null || usage.outputTokens() == null) {
            return unknown(MISSING_USAGE);
        }
        if (usage.inputTokens() < 0 || usage.outputTokens() < 0 || usage.billedCharacters() != null
                || invalidOptional(usage.cachedTokens(), usage.inputTokens())
                || invalidOptional(usage.reasoningTokens(), usage.outputTokens())) {
            return unknown(INVALID_USAGE);
        }
        EstimateProfile.Price price = price(role, OPENAI_DISPLAY);
        if (price == null) {
            return unknown(MISSING_PRICE);
        }
        if (price.unit() != PriceUnit.TOKEN || price.inputPerMillion() == null || price.outputPerMillion() == null
                || price.inputPerMillion().signum() < 0 || price.outputPerMillion().signum() < 0) {
            return unknown(INVALID_PRICE);
        }
        try {
            BigDecimal priced = Money.priced(usage.inputTokens(), price.inputPerMillion())
                    .add(Money.priced(usage.outputTokens(), price.outputPerMillion()));
            return known(MoneyRules.exact(Money.perMillion(priced, price.currency())));
        } catch (RuntimeException e) {
            return unknown(COST_OVERFLOW);
        }
    }

    private static boolean invalidOptional(Long value, long total) {
        return value != null && (value < 0 || value > total);
    }

    private static EstimateProfile.Price price(EstimateProfile.Role role, String provider) {
        if (role == null || role.price() == null || !Objects.equals(provider, role.provider())) {
            return null;
        }
        return role.price();
    }

    /** The canonical provider-reported usage text; cached and reasoning tokens stay separate fields. */
    public static String reportedUsage(ProviderUsage usage) {
        if (usage == null || !usage.reported()) {
            return UNKNOWN_USAGE;
        }
        StringBuilder text = new StringBuilder("{");
        append(text, "billedCharacters", usage.billedCharacters());
        append(text, "inputTokens", usage.inputTokens());
        append(text, "cachedTokens", usage.cachedTokens());
        append(text, "outputTokens", usage.outputTokens());
        append(text, "reasoningTokens", usage.reasoningTokens());
        return text.append('}').toString();
    }

    private static void append(StringBuilder text, String name, Long value) {
        if (value == null) {
            return;
        }
        if (text.length() > 1) {
            text.append(',');
        }
        text.append('"').append(name).append("\":").append(value);
    }
}
