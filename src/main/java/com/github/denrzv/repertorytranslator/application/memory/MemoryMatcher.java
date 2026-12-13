package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.domain.memory.ContextKeys;
import com.github.denrzv.repertorytranslator.domain.memory.EvidencePolicy;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceStatus;
import com.github.denrzv.repertorytranslator.domain.memory.MatchEvidence;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResolver;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.memory.MatchTarget;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Resolves target rows against memory at one pinned revision R (design D5). Evidence is fetched by key hash and
 * cached for the lookup, which is valid because nothing at or before R can change. Each entry receives the
 * policy of its own source dataset in force at R. A status override replaces the effective status of chosen
 * entries, for previews. The snapshot and recorded external-processing right of every fetched entry are kept, so
 * a planner can check each transmitted form against the rights of its own source.
 */
public final class MemoryMatcher {

    /** The policy version reported for a dataset without a stored policy. */
    static final int DEFAULT_POLICY = 0;

    private final MemoryQueries queries;
    private final long revision;
    private final Map<String, EvidenceStatus> overrides;
    private final Map<DatasetId, PolicyVersion> policies = new HashMap<>();
    private final MatchResolver resolver;
    private final Map<String, List<MatchEvidence>> byHash = new HashMap<>();
    private final Map<String, Integer> applied = new TreeMap<>();
    private final Map<String, EvidenceSource> sources = new HashMap<>();

    /** The snapshot an evidence entry comes from and the external-processing right recorded with it. */
    public record EvidenceSource(String snapshotRef, RightsDecision externalProcessing) {
    }

    /** A target row with its snapshot, dataset and source language. */
    public record Target(String snapshotRef, DatasetId dataset, String sourceLanguage, SourceRow row) {

        ContextKeys keys() {
            return ContextKeys.of(sourceLanguage, row.kind(),
                    row.kind() == PathKind.RESOLVED ? row.ancestors() : List.of(), row.sourceText());
        }
    }

    /** A matcher at revision R without status overrides. */
    public MemoryMatcher(MemoryQueries queries, long revision) {
        this(queries, revision, Map.of());
    }

    MemoryMatcher(MemoryQueries queries, long revision, Map<String, EvidenceStatus> overrides) {
        this.queries = queries;
        this.revision = revision;
        this.overrides = Map.copyOf(overrides);
        for (PolicyVersion version : queries.policies(revision)) {
            policies.merge(version.dataset(), version, (a, b) -> a.version() >= b.version() ? a : b);
        }
        this.resolver = new MatchResolver(this::policy);
    }

    /** Resolves targets in order. */
    public List<MatchResult> match(List<Target> targets) {
        List<ContextKeys> keys = targets.stream().map(Target::keys).toList();
        fetch(keys);
        List<MatchResult> results = new ArrayList<>(targets.size());
        for (int i = 0; i < targets.size(); i++) {
            Target target = targets.get(i);
            MatchTarget matchTarget = new MatchTarget(target.dataset(),
                    new MatchEvidence.Source(target.snapshotRef(), target.row().rowKey(), target.sourceLanguage(),
                            BuildMemoryService.TARGET_LANGUAGE),
                    target.row().quarantined(), keys.get(i));
            Map<String, MatchEvidence> candidates = new LinkedHashMap<>();
            keys.get(i).keys().values().forEach(h -> byHash.getOrDefault(h, List.of())
                    .forEach(e -> candidates.putIfAbsent(e.evidenceId(), e)));
            candidates.values().forEach(e -> applied.putIfAbsent(e.dataset().value(), policyVersion(e.dataset())));
            results.add(resolver.resolve(matchTarget, List.copyOf(candidates.values())));
        }
        return results;
    }

    /** The source of an evidence entry fetched by an earlier {@link #match(List)}, or null. */
    public EvidenceSource source(String evidenceId) {
        return sources.get(evidenceId);
    }

    /** The policy version in force at R for a dataset, or {@link #DEFAULT_POLICY}. */
    public int policyVersion(DatasetId dataset) {
        PolicyVersion version = policies.get(dataset);
        return version == null ? DEFAULT_POLICY : version.version();
    }

    /** The policy version applied to each source dataset whose evidence was considered, by dataset ID. */
    Map<String, Integer> appliedPolicies() {
        return Map.copyOf(applied);
    }

    private EvidencePolicy policy(DatasetId dataset) {
        PolicyVersion version = policies.get(dataset);
        return version == null ? EvidencePolicy.DEFAULT : version.policy();
    }

    private void fetch(List<ContextKeys> keys) {
        Set<String> missing = new LinkedHashSet<>();
        keys.forEach(k -> k.keys().values().stream().filter(h -> !byHash.containsKey(h)).forEach(missing::add));
        if (missing.isEmpty()) {
            return;
        }
        missing.forEach(h -> byHash.put(h, new ArrayList<>()));
        for (StoredEvidence stored : queries.evidenceByKeys(missing, revision)) {
            MatchEvidence evidence = stored.toMatch(overrides.get(stored.id()));
            sources.putIfAbsent(stored.id(), new EvidenceSource(stored.evidence().location().snapshotRef(),
                    stored.evidence().rights().externalProcessing()));
            stored.keys().keys().values().stream().filter(missing::contains)
                    .forEach(h -> byHash.get(h).add(evidence));
        }
    }
}
