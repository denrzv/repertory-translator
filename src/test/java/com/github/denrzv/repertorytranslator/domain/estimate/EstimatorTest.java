package com.github.denrzv.repertorytranslator.domain.estimate;

import static com.github.denrzv.repertorytranslator.domain.estimate.Profiles.EUR;
import static com.github.denrzv.repertorytranslator.domain.estimate.Profiles.USD;
import static com.github.denrzv.repertorytranslator.domain.estimate.Profiles.d;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.domain.planning.Route;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EstimatorTest {

    private static final String BLOCKED = "EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED";
    private static final List<String> DAY_WEATHER = List.of("Day", "Weather");

    private static EstimateItem provider(String input, long source) {
        return new EstimateItem(Route.PROVIDER, "u-" + input, input, List.of(), source, 0, 0, 0, null, null, 0);
    }

    private static EstimateItem provider(String input, List<String> context, long source, long glossary,
            long hints) {
        long contextCodePoints = context.stream().mapToLong(String::length).sum();
        return new EstimateItem(Route.PROVIDER, "u-" + input, input, context, source, contextCodePoints, glossary,
                hints, null, null, 0);
    }

    private static EstimateItem memory(String unit, String form, String blockedReason) {
        return new EstimateItem(Route.MEMORY, unit, "e-" + unit, List.of(), 5, 0, 0, 0, form, blockedReason, 0);
    }

    private static CostLine line(Estimate estimate, String scenario, String operation) {
        return estimate.lines().stream().filter(l -> l.scenario().equals(scenario) && l.operation().equals(operation))
                .findFirst().orElseThrow();
    }

    private static Estimate.ScenarioTotal total(Estimate estimate, String scenario) {
        return estimate.totals().stream().filter(t -> t.scenario().equals(scenario)).findFirst().orElseThrow();
    }

    private static List<CostLine.State> states(Estimate estimate, String... operations) {
        List<CostLine.State> states = new ArrayList<>();
        for (String scenario : List.of(Estimate.EXPECTED, Estimate.CONSERVATIVE)) {
            for (String operation : operations) {
                states.add(line(estimate, scenario, operation).state());
            }
        }
        return states;
    }

    @Test
    void codePointsCountedOncePerEffectiveInput() {
        EstimateItem shared = new EstimateItem(Route.PROVIDER, "u1", "e1", List.of(), 2, 0, 0, 0, null, null, 0);
        Estimate estimate = Estimator.estimate(List.of(shared, shared, provider("e2", 4)), null, false);
        assertThat(estimate.provider()).isEqualTo(new Estimate.Volumes(3, 2, 2, 6, 0, 0, 0, 0, null));
        assertThat(estimate.requests().requests()).isNull();
        assertThat(estimate.requests().reasons()).containsExactly(Estimator.NO_PROFILE);
    }

    @Test
    void siblingsShareTheirContextAndComponentsAreCounted() {
        Estimate estimate = Estimator.estimate(List.of(provider("a", DAY_WEATHER, 4, 14, 5),
                provider("b", DAY_WEATHER, 4, 0, 0)), null, false);
        assertThat(estimate.provider().contextPerGroup()).isEqualTo(10);
        assertThat(estimate.provider().glossary()).isEqualTo(14);
        assertThat(estimate.provider().hints()).isEqualTo(5);
        assertThat(estimate.requests().groups()).isEqualTo(1);
    }

    @Test
    void groupSplitByItemLimitAndOversizedItems() {
        EstimateProfile limits = new EstimateProfile(null, new EstimateProfile.Batching(2L, 30L), null, null);
        List<EstimateItem> siblings = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            siblings.add(provider("s" + i, DAY_WEATHER, 1, 0, 0));
        }
        assertThat(Estimator.estimate(siblings, limits, false).requests().requests()).isEqualTo(3);
        // Context 10 + source 25 = 35 > 30: its own request; the two small ones share one request.
        List<EstimateItem> mixed = List.of(provider("x", DAY_WEATHER, 1, 0, 0), provider("big", DAY_WEATHER, 25, 0, 0),
                provider("y", DAY_WEATHER, 1, 0, 0));
        Estimate.Requests requests = Estimator.estimate(mixed, limits, false).requests();
        assertThat(requests.requests()).isEqualTo(3);
        assertThat(requests.oversized()).isEqualTo(1);
    }

    @Test
    void handComputedTokenAndCharacterCosts() {
        Estimate estimate = Estimator.estimate(List.of(provider("e", 10)), Profiles.full(), false);
        // Translation: 10 SOURCE × 20.00 / 1e6 = 0.000200 EUR.
        assertThat(line(estimate, Estimate.EXPECTED, Estimator.TRANSLATION).cost())
                .isEqualTo(new Money(d("0.0002"), EUR));
        // N 1, H ceil(0.1) = 1, S 0, V 1. Input 10 + CANDIDATE ceil(13) = 23 code points, 1 request.
        // Tokens: ceil(23 / 3) 8 + 400 + 20 = 428 input, 80 output: 0.000428 + 0.000320 = 0.000748 USD.
        CostLine verification = line(estimate, Estimate.EXPECTED, Estimator.VERIFICATION);
        assertThat(verification.cost()).isEqualTo(new Money(d("0.000748"), USD));
        assertThat(verification.volume().inputCodePoints()).doesNotContainKey(Component.HINTS);
        // R ceil(0.05) 1, A 2. Repair input (10 + 13) × 2 = 46: 16 + 400 + 40 = 456 tokens;
        // output 160 + ceil(26 / 3) 9 = 169: 0.000456 + 0.000676 = 0.001132 USD.
        assertThat(line(estimate, Estimate.EXPECTED, Estimator.REPAIR).cost())
                .isEqualTo(new Money(d("0.001132"), USD));
        // Repair verification: 456 input, 160 output tokens: 0.000456 + 0.000640 = 0.001096 USD.
        assertThat(line(estimate, Estimate.EXPECTED, Estimator.REPAIR_VERIFICATION).cost())
                .isEqualTo(new Money(d("0.001096"), USD));
        // Two currencies, never combined: 0.000748 + 0.001132 + 0.001096 = 0.002976 USD.
        assertThat(total(estimate, Estimate.EXPECTED).currencies()).containsExactly(
                new Estimate.CurrencyTotal(EUR, true, d("0.000200")),
                new Estimate.CurrencyTotal(USD, true, d("0.002976")));
        assertThat(total(estimate, Estimate.EXPECTED).coverage()).isEqualTo(Estimate.COMPLETE);
    }

    @Test
    void contextNotBilledAndGlossaryBilled() {
        EstimateItem large = provider("e", DAY_WEATHER, 1_000_000, 50_000, 0);
        EstimateProfile source = Profiles.profile(Profiles.assumptions(),
                Profiles.character(EUR, "20.00", Component.SOURCE), null, null);
        assertThat(line(Estimator.estimate(List.of(large), source, false), Estimate.EXPECTED, Estimator.TRANSLATION)
                .cost().text()).isEqualTo("20.000000");
        EstimateProfile glossary = Profiles.profile(Profiles.assumptions(),
                Profiles.character(EUR, "20.00", Component.SOURCE, Component.GLOSSARY), null, null);
        assertThat(line(Estimator.estimate(List.of(large), glossary, false), Estimate.EXPECTED,
                Estimator.TRANSLATION).cost().text()).isEqualTo("21.000000");
    }

    @Test
    void outputRatioMissing() {
        EstimateProfile profile = Profiles.profile(new EstimateProfile.Assumptions(null, d("0.1"), d("0.05"), 2),
                Profiles.character(EUR, "20.00", Component.SOURCE), Profiles.token(USD), Profiles.token(USD));
        Estimate estimate = Estimator.estimate(List.of(provider("e", 10)), profile, false);
        assertThat(line(estimate, Estimate.EXPECTED, Estimator.TRANSLATION).state()).isEqualTo(CostLine.State.KNOWN);
        assertThat(line(estimate, Estimate.EXPECTED, Estimator.VERIFICATION).reasons())
                .contains(Estimator.OUTPUT_RATIO);
        assertThat(estimate.provider().output()).isNull();
        assertThat(estimate.provider().source()).isEqualTo(10);
    }

    @Test
    void missingTokenRatio() {
        EstimateProfile.Role role = new EstimateProfile.Role("p", "m", Profiles.token(USD).price(), null,
                new EstimateProfile.Tokens(null, 1L, 1L, 1L));
        Estimate estimate = Estimator.estimate(List.of(provider("e", 10)),
                Profiles.profile(Profiles.assumptions(), role, null, null), false);
        CostLine translation = line(estimate, Estimate.EXPECTED, Estimator.TRANSLATION);
        assertThat(translation.state()).isEqualTo(CostLine.State.UNKNOWN);
        assertThat(translation.reasons()).contains("MISSING_ASSUMPTION:codePointsPerToken");
        assertThat(translation.volume().inputCodePoints()).containsEntry(Component.SOURCE, 10L);
    }

    @Test
    void memorySubjectVerifiedWithItsReusedForm() {
        Estimate estimate = Estimator.estimate(List.of(memory("u", "ночью", null)),
                Profiles.profile(null, null, Profiles.token(USD), null), false);
        assertThat(line(estimate, Estimate.CONSERVATIVE, Estimator.VERIFICATION).volume().inputCodePoints())
                .containsEntry(Component.CANDIDATE, 5L);
    }

    @Test
    void populationAndBlockedSubjects() {
        Estimate partial = Estimator.estimate(List.of(provider("e", 10), memory("u", "ночью", BLOCKED)),
                Profiles.full(), false);
        assertThat(partial.population().subjects()).isEqualTo(1);
        assertThat(partial.population().blockedByReason()).isEqualTo(Map.of(BLOCKED, 1L));
        Estimate.ScenarioTotal total = total(partial, Estimate.EXPECTED);
        assertThat(total.coverage()).isEqualTo(Estimate.PARTIAL);
        assertThat(total.blockedByReason()).isEqualTo(Map.of(BLOCKED, 1L));
        assertThat(line(partial, Estimate.EXPECTED, Estimator.VERIFICATION).excludedBlocked()).isEqualTo(1);
        EstimateItem shared = provider("s", 3);
        assertThat(Estimator.estimate(List.of(shared, shared, provider("t", 3)), null, false).population()
                .subjects()).isEqualTo(2);
    }

    @Test
    void blockedOperationsAreNotZero() {
        Estimate estimate = Estimator.estimate(List.of(memory("u", "ночью", BLOCKED)), Profiles.full(), false);
        assertThat(states(estimate, Estimator.VERIFICATION, Estimator.REPAIR, Estimator.REPAIR_VERIFICATION))
                .containsOnly(CostLine.State.BLOCKED_BY_RIGHTS);
        CostLine verification = line(estimate, Estimate.EXPECTED, Estimator.VERIFICATION);
        assertThat(verification.currency()).isNull();
        assertThat(verification.excludedBlocked()).isEqualTo(1);
        assertThat(verification.reasons()).containsExactly(BLOCKED);
        assertThat(estimate.population().expected().verified()).isZero();
        assertThat(line(estimate, Estimate.EXPECTED, Estimator.TRANSLATION).state())
                .isEqualTo(CostLine.State.ZERO_NO_OPERATIONS);
    }

    @Test
    void emptyPopulationAndMemoryOnly() {
        EstimateItem unmatched = new EstimateItem(Route.UNMATCHED, "u", "e", List.of(), 3, 0, 0, 0, null, null, 0);
        for (EstimateProfile profile : java.util.Arrays.asList(null, Profiles.full())) {
            Estimate estimate = Estimator.estimate(List.of(unmatched, memory("m", "x", null)), profile, true);
            assertThat(states(estimate, Estimator.TRANSLATION, Estimator.VERIFICATION, Estimator.REPAIR,
                    Estimator.REPAIR_VERIFICATION)).containsOnly(CostLine.State.ZERO_NO_OPERATIONS);
            assertThat(estimate.totals()).noneMatch(Estimate.ScenarioTotal::unknown);
        }
    }

    @Test
    void noProfile() {
        Estimate estimate = Estimator.estimate(List.of(provider("e", 10)), null, false);
        assertThat(estimate.lines()).allSatisfy(l -> {
            assertThat(l.state()).isEqualTo(CostLine.State.UNKNOWN);
            assertThat(l.reasons()).contains(Estimator.NO_PROFILE);
        });
    }

    @Test
    void noRepairAttempts() {
        EstimateProfile profile = Profiles.profile(new EstimateProfile.Assumptions(d("1.3"), d("0.1"), d("0.05"), 0),
                Profiles.character(EUR, "20.00", Component.SOURCE), Profiles.token(USD), null);
        Estimate estimate = Estimator.estimate(List.of(provider("e", 10)), profile, false);
        assertThat(states(estimate, Estimator.REPAIR, Estimator.REPAIR_VERIFICATION))
                .containsOnly(CostLine.State.ZERO_NO_OPERATIONS);
    }

    @Test
    void disabledRepairIsZeroEvenWhenVerificationIsBlockedByRights() {
        EstimateProfile noRepair = Profiles.profile(new EstimateProfile.Assumptions(d("1.3"), d("0.1"), d("0.05"), 0),
                Profiles.character(EUR, "20.00", Component.SOURCE), Profiles.token(USD), Profiles.token(USD));
        // Fully blocked: verification is blocked by rights, repair is disabled by configuration.
        Estimate fully = Estimator.estimate(List.of(memory("u", "ночью", BLOCKED)), noRepair, false);
        assertThat(states(fully, Estimator.VERIFICATION)).containsOnly(CostLine.State.BLOCKED_BY_RIGHTS);
        assertThat(states(fully, Estimator.REPAIR, Estimator.REPAIR_VERIFICATION))
                .containsOnly(CostLine.State.ZERO_NO_OPERATIONS);
        CostLine repair = line(fully, Estimate.EXPECTED, Estimator.REPAIR);
        assertThat(repair.currency()).isNull();
        assertThat(repair.excludedBlocked()).isZero();
        assertThat(total(fully, Estimate.EXPECTED).coverage()).isEqualTo(Estimate.PARTIAL);
        // Partially blocked: verification is costed over the eligible subject; repair is still zero.
        Estimate partly = Estimator.estimate(List.of(provider("e", 10), memory("u", "ночью", BLOCKED)), noRepair,
                false);
        assertThat(states(partly, Estimator.VERIFICATION)).containsOnly(CostLine.State.KNOWN);
        assertThat(line(partly, Estimate.EXPECTED, Estimator.VERIFICATION).excludedBlocked()).isEqualTo(1);
        assertThat(states(partly, Estimator.REPAIR, Estimator.REPAIR_VERIFICATION))
                .containsOnly(CostLine.State.ZERO_NO_OPERATIONS);
        // Repair enabled: a fully blocked population blocks repair as well, never zero.
        Estimate enabled = Estimator.estimate(List.of(memory("u", "ночью", BLOCKED)), Profiles.full(), false);
        assertThat(states(enabled, Estimator.REPAIR, Estimator.REPAIR_VERIFICATION))
                .containsOnly(CostLine.State.BLOCKED_BY_RIGHTS);
        // Memory-only with blocked evidence and disabled repair: every line is zero.
        Estimate memoryOnly = Estimator.estimate(List.of(memory("u", "ночью", BLOCKED)), noRepair, true);
        assertThat(states(memoryOnly, Estimator.TRANSLATION, Estimator.VERIFICATION, Estimator.REPAIR,
                Estimator.REPAIR_VERIFICATION)).containsOnly(CostLine.State.ZERO_NO_OPERATIONS);
    }

    @Test
    void memoryOnlyWithoutProfileHasZeroKnownRequests() {
        EstimateItem unmatched = new EstimateItem(Route.UNMATCHED, "u", "e", List.of(), 3, 0, 0, 0, null, null, 0);
        Estimate.Requests requests = Estimator.estimate(List.of(unmatched, memory("m", "x", null)), null, true)
                .requests();
        assertThat(requests.requests()).isZero();
        assertThat(requests.oversized()).isZero();
        assertThat(requests.reasons()).isEmpty();
    }

    @Test
    void tokenLineIsRoundedOnceAfterAddingInputAndOutputCharges() {
        // One input and one output token at 0.1 per million: 0.0000002 exact, rounded up once to 0.000001.
        EstimateProfile.Role role = new EstimateProfile.Role("p", "m", new EstimateProfile.Price(PriceUnit.TOKEN,
                USD, Profiles.DATE, null, d("0.1"), d("0.1")), null, new EstimateProfile.Tokens(d("1"), 0L, 0L, 0L));
        EstimateProfile profile = new EstimateProfile(null, new EstimateProfile.Batching(50L, 20_000L),
                new EstimateProfile.Assumptions(d("1"), d("1"), d("0"), 0), Map.of(RoleName.TRANSLATION, role));
        CostLine translation = line(Estimator.estimate(List.of(provider("e", 1)), profile, false), Estimate.EXPECTED,
                Estimator.TRANSLATION);
        assertThat(translation.volume().inputTokens()).isEqualTo(1);
        assertThat(translation.volume().outputTokens()).isEqualTo(1);
        assertThat(translation.cost()).isEqualTo(new Money(d("0.000001"), USD));
    }

    @Test
    void arithmeticAtTheLongBoundary() {
        EstimateProfile.Price price = Profiles.token(USD).price();
        // Exactly Long.MAX_VALUE input tokens is representable: 1 request × (MAX - 1) + 1 item × 1.
        EstimateProfile edge = Profiles.profile(Profiles.assumptions(), new EstimateProfile.Role("p", "m", price,
                null, new EstimateProfile.Tokens(d("1"), Long.MAX_VALUE - 1, 0L, 0L)), null, null);
        CostLine line = line(Estimator.estimate(List.of(provider("e", 1)), edge, false), Estimate.EXPECTED,
                Estimator.TRANSLATION);
        assertThat(line.volume().inputTokens()).isEqualTo(Long.MAX_VALUE);
        assertThat(line.cost().amount()).isPositive();
        // One more token overflows: rejected, never wrapped to a negative count or cost.
        for (EstimateProfile.Tokens tokens : List.of(new EstimateProfile.Tokens(d("1"), Long.MAX_VALUE, 0L, 0L),
                new EstimateProfile.Tokens(d("1"), 0L, Long.MAX_VALUE, 0L),
                new EstimateProfile.Tokens(d("1"), 0L, 0L, Long.MAX_VALUE),
                new EstimateProfile.Tokens(d("0.000000000001"), 0L, 0L, 0L))) {
            EstimateProfile overflow = Profiles.profile(Profiles.assumptions(),
                    new EstimateProfile.Role("p", "m", price, null, tokens), null, null);
            List<EstimateItem> items = List.of(provider("e", 10_000_000), provider("f", 10_000_000));
            assertThatThrownBy(() -> Estimator.estimate(items, overflow, false))
                    .isInstanceOf(UnrepresentableEstimate.class)
                    .hasCauseInstanceOf(ArithmeticException.class)
                    .hasMessageContaining("not representable");
        }
        assertThatThrownBy(() -> Quantity.of(Long.MAX_VALUE).plus(Quantity.of(1)))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void sharesMissingAndScenarioOrder() {
        EstimateProfile profile = Profiles.profile(new EstimateProfile.Assumptions(d("1.3"), null, d("0.05"), 2),
                Profiles.character(EUR, "20.00", Component.SOURCE), Profiles.token(USD), Profiles.token(USD));
        Estimate estimate = Estimator.estimate(List.of(provider("e", 10)), profile, false);
        assertThat(line(estimate, Estimate.EXPECTED, Estimator.VERIFICATION).reasons())
                .containsExactly("MISSING_ASSUMPTION:highRiskShare");
        assertThat(line(estimate, Estimate.CONSERVATIVE, Estimator.VERIFICATION).state())
                .isEqualTo(CostLine.State.KNOWN);
        List<EstimateItem> many = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            many.add(provider("p" + i, 7 + i % 11));
        }
        Estimate full = Estimator.estimate(many, Profiles.full(), false);
        for (int i = 0; i < 2; i++) {
            BigDecimal expected = total(full, Estimate.EXPECTED).currencies().get(i).partialSum();
            BigDecimal conservative = total(full, Estimate.CONSERVATIVE).currencies().get(i).partialSum();
            assertThat(conservative).isGreaterThanOrEqualTo(expected);
        }
    }

    @Test
    void unknownLineInATotal() {
        EstimateProfile profile = Profiles.profile(Profiles.assumptions(),
                Profiles.character(EUR, "20.00", Component.SOURCE), Profiles.character(EUR, "1", Component.SOURCE),
                new EstimateProfile.Role("p", "m", Profiles.character(EUR, "1").price(), null, null));
        EstimateItem large = provider("e", 1_000_000);
        Estimate estimate = Estimator.estimate(List.of(large), profile, false);
        Estimate.ScenarioTotal total = total(estimate, Estimate.EXPECTED);
        assertThat(total.unknown()).isTrue();
        // Translation 20.000000, verification of V 1 subject (1,000,000 SOURCE × 1 / 1e6) 1.000000, and the
        // repair verification of A = ceil(0.05 × 1) × 2 = 2 attempts 2.000000; the repair line has no
        // billedComponents and is UNKNOWN, so the known partial sum is 23.000000.
        assertThat(total.currencies()).containsExactly(new Estimate.CurrencyTotal(EUR, false, d("23.000000")));
    }

    @Test
    void sampledVolumesAreMeanScaled() {
        // N 4 subjects with 10, 10, 20 and 40 SOURCE code points, C 2: ceil(2 × 80 / 4) = 40.
        assertThat(Quantity.of(80).scaled(2, 4).value()).isEqualTo(40);
        assertThat(Quantity.of(81).scaled(2, 4).value()).isEqualTo(41);
        assertThat(Quantity.of(80).scaled(4, 4).value()).isEqualTo(80);
    }

    @Test
    void moneyRoundsUpAndNeverConverts() {
        assertThat(Money.perMillion(1, d("0.0000001"), EUR).text()).isEqualTo("0.000001");
        assertThat(Money.perMillion(3, d("1"), EUR).plus(Money.perMillion(0, d("1"), EUR)).text())
                .isEqualTo("0.000003");
        assertThatThrownBy(() -> new Money(BigDecimal.ONE, EUR).plus(new Money(BigDecimal.ONE, USD)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void budgets() {
        Estimate usdOnly = Estimator.estimate(List.of(provider("e", 10)), Profiles.profile(Profiles.assumptions(),
                Profiles.token(USD), Profiles.token(USD), Profiles.token(USD)), false);
        Budget eur = Budget.parse("EUR:100.00");
        assertThat(eur.text()).isEqualTo("EUR:100.00");
        for (Estimate.ScenarioTotal total : usdOnly.totals()) {
            assertThat(eur.compare(total, usdOnly.lines()))
                    .isEqualTo(new Budget.Result(total.scenario(), Budget.UNKNOWN, Budget.CURRENCY_MISMATCH));
        }
        Budget usd = Budget.parse("USD:100");
        assertThat(usd.compare(total(usdOnly, Estimate.EXPECTED), usdOnly.lines()).result()).isEqualTo(Budget.WITHIN);
        assertThat(Budget.parse("USD:0.000001").compare(total(usdOnly, Estimate.EXPECTED), usdOnly.lines())
                .result()).isEqualTo(Budget.EXCEEDS);
        assertThatThrownBy(() -> Budget.parse("100")).hasMessageContaining("<CURRENCY>:<amount>");
        assertThatThrownBy(() -> Budget.parse("ABC:100")).hasMessageContaining("not an ISO 4217 currency code");
        assertThat(Budget.parse("JPY:100").currency()).isEqualTo("JPY");
    }

    @Test
    void budgetWithBlockedWork() {
        Estimate partial = Estimator.estimate(List.of(provider("e", 10), memory("u", "ночью", BLOCKED)),
                Profiles.profile(Profiles.assumptions(), Profiles.character(EUR, "20.00", Component.SOURCE),
                        Profiles.character(EUR, "1", Component.SOURCE),
                        Profiles.character(EUR, "1", Component.SOURCE)), false);
        Estimate.ScenarioTotal total = total(partial, Estimate.EXPECTED);
        assertThat(Budget.parse("EUR:100.00").compare(total, partial.lines()))
                .isEqualTo(new Budget.Result(Estimate.EXPECTED, Budget.UNKNOWN, Budget.BLOCKED_WORK_EXCLUDED));
        assertThat(Budget.parse("EUR:0").compare(total, partial.lines()))
                .isEqualTo(new Budget.Result(Estimate.EXPECTED, Budget.EXCEEDS, Budget.BLOCKED_WORK_EXCLUDED));
    }
}
