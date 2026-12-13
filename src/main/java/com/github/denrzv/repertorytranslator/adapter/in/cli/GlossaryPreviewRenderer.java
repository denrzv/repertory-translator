package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.planning.GlossaryPreviewService;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Renders a glossary change preview as text, one JSON document or one JSON object per affected row. */
final class GlossaryPreviewRenderer {

    private static final String NL = System.lineSeparator();
    private static final String SNAPSHOT = "snapshot";
    private static final String PLAN_ID = "planId";
    private static final String NATIVE_ID = "nativeId";

    private GlossaryPreviewRenderer() {
    }

    static String render(GlossaryPreviewService.Preview preview, boolean json, boolean jsonl) {
        if (jsonl) {
            StringBuilder lines = new StringBuilder();
            preview.rows().forEach(r -> lines.append(Json.write(row(r))));
            return lines.toString();
        }
        return json ? Json.write(document(preview)) : text(preview);
    }

    private static ObjectNode document(GlossaryPreviewService.Preview p) {
        ObjectNode node = Json.object();
        node.put("preview", true);
        node.put("change", p.change());
        node.put("entryId", p.entryId());
        node.put("sourceLanguage", p.sourceLanguage());
        node.put("targetLanguage", p.targetLanguage());
        node.put("readVersion", p.readVersion());
        node.put("wouldCreateVersion", p.wouldCreateVersion());
        node.put("scope", p.allScopes() ? "ALL_SCOPES" : "DEFAULT");
        ArrayNode snapshots = node.putArray("snapshots");
        for (GlossaryPreviewService.SnapshotCounts s : p.snapshots()) {
            ObjectNode n = snapshots.addObject();
            n.put(SNAPSHOT, s.snapshotRef());
            n.put("dataset", s.dataset());
            n.put("affectedGaps", s.gaps());
            n.put("affectedSupplied", s.supplied());
        }
        ArrayNode plans = node.putArray("plans");
        for (GlossaryPreviewService.AffectedPlan plan : p.plans()) {
            ObjectNode n = plans.addObject();
            n.put(PLAN_ID, plan.planId());
            n.put("pinnedGlossaryVersion", plan.pinnedGlossaryVersion());
            n.put("versionsBehind", plan.versionsBehind());
            n.put("affectedItems", plan.affectedItems());
        }
        ArrayNode notices = node.putArray("notices");
        p.notices().forEach(notices::add);
        return node;
    }

    private static ObjectNode row(GlossaryPreviewService.AffectedRow r) {
        ObjectNode node = Json.object();
        node.put(SNAPSHOT, r.snapshotRef());
        node.put("rowKey", r.rowKey());
        switch (r.nativeId()) {
            case TypedValue.Int(long number) -> node.put(NATIVE_ID, number);
            case TypedValue.Text(String text) -> node.put(NATIVE_ID, text);
            case TypedValue.Null ignored -> node.putNull(NATIVE_ID);
        }
        node.put("labelState", r.labelState());
        return node;
    }

    private static String text(GlossaryPreviewService.Preview p) {
        StringBuilder out = new StringBuilder("Glossary preview (nothing was stored): ").append(p.change())
                .append(p.entryId() == null ? "" : " " + p.entryId()).append(NL);
        out.append("Glossary version read: ").append(p.readVersion()).append("; the change would create version ")
                .append(p.wouldCreateVersion()).append(NL);
        long gaps = p.snapshots().stream().mapToLong(GlossaryPreviewService.SnapshotCounts::gaps).sum();
        long supplied = p.snapshots().stream().mapToLong(GlossaryPreviewService.SnapshotCounts::supplied).sum();
        out.append("Affected rows: ").append(gaps).append(" gaps, ").append(supplied).append(" supplied").append(NL);
        for (GlossaryPreviewService.SnapshotCounts s : p.snapshots()) {
            out.append("  ").append(s.snapshotRef()).append(": ").append(s.gaps()).append(" gaps, ")
                    .append(s.supplied()).append(" supplied").append(NL);
        }
        out.append("Affected plans: ").append(p.plans().size()).append(NL);
        for (GlossaryPreviewService.AffectedPlan plan : p.plans()) {
            out.append("  plan ").append(plan.planId()).append(": pinned glossary version ")
                    .append(plan.pinnedGlossaryVersion()).append(", versions behind ").append(plan.versionsBehind())
                    .append(", affected items ").append(plan.affectedItems()).append(NL);
        }
        out.append("Notices: ").append(String.join(" ", p.notices())).append(NL);
        return out.toString();
    }
}
