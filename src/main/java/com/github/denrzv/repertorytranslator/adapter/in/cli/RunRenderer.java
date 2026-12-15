package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.execution.ReconcileService;
import com.github.denrzv.repertorytranslator.application.execution.ResumeService;
import com.github.denrzv.repertorytranslator.application.execution.RunExportService;
import com.github.denrzv.repertorytranslator.application.execution.RunOrchestrator;
import com.github.denrzv.repertorytranslator.application.execution.RunQualityService;
import com.github.denrzv.repertorytranslator.application.execution.RunStatusService;
import com.github.denrzv.repertorytranslator.domain.accounting.BudgetReservationView;
import com.github.denrzv.repertorytranslator.domain.accounting.UnresolvedCharge;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemKind;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.quality.QualityFlag;
import java.util.List;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Renders minimal run start, resume, status, reconcile, export and quality results. */
final class RunRenderer {

    private static final String NL = System.lineSeparator();
    private static final String BY_KIND_LABEL = "Work items by kind";
    private static final String BY_STATE_LABEL = "Work items by state";

    private RunRenderer() {
    }

    static String startJson(ResumeService.StartedRun result, ProviderName provider) {
        ObjectNode root = Json.object();
        root.put("runId", result.started().runId());
        root.put("planId", result.started().planId());
        root.put("planDigest", result.started().planDigest());
        root.put("provider", provider.id());
        root.put("state", result.report().state().name());
        root.put("reservationId", result.started().reservationId());
        root.put("workItems", result.started().workItemCount());
        root.put("scheduledPlanItems", result.started().scheduledPlanItems());
        root.put("dispatched", result.report().dispatched());
        root.put("succeeded", result.report().succeeded());
        root.put("failed", result.report().failed());
        root.put("unresolved", result.report().unresolved());
        return Json.write(root);
    }

    static String startText(ResumeService.StartedRun result, ProviderName provider) {
        return "Run " + result.started().runId() + ": " + result.report().state().name() + " ("
                + provider.id() + ")" + NL + "Plan: " + result.started().planId() + "; work items: "
                + result.started().workItemCount() + "; scheduled plan items: "
                + result.started().scheduledPlanItems() + NL + "Dispatched: " + result.report().dispatched()
                + ", succeeded: " + result.report().succeeded() + ", failed: " + result.report().failed()
                + ", unresolved: " + result.report().unresolved() + NL;
    }

    static String resumeJson(RunOrchestrator.ExecutionReport report) {
        ObjectNode root = Json.object();
        root.put("runId", report.runId());
        root.put("state", report.state().name());
        root.put("dispatched", report.dispatched());
        root.put("succeeded", report.succeeded());
        root.put("failed", report.failed());
        root.put("unresolved", report.unresolved());
        return Json.write(root);
    }

    static String resumeText(RunOrchestrator.ExecutionReport report) {
        return "Run " + report.runId() + ": " + report.state().name() + NL + "Dispatched: "
                + report.dispatched() + ", succeeded: " + report.succeeded() + ", failed: " + report.failed()
                + ", unresolved: " + report.unresolved() + NL;
    }

    static String statusJson(RunStatusService.Status status) {
        ObjectNode root = Json.object();
        root.put("runId", status.runId());
        root.put("planId", status.planId());
        root.put("planDigest", status.planDigest());
        root.put("provider", status.provider().id());
        root.put("state", status.state().name());
        root.put("scheduledPlanItems", status.scheduledPlanItems());
        root.put("candidates", status.candidateCount());
        root.set("workItems", workItems(status));
        BudgetReservationView reservation = status.reservation();
        if (reservation == null) {
            root.putNull("reservation");
        } else {
            ObjectNode node = root.putObject("reservation");
            node.put("reservationId", reservation.reservationId());
            node.put("currency", reservation.budget().currency());
            node.put("budget", reservation.budget().text());
            node.put("available", reservation.available().text());
            node.put("outstanding", reservation.outstanding().text());
            node.put("settled", reservation.settled().text());
            node.put("unresolved", reservation.unresolved().text());
        }
        ArrayNode charges = root.putArray("unresolvedCharges");
        for (UnresolvedCharge charge : status.unresolvedCharges()) {
            ObjectNode node = charges.addObject();
            node.put("attempt", RunOrchestrator.formatAttempt(charge.attemptRef()));
            node.put("runId", charge.attemptRef().runId());
            node.put("position", charge.attemptRef().workItemPosition());
            node.put("sequence", charge.attemptRef().sequence());
            node.put("operation", charge.attemptRef().operation().name());
            node.put("requestId", charge.requestId());
            nullable(node, "providerRequestId", charge.providerRequestId());
            nullable(node, "traceId", charge.traceId());
            node.put("amount", charge.amount().text());
            node.put("currency", charge.amount().currency());
        }
        return Json.write(root);
    }

