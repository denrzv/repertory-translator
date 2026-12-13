package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.domain.memory.MatchForm;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.util.Map;
import java.util.TreeMap;

/**
 * The SHA-256 of an item's canonical memory lookup result: the {@code canon-v1} encoding of the decision, tier,
 * every form (normalized and verbatim text, support, support by class, evidence IDs and source datasets), the
 * excluded count, the policy cap and the dependencies, with the policy version of each source dataset. It covers
 * the fields {@code memory lookup --jsonl} prints for the row and is reproducible at the pinned revision.
 */
final class LookupDigest {

    static final String VERSION = "tp-lookup-v1";

    private LookupDigest() {
    }

    static String of(MatchResult result, Map<String, Integer> policies) {
        CanonicalEncoder e = CanonicalEncoder.sha256().list(8).text(VERSION).text(result.decision().name())
                .text(result.tier() == null ? null : result.tier().name()).list(result.forms().size());
        for (MatchForm form : result.forms()) {
            e.list(6).text(form.normalized()).text(form.text()).integer(form.support());
            Map<UpstreamClass, Integer> byClass = new TreeMap<>(form.supportByClass());
            e.list(byClass.size());
            byClass.forEach((k, v) -> e.list(2).text(k.name()).integer(v));
            e.textList(form.evidenceIds()).textList(form.sourceDatasets());
        }
        e.integer(result.excluded()).text(Boolean.toString(result.cappedByPolicy())).textList(result.dependencies());
        Map<String, Integer> sorted = new TreeMap<>(policies);
        e.list(sorted.size());
        sorted.forEach((k, v) -> e.list(2).text(k).integer(v));
        return e.hexDigest();
    }
}
