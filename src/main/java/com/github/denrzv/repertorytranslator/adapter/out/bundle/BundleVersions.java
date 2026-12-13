package com.github.denrzv.repertorytranslator.adapter.out.bundle;

import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlagger;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceId;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResolver;
import com.github.denrzv.repertorytranslator.domain.memory.MatchText;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** The rule versions a format-1 bundle declares in its header, in written order. */
final class BundleVersions {

    static final Map<String, String> HEADER;

    static {
        Map<String, String> versions = new LinkedHashMap<>();
        versions.put(BundleFields.KEY_VERSION, MatchText.VERSION);
        versions.put(BundleFields.EVIDENCE_ID_VERSION, EvidenceId.VERSION);
        versions.put(BundleFields.EVIDENCE_RULE, EvidenceFlagger.VERSION);
        versions.put(BundleFields.UPSTREAM_VERSION, UpstreamClass.VERSION);
        versions.put(BundleFields.AGREEMENT_VERSION, MatchResolver.AGREEMENT_RULE);
        HEADER = Collections.unmodifiableMap(versions);
    }

    private BundleVersions() {
    }
}
