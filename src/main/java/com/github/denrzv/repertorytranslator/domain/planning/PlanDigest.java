package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Rule {@code tp-id-v1}: the plan digest over the canonical definition (ordered named fields, each a list of
 * texts) and the ordered item tuples.
 */
public final class PlanDigest {

    public static final String VERSION = "tp-id-v1";

    /** One digested item. */
    public record ItemKey(String rowKey, Route route, String unitId, String effectiveInputId,
            String remoteTranslation, String remoteVerification, String contextHash, int round, int credit) {

        public ItemKey {
            Objects.requireNonNull(rowKey, "rowKey");
            Objects.requireNonNull(route, "route");
        }

        List<String> texts() {
            return List.of(rowKey, route.name(), unitId, effectiveInputId, remoteTranslation, remoteVerification,
                    contextHash, Integer.toString(round), Integer.toString(credit));
        }
    }

    private PlanDigest() {
    }

    /** @param definition the canonical definition, in its fixed field order */
    public static String of(Map<String, List<String>> definition, List<ItemKey> items) {
        CanonicalEncoder encoder = CanonicalEncoder.sha256().list(3).text(VERSION).list(definition.size());
        definition.forEach((name, values) -> encoder.list(2).text(name).textList(values));
        encoder.list(items.size());
        items.forEach(item -> encoder.textList(item.texts()));
        return encoder.hexDigest();
    }
}
