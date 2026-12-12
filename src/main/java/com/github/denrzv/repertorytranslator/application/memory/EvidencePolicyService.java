package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.application.WorkspaceMutation;
import com.github.denrzv.repertorytranslator.application.coverage.SnapshotSelection;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.memory.EvidencePolicy;
import com.github.denrzv.repertorytranslator.domain.memory.PolicyCap;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Appends evidence policy versions (design D9) and lists them. A new version copies the dataset's current caps,
 * or the defaults, and overrides the given classes. Versions are never edited or deleted.
 */
public final class EvidencePolicyService {

    private final WorkspaceMutation mutation;
    private final MemoryStorage storage;

    public EvidencePolicyService(WorkspaceMutation mutation, MemoryStorage storage) {
        this.mutation = mutation;
        this.storage = storage;
    }

    /** {@code repertory memory policy set}. */
    public record SetRequest(String datasetId, List<String> caps, String reason, Path workspace) {
    }

    public PolicyVersion set(SetRequest request) {
        DatasetId dataset = SnapshotSelection.dataset(request.datasetId());
        Map<UpstreamClass, PolicyCap> caps;
        try {
            caps = EvidencePolicy.parseCaps(request.caps() == null ? List.of() : request.caps());
        } catch (IllegalArgumentException e) {
            throw new InvalidRequest(e.getMessage(), e);
        }
        if (caps.isEmpty()) {
            throw new InvalidRequest("give at least one --cap <class>=<none|suggestion|hint>");
        }
        if (Text.isBlank(request.reason())) {
            throw new InvalidRequest("give a non-blank --reason");
        }
        return mutation.run(WorkspaceMutation.Target.existing(request.workspace()), storage::openForWrite,
                MemoryStore::recoverAbandonedWork, (store, lock) -> {
                    EvidencePolicy current = current(store.policies(store.latestPublishedRevision()), dataset);
                    long revision = store.appendPolicy(dataset, current.with(caps), request.reason());
                    return store.policies(revision).stream().filter(v -> v.dataset().equals(dataset))
                            .reduce((a, b) -> b).orElseThrow();
                });
    }

    /** {@code repertory memory policy list}: every version at the latest revision, by dataset and version. */
    public List<PolicyVersion> list(Path workspace) {
        try (MemoryQueries queries = storage.openForMemoryRead(workspace)) {
            return queries.policies(queries.latestPublishedRevision());
        }
    }

    private static EvidencePolicy current(List<PolicyVersion> versions, DatasetId dataset) {
        return versions.stream().filter(v -> v.dataset().equals(dataset)).reduce((a, b) -> b)
                .map(PolicyVersion::policy).orElse(EvidencePolicy.DEFAULT);
    }
}
