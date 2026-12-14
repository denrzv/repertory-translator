package com.github.denrzv.repertorytranslator.support;

import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decides whether the optional live smoke test may run (design D11). It runs only when a property names the
 * provider, the owner-set authorization property is {@code true}, the provider's key variable is set and a budget is
 * given. Credentials alone never enable it. A budget above {@link #MAX_BUDGET}, a missing price or model, or an
 * altered fixture fails before any request is built. Agents never set the authorization property.
 */
public final class LiveSmokeConfig {

    public static final String PROVIDER = "repertory.provider.live";
    public static final String AUTHORIZED = "repertory.provider.live.authorized";
    public static final String BUDGET = "repertory.provider.live.budget";
    /** DeepL: price per million characters; OpenAI: {@code <input>:<output>} per million tokens. */
    public static final String PRICE = "repertory.provider.live.price";
    /** OpenAI only: the model to use; no model is built in. */
    public static final String MODEL = "repertory.provider.live.model";
    /** The compiled budget cap, in the budget's currency. */
    public static final BigDecimal MAX_BUDGET = new BigDecimal("0.10");
    public static final int MAX_REQUESTS_PER_PROVIDER = 2;
    private static final Pattern BUDGET_FORMAT = Pattern.compile("([A-Z]{3}):([0-9]+(\\.[0-9]+)?)");
    private static final Pattern PRICE_FORMAT = Pattern.compile("[0-9]+(\\.[0-9]+)?(:[0-9]+(\\.[0-9]+)?)?");

    /** The decision: skip with a reason, fail with a reason, or run with the parsed values. */
    public record Decision(Kind kind, String reason, ProviderName provider, String currency, BigDecimal budget,
            String price, String model) {

        public enum Kind {
            SKIP,
            FAIL,
            RUN
        }

        static Decision skip(String reason) {
            return new Decision(Kind.SKIP, reason, null, null, null, null, null);
        }

        static Decision fail(String reason) {
            return new Decision(Kind.FAIL, reason, null, null, null, null, null);
        }
    }

    private LiveSmokeConfig() {
    }

    /** Decides from system properties and environment variables; reads no value it does not need. */
    public static Decision decide(UnaryOperator<String> properties, UnaryOperator<String> environment) {
        String name = properties.apply(PROVIDER);
        if (name == null || name.isBlank()) {
            return Decision.skip("no " + PROVIDER + " property");
        }
        if (!"true".equals(properties.apply(AUTHORIZED))) {
            return Decision.skip("no owner authorization (" + AUTHORIZED + "=true)");
        }
        ProviderName provider;
        try {
            provider = ProviderName.parse(name.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Decision.fail(e.getMessage());
        }
        if (provider == ProviderName.MOCK) {
            return Decision.fail("the live smoke test is for deepl or openai");
        }
        String variable = provider == ProviderName.DEEPL ? "DEEPL_AUTH_KEY" : "OPENAI_API_KEY";
        String key = environment.apply(variable);
        if (key == null || key.isEmpty()) {
            return Decision.skip("no " + variable);
        }
        String budget = properties.apply(BUDGET);
        if (budget == null) {
            return Decision.skip("no " + BUDGET);
        }
        return budgeted(provider, budget, properties);
    }

    private static Decision budgeted(ProviderName provider, String budget, UnaryOperator<String> properties) {
        Matcher matcher = BUDGET_FORMAT.matcher(budget);
        if (!matcher.matches()) {
            return Decision.fail(BUDGET + " must be <CUR>:<amount>");
        }
        BigDecimal amount = new BigDecimal(matcher.group(2));
        if (amount.compareTo(MAX_BUDGET) > 0) {
            return Decision.fail("the budget exceeds the compiled maximum of " + MAX_BUDGET.toPlainString());
        }
        String price = properties.apply(PRICE);
        boolean openAi = provider == ProviderName.OPENAI;
        if (price == null || !PRICE_FORMAT.matcher(price).matches() || openAi != price.contains(":")) {
            return Decision.fail(PRICE + " must be " + (openAi ? "<input>:<output>" : "<perMillion>"));
        }
        String model = properties.apply(MODEL);
        if (openAi && (model == null || model.isBlank())) {
            return Decision.fail(MODEL + " is required for openai");
        }
        return new Decision(Decision.Kind.RUN, null, provider, matcher.group(1), amount, price, model);
    }

    /** Verifies every smoke tree before anything is built; null when all match their pinned SHA-256. */
    public static String fixtureProblem(Function<SmokeTree.Part, byte[]> bytes) {
        for (SmokeTree.Part part : SmokeTree.PARTS) {
            if (!part.verified(bytes.apply(part))) {
                return "smoke fixture " + part.resource() + " differs from its pinned SHA-256";
            }
        }
        return null;
    }
}
