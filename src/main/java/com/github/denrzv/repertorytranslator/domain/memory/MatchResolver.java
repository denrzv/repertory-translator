package com.github.denrzv.repertorytranslator.domain.memory;

import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Resolves one row against candidate evidence (design D5, D9). Scope, language, self-exclusion, status,
 * quarantine, tier and conflict rules apply first; evidence policy caps apply last and only restrict.
 */
public final class MatchResolver {

    /** The chapter and parent agreement rule version. */
    public static final String AGREEMENT_RULE = "agree-v1";
    private static final int AGREEMENT_SUPPORT = 2;

    private final Function<DatasetId, EvidencePolicy> policies;

    /** @param policies the evidence policy of each source dataset at the revision being read */
    public MatchResolver(Function<DatasetId, EvidencePolicy> policies) {
        this.policies = policies;
    }

    public MatchResult resolve(MatchTarget target, List<MatchEvidence> candidates) {
        if (target.quarantined()) {
            return MatchResult.of(ReuseDecision.QUARANTINED);
        }
        List<MatchEvidence> permitted = candidates.stream().filter(e -> permitted(target, e)).toList();
        Set<String> excluded = new HashSet<>();
        for (KeyKind tier : KeyKind.values()) {
            Optional<String> key = target.keys().get(tier);
            if (key.isEmpty()) {
                continue;
            }
            List<MatchEvidence> atTier = permitted.stream()
                    .filter(e -> e.keys().get(tier).filter(key.get()::equals).isPresent()).toList();
            List<MatchEvidence> active = atTier.stream().filter(e -> e.status().usable()).toList();
            int excludedAtTier = (int) atTier.stream().filter(e -> !e.status().usable()).count();
            atTier.stream().filter(e -> !e.status().usable()).forEach(e -> excluded.add(e.evidenceId()));
            if (!active.isEmpty()) {
                return decide(tier, active, excludedAtTier, excluded.size());
            }
        }
        return new MatchResult(ReuseDecision.NO_MATCH, null, List.of(), excluded.size(), false, List.of());
    }

    private static boolean permitted(MatchTarget target, MatchEvidence evidence) {
        MatchEvidence.Source own = target.source();
        MatchEvidence.Source source = evidence.source();
        boolean self = own.snapshotRef().equals(source.snapshotRef()) && own.rowKey().equals(source.rowKey());
        return !self && evidence.scope().permits(target.dataset())
                && own.sourceLanguage().equals(source.sourceLanguage())
                && own.targetLanguage().equals(source.targetLanguage());
    }

    private MatchResult decide(KeyKind tier, List<MatchEvidence> active, int excludedAtTier, int excluded) {
        List<MatchForm> forms = forms(active);
        List<String> dependencies = active.stream().map(MatchEvidence::evidenceId).sorted().distinct().toList();
        if (forms.size() > 1) {
            ReuseDecision decision = tier == KeyKind.TEXT ? ReuseDecision.HINT : ReuseDecision.CONFLICT;
            return new MatchResult(decision, tier, forms, excluded, false, dependencies);
        }
        ReuseDecision uncapped = singleForm(tier, active, excludedAtTier, e -> PolicyCap.NONE);
        ReuseDecision decision = singleForm(tier, active, excludedAtTier, this::cap);
        return new MatchResult(decision, tier, forms, excluded, decision != uncapped, dependencies);
    }

    private PolicyCap cap(MatchEvidence evidence) {
        return policies.apply(evidence.dataset()).cap(evidence.upstreamClass());
    }

    private static ReuseDecision singleForm(KeyKind tier, List<MatchEvidence> active, int excludedAtTier,
            Function<MatchEvidence, PolicyCap> caps) {
        boolean suggestion = active.stream().anyMatch(e -> caps.apply(e).allowsSuggestion());
        ReuseDecision fallback = suggestion ? ReuseDecision.SUGGESTION : ReuseDecision.HINT;
        return switch (tier) {
            case EXACT_PATH -> active.stream().anyMatch(e -> caps.apply(e) == PolicyCap.NONE)
                    ? ReuseDecision.REUSABLE : fallback;
            case CHAPTER_PARENT -> agrees(active, excludedAtTier, caps) ? ReuseDecision.REUSABLE : fallback;
            case PARENT -> fallback;
            case TEXT -> ReuseDecision.HINT;
        };
    }

    /** {@code agree-v1}: one form (checked by the caller), support of at least 2 over uncapped evidence. */
    private static boolean agrees(List<MatchEvidence> active, int excludedAtTier,
            Function<MatchEvidence, PolicyCap> caps) {
        long support = active.stream().filter(e -> caps.apply(e) == PolicyCap.NONE)
                .map(MatchEvidence::supportUnit).distinct().count();
        return excludedAtTier == 0 && support >= AGREEMENT_SUPPORT;
    }

    private static List<MatchForm> forms(List<MatchEvidence> active) {
        Map<String, List<MatchEvidence>> byForm = new LinkedHashMap<>();
        active.stream().sorted(Comparator.comparing(MatchEvidence::evidenceId))
                .forEach(e -> byForm.computeIfAbsent(MatchText.normalize(e.targetText()), k -> new ArrayList<>())
                        .add(e));
        List<MatchForm> forms = new ArrayList<>();
        byForm.forEach((normalized, evidence) -> forms.add(form(normalized, evidence)));
        forms.sort(Comparator.comparingInt(MatchForm::support).reversed()
                .thenComparing(MatchForm::normalized, MatchResolver::compareCodePoints));
        return forms;
    }

    private static MatchForm form(String normalized, List<MatchEvidence> evidence) {
        Map<UpstreamClass, Set<String>> units = new EnumMap<>(UpstreamClass.class);
        evidence.forEach(e -> units.computeIfAbsent(e.upstreamClass(), k -> new HashSet<>()).add(e.supportUnit()));
        Map<UpstreamClass, Integer> byClass = new TreeMap<>();
        units.forEach((k, v) -> byClass.put(k, v.size()));
        int support = (int) evidence.stream().map(MatchEvidence::supportUnit).distinct().count();
        return new MatchForm(normalized, evidence.getFirst().targetText(), support, byClass,
                evidence.stream().map(MatchEvidence::evidenceId).toList(),
                evidence.stream().map(e -> e.dataset().value()).distinct().sorted().toList());
    }

    /** Compares strings by Unicode code point, not UTF-16 unit. */
    public static int compareCodePoints(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            int ca = a.codePointAt(i);
            int cb = b.codePointAt(j);
            if (ca != cb) {
                return Integer.compare(ca, cb);
            }
            i += Character.charCount(ca);
            j += Character.charCount(cb);
        }
        return Boolean.compare(i < a.length(), j < b.length());
    }
}
