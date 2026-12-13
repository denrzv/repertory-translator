package com.github.denrzv.repertorytranslator.domain.estimate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Prices one line with a {@code CHARACTER} or {@code TOKEN} role, collecting every missing input as a reason. */
final class Pricing {

    /** The volumes of one line before pricing. */
    record Line(String scenario, String operation, RoleName role, long operations, long excludedBlocked,
            Map<String, Long> blockedByReason, Map<Component, Quantity> inputs, Quantity output, Quantity requests,
            boolean verificationOutput) {
    }

    private Pricing() {
    }

    static CostLine line(EstimateProfile profile, Line line) {
        List<String> reasons = new ArrayList<>();
        EstimateProfile.Role role = profile == null ? null : profile.role(line.role());
        if (profile == null) {
            reasons.add(Estimator.NO_PROFILE);
        } else if (role == null) {
            reasons.add(Estimator.NO_ROLE + line.role().fieldName());
        } else if (role.price() == null) {
            reasons.add(Estimator.MISSING_ASSUMPTION + "price");
        }
        if (!reasons.isEmpty()) {
            return result(line, null, null, reasons, volume(line, null, null, null));
        }
        EstimateProfile.Price price = role.price();
        return price.unit() == PriceUnit.CHARACTER ? character(line, role, price) : token(line, role, price);
    }

    private static CostLine character(Line line, EstimateProfile.Role role, EstimateProfile.Price price) {
        List<String> reasons = new ArrayList<>();
        Set<Component> billed = role.billedComponents();
        if (billed == null) {
            reasons.add(Estimator.MISSING_ASSUMPTION + "billedComponents");
            return result(line, price.currency(), null, reasons, volume(line, null, null, null));
        }
        Quantity characters = Quantity.of(0);
        for (Component component : billed) {
            characters = characters.plus(line.inputs().getOrDefault(component, Quantity.of(0)));
        }
        if (!characters.known()) {
            return result(line, price.currency(), null, characters.reasons(), volume(line, null, null, null));
        }
        Money cost = Money.perMillion(characters.value(), price.perMillion(), price.currency());
        return result(line, price.currency(), cost, List.of(), volume(line, characters.value(), null, null));
    }

    private static CostLine token(Line line, EstimateProfile.Role role, EstimateProfile.Price price) {
        EstimateProfile.Tokens tokens = role.tokens();
        List<String> reasons = new ArrayList<>();
        if (tokens == null) {
            reasons.add(Estimator.MISSING_ASSUMPTION + "tokens");
            return result(line, price.currency(), null, reasons, volume(line, null, null, null));
        }
        missing(tokens.codePointsPerToken(), "codePointsPerToken", reasons);
        missing(tokens.requestOverheadTokens(), "requestOverheadTokens", reasons);
        missing(tokens.itemOverheadTokens(), "itemOverheadTokens", reasons);
        missing(tokens.outputTokensPerItem(), "outputTokensPerItem", reasons);
        Quantity input = line.inputs().values().stream().reduce(Quantity.of(0), Quantity::plus);
        merge(reasons, input);
        merge(reasons, line.requests());
        merge(reasons, line.output());
        if (!reasons.isEmpty()) {
            return result(line, price.currency(), null, reasons, volume(line, null, null, null));
        }
        BigDecimal perToken = tokens.codePointsPerToken();
        long inputTokens = Math.addExact(Math.addExact(ceilDiv(input.value(), perToken),
                Math.multiplyExact(tokens.requestOverheadTokens(), line.requests().value())),
                Math.multiplyExact(tokens.itemOverheadTokens(), line.operations()));
        long outputTokens = Math.addExact(Math.multiplyExact(tokens.outputTokensPerItem(), line.operations()),
                line.verificationOutput() ? 0 : ceilDiv(line.output().value(), perToken));
        // Design D6: the input and output charges are added exactly and the cost line is rounded once.
        Money cost = Money.perMillion(Money.priced(inputTokens, price.inputPerMillion())
                .add(Money.priced(outputTokens, price.outputPerMillion())), price.currency());
        return result(line, price.currency(), cost, List.of(), volume(line, null, inputTokens, outputTokens));
    }

    private static long ceilDiv(long codePoints, BigDecimal perToken) {
        return VerificationPopulation.ceil(new BigDecimal(codePoints).divide(perToken, 12,
                java.math.RoundingMode.CEILING));
    }

    private static void missing(Object value, String name, List<String> reasons) {
        if (value == null) {
            reasons.add(Estimator.MISSING_ASSUMPTION + name);
        }
    }

    private static void merge(List<String> reasons, Quantity quantity) {
        quantity.reasons().stream().filter(r -> !reasons.contains(r)).forEach(reasons::add);
    }

    private static CostLine result(Line line, String currency, Money cost, List<String> reasons,
            CostLine.Volume volume) {
        CostLine.State state = cost == null ? CostLine.State.UNKNOWN : CostLine.State.KNOWN;
        return new CostLine(line.scenario(), line.operation(), line.role(), state, currency, cost, reasons,
                line.operations(), line.excludedBlocked(), line.blockedByReason(), volume);
    }

    private static CostLine.Volume volume(Line line, Long billed, Long inputTokens, Long outputTokens) {
        Map<Component, Long> inputs = new EnumMap<>(Component.class);
        line.inputs().forEach((component, quantity) -> {
            if (quantity.known()) {
                inputs.put(component, quantity.value());
            }
        });
        Long output = line.verificationOutput() ? null : line.output().value();
        return new CostLine.Volume(inputs, output, line.requests().value(), billed, inputTokens, outputTokens);
    }
}
