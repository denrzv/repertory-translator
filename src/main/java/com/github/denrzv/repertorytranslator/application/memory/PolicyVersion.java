package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.domain.memory.EvidencePolicy;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;

/** One appended evidence policy version of a dataset. */
public record PolicyVersion(DatasetId dataset, int version, long revision, EvidencePolicy policy, String reason,
        String createdAt) {
}
