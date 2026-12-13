package com.github.denrzv.repertorytranslator.domain.estimate;

import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Rule {@code estimate-v1} (design D6): offline, provider-independent volumes and cost lines of a plan. */
public final class Estimator {

    public static final String TRANSLATION = "translation";
    public static final String VERIFICATION = "verification";
    public static final String REPAIR = "repair";
    public static final String REPAIR_VERIFICATION = "repairVerification";
    public static final String NO_PROFILE = "NO_PROFILE";
    public static final String NO_ROLE = "NO_ROLE:";
    public static final String MISSING_ASSUMPTION = "MISSING_ASSUMPTION:";
    public static final String MISSING_BATCHING = "MISSING_BATCHING:";
    static final String OUTPUT_RATIO = MISSING_ASSUMPTION + "outputCodePointRatio";

    private Estimator() {
    }

    /** One distinct translation effective input or verification subject with its component code points. */
    private record Subject(EstimateItem item, Quantity candidate, Quantity output) {
    }

    /**
     * @param items the scheduled items in plan order
     * @param profile the parsed profile, or null
     * @throws UnrepresentableEstimate when a count would overflow a signed 64-bit integer
     */
    public static Estimate estimate(List<EstimateItem> items, EstimateProfile profile, boolean memoryOnly) {
        try {
            return compute(items, profile, memoryOnly);
        } catch (ArithmeticException e) {
            throw new UnrepresentableEstimate(e);
        }
    }

    private static Estimate compute(List<EstimateItem> items, EstimateProfile profile, boolean memoryOnly) {
        EstimateProfile.Assumptions assumptions = profile == null ? null : profile.assumptions();
        BigDecimal ratio = assumptions == null ? null : assumptions.outputCodePointRatio();
        List<Subject> translations = distinctTranslations(items, ratio);
        RequestGrouper grouped = RequestGrouper.of(translations.stream().map(Subject::item).toList(), profile);
        Map<String, Long> blocked = new TreeMap<>();
        List<Subject> subjects = memoryOnly ? List.of() : verificationSubjects(items, ratio, blocked);
        long population = subjects.size();
        Integer attempts = assumptions == null ? null : assumptions.maxRepairAttempts();
        VerificationPopulation.Counts expected = VerificationPopulation.expected(population,
                assumptions == null ? null : assumptions.highRiskShare(),
                assumptions == null ? null : assumptions.repairShare(), attempts);
        VerificationPopulation.Counts conservative = VerificationPopulation.conservative(population, attempts);
        Estimate.Population populationReport = new Estimate.Population(population, blocked, expected, conservative);
        LineFactory factory = new LineFactory(profile, translations, grouped, subjects, blocked);
        List<CostLine> lines = new ArrayList<>();
        lines.addAll(factory.scenario(Estimate.EXPECTED, expected));
        lines.addAll(factory.scenario(Estimate.CONSERVATIVE, conservative));
        List<Estimate.ScenarioTotal> totals = List.of(Totals.of(Estimate.EXPECTED, lines, blocked),
                Totals.of(Estimate.CONSERVATIVE, lines, blocked));
        return new Estimate(VolumeModel.volumes(items, true, ratio), VolumeModel.volumes(items, false, ratio), grouped.report(),
                populationReport, lines, totals);
    }

    private static List<Subject> distinctTranslations(List<EstimateItem> items, BigDecimal ratio) {
        Map<String, Subject> distinct = new LinkedHashMap<>();
        for (EstimateItem item : items) {
            if (item.route() == Route.PROVIDER) {
                Quantity output = VolumeModel.output(item, ratio);
                distinct.putIfAbsent(item.effectiveInputId(), new Subject(item, output, output));
            }
        }
        return List.copyOf(distinct.values());
    }

