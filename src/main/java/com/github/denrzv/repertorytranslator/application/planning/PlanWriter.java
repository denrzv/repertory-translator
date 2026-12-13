package com.github.denrzv.repertorytranslator.application.planning;

import java.util.ArrayList;
import java.util.List;

/** Stages a computed plan, writes its items in batches and publishes it (design D8). */
final class PlanWriter {

    private PlanWriter() {
    }

    static long write(PlanStore store, ComputedPlan plan, PlanService.Rendered rendered, ReportCodec codec) {
        PlanInputs inputs = plan.inputs();
        ProfileReader.LoadedProfile profile = inputs.profile();
        PlanRecord record = new PlanRecord(plan.digest(), inputs.snapshotRef(), inputs.snapshot().ref().dataset()
                .value(), inputs.snapshot().registration().rights(), inputs.mode().name(), inputs.memoryOnly(),
                inputs.priority().name(), inputs.rankBatchSize(), inputs.sourceLanguage(), PlanInputs.TARGET_LANGUAGE,
                inputs.memoryRevision(), inputs.glossaryVersion(),
                codec.encode(new java.util.LinkedHashMap<String, Object>(plan.definition())),
                profile == null ? null : profile.sha256(), profile == null ? null : profile.canonicalJson(),
                rendered.reportJson(), plan.itemCount(), plan.dispatch().dispatchable(), plan.dispatch().reason());
        long planId = store.stage(record);
        List<ItemRecord> batch = new ArrayList<>(PlanStore.BATCH_SIZE);
        for (ComputedPlan.Ranked ranked : plan.items()) {
            batch.add(item(plan, ranked, rendered.itemJsons().get(ranked.position() - 1)));
            if (batch.size() == PlanStore.BATCH_SIZE) {
                store.writeItems(planId, batch);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            store.writeItems(planId, batch);
        }
        store.publish(planId);
        return planId;
    }

    private static ItemRecord item(ComputedPlan plan, ComputedPlan.Ranked ranked, String json) {
        PlannedItem item = ranked.item();
        return new ItemRecord(ranked.position(), plan.model().row(item.row()).rowKey(), item.unit(), item.input(),
                item.route().name(), PlanReport.labelState(plan.model().row(item.row())),
                item.result().decision().name(), ItemBinder.tier(item.result()), item.lookupDigest(), item.reuseText(),
                item.reuseEvidence(), item.entryIds(), item.hintsExcluded(), item.eligibility().localApply(),
                item.eligibility().remoteTranslation(), item.eligibility().remoteVerification(), item.contextHash(),
                ranked.rank().round(), ranked.rank().credit(), json);
    }
}
