package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.util.List;

/**
 * Rule {@code tp-ctx-v1}: the item context hash over the unit, the effective input, the applicable entry IDs, the
 * memory decision and tier, the lookup-result digest and the eligibility values. A later executor compares it to
 * decide whether an item is stale.
 */
public final class ContextHash {

    public static final String VERSION = "tp-ctx-v1";

    private ContextHash() {
    }

    public static String of(String unitId, String effectiveInputId, List<String> entryIds, String decision,
            String tier, String lookupDigest, DispatchEligibility.Values eligibility) {
        CanonicalEncoder encoder = CanonicalEncoder.sha256().list(10).text(VERSION).text(unitId)
                .text(effectiveInputId);
        encoder.textList(entryIds.stream().sorted(CodePointOrder.TEXT).toList());
        return encoder.text(decision).text(tier).text(lookupDigest).text(eligibility.localApply())
                .text(eligibility.remoteTranslation()).text(eligibility.remoteVerification()).hexDigest();
    }
}
