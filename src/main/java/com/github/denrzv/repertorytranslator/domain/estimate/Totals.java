package com.github.denrzv.repertorytranslator.domain.estimate;

import com.github.denrzv.repertorytranslator.domain.planning.CodePointOrder;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Per-currency totals of one scenario, with the workload coverage. */
final class Totals {

    private Totals() {
    }

    static Estimate.ScenarioTotal of(String scenario, List<CostLine> lines, Map<String, Long> blocked) {
        Map<String, BigDecimal> sums = new TreeMap<>(CodePointOrder.TEXT);
        Map<String, Boolean> known = new TreeMap<>(CodePointOrder.TEXT);
        List<String> reasons = new ArrayList<>();
        boolean unknownCurrency = false;
        boolean unknown = false;
        for (CostLine line : lines) {
            if (!line.scenario().equals(scenario)) {
                continue;
            }
            if (line.currency() != null) {
                sums.putIfAbsent(line.currency(), BigDecimal.ZERO.setScale(Money.SCALE));
                known.putIfAbsent(line.currency(), true);
            }
            if (line.state() == CostLine.State.KNOWN) {
                sums.merge(line.currency(), line.cost().amount(), BigDecimal::add);
            } else if (line.state() == CostLine.State.UNKNOWN) {
                unknown = true;
                line.reasons().stream().filter(r -> !reasons.contains(r)).forEach(reasons::add);
                if (line.currency() == null) {
                    unknownCurrency = true;
                } else {
                    known.put(line.currency(), false);
                }
            }
        }
        List<Estimate.CurrencyTotal> currencies = new ArrayList<>();
        boolean everyUnknown = unknownCurrency;
        sums.forEach((currency, sum) -> currencies.add(new Estimate.CurrencyTotal(currency,
                known.get(currency) && !everyUnknown, sum)));
        String coverage = blocked.isEmpty() ? Estimate.COMPLETE : Estimate.PARTIAL;
        return new Estimate.ScenarioTotal(scenario, currencies, unknown, reasons, coverage, blocked);
    }
}
