package com.github.denrzv.repertorytranslator.application.memory;

import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

/** {@code repertory memory status}: read-only counts at the latest published revision. */
public final class MemoryStatusService {

    private final MemoryStorage storage;

    public MemoryStatusService(MemoryStorage storage) {
        this.storage = storage;
    }

    public StatusReport status(Path workspace) {
        try (MemoryQueries queries = storage.openForMemoryRead(workspace)) {
            long revision = queries.latestPublishedRevision();
            Map<String, Long> byOrigin = new TreeMap<>();
            Map<String, Long> byDataset = new TreeMap<>();
            Map<String, Long> byScope = new TreeMap<>();
            Map<String, Long> byStatus = new TreeMap<>();
            Map<String, Long> byFlag = new TreeMap<>();
            Map<String, Long> byClass = new TreeMap<>();
            long[] total = {0};
            queries.forEachEvidence(revision, stored -> {
                total[0]++;
                byOrigin.merge(stored.evidence().origin().name(), 1L, Long::sum);
                byDataset.merge(stored.evidence().location().dataset().value(), 1L, Long::sum);
                byScope.merge(stored.evidence().reuseScope().toString(), 1L, Long::sum);
                byStatus.merge(stored.status().name(), 1L, Long::sum);
                stored.autoFlags().forEach(f -> byFlag.merge(f.name(), 1L, Long::sum));
                byClass.merge(stored.evidence().upstreamClass().name(), 1L, Long::sum);
            });
            Map<String, Integer> policies = new TreeMap<>();
            queries.policies(revision).forEach(v -> policies.merge(v.dataset().value(), v.version(), Math::max));
            return new StatusReport(revision, total[0], byOrigin, byDataset, byScope, byStatus, byFlag, byClass,
                    policies);
        }
    }
}