    private static ObjectNode workItems(RunStatusService.Status status) {
        ObjectNode work = Json.object();
        work.put("total", status.workItems());
        ObjectNode byKind = work.putObject("byKind");
        for (WorkItemKind kind : WorkItemKind.values()) {
            byKind.put(kind.name(), status.byKind().getOrDefault(kind.name(), 0));
        }
        ObjectNode byState = work.putObject("byState");
        for (WorkItemState state : WorkItemState.values()) {
            byState.put(state.name(), status.byState().getOrDefault(state.name(), 0));
        }
        ArrayNode failures = work.putArray("failures");
        for (RunStatusService.Failure failure : status.failures()) {
            ObjectNode node = failures.addObject();
            node.put("position", failure.position());
            node.put("kind", failure.kind().name());
            node.put("state", failure.state().name());
            nullable(node, "reason", failure.reason());
        }
        return work;
    }

    static String statusText(RunStatusService.Status status) {
        StringBuilder text = new StringBuilder();
        text.append("Run ").append(status.runId()).append(": ").append(status.state().name()).append(" (")
                .append(status.provider().id()).append(')').append(NL).append("Plan: ").append(status.planId())
                .append(" (").append(status.planDigest()).append(')').append(NL)
                .append("Scheduled plan items: ").append(status.scheduledPlanItems()).append("; candidates: ")
                .append(status.candidateCount()).append("; work items: ").append(status.workItems()).append(NL);
        appendCounts(text, BY_KIND_LABEL, status.byKind());
        appendCounts(text, BY_STATE_LABEL, status.byState());
        appendFailures(text, status);
        BudgetReservationView reservation = status.reservation();
        if (reservation == null) {
            text.append("Reservation: none").append(NL);
        } else {
            text.append("Reservation ").append(reservation.reservationId()).append(" (")
                    .append(reservation.budget().currency()).append("): budget ")
                    .append(reservation.budget().text()).append(", available ")
                    .append(reservation.available().text()).append(", outstanding ")
                    .append(reservation.outstanding().text()).append(", settled ")
                    .append(reservation.settled().text()).append(", unresolved ")
                    .append(reservation.unresolved().text()).append(NL);
        }
        if (status.unresolvedCharges().isEmpty()) {
            text.append("Unresolved charges: none").append(NL);
        } else {
            text.append("Unresolved charges:").append(NL);
            for (UnresolvedCharge charge : status.unresolvedCharges()) {
                text.append("  attempt ").append(RunOrchestrator.formatAttempt(charge.attemptRef()))
                        .append(" request ").append(charge.requestId()).append(" providerRequest ")
                        .append(charge.providerRequestId()).append(" trace ").append(charge.traceId())
                        .append(" amount ").append(charge.amount().text()).append(' ')
                        .append(charge.amount().currency()).append(NL);
            }
        }
        return text.toString();
    }

    private static void appendCounts(StringBuilder text, String label, java.util.Map<String, Integer> counts) {
        text.append(label).append(": ");
        counts.forEach((name, count) -> text.append(name).append('=').append(count).append(' '));
        text.append(NL);
    }

    private static void appendFailures(StringBuilder text, RunStatusService.Status status) {
        if (status.failures().isEmpty()) {
            text.append("Failures: none").append(NL);
            return;
        }
        text.append("Failures:").append(NL);
        for (RunStatusService.Failure failure : status.failures()) {
            text.append("  #").append(failure.position()).append(' ').append(failure.kind()).append(' ')
                    .append(failure.state()).append(' ').append(failure.reason() == null ? "null"
                            : failure.reason()).append(NL);
        }
    }

    static String reconcileJson(long runId, ReconcileService.Result result) {
        ObjectNode root = Json.object();
        root.put("runId", runId);
        root.put("attempt", RunOrchestrator.formatAttempt(result.attemptRef()));
        root.put("reservationId", result.reservationId());
        root.put("decision", result.decision().name());
        if (result.settledAmount() == null) {
            root.putNull("settledAmount");
        } else {
            root.put("settledAmount", result.settledAmount().text());
        }
        if (result.releasedAmount() == null) {
            root.putNull("releasedAmount");
        } else {
            root.put("releasedAmount", result.releasedAmount().text());
        }
        root.put("alreadyApplied", result.alreadyApplied());
        return Json.write(root);
    }

