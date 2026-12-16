package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.estimate.Budget;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import com.github.denrzv.repertorytranslator.domain.planning.FlatStrategy;
import com.github.denrzv.repertorytranslator.domain.planning.Mode;
import com.github.denrzv.repertorytranslator.domain.planning.PlanSelection;
import com.github.denrzv.repertorytranslator.domain.planning.Priority;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import java.util.ArrayList;
import java.util.List;

/** Every input of a plan, resolved and validated before any row is read (design D2, step 1). */
record PlanInputs(SnapshotInfo snapshot, PlanSelection selection, Mode mode, boolean memoryOnly, Priority priority,
        int rankBatchSize, long memoryRevision, int glossaryVersion, List<GlossaryEntry> activeEntries,
        ProfileReader.LoadedProfile profile, Budget budget, FlatStrategy flatStrategy) {

    /** M3 always plans into Russian. */
    static final String TARGET_LANGUAGE = "ru";

    PlanInputs {
        activeEntries = List.copyOf(activeEntries);
    }

    String snapshotRef() {
        return snapshot.ref().toString();
    }

    String sourceLanguage() {
        return snapshot.source().sourceLanguage();
    }

    /** Whether the target snapshot's recorded external-processing right is {@code PERMITTED}. */
    boolean snapshotPermitted() {
        return snapshot.registration().rights().externalProcessing() == RightsDecision.PERMITTED;
    }

    /** Every rule version this plan depends on, including {@code tp-flat-seg-v1} for segments plans. */
    List<String> planRules() {
        if (flatStrategy != FlatStrategy.SEGMENTS) {
            return PlanComputation.RULES;
        }
        List<String> rules = new ArrayList<>(PlanComputation.RULES);
        rules.add(PlanComputation.FLAT_SEGMENT_RULE);
        return List.copyOf(rules);
    }
}