    private static List<Subject> verificationSubjects(List<EstimateItem> items, BigDecimal ratio,
            Map<String, Long> blocked) {
        Map<String, Subject> distinct = new LinkedHashMap<>();
        Set<String> blockedKeys = new LinkedHashSet<>();
        for (EstimateItem item : items) {
            if (item.route() == Route.UNMATCHED) {
                continue;
            }
            String key = item.route() == Route.PROVIDER ? "P\u0000" + item.effectiveInputId()
                    : "M\u0000" + item.unitId() + "\u0000" + item.reusedForm();
            if (item.verificationBlockedReason() != null) {
                if (blockedKeys.add(key)) {
                    blocked.merge(item.verificationBlockedReason(), 1L, Long::sum);
                }
                continue;
            }
            Quantity output = VolumeModel.output(item, ratio);
            Quantity candidate = item.route() == Route.PROVIDER ? output
                    : Quantity.of(Text.codePoints(item.reusedForm()));
            distinct.putIfAbsent(key, new Subject(item, candidate, output));
        }
        return List.copyOf(distinct.values());
    }



    static List<String> missingBatching(EstimateProfile profile) {
        if (profile == null) {
            return List.of(NO_PROFILE);
        }
        List<String> missing = new ArrayList<>();
        if (profile.batching().maxItemsPerRequest() == null) {
            missing.add(MISSING_BATCHING + "maxItemsPerRequest");
        }
        if (profile.batching().maxCodePointsPerRequest() == null) {
            missing.add(MISSING_BATCHING + "maxCodePointsPerRequest");
        }
        return missing;
    }

    /** Builds the lines of one scenario. */
    private static final class LineFactory {

        private final EstimateProfile profile;
        private final List<Subject> translations;
        private final RequestGrouper requests;
        private final List<Subject> subjects;
        private final Map<String, Long> blocked;

        LineFactory(EstimateProfile profile, List<Subject> translations, RequestGrouper requests, List<Subject> subjects,
                Map<String, Long> blocked) {
            this.profile = profile;
            this.translations = translations;
            this.requests = requests;
            this.subjects = subjects;
            this.blocked = blocked;
        }

        List<CostLine> scenario(String scenario, VerificationPopulation.Counts counts) {
            List<CostLine> lines = new ArrayList<>(4);
            lines.add(translation(scenario));
            lines.add(sampled(scenario, VERIFICATION, RoleName.VERIFICATION, verifiedCount(counts)));
            Quantity attempts = attemptCount(counts);
            lines.add(sampled(scenario, REPAIR, RoleName.REPAIR, attempts));
            lines.add(sampled(scenario, REPAIR_VERIFICATION, RoleName.VERIFICATION, attempts));
            return lines;
        }

        private CostLine translation(String scenario) {
            long count = translations.size();
            if (count == 0) {
                return zero(scenario, TRANSLATION, RoleName.TRANSLATION);
            }
            Map<Component, Quantity> inputs = new EnumMap<>(Component.class);
            inputs.put(Component.SOURCE, sum(translations, s -> Quantity.of(s.item().sourceCodePoints())));
            inputs.put(Component.CONTEXT, requests.contextPerRequest());
            inputs.put(Component.GLOSSARY, sum(translations, s -> Quantity.of(s.item().glossaryCodePoints())));
            inputs.put(Component.HINTS, sum(translations, s -> Quantity.of(s.item().hintCodePoints())));
            Quantity output = sum(translations, Subject::output);
            return Pricing.line(profile, new Pricing.Line(scenario, TRANSLATION, RoleName.TRANSLATION, count, 0,
                    Map.of(), inputs, output, requests.requests(), false));
        }