    static String reconcileText(ReconcileService.Result result) {
        return "Reconciled attempt " + RunOrchestrator.formatAttempt(result.attemptRef()) + ": "
                + result.decision().name() + (result.settledAmount() == null ? ""
                        : " " + result.settledAmount().text() + " " + result.settledAmount().currency())
                + (result.alreadyApplied() ? " (already applied)" : "") + NL;
    }

    static String exportJson(RunExportService.ExportResult result) {
        ObjectNode root = Json.object();
        root.put("runId", result.runId());
        root.put("output", result.output().toString());
        root.put("exported", result.exported());
        root.put("notRedistributable", result.notRedistributable());
        root.put("partial", result.partial());
        root.put("sha256", result.sha256());
        root.set("coverage", coverage(result.status()));
        root.put("notice", RunExportService.NOTICE);
        return Json.write(root);
    }

    private static ObjectNode coverage(RunStatusService.Status status) {
        ObjectNode coverage = Json.object();
        coverage.put("scheduledPlanItems", status.scheduledPlanItems());
        coverage.put("workItems", status.workItems());
        ObjectNode work = workItems(status);
        coverage.set("byKind", work.get("byKind"));
        coverage.set("byState", work.get("byState"));
        coverage.set("failures", work.get("failures"));
        return coverage;
    }

    static String exportText(RunExportService.ExportResult result) {
        return "Exported " + result.exported() + " successful results of run " + result.runId() + " to "
                + result.output() + NL + "Partial coverage: " + (result.partial() ? "yes" : "no")
                + "; scheduled plan items: " + result.status().scheduledPlanItems()
                + "; work items: " + result.status().workItems() + NL
                + "Not permitted for redistribution: " + result.notRedistributable() + NL
                + RunExportService.NOTICE + NL;
    }

    static String qualityJson(RunQualityService.Report report) {
        ObjectNode root = Json.object();
        root.put("runId", report.runId());
        root.put("partial", report.status().partialCoverage());
        root.set("coverage", coverage(report.status()));
        root.put("checked", report.checked());
        root.put("flagged", report.flagged());
        ObjectNode byCode = root.putObject("byCode");
        for (QualityFlag flag : QualityFlag.values()) {
            byCode.put(flag.name(), report.byCode().getOrDefault(flag, 0));
        }
        root.put("sampleLimit", report.sampleLimit());
        ArrayNode sample = root.putArray("sample");
        for (RunQualityService.Sample item : report.sample()) {
            ObjectNode node = sample.addObject();
            node.put("candidateId", item.candidateId());
            ArrayNode flags = node.putArray("qualityFlags");
            item.flags().forEach(flag -> flags.add(flag.name()));
        }
        root.put("notice", RunQualityService.NOTICE);
        return Json.write(root);
    }

    static String qualityText(RunQualityService.Report report) {
        StringBuilder text = new StringBuilder();
        text.append("Run ").append(report.runId()).append(": quality flags; partial: ")
                .append(report.status().partialCoverage() ? "yes" : "no").append(NL)
                .append("Coverage: scheduled plan items ").append(report.status().scheduledPlanItems())
                .append("; work items ").append(report.status().workItems()).append(NL);
        appendCounts(text, BY_KIND_LABEL, report.status().byKind());
        appendCounts(text, BY_STATE_LABEL, report.status().byState());
        appendFailures(text, report.status());
        text.append("Checked: ").append(report.checked()).append("; flagged: ").append(report.flagged())
                .append("; sample limit: ").append(report.sampleLimit()).append(NL);
        text.append("By code:");
        for (QualityFlag flag : QualityFlag.values()) {
            text.append(' ').append(flag.name()).append('=').append(report.byCode().getOrDefault(flag, 0));
        }
        text.append(NL);
        appendQualitySample(text, report.sample());
        text.append(RunQualityService.NOTICE).append(NL);
        return text.toString();
    }

    private static void appendQualitySample(StringBuilder text, List<RunQualityService.Sample> sample) {
        if (sample.isEmpty()) {
            text.append("Sample: none").append(NL);
            return;
        }
        text.append("Sample:").append(NL);
        for (RunQualityService.Sample item : sample) {
            text.append("  candidate ").append(item.candidateId()).append(' ').append(item.flags()).append(NL);
        }
    }

    private static void nullable(ObjectNode node, String field, String value) {
        if (value == null) {
            node.putNull(field);
        } else {
            node.put(field, value);
        }
    }
}
