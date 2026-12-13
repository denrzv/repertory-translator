package com.github.denrzv.repertorytranslator.domain.estimate;

import com.github.denrzv.repertorytranslator.domain.planning.Route;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Code-point components (design D6): {@code SOURCE}, {@code CONTEXT}, {@code GLOSSARY} and {@code HINTS} once per
 * distinct effective input, context once per request group, and the expected {@code OUTPUT}
 * {@code ceil(SOURCE × outputCodePointRatio)}, unknown without the ratio.
 */
final class VolumeModel {

    private VolumeModel() {
    }

    static Quantity output(EstimateItem item, BigDecimal ratio) {
        if (ratio == null) {
            return Quantity.unknown(Estimator.OUTPUT_RATIO);
        }
        return Quantity.of(VerificationPopulation.ceil(ratio.multiply(BigDecimal.valueOf(item.sourceCodePoints()))));
    }

    static Estimate.Volumes volumes(List<EstimateItem> items, boolean providerOnly, BigDecimal ratio) {
        Set<String> units = new LinkedHashSet<>();
        Map<String, EstimateItem> inputs = new LinkedHashMap<>();
        Map<List<String>, Long> groups = new LinkedHashMap<>();
        long count = 0;
        long excluded = 0;
        for (EstimateItem item : items) {
            if (providerOnly && item.route() != Route.PROVIDER) {
                continue;
            }
            count++;
            excluded += item.hintsExcluded();
            units.add(item.unitId());
            if (inputs.putIfAbsent(item.effectiveInputId(), item) == null) {
                groups.putIfAbsent(item.context(), item.contextCodePoints());
            }
        }
        long source = 0;
        long glossary = 0;
        long hints = 0;
        Quantity output = Quantity.of(0);
        for (EstimateItem item : inputs.values()) {
            source = Math.addExact(source, item.sourceCodePoints());
            glossary = Math.addExact(glossary, item.glossaryCodePoints());
            hints = Math.addExact(hints, item.hintCodePoints());
            output = output.plus(output(item, ratio));
        }
        long context = groups.values().stream().reduce(0L, Math::addExact);
        return new Estimate.Volumes(count, units.size(), inputs.size(), source, context, glossary, hints, excluded,
                output.value());
    }
}