        private CostLine sampled(String scenario, String operation, RoleName role, Quantity count) {
            long population = subjects.size();
            if (!VERIFICATION.equals(operation) && repairDisabled()) {
                // Precedence 1: maxRepairAttempts 0 removes every repair operation by configuration, so no
                // operation exists that rights could block.
                return zero(scenario, operation, role);
            }
            if (population == 0) {
                return blocked.isEmpty() ? zero(scenario, operation, role)
                        : new CostLine(scenario, operation, role, CostLine.State.BLOCKED_BY_RIGHTS, null, null,
                                List.copyOf(blocked.keySet()), 0L, blockedTotal(), blocked, null);
            }
            if (count.known() && count.value() == 0) {
                return zero(scenario, operation, role);
            }
            if (profile == null || !count.known()) {
                List<String> reasons = profile == null ? List.of(NO_PROFILE) : count.reasons();
                return new CostLine(scenario, operation, role, CostLine.State.UNKNOWN, currencyOf(role), null,
                        reasons, null, blockedTotal(), blocked, null);
            }
            long c = count.value();
            Map<Component, Quantity> inputs = new EnumMap<>(Component.class);
            boolean repaired = REPAIR_VERIFICATION.equals(operation);
            for (Component component : Component.inputsOf(role)) {
                inputs.put(component, sum(subjects, s -> component(s, component, repaired)).scaled(c, population));
            }
            boolean verification = role == RoleName.VERIFICATION;
            Quantity output = verification ? Quantity.of(0) : sum(subjects, Subject::output).scaled(c, population);
            Quantity input = inputs.values().stream().reduce(Quantity.of(0), Quantity::plus);
            return Pricing.line(profile, new Pricing.Line(scenario, operation, role, c, blockedTotal(), blocked,
                    inputs, output, sampledRequests(c, input), verification));
        }

        private Quantity sampledRequests(long count, Quantity inputCodePoints) {
            List<String> missing = missingBatching(profile);
            if (!missing.isEmpty()) {
                return new Quantity(null, missing);
            }
            if (!inputCodePoints.known()) {
                return inputCodePoints;
            }
            long byItems = Math.ceilDiv(count, profile.batching().maxItemsPerRequest());
            long byCodePoints = Math.ceilDiv(inputCodePoints.value(), profile.batching().maxCodePointsPerRequest());
            return Quantity.of(Math.max(byItems, byCodePoints));
        }

        /** A component of one subject; a repair verification receives the repaired output as candidate. */
        private static Quantity component(Subject subject, Component component, boolean repaired) {
            EstimateItem item = subject.item();
            return switch (component) {
                case SOURCE -> Quantity.of(item.sourceCodePoints());
                case CONTEXT -> Quantity.of(item.contextCodePoints());
                case GLOSSARY -> Quantity.of(item.glossaryCodePoints());
                case HINTS -> Quantity.of(item.hintCodePoints());
                case CANDIDATE -> repaired ? subject.output() : subject.candidate();
            };
        }

        private Quantity verifiedCount(VerificationPopulation.Counts counts) {
            return counts.verified() != null ? Quantity.of(counts.verified())
                    : Quantity.unknown(MISSING_ASSUMPTION + "highRiskShare");
        }

        private Quantity attemptCount(VerificationPopulation.Counts counts) {
            if (counts.attempts() != null) {
                return Quantity.of(counts.attempts());
            }
            List<String> reasons = new ArrayList<>();
            if (counts.verified() == null) {
                reasons.add(MISSING_ASSUMPTION + "highRiskShare");
            }
            EstimateProfile.Assumptions a = profile == null ? null : profile.assumptions();
            if (counts.repaired() == null && (a == null || a.repairShare() == null)) {
                reasons.add(MISSING_ASSUMPTION + "repairShare");
            }
            if (a == null || a.maxRepairAttempts() == null) {
                reasons.add(MISSING_ASSUMPTION + "maxRepairAttempts");
            }
            return new Quantity(null, reasons);
        }

        private boolean repairDisabled() {
            Integer attempts = profile == null ? null : profile.assumptions().maxRepairAttempts();
            return attempts != null && attempts == 0;
        }

        private long blockedTotal() {
            return blocked.values().stream().mapToLong(Long::longValue).sum();
        }

        private String currencyOf(RoleName role) {
            EstimateProfile.Role r = profile == null ? null : profile.role(role);
            return r == null || r.price() == null ? null : r.price().currency();
        }

        private static CostLine zero(String scenario, String operation, RoleName role) {
            return new CostLine(scenario, operation, role, CostLine.State.ZERO_NO_OPERATIONS, null, null, List.of(),
                    0L, 0, Map.of(), null);
        }

        private static Quantity sum(List<Subject> subjects, java.util.function.Function<Subject, Quantity> value) {
            Quantity total = Quantity.of(0);
            for (Subject subject : subjects) {
                total = total.plus(value.apply(subject));
            }
            return total;
        }
    }
}
